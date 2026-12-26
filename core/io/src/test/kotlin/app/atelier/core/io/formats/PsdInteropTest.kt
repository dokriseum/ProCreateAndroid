package app.atelier.core.io.formats

import app.atelier.core.document.DocumentId
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/** PSD aus anderen Programmen: CMYK und Textebenen (Spec 13 §1.5). */
class PsdInteropTest {
    private fun ByteArray.px(i: Int) = (0..3).map { this[i * 4 + it].toInt() and 0xFF }

    @Test
    fun `CMYK wird mit dem Druckmodell umgerechnet, Ebene und fertiges Bild gleich`() {
        val image = PsdCodec.read(PsdBuilder.cmyk())
        val px = image.layers.single().pixels!!
        val paper = CmykModel.Coated.print8(0, 0, 0, 0)
        val black = CmykModel.Coated.print8(0, 0, 0, 255)
        assertEquals(listOf(paper shr 16 and 255, paper shr 8 and 255, paper and 255, 255), px.px(0))
        assertEquals(listOf(black shr 16 and 255, black shr 8 and 255, black and 255, 255), px.px(2))
        assertEquals(listOf(0, 0, 0, 0), px.px(7), "durchsichtig bleibt leer")
        assertTrue(px.px(2).take(3).all { it < 70 }, "Schwarz: ${px.px(2)}")
        assertEquals(px.px(0), image.composite!!.px(0))
        assertEquals(px.px(2), image.composite!!.px(2))
    }

    @Test
    fun `schnelle Umrechnung stimmt mit dem Modell ueberein`() {
        for (c in 0..255 step 51) for (m in 0..255 step 51) for (y in 0..255 step 85) for (k in 0..255 step 85) {
            val exact = CmykModel.Coated.print(c / 255f, m / 255f, y / 255f, k / 255f)
            val fast = CmykModel.Coated.print8(c, m, y, k)
            for (i in 0..2) {
                val want = Math.round(exact[i].coerceIn(0f, 1f) * 255f)
                assertTrue(abs(want - ((fast shr (16 - i * 8)) and 255)) <= 1, "$c $m $y $k Kanal $i")
            }
        }
    }

    @Test
    fun `Textebene bringt Inhalt, Schrift, Groesse, Farbe und Rahmen mit`() {
        val t = PsdCodec.read(PsdBuilder.text()).layers.single().text!!
        assertEquals("Hallo (Welt)", t.text)
        assertEquals("Roboto-Bold", t.fontName)
        assertEquals(48f, t.sizePx, 1e-3f)
        assertEquals(0xFFFF8000.toInt(), t.color)
        assertEquals(TextAlign.Center, t.align)
        assertEquals(1.5f, t.leading, 1e-3f)
        assertEquals(0.05f, t.tracking, 1e-5f)
        assertEquals(400f, t.wrapWidth, 1e-3f)
        assertEquals(12f to 18f, t.left to t.top)
        assertTrue(t.simple)
        assertEquals(24f, t.scaled(0.5f).sizePx, 1e-3f)
    }

    @Test
    fun `gemischte Stile und gedrehter Text sind nicht einfach, kaputte Schriftdaten lassen das Bild`() {
        val two = PsdBuilder.text(styles = listOf(PsdBuilder.STYLE, PsdBuilder.STYLE.replace("24.0", "30.0")))
        assertFalse(PsdCodec.read(two).layers.single().text!!.simple)
        val turned = PsdBuilder.text(transform = doubleArrayOf(0.0, 1.0, -1.0, 0.0, 0.0, 0.0))
        assertTrue(PsdCodec.read(turned).layers.single().text?.simple != true)
        val broken = PsdBuilder.text(styles = listOf(PsdBuilder.STYLE + " [ ( "))
        val layer = PsdCodec.read(broken).layers.single()
        assertNull(layer.text)
        assertNotNull(layer.pixels)
    }

    @Test
    fun `mit Schrift wird die Ebene Text, ohne bleibt sie ein Bild`() {
        val image = PsdCodec.read(PsdBuilder.text())
        val id = DocumentId.random()
        val asText = LayeredDocument.toDocument(image, id, { TextContent(text = it.text) }) { "Ebene $it" }
        assertEquals("Hallo (Welt)", asText.layers.single { it.isText }.text!!.text)
        val asImage = LayeredDocument.toDocument(image, id) { "Ebene $it" }
        assertTrue(asImage.layers.none { it.isText })
    }
}
