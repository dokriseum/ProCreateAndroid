package app.atelier.quickmenu

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** QuickMenu-Geometrie (Spec 02 §5) und Pixelarbeit der Zwischenablage (§6). */
class QuickMenuMathTest {

    private val c = Offset(500f, 400f)

    @Test
    fun `Felder im Uhrzeigersinn ab oben`() {
        val top = QuickMenuMath.slotCenter(0, 100f)
        assertEquals(0f, top.x, 1e-3f)
        assertEquals(-100f, top.y, 1e-3f)
        val right = QuickMenuMath.slotCenter(1, 100f)
        assertTrue(right.x > 0 && right.y < 0, "zweites Feld oben rechts")
        assertEquals(100f, QuickMenuMath.slotCenter(3, 100f).y, 1e-3f)
        for (i in 0 until 6) {
            assertEquals(i, QuickMenuMath.slotAt(c, c + QuickMenuMath.slotCenter(i, 100f), 40f), "Mitte von Feld $i")
        }
    }

    @Test
    fun `Gleiten waehlt den Sektor, nahe der Mitte keins`() {
        assertNull(QuickMenuMath.slotAt(c, c + Offset(10f, -20f), 40f))
        assertEquals(0, QuickMenuMath.slotAt(c, c + Offset(-50f, -200f), 40f), "leicht links von oben: noch Feld 0")
        assertEquals(5, QuickMenuMath.slotAt(c, c + Offset(-150f, -100f), 40f))
        assertEquals(3, QuickMenuMath.slotAt(c, c + Offset(5f, 300f), 40f), "weit draußen zählt die Richtung")
    }

    @Test
    fun `Ring bleibt im Bildschirm`() {
        assertEquals(Offset(150f, 150f), QuickMenuMath.clampCenter(Offset(10f, 20f), 150f, 1000f, 800f))
        assertEquals(Offset(850f, 650f), QuickMenuMath.clampCenter(Offset(990f, 790f), 150f, 1000f, 800f))
        assertEquals(c, QuickMenuMath.clampCenter(c, 150f, 1000f, 800f))
    }

    @Test
    fun `Kopie wird mit der Auswahl gewichtet und auf den Inhalt zugeschnitten`() {
        // 3 × 2 Pixel, alle deckend weiß; Auswahl: links voll, Mitte halb, rechts nichts.
        val rgba = ByteArray(3 * 2 * 4) { 0xFF.toByte() }
        val mask = byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0, 0xFF.toByte(), 0x80.toByte(), 0)
        val out = CanvasClipboard.masked(rgba, mask)
        assertEquals(0xFF, out[3].toInt() and 0xFF)
        assertEquals(0x80, out[7].toInt() and 0xFF)
        assertEquals(0x80, out[4].toInt() and 0xFF, "premultiplied: Farbe mit")
        assertEquals(0, out[11].toInt())
        assertArrayEquals(intArrayOf(0, 0, 2, 2), CanvasClipboard.bounds(out, 3, 2))
        val crop = CanvasClipboard.crop(out, 3, intArrayOf(1, 0, 2, 2))
        assertEquals(2 * 2 * 4, crop.size)
        assertEquals(0x80, crop[3].toInt() and 0xFF)
        assertTrue(rgba === CanvasClipboard.masked(rgba, null), "ohne Auswahl unverändert")
        assertNull(CanvasClipboard.bounds(ByteArray(16), 2, 2))
        assertTrue(CanvasClipboard.isEmpty(ByteArray(16)))
    }
}
