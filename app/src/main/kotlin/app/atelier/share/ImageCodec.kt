package app.atelier.share

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import app.atelier.engine.CanvasImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Formate zum Teilen (Spec 09 §3); weitere folgen mit ihren Paketen. */
enum class ExportFormat(val extension: String, val mimeType: String) {
    Png("png", "image/png"),
    Jpeg("jpg", "image/jpeg"),
}

/**
 * Bilder lesen und schreiben (Spec 09 §2–3). Pixel tauschen mit dem Kern RGBA8 premultiplied aus, Zeile 0 oben –
 * das ist auch die Speicherform von ARGB_8888-Bitmaps, daher genügt Kopieren.
 */
object ImageCodec {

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
            throw IOException("Bild zu groß", e)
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
    fun encode(image: CanvasImage, format: ExportFormat, quality: Int): ByteArray {
        val bitmap = createBitmap(image.width, image.height)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(image.rgba))
        val out = ByteArrayOutputStream()
        when (format) {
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
