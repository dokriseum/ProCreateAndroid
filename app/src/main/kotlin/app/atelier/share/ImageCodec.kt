package app.atelier.share

import app.atelier.core.io.formats.TooLargeException
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import app.atelier.core.io.formats.CmykModel
import app.atelier.core.io.formats.Png16Encoder
import app.atelier.core.io.formats.TiffCodec
import app.atelier.engine.CanvasImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Formate zum Teilen (Spec 09 §3). PSD und PDF entstehen aus den Ebenen bzw. Seiten, siehe [DocumentFiles]. */
enum class ExportFormat(val extension: String, val mimeType: String) {
    Png("png", "image/png"),
    Jpeg("jpg", "image/jpeg"),
    WebP("webp", "image/webp"),
    Tiff("tif", "image/tiff"),
    Psd("psd", "image/vnd.adobe.photoshop"),
    Pdf("pdf", "application/pdf"),
}

/** PDF-Qualität (Spec 09 §3: Gut / Besser / Beste) als Anteil der Leinwandauflösung. */
enum class PdfQuality(val scale: Float) {
    Good(0.5f),
    Better(0.75f),
    Best(1f),
}

/**
 * Einstellungen eines Exports: [quality] 0–100 für JPEG und WebP (WebP 100 = verlustfrei), [sixteenBit] für TIFF und
 * PNG, [pdfQuality] für PDF. [printModel] (Druckmodell einer CMYK-Leinwand, ColorProfile.proofModel) setzt der Export
 * selbst: TIFF wird dann CMYK.
 */
data class ExportOptions(
    val format: ExportFormat,
    val quality: Int = DEFAULT_QUALITY,
    val sixteenBit: Boolean = false,
    val pdfQuality: PdfQuality = PdfQuality.Best,
    val printModel: Int = 0,
    /** Papier unter dem Bild mitnehmen (Spec 13 §3.2). */
    val paper: Boolean = true,
) {
    companion object {
        const val DEFAULT_QUALITY = 90
    }
}

/** „Ebenen teilen" (Spec 04, 09 §3): jede Ebene als PNG-Datei oder als Seite eines PDF. */
enum class LayerExport { PngFiles, PdfPages }

/**
 * Bilder lesen und schreiben (Spec 09 §2–3). Pixel tauschen mit dem Kern RGBA8 premultiplied aus, Zeile 0 oben –
 * das ist auch die Speicherform von ARGB_8888-Bitmaps, daher genügt Kopieren.
 */
object ImageCodec {

