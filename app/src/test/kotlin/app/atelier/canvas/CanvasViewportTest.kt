package app.atelier.canvas

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class CanvasViewportTest {

    private val fit = CanvasViewport.fit(1000, 600, 2048, 2048)

    @Test
    fun `Einpassen wie im Native-Kern`() {
        val side = 600 - 2 * CanvasViewport.FIT_MARGIN
        assertEquals(side / 2048, fit.scale, 1e-6f)
        assertEquals((1000 - side) / 2, fit.originX, 1e-3f)
        assertEquals(CanvasViewport.FIT_MARGIN, fit.originY, 1e-3f)
        assertTrue(fit.fitted)
    }

    @Test
    fun `Zoom um den Fokuspunkt haelt den Punkt unter den Fingern fest`() {
        val focusCanvasX = 1024f
        val focusCanvasY = 500f
        val fx = fit.screenX(focusCanvasX, focusCanvasY)
        val fy = fit.screenY(focusCanvasX, focusCanvasY)
        val zoomed = fit.transformed(fx, fy, 0f, 0f, 3f, 0f)
        assertEquals(fit.scale * 3, zoomed.scale, 1e-6f)
        assertEquals(fx, zoomed.screenX(focusCanvasX, focusCanvasY), 1e-2f)
        assertEquals(fy, zoomed.screenY(focusCanvasX, focusCanvasY), 1e-2f)
        assertFalse(zoomed.fitted)
    }

    @Test
    fun `Drehen um den Fokus und Verschieben`() {
        val turned = fit.transformed(500f, 300f, 20f, -10f, 1f, (PI / 2).toFloat())
        assertEquals(90, turned.degrees)
        // Der Leinwandpunkt unter dem Fokus wandert genau um die Verschiebung.
        val cx = (500f - fit.originX) / fit.scale
        val cy = (300f - fit.originY) / fit.scale
        assertEquals(520f, turned.screenX(cx, cy), 1e-2f)
        assertEquals(290f, turned.screenY(cx, cy), 1e-2f)
    }

    @Test
    fun `Zoom wird auf 1 bis 3200 Prozent begrenzt`() {
        assertEquals(3200, fit.transformed(0f, 0f, 0f, 0f, 1e6f, 0f).zoomPercent)
        assertEquals(1, fit.transformed(0f, 0f, 0f, 0f, 1e-6f, 0f).zoomPercent)
    }

    @Test
    fun `Drehung rastet nur nahe 0, 90, 180 und 270 Grad ein`() {
        val deg = (PI / 180).toFloat()
        val near = fit.transformed(500f, 300f, 0f, 0f, 1f, 87 * deg).snapped(500f, 300f)
        assertEquals(90, near.degrees)
        assertEquals((PI / 2).toFloat(), near.rotation, 1e-5f)
        val far = fit.transformed(500f, 300f, 0f, 0f, 1f, 80 * deg).snapped(500f, 300f)
        assertEquals(80, far.degrees)
        val negative = fit.transformed(500f, 300f, 0f, 0f, 1f, -3 * deg).snapped(500f, 300f)
        assertEquals(0, negative.degrees)
        // Drehpunkt bleibt fest.
        val cx = (500f - fit.originX) / fit.scale
        val cy = (300f - fit.originY) / fit.scale
        assertEquals(500f, negative.screenX(cx, cy), 1e-2f)
    }

    @Test
    fun `Spiegeln kehrt das Bild am Bildschirm um und laesst sich zuruecknehmen`() {
        val view = fit.transformed(400f, 200f, 30f, -20f, 2.5f, 0.6f)
        val mirrored = view.flipped(500f)
        for ((x, y) in listOf(0f to 0f, 300f to 1200f, 2048f to 10f)) {
            assertEquals(1000f - view.screenX(x, y), mirrored.screenX(x, y), 1e-2f)
            assertEquals(view.screenY(x, y), mirrored.screenY(x, y), 1e-2f)
            assertEquals(x, mirrored.canvasX(mirrored.screenX(x, y), mirrored.screenY(x, y)), 1e-1f)
            assertEquals(y, mirrored.canvasY(mirrored.screenX(x, y), mirrored.screenY(x, y)), 1e-1f)
        }
        val back = mirrored.flipped(500f)
        assertEquals(view.originX, back.originX, 1e-3f)
        assertEquals(view, back.copy(originX = view.originX))
    }

    @Test
    fun `Gespiegelt folgen Zoom, Drehen und Verschieben weiter den Fingern`() {
        val mirrored = fit.flipped(500f)
        val cx = mirrored.canvasX(420f, 210f)
        val cy = mirrored.canvasY(420f, 210f)
        val moved = mirrored.transformed(420f, 210f, 15f, 25f, 1.7f, 0.3f)
        assertTrue(moved.mirrored)
        assertEquals(435f, moved.screenX(cx, cy), 1e-2f)
        assertEquals(235f, moved.screenY(cx, cy), 1e-2f)
        assertEquals(0.3f, moved.rotation, 1e-6f)
    }

    @Test
    fun `Gespiegelt eingepasst liegt die Leinwand an derselben Stelle`() {
        val plain = CanvasViewport.fit(1000, 800, 900, 700, left = 64f, top = 52f)
        val mirrored = CanvasViewport.fit(1000, 800, 900, 700, left = 64f, top = 52f, mirrored = true)
        assertEquals(plain.screenX(0f, 0f), mirrored.screenX(900f, 0f), 1e-2f)
        assertEquals(plain.screenX(900f, 0f), mirrored.screenX(0f, 0f), 1e-2f)
        assertEquals(plain.screenY(0f, 700f), mirrored.screenY(0f, 700f), 1e-2f)
    }

    @Test
    fun `Aufrecht dreht um die Bildschirmmitte zurueck`() {
        for (view in listOf(fit.transformed(200f, 500f, 0f, 0f, 2f, 2.1f), fit.transformed(200f, 500f, 0f, 0f, 2f, 2.1f).flipped(500f))) {
            val cx = view.canvasX(500f, 300f)
            val cy = view.canvasY(500f, 300f)
            val upright = view.upright(500f, 300f)
            assertEquals(0, upright.degrees)
            assertEquals(view.scale, upright.scale)
            assertEquals(view.mirrored, upright.mirrored)
            assertEquals(500f, upright.screenX(cx, cy), 1e-2f)
            assertEquals(300f, upright.screenY(cx, cy), 1e-2f)
        }
    }

    @Test
    fun `Einpassen zwischen den Leisten nutzt nur den freien Bereich`() {
        val full = CanvasViewport.fit(1000, 800, 1000, 1000)
        val inside = CanvasViewport.fit(1000, 800, 1000, 1000, left = 64f, top = 52f)
        assertTrue(inside.scale < full.scale)
        // Mittig im Bereich rechts der Seitenleiste und unter der Leiste.
        assertEquals(64f + (1000f - 64f) / 2, inside.screenX(500f, 500f), 1e-2f)
        assertEquals(52f + (800f - 52f) / 2, inside.screenY(500f, 500f), 1e-2f)
        assertEquals((800f - 52f - 2 * CanvasViewport.FIT_MARGIN) / 1000f, inside.scale, 1e-5f)
    }
}
