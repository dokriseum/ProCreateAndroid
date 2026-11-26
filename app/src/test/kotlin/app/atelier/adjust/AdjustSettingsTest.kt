package app.atelier.adjust

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.AdjustmentKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdjustSettingsTest {

    @Test
    fun `Kurve ohne Knoten dazwischen ist die Gerade, Knoten biegen monoton`() {
        val identity = AdjustSettings.curveLut(AdjustSettings.IDENTITY_CURVE)
        assertEquals(0f, identity[0], 1e-5f)
        assertEquals(128 / 255f, identity[128], 1e-3f)
        assertEquals(1f, identity[255], 1e-5f)
        val lifted = AdjustSettings.curveLut(listOf(Offset(0f, 0f), Offset(0.5f, 0.8f), Offset(1f, 1f)))
        assertEquals(0.8f, lifted[128], 0.01f)
        for (i in 1 until 256) assertTrue(lifted[i] >= lifted[i - 1] - 1e-6f, "monoton bei $i")
        // Außerhalb der Enden waagerecht.
        val clipped = AdjustSettings.curveLut(listOf(Offset(0.2f, 0.1f), Offset(0.8f, 0.9f)))
        assertEquals(0.1f, clipped[0], 1e-5f)
        assertEquals(0.9f, clipped[255], 1e-5f)
    }

    @Test
    fun `Verlauf linear zwischen den Farbpunkten`() {
        val lut = AdjustSettings.gradientLut(GradientStops(listOf(0f to 0xFF000000.toInt(), 1f to 0xFFFF8000.toInt())))
        assertEquals(0f, lut[0], 1e-5f)
        assertEquals(1f, lut[255 * 3], 1e-5f)
        assertEquals(0.5f * 128 / 255f, lut[128 * 3 + 1], 0.01f)
        assertEquals(8, AdjustSettings.GRADIENT_PRESETS.size)
    }

    @Test
    fun `Hauptwert je Anpassung und Parameter fuer den Kern`() {
        val blur = AdjustSettings(AdjustmentKind.GaussianBlur).withMainValue(0.5f)
        assertEquals(50, blur.mainPercent)
        assertEquals(0.5f * 2560 * AdjustSettings.BLUR_MAX, blur.params(2560).values[0], 1e-3f)
        val hsb = AdjustSettings(AdjustmentKind.HueSaturationBrightness, hue = 0.5f).withMainValue(-2f)
        assertEquals(-1f, hsb.saturation)
        assertEquals(90f, hsb.params(100).values[0], 1e-4f)
        val balance = AdjustSettings(AdjustmentKind.ColorBalance, balanceRange = 2).withMainValue(0.3f)
        assertEquals(0.3f, balance.balance[6])
        assertEquals(9, balance.params(100).values.size)
        val curves = AdjustSettings(AdjustmentKind.Curves).withCurve(listOf(Offset(1f, 0f), Offset(0f, 1f)))
        assertEquals(4 * 256, curves.params(100).lut!!.size)
        assertEquals(1f, curves.params(100).lut!![0], 1e-5f)  // Gesamt umgekehrt
        val map = AdjustSettings(AdjustmentKind.GradientMap, gradient = 3)
        assertEquals(256 * 3, map.params(100).lut!!.size)
        val noise = AdjustSettings(AdjustmentKind.Noise, noiseType = NoiseType.Ridges, noiseOverlay = true, seed = 7)
        val v = noise.params(1000).values
        assertEquals(2f, v[4])
        assertEquals(1f, v[5])
        assertEquals(7f, v[6])
    }

    @Test
    fun `Zuruecksetzen behaelt Anpassung und Modus, Kurven hoechstens 11 Knoten`() {
        val s = AdjustSettings(AdjustmentKind.Sharpen, AdjustMode.Pen, amount = 0.7f).reset()
        assertEquals(AdjustMode.Pen, s.mode)
        assertEquals(0f, s.amount)
        val many = AdjustSettings(AdjustmentKind.Curves).withCurve(List(20) { Offset(it / 19f, it / 19f) })
        assertEquals(AdjustSettings.MAX_CURVE_POINTS, many.curves.getValue(CurveChannel.Master).size)
    }
}