    /** Dateiname samt Endung; null, wenn ihn die Quelle nicht nennt. */
    fun fileName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    /** Anzeigename der Datei ohne Endung; null, wenn ihn die Quelle nicht nennt. */
    fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    /**
     * Größe des Bilds, wie [decode] es liefern würde (EXIF-Drehung berücksichtigt), ohne die Pixel zu lesen.
     * Wirft [IOException], wenn es sich nicht lesen lässt.
     */
    fun imageSize(resolver: ContentResolver, uri: Uri): Pair<Int, Int> {
        var size: Pair<Int, Int>? = null
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { _, info, _ ->
                size = info.size.width to info.size.height
                throw HeaderRead()
            }
        } catch (e: HeaderRead) {
            // gewollt: nur der Kopf
        } catch (e: IllegalArgumentException) {
            throw IOException("Bild unlesbar", e)
        }
        return size ?: throw IOException("Bild unlesbar")
    }

    /** Bricht das Dekodieren nach dem Kopf ab. */
    private class HeaderRead : RuntimeException()

    /**
     * Liest ein Bild (PNG, JPEG, WebP, HEIF, BMP, GIF – erstes Bild) als ARGB_8888; ist die lange Kante größer als
     * [maxSide], wird schon beim Dekodieren verkleinert. Wirft [IOException], wenn es sich nicht lesen lässt.
     */
    fun decode(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (width, height) = ImageFit.canvasSize(info.size.width, info.size.height, maxSide)
                if (width != info.size.width || height != info.size.height) decoder.setTargetSize(width, height)
            }
        } catch (e: OutOfMemoryError) {
            throw TooLargeException("Bild zu groß")
        } catch (e: IllegalArgumentException) {
            throw IOException("Bild unlesbar", e)
        }
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        // z. B. RGBA_F16 bei Bildern mit großem Farbraum: auf 8 Bit wie die Ebenen.
        val converted = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("Bild unlesbar")
        bitmap.recycle()
        return converted
    }

    /** Das Bild mittig auf einer leeren Fläche in Leinwandgröße ([ImageFit.place]), als Pixel für den Kern. */
    fun canvasPixels(image: Bitmap, canvasWidth: Int, canvasHeight: Int): ByteArray {
        val at = ImageFit.place(image.width, image.height, canvasWidth, canvasHeight)
        val target = createBitmap(canvasWidth, canvasHeight)
        Canvas(target).drawBitmap(
            image, null, Rect(at.left, at.top, at.left + at.width, at.top + at.height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        val pixels = ByteArray(canvasWidth * canvasHeight * 4)
        target.copyPixelsToBuffer(ByteBuffer.wrap(pixels))
        target.recycle()
        return pixels
    }

    /**
     * Das fertige Bild als Datei. PNG behält die Transparenz (bei ausgeblendetem Hintergrund); JPEG kennt keine und
     * bekommt Weiß darunter. [quality] 0–100 gilt nur für JPEG.
     */
    fun encode(image: CanvasImage, format: ExportFormat, quality: Int): ByteArray =
        encode(image, ExportOptions(format, quality), dpi = 132)

    /** Wie oben für alle Bildformate; PSD und PDF übernimmt [DocumentFiles]. */
    fun encode(image: CanvasImage, options: ExportOptions, dpi: Int): ByteArray {
        if (options.format == ExportFormat.Tiff) {
            val model = CmykModel.of(options.printModel)
            val half = image.half
            return when {
                model != null -> TiffCodec.writeCmyk(
                    image.width, image.height, image.rgba, half, model, options.sixteenBit, dpi,
                )
                options.sixteenBit && half != null -> TiffCodec.writeHalf(image.width, image.height, half, dpi)
                else -> TiffCodec.write(image.width, image.height, image.rgba, options.sixteenBit, dpi)
            }
        }
        if (options.format == ExportFormat.Png && options.sixteenBit) {
            val half = image.half
            return if (half != null) Png16Encoder.encodeHalf(image.width, image.height, half, dpi)
            else Png16Encoder.encode(image.width, image.height, image.rgba, dpi)
        }
        val quality = options.quality
        val bitmap = createBitmap(image.width, image.height)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(image.rgba))
        val out = ByteArrayOutputStream()
        when (options.format) {
            ExportFormat.Psd, ExportFormat.Pdf, ExportFormat.Tiff -> throw IllegalArgumentException("Kein Einzelbild")
            ExportFormat.WebP -> bitmap.compress(webpFormat(quality >= 100), quality.coerceIn(0, 100), out)
            ExportFormat.Png -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            ExportFormat.Jpeg -> {
                val flat = createBitmap(image.width, image.height)
                Canvas(flat).apply {
                    drawColor(android.graphics.Color.WHITE)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
                flat.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(0, 100), out)
                flat.recycle()
            }
        }
        bitmap.recycle()
        return out.toByteArray()
    }
}

/** WebP verlustfrei bzw. verlustbehaftet; vor Android 11 ist das alte WEBP bei Qualität 100 verlustfrei. */
@Suppress("DEPRECATION")
private fun webpFormat(lossless: Boolean): Bitmap.CompressFormat = when {
    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R -> Bitmap.CompressFormat.WEBP
    lossless -> Bitmap.CompressFormat.WEBP_LOSSLESS
    else -> Bitmap.CompressFormat.WEBP_LOSSY
}
