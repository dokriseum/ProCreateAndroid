package app.atelier.adjust

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.GradientStops
import app.atelier.core.document.gradientLut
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
        val lut = gradientLut(GradientStops(listOf(0f to 0xFF000000.toInt(), 1f to 0xFFFF8000.toInt())))
        assertEquals(0f, lut[0], 1e-5f)
        assertEquals(1f, lut[255 * 3], 1e-5f)
        assertEquals(0.5f * 128 / 255f, lut[128 * 3 + 1], 0.01f)
        assertEquals(8, AdjustSettings.GRADIENT_PRESETS.size)
    }

    @Test
    fun `Hauptwert je Anpassung und Parameter fuer den Kern`() {
        val blur = AdjustSettings(AdjustmentKind.GaussianBlur).withMainValue(0.5f)
        assertEquals(50, blur.mainPercent)
        assertEquals(0.5f * 2560 * AdjustSettings.BLUR_MAX, blur.params(2560, 2560).values[0], 1e-3f)
        val hsb = AdjustSettings(AdjustmentKind.HueSaturationBrightness, hue = 0.5f).withMainValue(-2f)
        assertEquals(-1f, hsb.saturation)
        assertEquals(90f, hsb.params(100, 100).values[0], 1e-4f)
        val balance = AdjustSettings(AdjustmentKind.ColorBalance, balanceRange = 2).withMainValue(0.3f)
        assertEquals(0.3f, balance.balance[6])
        assertEquals(9, balance.params(100, 100).values.size)
        val curves = AdjustSettings(AdjustmentKind.Curves).withCurve(listOf(Offset(1f, 0f), Offset(0f, 1f)))
        assertEquals(4 * 256, curves.params(100, 100).lut!!.size)
        assertEquals(1f, curves.params(100, 100).lut!![0], 1e-5f)  // Gesamt umgekehrt
        val map = AdjustSettings(AdjustmentKind.GradientMap, gradient = 3)
        assertEquals(256 * 3, map.params(100, 100).lut!!.size)
        val noise = AdjustSettings(AdjustmentKind.Noise, noiseType = NoiseType.Ridges, noiseOverlay = true, seed = 7)
        val v = noise.params(1000, 1000).values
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

    // --- M2-FX-02 ---

    @Test
    fun `Punkt liegt ohne Wahl in der Mitte und geht in Leinwandpixeln an den Kern`() {
        val blur = AdjustSettings(AdjustmentKind.PerspectiveBlur, amount = 0.5f)
        val v = blur.params(2000, 1000).values
        assertEquals(listOf(0.5f, 1000f, 500f, 0f), v.take(4))
        val moved = blur.copy(focus = Offset(10f, 20f), directional = true, angle = 1f).params(2000, 1000).values
        assertEquals(listOf(10f, 20f, 1f, 1f), v.indices.drop(1).take(4).map { moved[it] })
        val chroma = AdjustSettings(AdjustmentKind.ChromaticAberration, amount = 1f, chromaDisplace = true).params(1000, 500).values
        assertEquals(1f, chroma[0])
        assertEquals(1000 * AdjustSettings.CHROMA_MAX, chroma[1], 1e-4f)
    }

    @Test
    fun `Halbton bei Menge 0 unveraendert, Stoerung und Bloom wachsen mit der Leinwand`() {
        assertEquals(0f, AdjustSettings(AdjustmentKind.Halftone).params(1000, 1000).values[1])
        val halftone = AdjustSettings(AdjustmentKind.Halftone, amount = 1f, halftoneType = HalftoneType.ScreenPrint).params(1000, 1000).values
        assertEquals(2f, halftone[0])
        assertEquals(2f + 1000 * AdjustSettings.HALFTONE_MAX, halftone[1], 1e-4f)
        val glitch = AdjustSettings(AdjustmentKind.Glitch, glitchType = GlitchType.Diverge, seed = 7).params(1000, 1000).values
        assertEquals(3f, glitch[0])
        assertEquals(7f, glitch[4])
        val bloom = AdjustSettings(AdjustmentKind.Bloom, bloomSize = 1f).params(2000, 100).values
        assertEquals(1f + 2000 * AdjustSettings.BLOOM_MAX, bloom[1], 1e-3f)
    }

    @Test
    fun `Klonen und Verfluessigen haben festen Modus und keinen Wischwert`() {
        val clone = AdjustSettings(AdjustmentKind.Clone, AdjustMode.Pen)
        assertTrue(clone.modeFixed)
        assertTrue(!clone.hasMainValue)
        assertEquals(listOf(0f, 0f), clone.params(100, 100).values.toList())
        assertEquals(listOf(-30f, 5f), clone.copy(cloneOffset = Offset(-30f, 5f)).params(100, 100).values.toList())
        val liquify = AdjustSettings(AdjustmentKind.Liquify, liquifyMode = LiquifyMode.Reconstruct, liquifyPressure = 0.25f)
        assertEquals(listOf(7f, 0.25f, 0f, 1f), liquify.params(100, 100).values.toList())
        assertEquals(0.4f, liquify.withMainValue(0.4f).liquifyAmount)
        assertEquals(1000 * 0.3f * AdjustSettings.LIQUIFY_MAX, liquify.liquifyRadius(1000), 1e-3f)
        // Zurücksetzen behält Modus, Punkt und Quelle.
        val reset = liquify.copy(liquifyAmount = 0.2f, focus = Offset(1f, 2f)).reset()
        assertEquals(LiquifyMode.Reconstruct, reset.liquifyMode)
        assertEquals(1f, reset.liquifyAmount)
        assertEquals(Offset(1f, 2f), reset.focus)
    }

    // --- M4-FX-01 ---

    @Test
    fun `Neue Anpassungen stehen in der richtigen Gruppe und am Ende der Codes`() {
        val color = AdjustmentKind.entries.filter { it.isColor }
        assertEquals(
            listOf(
                AdjustmentKind.HueSaturationBrightness, AdjustmentKind.ColorBalance, AdjustmentKind.Curves, AdjustmentKind.GradientMap,
                AdjustmentKind.Posterize, AdjustmentKind.BlackWhite, AdjustmentKind.Temperature, AdjustmentKind.Vibrance,
            ),
            color,
        )
        assertEquals(15, AdjustmentKind.Posterize.ordinal)  // atelier::AdjustKind
        assertEquals(21, AdjustmentKind.Pixelate.ordinal)
        assertTrue(listOf(AdjustmentKind.Outline, AdjustmentKind.LineArt, AdjustmentKind.Pixelate).none { it.isTool })
    }

    @Test
    fun `Tontrennung von 32 bis 2 Stufen, bei 0 unveraendert`() {
        val s = AdjustSettings(AdjustmentKind.Posterize)
        assertEquals(0f, s.params(100, 100).values[0])
        assertEquals(listOf(8, 2), listOf(0.5f, 1f).map { s.withMainValue(it).posterizeLevels })
        assertTrue(s.withMainValue(0.01f).posterizeLevels in 30..32)
    }

    @Test
    fun `Schwarz-Weiss, Temperatur und Dynamik geben Hauptwert und Regler weiter`() {
        val gray = AdjustSettings(AdjustmentKind.BlackWhite)
        assertEquals(listOf(1f) + AdjustSettings.LUMINANCE_MIX, gray.params(100, 100).values.toList())
        assertEquals(0f, gray.withMainValue(-1f).grayStrength)
        val warm = AdjustSettings(AdjustmentKind.Temperature, tint = 0.25f).withMainValue(-3f)
        assertEquals(listOf(-1f, 0.25f), warm.params(100, 100).values.toList())
        assertEquals(-1f, warm.mainMin)
        val vibrance = AdjustSettings(AdjustmentKind.Vibrance, saturation = 0.5f).withMainValue(0.2f)
        assertEquals(listOf(0.2f, 0.5f), vibrance.params(100, 100).values.toList())
    }

    @Test
    fun `Kontur, Linien und Verpixeln wachsen mit der Leinwand und nehmen die Farbe`() {
        val orange = 0xFFFF8000.toInt()
        val outline = AdjustSettings(AdjustmentKind.Outline, amount = 0.5f, inkColor = orange, outlinePosition = OutlinePosition.Inside)
        val v = outline.params(2000, 1000).values
        assertEquals(2000 * 0.5f * AdjustSettings.OUTLINE_MAX, v[0], 1e-3f)
        assertEquals(listOf(1f, 128 / 255f, 0f, 2f), v.drop(1))
        assertEquals(orange, outline.reset().inkColor)
        val lines = AdjustSettings(AdjustmentKind.LineArt, lineSingleColor = true, inkColor = orange).withMainValue(0.6f).params(10, 10).values
        assertEquals(listOf(0.6f, 0.3f, 1f, 1f, 128 / 255f, 0f), lines.toList())
        val pixelate = AdjustSettings(AdjustmentKind.Pixelate)
        assertEquals(0f, pixelate.params(1000, 1000).values[0])
        assertEquals(52f, pixelate.withMainValue(1f).params(1000, 1000).values[0])
    }

    @Test
    fun `Werte einer Filterebene kommen unveraendert zurueck und ergeben dieselben Parameter`() {
        val curves = AdjustSettings(AdjustmentKind.Curves, curveChannel = CurveChannel.Blue)
            .withCurve(listOf(Offset(0f, 0.2f), Offset(0.5f, 0.6f), Offset(1f, 0.9f))).copy(curveChannel = CurveChannel.Master)
        val all = listOf(
            AdjustSettings(AdjustmentKind.HueSaturationBrightness, hue = 0.3f, saturation = -0.2f, brightness = 0.1f),
            AdjustSettings(AdjustmentKind.ColorBalance, balance = List(9) { it / 10f - 0.4f }),
            AdjustSettings(AdjustmentKind.GradientMap, gradient = 3, gradientStrength = 0.6f),
            curves,
        )
        for (s in all) {
            assertEquals(s, AdjustSettings.of(s.toFilter()))
            val direct = s.params(100, 100)
            val filter = s.toFilter().params()!!
            assertEquals(direct.values.toList(), filter.values.toList())
            assertEquals(direct.lut?.toList(), filter.lut?.toList())
        }
    }
}
