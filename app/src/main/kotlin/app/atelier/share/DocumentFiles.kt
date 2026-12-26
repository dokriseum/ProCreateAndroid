package app.atelier.share

import app.atelier.core.io.formats.TooLargeException
import app.atelier.core.io.formats.ReadGuard
import app.atelier.core.io.WorkStep
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import app.atelier.core.io.formats.ImageFileKind
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredImage
import app.atelier.core.io.formats.ProcreateDocument
import app.atelier.core.io.formats.PsdCodec
import app.atelier.core.io.formats.RgbaImage
import app.atelier.core.io.formats.TiffCodec
import app.atelier.core.io.formats.UnsupportedImageException
import app.atelier.core.io.formats.ZipEntries
import app.atelier.engine.CanvasImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Dateien mit mehreren Bildern (Spec 09 §2–3): PDF schreiben und lesen, PSD/TIFF/PDF als Ebenen lesen, Ebenen als
 * PNG-Dateien im ZIP. Alles blockiert – nur im Hintergrund aufrufen.
 */
object DocumentFiles {

    /** Höchstens so viele Bytes werden für PSD/TIFF gelesen (größere Dateien gelten als zu groß). */
    private const val MAX_FILE_BYTES = 512L * 1024 * 1024

    /** Größter Eintrag, der aus einem ZIP einzeln gelesen wird. */
    private const val MAX_ENTRY_BYTES = 64 * 1024 * 1024

    /** So viele ZIP-Einträge werden beim Erkennen höchstens durchgesehen. */
    private const val MAX_ZIP_SCAN = 200_000

