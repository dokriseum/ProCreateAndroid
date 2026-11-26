package app.atelier.color

import app.atelier.engine.ColorSample
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs
import kotlin.math.hypot

class ColorModelTest {

    @Test
    fun `HSB und RGB gehen ineinander ueber`() {
        assertEquals(0xFFFF0000.toInt(), Hsb(0f, 1f, 1f).argb)
        assertEquals(0xFF00FF00.toInt(), Hsb(120f, 1f, 1f).argb)
        assertEquals(0xFF0000FF.toInt(), Hsb(240f, 1f, 1f).argb)
        assertEquals(0xFF808080.toInt(), Hsb(77f, 0f, 0.5f).argb)
        // Jede 8-Bit-Farbe übersteht den Weg über HSB.
        for (r in 0..255 step 15) for (g in 0..255 step 17) for (b in 0..255 step 51) {
            val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            assertEquals(argb, Hsb.of(argb).argb, "%06X".format(argb and 0xFFFFFF))
        }
    }

    @Test
    fun `Grau behaelt den Farbton als Hinweis`() {
        val gray = Hsb.of(0xFF777777.toInt(), hueHint = 210f)
        assertEquals(210f, gray.h)
        assertEquals(0f, gray.s)
        assertEquals(330f, Hsb(10f, 1f, 1f).withHue(-30f).h)
        assertEquals(0f, Hsb(10f, 1f, 1f).withHue(360f).h)
        assertThrows<IllegalArgumentException> { Hsb(10f, 1.5f, 1f) }
    }

    @Test
    fun `Hex lesen und schreiben`() {
        assertEquals("#1A2B3C", Hsb.of(0xFF1A2B3C.toInt()).hex)
        assertEquals(0xFF1A2B3C.toInt(), Hsb.parseHex("1a2b3c")!!.argb)
        assertEquals(0xFFAABBCC.toInt(), Hsb.parseHex(" #abc ")!!.argb)
        for (bad in listOf("", "#12", "#12345", "#GG0000", "#1234567")) assertNull(Hsb.parseHex(bad), bad)
    }

    @Test
    fun `Vorige Farbe, Sekundaerfarbe und Verlauf`() {
        val red = Hsb(0f, 1f, 1f)
        val blue = Hsb(240f, 1f, 1f)
        var state = ColorState().pick(red)
        assertEquals(Hsb.of(ColorState.DEFAULT_PRIMARY), state.previous)
        state = state.pick(blue)
        assertEquals(red, state.previous)
        assertEquals(red, state.swapPrevious().primary)
        assertEquals(blue, state.swapPrevious().previous)

        // Ein Zug zählt als eine Änderung: die vorige bleibt die vom Beginn.
        var drag = state
        for (h in listOf(250f, 260f, 270f)) drag = drag.adjust(blue.withHue(h), start = blue)
        assertEquals(blue, drag.previous)
        assertEquals(270f, drag.primary.h)

        val swapped = state.swapSecondary()
        assertEquals(Hsb.White, swapped.primary)
        assertEquals(blue, swapped.secondary)

        // Nur der verborgene Farbton ändert sich: keine neue vorige Farbe.
        val gray = ColorState(primary = Hsb(0f, 0f, 0.5f), previous = red)
        assertEquals(red, gray.pick(Hsb(200f, 0f, 0.5f)).previous)
        assertSame(gray, gray.pick(gray.primary))
    }

    @Test
    fun `Verlauf haelt zehn Farben, neueste zuerst, ohne Doppelte`() {
        var state = ColorState()
        for (i in 1..12) state = state.used(0xFF000000.toInt() or i)
        assertEquals(10, state.history.size)
        assertEquals(0xFF00000C.toInt(), state.history.first())
        state = state.used(0xFF000005.toInt())
        assertEquals(0xFF000005.toInt(), state.history.first())
        assertEquals(1, state.history.count { it == 0xFF000005.toInt() })
        assertSame(state, state.used(0xFF000005.toInt()))
        assertTrue(state.clearHistory().history.isEmpty())
    }

