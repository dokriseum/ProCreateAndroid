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