    /** Dateiart einer Uri aus den ersten Bytes; ein ZIP mit `Document.archive` ist eine `.procreate`-Datei. */
    fun kind(resolver: ContentResolver, uri: Uri): ImageFileKind {
        val head = ByteArray(8)
        val n = resolver.openInputStream(uri)?.use { it.read(head) } ?: return ImageFileKind.Other
        if (n < 4) return ImageFileKind.Other
        if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            return if (zipHas(resolver, uri, ProcreateDocument.ARCHIVE)) ImageFileKind.Procreate else ImageFileKind.Other
        }
        return ImageFileKind.of(head)
    }

    /** Enthält das ZIP einen Eintrag [name] (ohne den Inhalt zu behalten)? */
    private fun zipHas(resolver: ContentResolver, uri: Uri, name: String): Boolean = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var count = 0
                while (count++ < MAX_ZIP_SCAN) {
                    val e = zip.nextEntry ?: return@use false
                    if (ZipEntries.normalize(e.name) == name) return@use true
                }
                false
            }
        } ?: false
    }.getOrDefault(false)

    /** Eintrag [name] eines ZIP. */
    private fun zipEntry(resolver: ContentResolver, uri: Uri, name: String): ByteArray? =
        resolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: return@use null
                    if (ZipEntries.normalize(e.name) == name) return@use zip.readBounded(MAX_ENTRY_BYTES)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        }

    private fun ZipInputStream.readBounded(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw TooLargeException("Eintrag zu groß")
            out.write(buffer, 0, n)
        }
    }

    // ---------------------------------------------------------------- PDF schreiben

    /**
     * Eine Seite je Bild (Weiß unter transparenten Stellen). Die Seitengröße folgt der Leinwand bei [dpi]; [quality]
     * verkleinert die eingebetteten Bilder.
     */
    fun writePdf(pages: List<CanvasImage>, dpi: Int, quality: PdfQuality): ByteArray =
        kotlinx.coroutines.runBlocking { writePdfPages(pages.size, dpi, quality) { pages[it] } }!!

    /**
     * Wie [writePdf], die Bilder aber erst beim Schreiben ihrer Seite aus [pageImage] – so liegt immer nur eine Seite im
     * Speicher (Seitenassistent mit vielen Seiten). null, sobald [pageImage] null liefert.
     */
    suspend fun writePdfPages(
        count: Int, dpi: Int, quality: PdfQuality, step: WorkStep = WorkStep.None, pageImage: suspend (Int) -> CanvasImage?,
    ): ByteArray? {
        val document = PdfDocument()
        try {
            for (index in 0 until count) {
                step.at(index.toFloat() / count)
                val image = pageImage(index) ?: return null
                val pointsW = (image.width * 72f / dpi.coerceAtLeast(1)).coerceAtLeast(1f)
                val pointsH = (image.height * 72f / dpi.coerceAtLeast(1)).coerceAtLeast(1f)
                val info = PdfDocument.PageInfo.Builder(Math.round(pointsW), Math.round(pointsH), index + 1).create()
                val page = document.startPage(info)
                val bitmap = bitmapOf(image)
                val scaled = if (quality.scale < 1f) {
                    Bitmap.createScaledBitmap(
                        bitmap, (image.width * quality.scale).toInt().coerceAtLeast(1),
                        (image.height * quality.scale).toInt().coerceAtLeast(1), true,
                    )
                } else {
                    bitmap
                }
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(scaled, null, Rect(0, 0, info.pageWidth, info.pageHeight), Paint(Paint.FILTER_BITMAP_FLAG))
                document.finishPage(page)
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
            }
            val out = ByteArrayOutputStream()
            document.writeTo(out)
            return out.toByteArray()
        } finally {
            document.close()
        }
    }

    // ---------------------------------------------------------------- Ebenen als PNG

    /** PNG-Dateien „Name-1.png" … in einem ZIP, unterste Ebene zuerst. */
    fun zipPngs(names: List<String>, images: List<CanvasImage>): ByteArray = zipPngs(names) { images[it] }!!

    /** Wie oben, die Bilder aber erst beim Packen aus [image]; null, sobald eins fehlt. */
    fun zipPngs(names: List<String>, step: WorkStep = WorkStep.None, image: (Int) -> CanvasImage?): ByteArray? {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((i, name) in names.withIndex()) {
                step.at(i.toFloat() / names.size)
                val png = ImageCodec.encode(image(i) ?: return null, ExportFormat.Png, 100)
                zip.putNextEntry(ZipEntry(name))
                zip.write(png)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- Lesen

    /** Größe der ersten Seite bzw. des Dokuments, ohne alles zu lesen. */
    fun size(resolver: ContentResolver, uri: Uri): Pair<Int, Int> = when (kind(resolver, uri)) {
        ImageFileKind.Psd -> PsdCodec.size(readHead(resolver, uri, 64))
        ImageFileKind.Tiff -> TiffCodec.size(readFile(resolver, uri, MAX_FILE_BYTES))
        ImageFileKind.Pdf -> withPdf(resolver, uri) { renderer ->
            renderer.openPage(0).use { pdfPixelSize(it.width, it.height) }
        }
        ImageFileKind.Procreate -> ProcreateDocument.size(
            zipEntry(resolver, uri, ProcreateDocument.ARCHIVE) ?: throw UnsupportedImageException("Keine Procreate-Datei"),
        )
        ImageFileKind.Other -> throw UnsupportedImageException("Kein Ebenenformat")
    }

    /** Pixelgröße der ersten Seite und Seitenzahl eines PDFs. */
    fun pdfInfo(resolver: ContentResolver, uri: Uri): Triple<Int, Int, Int> = withPdf(resolver, uri) { renderer ->
        val (w, h) = renderer.openPage(0).use { pdfPixelSize(it.width, it.height) }
        Triple(w, h, renderer.pageCount)
    }

    /**
     * PSD, TIFF oder PDF als Ebenen, auf höchstens [maxSide] verkleinert. TIFF- und PDF-Seiten werden Ebenen „Seite 1"
     * … (unterste = erste Seite); bei mehreren Seiten ist nur die erste sichtbar, mit [allPagesVisible] alle (für den
     * Seitenassistenten, der selbst nur eine zeigt). Weiße PDF-Seitenflächen werden transparent (Spec 01 Ergänzungen).
     * [maxPages] begrenzt die Seiten.
     */
    fun readLayered(
        resolver: ContentResolver,
        uri: Uri,
        maxSide: Int,
        maxPages: Int,
        allPagesVisible: Boolean = false,
        backgroundName: String = "",
        step: WorkStep = WorkStep.None,
        pageName: (Int) -> String,
    ): LayeredImage {
        val image = when (kind(resolver, uri)) {
            ImageFileKind.Psd -> PsdCodec.read(readFile(resolver, uri, MAX_FILE_BYTES, step), step)
            ImageFileKind.Tiff -> {
                val pages = TiffCodec.read(readFile(resolver, uri, MAX_FILE_BYTES, step), maxPages, step)
                val first = pages.first()
                val sameSize = pages.filter { it.width == first.width && it.height == first.height }
                LayeredImage(
                    first.width, first.height,
                    sameSize.mapIndexed { i, p -> ImageLayer(pageName(i + 1), p.pixels, visible = i == 0) },
                )
            }
            ImageFileKind.Pdf -> readPdf(resolver, uri, maxSide, maxPages, allPagesVisible, step, pageName)
            ImageFileKind.Procreate -> ProcreateDocument.read(
                ZipEntries.read(readFile(resolver, uri, MAX_FILE_BYTES, step)), ::decodePng, backgroundName, step,
            )
            ImageFileKind.Other -> throw UnsupportedImageException("Kein Ebenenformat")
        }
        return fit(image, maxSide)
    }

    private fun readPdf(
        resolver: ContentResolver,
        uri: Uri,
        maxSide: Int,
        maxPages: Int,
        allPagesVisible: Boolean,
        step: WorkStep,
        pageName: (Int) -> String,
    ): LayeredImage =
        withPdf(resolver, uri) { renderer ->
            val (width, height) = renderer.openPage(0).use { pdfPixelSize(it.width, it.height) }
                .let { ImageFit.canvasSize(it.first, it.second, maxSide) }
            val count = minOf(renderer.pageCount, maxPages)
            ReadGuard.buffers(width, height, 4, count)
            val layers = (0 until count).map { i ->
                step.at(i.toFloat() / count)
                renderer.openPage(i).use { page ->
                    val (pw, ph) = pdfPixelSize(page.width, page.height)
                    val at = ImageFit.place(pw, ph, width, height)
                    // Transparent statt weiß: ohne eigene Füllung bleibt die Seitenfläche durchsichtig.
                    val bitmap = createBitmap(width, height)
                    page.render(bitmap, Rect(at.left, at.top, at.left + at.width, at.top + at.height), null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val pixels = pixelsOf(bitmap)
                    bitmap.recycle()
                    ImageLayer(pageName(i + 1), pixels, visible = allPagesVisible || i == 0)
                }
            }
            LayeredImage(width, height, layers)
        }

    /** PDF-Punkte → Pixel bei 144 DPI (doppelte Bildschirmdichte), damit Text scharf bleibt. */
    private fun pdfPixelSize(pointsW: Int, pointsH: Int): Pair<Int, Int> = (pointsW * 2).coerceAtLeast(1) to (pointsH * 2).coerceAtLeast(1)

    private fun <T> withPdf(resolver: ContentResolver, uri: Uri, block: (PdfRenderer) -> T): T {
        val fd: ParcelFileDescriptor = resolver.openFileDescriptor(uri, "r") ?: throw IOException("PDF unlesbar")
        try {
            return PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount == 0) throw UnsupportedImageException("PDF ohne Seiten")
                block(renderer)
            }
        } catch (e: SecurityException) {
            throw UnsupportedImageException("PDF geschützt")
        } finally {
            runCatching { fd.close() }
        }
    }

    /** Verkleinert alle Ebenen und Masken, wenn die lange Kante größer als [maxSide] ist. */
    fun fit(image: LayeredImage, maxSide: Int): LayeredImage {
        val (w, h) = ImageFit.canvasSize(image.width, image.height, maxSide)
        if (w == image.width && h == image.height) return image
        fun scale(rgba: ByteArray): ByteArray {
            val src = createBitmap(image.width, image.height)
            src.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            val dst = Bitmap.createScaledBitmap(src, w, h, true)
            val out = pixelsOf(dst)
            src.recycle()
            if (dst !== src) dst.recycle()
            return out
        }
        fun scaleMask(mask: ByteArray): ByteArray {
            val gray = ByteArray(mask.size * 4) { i -> if (i % 4 == 3) 0xFF.toByte() else mask[i / 4] }
            val scaled = scale(gray)
            return ByteArray(w * h) { scaled[it * 4] }
        }
        return LayeredImage(
            w, h,
            image.layers.map { l ->
                ImageLayer(l.name, l.pixels?.let(::scale), l.group, l.parent, l.visible, l.opacity, l.blendMode,
                    l.passThrough, l.clipping, l.mask?.let(::scaleMask), l.maskVisible,
                    l.text?.scaled(w.toFloat() / image.width))
            },
            image.composite?.let(::scale),
        )
    }

    private fun readHead(resolver: ContentResolver, uri: Uri, n: Int): ByteArray =
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArray(n)
            var read = 0
            while (read < n) {
                val k = input.read(out, read, n - read)
                if (k < 0) break
                read += k
            }
            out.copyOf(read)
        } ?: throw IOException("Datei unlesbar")

    /** PNG → premultiplied RGBA (Vorschaubild einer `.procreate`-Datei); null, wenn unlesbar. */
    private fun decodePng(bytes: ByteArray): RgbaImage? {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val image = RgbaImage(argb.width, argb.height, pixelsOf(argb))
        if (argb !== bitmap) argb.recycle()
        bitmap.recycle()
        return image
    }

    private fun bitmapOf(image: CanvasImage): Bitmap =
        createBitmap(image.width, image.height).apply { copyPixelsFromBuffer(ByteBuffer.wrap(image.rgba)) }

    private fun pixelsOf(bitmap: Bitmap): ByteArray {
        val out = ByteArray(bitmap.width * bitmap.height * 4)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(out))
        return out
    }
}
