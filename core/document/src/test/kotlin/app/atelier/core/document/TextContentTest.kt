package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TextContentTest {

    private fun doc() = Document.create(DocumentId.random(), 800, 600, "Ebene 1")

    @Test
    fun textebeneEntstehtUeberDerAktivenUndHeisstWieDerText() {
        val d = doc().addTextLayer(TextContent(text = "\n  Hallo Welt\nzweite"), "Text")
        val layer = d.activeLayer
        assertTrue(layer.isText)
        assertEquals("Hallo Welt", layer.name)
        assertEquals(2, d.layers.size)
    }

    @Test
    fun nameFolgtDemTextBisZumUmbenennen() {
        var d = doc().addTextLayer(TextContent(text = "Eins"), "Text")
        val id = d.activeLayerId
        d = d.setText(id, TextContent(text = "Zwei"), "Text")
        assertEquals("Zwei", d.layer(id)!!.name)
        d = d.rename(id, "Titel").setText(id, TextContent(text = "Drei"), "Text")
        assertEquals("Titel", d.layer(id)!!.name)
        // Leerer Text: Ersatzname.
        assertEquals("Text", TextContent(text = "   ").layerName("Text"))
        assertEquals(32, TextContent(text = "x".repeat(50)).layerName("Text").length)
    }

    @Test
    fun rasterisierenBehaeltDieEbene() {
        var d = doc().addTextLayer(TextContent(), "Text")
        val id = d.activeLayerId
        d = d.rasterize(id)
        assertFalse(d.layer(id)!!.isText)
        assertNull(d.layer(id)!!.text)
        assertThrows<IllegalArgumentException> { d.setText(id, TextContent(), "Text") }
    }

    @Test
    fun grossbuchstabenNurInDerAnzeige() {
        val t = TextContent(text = "abc", uppercase = true)
        assertEquals("ABC", t.displayText)
        assertEquals("abc", t.text)
        assertThrows<IllegalArgumentException> { TextContent(sizePt = 0f) }
    }
}
