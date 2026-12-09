package app.atelier.share

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.document.BlendMode
import app.atelier.core.io.formats.ImageFileKind
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredImage
import app.atelier.core.io.formats.PsdCodec
import app.atelier.engine.CanvasImage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipInputStream

/** PDF, PSD, TIFF, WebP und Ebenen als PNG (Spec 09 §2–3) mit echten Dateien. */
@RunWith(AndroidJUnit4::class)
class DocumentFilesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver

    private fun file(name: String, bytes: ByteArray): Uri = Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    private fun solid(w: Int, h: Int, r: Int, g: Int, b: Int, a: Int = 255) = CanvasImage(w, h, ByteArray(w * h * 4) { i ->
        when (i % 4) { 0 -> (r * a / 255); 1 -> (g * a / 255); 2 -> (b * a / 255); else -> a }.toByte()
    })

    @Test
    fun pdfSchreibenUndAlsSeitenLesen() {
        val bytes = DocumentFiles.writePdf(listOf(solid(200, 100, 255, 0, 0), solid(200, 100, 0, 0, 255)), 72, PdfQuality.Better)
        val uri = file("seiten.pdf", bytes)
        assertEquals(ImageFileKind.Pdf, DocumentFiles.kind(resolver, uri))
        assertEquals(400 to 200, DocumentFiles.size(resolver, uri))
        val image = DocumentFiles.readLayered(resolver, uri, 4096, 10) { "Seite $it" }
        assertEquals(2, image.layers.size)
        assertEquals("Seite 1", image.layers[0].name)
        assertTrue(image.layers[0].visible)
        assertFalse(image.layers[1].visible)
        val mid = (100 * image.width + 200) * 4
        val red = image.layers[0].pixels!!
        assertTrue(red[mid].toInt() and 0xFF > 200 && red[mid + 2].toInt() and 0xFF < 60)
        val blue = image.layers[1].pixels!!
        assertTrue(blue[mid + 2].toInt() and 0xFF > 200 && blue[mid].toInt() and 0xFF < 60)
    }

    @Test
    fun psdUndTiffAlsEbenenLesenUndVerkleinern() {
        val w = 300
        val h = 200
        val layered = LayeredImage(
            w, h,
            listOf(
                ImageLayer("Unten", solid(w, h, 10, 200, 30).rgba),
                ImageLayer("Oben", solid(w, h, 200, 10, 30, 128).rgba, blendMode = BlendMode.Screen, opacity = 0.4f,
                    mask = ByteArray(w * h) { 200.toByte() }),
            ),
            composite = solid(w, h, 1, 2, 3).rgba,
        )
        val psd = file("ebenen.psd", PsdCodec.write(layered))
        assertEquals(w to h, DocumentFiles.size(resolver, psd))
        val small = DocumentFiles.readLayered(resolver, psd, 150, 10) { "" }
        assertEquals(150, small.width)
        assertEquals(100, small.height)
        assertEquals(listOf("Unten", "Oben"), small.layers.map { it.name })
        assertEquals(BlendMode.Screen, small.layers[1].blendMode)
        assertEquals(150 * 100, small.layers[1].mask!!.size)
        assertEquals(200, small.layers[1].mask!![5000].toInt() and 0xFF)

        val tiff = ImageCodec.encode(solid(w, h, 9, 99, 199), ExportOptions(ExportFormat.Tiff, sixteenBit = true), 300)
        val tiffUri = file("bild.tif", tiff)
        val pages = DocumentFiles.readLayered(resolver, tiffUri, 4096, 10) { "Seite $it" }
        assertEquals(1, pages.layers.size)
        assertArrayEquals(solid(w, h, 9, 99, 199).rgba, pages.layers[0].pixels)
    }

    @Test
    fun webpVerlustfreiUndEbenenAlsPngImZip() {
        val image = solid(64, 32, 12, 34, 56)
        val lossless = ImageCodec.encode(image, ExportOptions(ExportFormat.WebP, quality = 100), 132)
        val decoded = BitmapFactory.decodeByteArray(lossless, 0, lossless.size)
        assertEquals(64, decoded.width)
        assertEquals(android.graphics.Color.rgb(12, 34, 56), decoded.getPixel(10, 10))
        assertTrue(ImageCodec.encode(image, ExportOptions(ExportFormat.WebP, quality = 50), 132).isNotEmpty())

        val zip = DocumentFiles.zipPngs(listOf("Bild-1.png", "Bild-2.png"), listOf(image, solid(64, 32, 0, 0, 0, 0)))
        val names = ArrayList<String>()
        ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; names += e.name } }
        assertEquals(listOf("Bild-1.png", "Bild-2.png"), names)
    }
}
