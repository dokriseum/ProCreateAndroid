package app.atelier.core.input

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Globale Druckkurve, Spitzen-Anbindung und Raten-Anzeige (Spec 02 §4.2). */
class PressureCurveTest {

    @Test
    fun `Diagonale gibt den Druck unveraendert weiter`() {
        val c = PressureCurve.Identity
        for (p in listOf(0f, 0.1f, 0.5f, 0.93f, 1f)) assertEquals(p, c.map(p), 1e-6f)
        assertEquals(1f, c.map(3f))
        assertTrue(c.isIdentity)
    }

    @Test
    fun `Kurve geht durch ihre Griffe und bleibt in 0 bis 1`() {
        val c = PressureCurve.of(listOf(0f, 0f, 0.3f, 0.7f, 0.8f, 0.75f, 1f, 1f))
        assertEquals(0.7f, c.map(0.3f), 1e-5f)
        assertEquals(0.75f, c.map(0.8f), 1e-5f)
        for (i in 0..100) {
            val y = c.map(i / 100f)
            assertTrue(y in 0f..1f, "y=$y")
        }
        // Weich: zwischen Griffen kein Sprung
        assertTrue(kotlin.math.abs(c.map(0.301f) - c.map(0.299f)) < 0.01f)
    }

    @Test
    fun `Griffe setzen, verschieben und loeschen, hoechstens sechs`() {
        var c = PressureCurve.Identity
        c = c.withHandleAt(0.5f)!!
        assertEquals(3, c.size)
        assertEquals(0.5f, c.y(1), 1e-5f)  // neuer Griff liegt auf der Kurve
        c = c.moved(1, 0.5f, 0.8f)
        assertEquals(0.8f, c.map(0.5f), 1e-5f)
        // Enden bleiben bei x = 0 und 1
        c = c.moved(0, 0.4f, 0.1f)
        assertEquals(0f, c.x(0))
        assertEquals(0.1f, c.y(0))
        // innere Griffe bleiben zwischen den Nachbarn
        c = c.moved(1, 2f, 0.5f)
        assertTrue(c.x(1) < 1f)
        // zu nah an einem Griff: nichts
        assertNull(c.withHandleAt(c.x(1)))
        c = c.withHandleAt(0.2f)!!.withHandleAt(0.4f)!!.withHandleAt(0.7f)!!
        assertEquals(PressureCurve.MAX_HANDLES, c.size)
        assertNull(c.withHandleAt(0.85f))
        // Enden lassen sich nicht löschen
        assertEquals(c, c.withoutHandle(0))
        assertEquals(5, c.withoutHandle(2).size)
    }

    @Test
    fun `Speichern und Laden, ungueltige Listen geben die Diagonale`() {
        val c = PressureCurve.of(listOf(0f, 0.1f, 0.5f, 0.6f, 1f, 0.9f))
        assertEquals(c, PressureCurve.of(c.points()))
        assertEquals(PressureCurve.Identity, PressureCurve.of(listOf(0f, 0f, 1f)))
        assertEquals(PressureCurve.Identity, PressureCurve.of(listOf(0f, 0f, 0.6f, 0.5f, 0.4f, 0.5f, 1f, 1f)))
        assertEquals(PressureCurve.Identity, PressureCurve.of(List(14) { it / 14f }))
    }

    @Test
    fun `Kalibrierung legt leichten und kraeftigen Druck auf 20 und 90 Prozent`() {
        val c = PressureCurve.calibrated(light = 0.1f, firm = 0.6f)
        assertEquals(PressureCurve.LIGHT_TARGET, c.map(0.1f), 1e-5f)
        assertEquals(PressureCurve.FIRM_TARGET, c.map(0.6f), 1e-5f)
        assertEquals(PressureCurve.Identity, PressureCurve.calibrated(0.4f, 0.45f))
        assertEquals(PressureCurve.Identity, PressureCurve.calibrated(0.7f, 0.2f))
        assertEquals(0.3f, percentile(listOf(0.5f, 0.1f, 0.3f), 0.5f))
        assertTrue(percentile(emptyList(), 0.5f).isNaN())
    }

    @Test
    fun `Kurve wirkt nur auf den Stift, ohne Spitzen-Anbindung setzt er weich auf`() {
        val s = PressureShaping()
        s.curve = PressureCurve.of(listOf(0f, 0f, 0.5f, 0.25f, 1f, 1f))
        assertEquals(0.5f, s.shape(0, ToolType.Finger, InputPhase.Move, 0.5f, 0L))
        assertEquals(0.25f, s.shape(0, ToolType.Stylus, InputPhase.Move, 0.5f, 0L), 1e-5f)
        assertEquals(0.25f, s.shape(0, ToolType.Eraser, InputPhase.Down, 0.5f, 0L), 1e-5f)

        s.curve = PressureCurve.Identity
        s.tipBinding = false
        val t0 = 1_000_000_000L
        assertEquals(0f, s.shape(1, ToolType.Stylus, InputPhase.Down, 0.8f, t0))
        assertEquals(0.4f, s.shape(1, ToolType.Stylus, InputPhase.Move, 0.8f, t0 + PressureShaping.TIP_RAMP_NANOS / 2), 1e-5f)
        assertEquals(0.8f, s.shape(1, ToolType.Stylus, InputPhase.Move, 0.8f, t0 + PressureShaping.TIP_RAMP_NANOS), 1e-5f)
        s.tipBinding = true
        assertEquals(0.8f, s.shape(1, ToolType.Stylus, InputPhase.Down, 0.8f, t0))
    }

    @Test
    fun `Rate zaehlt nur geaenderte Werte im Zeitfenster`() {
        val m = AxisRateMeter()
        val second = 1_000_000_000L
        // 240 Samples in einer Sekunde, der Wert ändert sich nur bei jedem vierten
        for (i in 0 until 240) m.add(i * second / 240, (i / 4).toFloat())
        assertEquals(60, m.hz(second))
        assertEquals(0, m.hz(3 * second))
        m.reset()
        m.add(0L, 0f)
        assertEquals(1, m.hz(0L))
    }
}
