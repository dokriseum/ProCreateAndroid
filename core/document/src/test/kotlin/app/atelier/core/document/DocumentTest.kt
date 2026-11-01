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

    @Test
    fun `Loeschen aktiviert die untere Ebene und schuetzt letzte und gesperrte`() {
        val doc = newDocument().addLayer("Ebene 2").addLayer("Ebene 3")
        val deleted = doc.deleteLayer(LayerId(3))
        assertEquals(listOf(1L, 2L), deleted.layers.map { it.id.value })
        assertEquals(LayerId(2), deleted.activeLayerId)
        // Unterste aktive Ebene gelöscht: die neue unterste wird aktiv.
        assertEquals(LayerId(2), doc.selectLayer(LayerId(1)).deleteLayer(LayerId(1)).activeLayerId)
        assertThrows<IllegalArgumentException> { newDocument().deleteLayer(LayerId(1)) }
        assertThrows<IllegalArgumentException> { doc.setLocked(LayerId(2), true).deleteLayer(LayerId(2)) }
    }

    @Test
    fun `Duplikat liegt ueber dem Original, ist aktiv und entsperrt`() {
        val doc = newDocument().addLayer("Ebene 2").setOpacity(LayerId(1), 0.5f).setLocked(LayerId(1), true)
            .duplicateLayer(LayerId(1))
        assertEquals(listOf(1L, 3L, 2L), doc.layers.map { it.id.value })
        assertEquals(LayerId(3), doc.activeLayerId)
        assertEquals(0.5f, doc.activeLayer.opacity)
        assertFalse(doc.activeLayer.locked)
        assertEquals(4L, doc.nextLayerId)
    }

    @Test
    fun `Verschieben aendert die Reihenfolge und begrenzt das Ziel`() {
        val doc = newDocument().addLayer("b").addLayer("c")
        assertEquals(listOf(3L, 1L, 2L), doc.moveLayer(LayerId(3), 0).layers.map { it.id.value })
        assertEquals(listOf(2L, 3L, 1L), doc.moveLayer(LayerId(1), 99).layers.map { it.id.value })
        assertSame(doc, doc.moveLayer(LayerId(2), 1))
    }

    @Test
    fun `Zusammenfuehren nimmt alles dazwischen und backt Eigenschaften ein`() {
        val doc = newDocument().addLayer("b").addLayer("c").addLayer("d")
            .setOpacity(LayerId(2), 0.3f).setBlendMode(LayerId(2), BlendMode.Screen)
        val result = doc.mergeLayers(listOf(LayerId(4), LayerId(2)))
        assertEquals(listOf(LayerId(2), LayerId(3), LayerId(4)), result.sources)
        assertEquals(LayerId(2), result.target)
        assertEquals(listOf(1L, 2L), result.document.layers.map { it.id.value })
        val merged = result.document.layer(LayerId(2))!!
        assertEquals("b", merged.name)  // Name der unteren Ebene
        assertEquals(1f, merged.opacity)
        assertEquals(BlendMode.Normal, merged.blendMode)
        assertEquals(LayerId(2), result.document.activeLayerId)  // vorher aktive Ebene 4 ist aufgegangen
    }

    @Test
    fun `Nach unten zusammenfuehren braucht eine untere Ebene`() {
        val doc = newDocument().addLayer("b")
        assertEquals(listOf(LayerId(1), LayerId(2)), doc.mergeDown(LayerId(2)).sources)
        assertThrows<IllegalArgumentException> { doc.mergeDown(LayerId(1)) }
        assertThrows<IllegalArgumentException> { doc.mergeLayers(listOf(LayerId(1))) }
    }

    @Test
    fun `Umbenennen und Sperren`() {
        val doc = newDocument().rename(LayerId(1), "Skizze").setLocked(LayerId(1), true)
        assertEquals("Skizze", doc.activeLayer.name)
        assertTrue(doc.activeLayer.locked)
    }
}
