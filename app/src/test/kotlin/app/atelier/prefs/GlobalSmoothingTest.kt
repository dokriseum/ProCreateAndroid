package app.atelier.prefs

import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.engine.BrushStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class GlobalSmoothingTest {

    @Test
    fun `Ohne globale Glaettung bleibt der Pinsel unveraendert`() {
        val style = BrushStyle(stabilization = 0.3f)
        assertSame(style, style.withGlobalSmoothing(InterfaceSettings()))
    }

    @Test
    fun `Globale Glaettung kommt zur Glaettung des Pinsels hinzu`() {
        val prefs = InterfaceSettings(stabilization = 0.5f, motionFilter = 0.4f, motionExpression = 0.7f)
        val bare = BrushStyle().withGlobalSmoothing(prefs)
        assertEquals(0.5f, bare.stabilization, 1e-6f)
        assertEquals(0.4f, bare.motionFilter, 1e-6f)
        assertEquals(0.7f, bare.motionExpression, 1e-6f)
        val smooth = BrushStyle(stabilization = 0.5f, motionFilter = 0.6f, motionExpression = 0.2f).withGlobalSmoothing(prefs)
        assertEquals(0.75f, smooth.stabilization, 1e-6f)
        assertEquals(0.76f, smooth.motionFilter, 1e-6f)
        assertEquals(0.2f, smooth.motionExpression, 1e-6f)  // Pinsel filtert stärker: sein Ausdruck gilt
    }

    @Test
    fun `Lasso-Fuellung gilt durch Schalter oder Pinsel`() {
        val plain = BrushStyle()
        assertSame(plain, plain.withLasso(InterfaceSettings(lassoOutline = true)))
        assertEquals(BrushStyle(lassoFill = true), plain.withLasso(InterfaceSettings(lassoFill = true)))
        val own = BrushStyle(lassoFill = true).withLasso(InterfaceSettings(lassoOutline = true))
        assertEquals(BrushStyle(lassoFill = true, lassoOutline = true), own)
    }

    @Test
    fun `Dynamisches Pinselskalieren teilt durch den Zoom`() {
        assertEquals(20f, strokeDiameter(20f, 2f, dynamic = false))
        assertEquals(10f, strokeDiameter(20f, 2f, dynamic = true))
        assertEquals(40f, strokeDiameter(20f, 0.5f, dynamic = true))
        assertEquals(0.5f, strokeDiameter(1f, 100f, dynamic = true))
    }
}
