package app.atelier.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.engine.CanvasImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Lesen und Schreiben von Bildern (Spec 09 §2–3) mit den Codecs des Geräts. */
@RunWith(AndroidJUnit4::class)
class ImageCodecTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun pngFile(name: String, bitmap: Bitmap): Uri {
        val file = File(context.cacheDir, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    @Test
    fun liestGroesseUndVerkleinertBeimDekodieren() {
        val source = createBitmap(800, 400).apply { eraseColor(Color.RED) }
        val uri = pngFile("gross.png", source)
        assertEquals(800 to 400, ImageCodec.imageSize(context.contentResolver, uri))
        val small = ImageCodec.decode(context.contentResolver, uri, 200)
        assertEquals(200, small.width)
        assertEquals(100, small.height)
        assertEquals(Bitmap.Config.ARGB_8888, small.config)
        assertEquals(Color.RED, small[50, 50])
    }

    @Test(expected = java.io.IOException::class)
    fun unlesbareDateiMeldetIOException() {
        val file = File(context.cacheDir, "kaputt.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        ImageCodec.decode(context.contentResolver, Uri.fromFile(file), 100)
    }

    @Test
    fun legtDasBildMittigAufDieLeinwand() {
        val image = createBitmap(2, 2).apply { eraseColor(Color.argb(128, 255, 0, 0)) }
        val pixels = ImageCodec.canvasPixels(image, 4, 4)
        assertEquals(4 * 4 * 4, pixels.size)
        fun at(x: Int, y: Int) = (0 until 4).map { pixels[(y * 4 + x) * 4 + it].toInt() and 0xFF }
        assertEquals(listOf(0, 0, 0, 0), at(0, 0))
        val inside = at(1, 1)
        assertEquals(128.0, inside[3].toDouble(), 1.0)
        assertEquals(128.0, inside[0].toDouble(), 1.0)  // premultiplied
    }

    @Test
    fun pngBehaeltTransparenzJpegBekommtWeiss() {
        // 2×1: links halb deckendes Rot (premultiplied), rechts durchsichtig.
        val rgba = byteArrayOf(128.toByte(), 0, 0, 128.toByte(), 0, 0, 0, 0)
        val image = CanvasImage(2, 1, rgba)
        val png = ImageCodec.encode(image, ExportFormat.Png, 100)
        val decodedPng = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals(0, Color.alpha(decodedPng[1, 0]))
        assertEquals(128.0, Color.alpha(decodedPng[0, 0]).toDouble(), 1.0)
        assertEquals(255.0, Color.red(decodedPng[0, 0]).toDouble(), 2.0)

        val jpeg = ImageCodec.encode(image, ExportFormat.Jpeg, 100)
        assertTrue(jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte())
        val decodedJpeg = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(255, Color.alpha(decodedJpeg[1, 0]))
        assertTrue("durchsichtig wird weiß", Color.green(decodedJpeg[1, 0]) > 200)
    }
}
