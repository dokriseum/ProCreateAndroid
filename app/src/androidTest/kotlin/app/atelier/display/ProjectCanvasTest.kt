package app.atelier.display

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.MainActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Projekt-Leinwand (Spec 08 §9): ein eigenes virtuelles Präsentations-Display steht für den angeschlossenen
 * Bildschirm; geprüft wird, was dort ankommt – nur das Kunstwerk (weiße Leinwand) mittig auf Schwarz.
 */
@RunWith(AndroidJUnit4::class)
class ProjectCanvasTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null

    @After
    fun tearDown() {
        display?.release()
        reader?.close()
    }

    private class Frame(val width: Int, val height: Int, val stride: Int, val bytes: ByteArray) {
        fun gray(x: Int, y: Int): Int {
            val i = y * stride + x * 4
            return ((bytes[i].toInt() and 0xFF) + (bytes[i + 1].toInt() and 0xFF) + (bytes[i + 2].toInt() and 0xFF)) / 3
        }

        /** Mittlere Helligkeit um die Mitte (21 × 21): Striche früherer Tests stören so nicht. */
        fun center(): Int {
            var sum = 0
            for (dy in -10..10) for (dx in -10..10) sum += gray(width / 2 + dx, height / 2 + dy)
            return sum / (21 * 21)
        }
    }

    private fun latest(r: ImageReader): Frame? {
        val image = r.acquireLatestImage() ?: return null
        return image.use {
            val plane = it.planes[0]
            val buffer = plane.buffer
            val bytes = ByteArray(buffer.remaining()).also(buffer::get)
            Frame(it.width, it.height, plane.rowStride, bytes)
        }
    }

    @Test
    fun externesDisplayZeigtNurDasKunstwerk() {
        compose.waitForIdle()
        val w = 1280
        val h = 720
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).also { reader = it }
        val dm = compose.activity.getSystemService(DisplayManager::class.java)
        compose.runOnUiThread {
            display = dm.createVirtualDisplay("atelier-test", w, h, 160, r.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION)
        }
        var frame: Frame? = null
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            latest(r)?.let { frame = it }
            val f = frame
            // Die zuletzt bearbeitete Leinwand (hell, auch mit Strichen früherer Tests) in der Mitte statt Schwarz.
            if (f != null && f.center() > BRIGHT) break
            // Die Abfrage der App läuft per delay in einem LaunchedEffect: die Testuhr muss mitlaufen.
            compose.mainClock.advanceTimeBy(100)
            SystemClock.sleep(50)
        }
        val f = frame
        assertTrue("kein Bild auf dem externen Display", f != null)
        assertTrue("Mitte nicht hell: ${f!!.center()}", f.center() > BRIGHT)
        // Ohne Oberfläche: oben links (wo sonst die Leiste wäre) ist Schwarz oder Leinwand, aber nichts dazwischen.
        val corner = f.gray(2, 2)
        assertTrue("Ecke weder schwarz noch Leinwand: $corner", corner < 30 || corner > 200)
        // Display trennen: die Aktivität läuft weiter.
        compose.runOnUiThread { display?.release(); display = null }
        SystemClock.sleep(500)
        compose.waitForIdle()
        assertTrue(!compose.activity.isFinishing)
    }

    private companion object {
        /** Neue Leinwände haben einen weißen Hintergrund; ohne Bild bleibt das Display schwarz. */
        const val BRIGHT = 120
    }
}