    @Test
    fun `Scheibe erreicht alle Ecken und bildet umkehrbar ab`() {
        for ((s, b) in listOf(0f to 0f, 1f to 1f, 0f to 1f, 1f to 0f, 0.3f to 0.7f, 0.5f to 0.5f)) {
            val (x, y) = DiscMapping.position(s, b)
            assertTrue(hypot(x, y) <= 1.0001f, "($s, $b) liegt in der Scheibe")
            val (s2, b2) = DiscMapping.saturationBrightness(x, y)
            assertEquals(s, s2, 1e-3f)
            assertEquals(b, b2, 1e-3f)
        }
        // Außerhalb wird auf den Rand gezogen.
        val (s, b) = DiscMapping.saturationBrightness(3f, 3f)
        assertTrue(abs(s - 1f) < 1e-3f && abs(b - 1f) < 1e-3f)
    }

    @Test
    fun `Doppeltipp rastet auf Hauptwerte`() {
        assertEquals(Hsb(90f, 0.5f, 1f), snapSaturationBrightness(Hsb(90f, 0.6f, 0.9f)))
        assertEquals(120f, snapHue(Hsb(131f, 1f, 1f)).h)
        assertEquals(0f, snapHue(Hsb(352f, 1f, 1f)).h)
    }

    @Test
    fun `Pipette fragt an, uebergeht Veraltetes und liefert beim Loslassen`() {
        val requests = mutableListOf<Triple<Float, Float, Boolean>>()
        val dropper = Eyedropper { x, y, layer ->
            requests += Triple(x, y, layer)
            requests.size.toLong()
        }
        assertFalse(dropper.active)
        dropper.start(10f, 20f)
        dropper.move(30f, 40f)
        assertEquals(listOf(Triple(10f, 20f, false), Triple(30f, 40f, false)), requests)
        dropper.onSample(ColorSample(0xFFFF0000.toInt(), 1f, inside = true, serial = 1))
        assertNull(dropper.sampled, "Antwort auf die überholte Anfrage")
        dropper.onSample(ColorSample(0xFF00FF00.toInt(), 1f, inside = true, serial = 2))
        assertEquals(0xFF00FF00.toInt(), dropper.sampled)
        dropper.toggleSource()
        assertTrue(dropper.activeLayerOnly)
        assertEquals(Triple(30f, 40f, true), requests.last())
        dropper.onSample(ColorSample(0, 0f, inside = true, serial = 3))
        assertNull(dropper.sampled, "leere Stelle ändert nichts")
        dropper.onSample(ColorSample(0xFF0000FF.toInt(), 0.5f, inside = true, serial = 3))
        assertEquals(0xFF0000FF.toInt(), dropper.finish())
        assertFalse(dropper.active)
        assertTrue(dropper.activeLayerOnly, "Modus bleibt für die Sitzung")
        dropper.start(0f, 0f)
        dropper.cancel()
        assertNull(dropper.finish())
    }

    @Test
    fun `Harmonien versetzen den Farbton und behalten Saettigung und Helligkeit`() {
        val c = Hsb(30f, 0.6f, 0.8f)
        assertEquals(listOf(210f), HarmonyMode.Complementary.colors(c).map { it.h })
        assertEquals(listOf(180f, 240f), HarmonyMode.SplitComplementary.colors(c).map { it.h })
        assertEquals(listOf(0f, 60f), HarmonyMode.Analogous.colors(c).map { it.h })
        assertEquals(listOf(150f, 270f), HarmonyMode.Triadic.colors(c).map { it.h })
        assertEquals(listOf(90f, 210f, 270f), HarmonyMode.Tetradic.colors(c).map { it.h })
        assertTrue(HarmonyMode.entries.all { m -> m.colors(c).all { it.s == 0.6f && it.b == 0.8f } })
        // Analog über 0° hinweg.
        assertEquals(330f, HarmonyMode.Analogous.colors(Hsb(0f, 1f, 1f))[0].h)
    }

    @Test
    fun `Harmonie-Scheibe - Winkel ist Farbton, Abstand ist Saettigung`() {
        val base = Hsb(10f, 0.2f, 0.7f)
        val (x, y) = HarmonyMapping.position(Hsb(90f, 0.5f, 0.7f))
        assertEquals(0f, x, 1e-4f)
        assertEquals(0.5f, y, 1e-4f)
        val back = HarmonyMapping.color(x, y, base)
        assertEquals(90f, back.h, 0.01f)
        assertEquals(0.5f, back.s, 1e-4f)
        assertEquals(0.7f, back.b)
        assertEquals(1f, HarmonyMapping.color(3f, 0f, base).s)
        assertEquals(10f, HarmonyMapping.color(0f, 0f, base).h)  // Mitte: Farbton bleibt
    }
}
