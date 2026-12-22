package app.atelier.crop

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class CropModelTest {

    private val start = CropModel(1000, 600)

    /** Wendet {a, b, c, d, tx, ty} auf (x, y) an. */
    private fun map(m: FloatArray, x: Float, y: Float) = Offset(m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5])

    private fun assertNear(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 1e-3f, "x von $actual")
        assertEquals(expected.y, actual.y, 1e-3f, "y von $actual")
    }

    @Test
    fun `Ausgangslage ist die ganze Leinwand`() {
        assertTrue(start.isIdentity)
        assertEquals(1000, start.newWidth)
        assertNear(Offset(0f, 0f), map(start.toOld(), 0f, 0f))
    }

    @Test
    fun `Zuschneiden verschiebt die Leinwand`() {
        val crop = start.withHandle(0, Offset(100f, 50f))
        assertEquals(900, crop.newWidth)
        assertEquals(550, crop.newHeight)
        assertFalse(crop.isIdentity)
        assertNear(Offset(100f, 50f), map(crop.toOld(), 0f, 0f))
        assertNear(Offset(1000f, 600f), map(crop.toOld(), 900f, 550f))
    }

    @Test
    fun `Erweitern ueber den Rand und Einrasten am Rand`() {
        val grown = start.withHandle(5, Offset(1300f, 300f))
        assertEquals(1300, grown.newWidth)
        val snapped = start.withHandle(2, Offset(995f, 597f), snapTolerance = 10f)
        assertEquals(1000f, snapped.width, 1e-3f)
        assertEquals(600f, snapped.height, 1e-3f)
        val moved = start.withSize(400, 300).moved(50f, 20f)
        assertNear(Offset(50f, 20f), map(moved.toOld(), 0f, 0f))
    }

    @Test
    fun `Neu berechnen skaliert die ganze Leinwand`() {
        val resample = start.withResample(true).withSize(500, 300)
        assertEquals(500, resample.newWidth)
        val m = resample.toOld()
        assertNear(Offset(0f, 0f), map(m, 0f, 0f))
        assertNear(Offset(1000f, 600f), map(m, 500f, 300f))
        assertEquals(resample, resample.moved(10f, 10f), "neu berechnen: kein Verschieben")
    }

    @Test
    fun `Drehen um die Mitte des Ausschnitts`() {
        val r = start.rotated((PI / 2).toFloat())
        val m = r.toOld()
        // Mitte bleibt, die neue x-Achse läuft entlang der alten y-Achse.
        assertNear(Offset(500f, 300f), map(m, 500f, 300f))
        assertNear(Offset(500f, 301f), map(m, 501f, 300f))
        assertTrue(r.contains(Offset(500f, 300f)))
        assertFalse(r.contains(Offset(900f, 300f)))  // gedreht: nur 600 breit um die Mitte
    }

    @Test
    fun `Ebenen-Limit nach Spec 01`() {
        // 8 GB Gerät, largeMemoryClass 512 MB: Budget 409,6 MB, abzüglich 160 MB; 2048² · 4 · 1,1 ≈ 18,45 MB je Ebene.
        assertEquals(14, maxLayers(2048, 2048, 8L shl 30, 512))
        assertEquals(0, maxLayers(4096, 4096, 1L shl 30, 128))
        // 16-Bit-Leinwand: doppelter Speicher je Ebene.
        assertEquals(7, maxLayers(2048, 2048, 8L shl 30, 512, bytesPerPixel = 8))
    }
}
