package app.atelier.brushstudio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StudioScalesTest {

    @Test
    fun `Abstand ist nicht linear und reicht bis 400 Prozent`() {
        assertEquals(4f, StudioScales.spacing(1f), 1e-5f)
        assertEquals(0.005f, StudioScales.spacing(0f), 1e-6f)
        for (s in listOf(0.01f, 0.1f, 0.5f, 2f)) assertEquals(s, StudioScales.spacing(StudioScales.spacingSlider(s)), 1e-4f)
        assertEquals(0.154f, StudioScales.spacingSlider(0.1f), 1e-3f, "Standardabstand liegt im unteren Sechstel")
    }

    @Test
    fun `Koernungsgroesse logarithmisch um eins`() {
        assertEquals(1f, StudioScales.grainScale(0.5f), 1e-5f)
        assertEquals(0.125f, StudioScales.grainScale(0f), 1e-5f)
        assertEquals(8f, StudioScales.grainScale(1f), 1e-4f)
        assertEquals(0.5f, StudioScales.grainScaleSlider(1f), 1e-5f)
        assertEquals(1.5f, StudioScales.grainScale(StudioScales.grainScaleSlider(1.5f)), 1e-4f)
    }

    @Test
    fun `Anzeige von Faktoren und Anteilen`() {
        assertEquals("2×", StudioScales.factor(2f))
        assertEquals("1.5×", StudioScales.factor(1.5f))
        assertEquals("42 %", percent(0.42f))
        assertEquals("+30 %", signedPercent(0.3f))
        assertEquals("-30 %", signedPercent(-0.3f))
    }
}
