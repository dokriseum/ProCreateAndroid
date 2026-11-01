package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DocumentTest {

    private val id = DocumentId.random()
    private fun newDocument() = Document.create(id, 2048, 2048, "Ebene 1")

    @Test
    fun `neue Leinwand hat eine aktive Ebene auf weissem Hintergrund`() {
        val doc = newDocument()
        assertEquals(listOf("Ebene 1"), doc.layers.map { it.name })
        assertEquals(LayerId(1), doc.activeLayerId)
        assertEquals(Background(Background.WHITE, visible = true), doc.background)
        assertEquals(2, doc.nextLayerNumber)
    }

    @Test
    fun `neue Ebene liegt ueber der aktiven und wird aktiv`() {
        val doc = newDocument().addLayer("Ebene 2").addLayer("Ebene 3")
        assertEquals(listOf("Ebene 1", "Ebene 2", "Ebene 3"), doc.layers.map { it.name })
        assertEquals("Ebene 3", doc.activeLayer.name)

        val inserted = doc.selectLayer(LayerId(1)).addLayer("Ebene 4")
        assertEquals(listOf("Ebene 1", "Ebene 4", "Ebene 2", "Ebene 3"), inserted.layers.map { it.name })
        assertEquals(1, inserted.activeIndex)
        assertEquals(5, inserted.nextLayerNumber)
    }

    @Test
    fun `Ids sind eindeutig und werden fortgezaehlt`() {
        val doc = newDocument().addLayer("a").addLayer("b")
        assertEquals(listOf(1L, 2L, 3L), doc.layers.map { it.id.value })
        assertEquals(4L, doc.nextLayerId)
    }

    @Test
    fun `Sichtbarkeit und Deckkraft aendern nur die betroffene Ebene`() {
        val doc = newDocument().addLayer("Ebene 2")
            .setVisible(LayerId(1), false)
            .setOpacity(LayerId(2), 0.4f)
        assertFalse(doc.layer(LayerId(1))!!.visible)
        assertEquals(1f, doc.layer(LayerId(1))!!.opacity)
        assertTrue(doc.layer(LayerId(2))!!.visible)
        assertEquals(0.4f, doc.layer(LayerId(2))!!.opacity)
    }

    @Test
    fun `Deckkraft wird begrenzt`() {
        val doc = newDocument()
        assertEquals(0f, doc.setOpacity(LayerId(1), -2f).activeLayer.opacity)
        assertEquals(1f, doc.setOpacity(LayerId(1), 7f).activeLayer.opacity)
    }

    @Test
    fun `Operationen veraendern das Ausgangsdokument nicht`() {
        val doc = newDocument()
        doc.addLayer("Ebene 2")
        doc.setOpacity(LayerId(1), 0.2f)
        assertEquals(1, doc.layers.size)
        assertEquals(1f, doc.activeLayer.opacity)
    }

    @Test
    fun `Auswahl der schon aktiven Ebene liefert dasselbe Dokument`() {
        val doc = newDocument()
        assertSame(doc, doc.selectLayer(LayerId(1)))
    }

    @Test
    fun `Hintergrund ein- und ausblenden und faerben`() {
        val doc = newDocument().setBackgroundVisible(false).setBackgroundColor(0xFF336699.toInt())
        assertFalse(doc.background.visible)
        assertEquals(0xFF336699.toInt(), doc.background.color)
    }

    @Test
    fun `unbekannte Ebene wird abgelehnt`() {
        val doc = newDocument()
        assertNull(doc.layer(LayerId(9)))
        assertThrows<IllegalArgumentException> { doc.selectLayer(LayerId(9)) }
        assertThrows<IllegalArgumentException> { doc.setVisible(LayerId(9), false) }
    }

    @Test
    fun `ungueltige Dokumente werden abgelehnt`() {
        val layer = RasterLayer(LayerId(1), "a")
        assertThrows<IllegalArgumentException> { Document(id, 0, 10, listOf(layer), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, emptyList(), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer, layer), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer), LayerId(2)) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer), layer.id, nextLayerId = 1) }
        assertThrows<IllegalArgumentException> { RasterLayer(LayerId(1), "a", opacity = 1.5f) }
        assertThrows<IllegalArgumentException> { LayerId(0) }
    }

    @Test
    fun `Fuellmethode aendert nur die betroffene Ebene`() {
        val doc = newDocument().addLayer("Ebene 2").setBlendMode(LayerId(2), BlendMode.Multiply)
        assertEquals(BlendMode.Normal, doc.layer(LayerId(1))!!.blendMode)
        assertEquals(BlendMode.Multiply, doc.layer(LayerId(2))!!.blendMode)
    }

    @Test
    fun `Fuellmethoden-Codes stimmen mit dem Native-Kern ueberein`() {
        assertEquals(27, BlendMode.entries.size)
        assertEquals((0..26).toList(), BlendMode.entries.map { it.code })
        assertEquals(BlendMode.Multiply, BlendMode.fromCode(1))
        assertEquals(BlendMode.Luminosity, BlendMode.fromCode(26))
        assertEquals(BlendMode.Normal, BlendMode.fromCode(99))
    }
}
