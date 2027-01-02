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
        val layer = Layer(LayerId(1), "a")
        assertThrows<IllegalArgumentException> { Document(id, 0, 10, listOf(layer), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, emptyList(), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer, layer), layer.id) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer), LayerId(2)) }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(layer), layer.id, nextLayerId = 1) }
        assertThrows<IllegalArgumentException> { Layer(LayerId(1), "a", opacity = 1.5f) }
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
        val result = newDocument().addLayer("Ebene 2").setOpacity(LayerId(1), 0.5f).setLocked(LayerId(1), true)
            .duplicateLayer(LayerId(1))
        val doc = result.document
        assertEquals(listOf(LayerId(1) to LayerId(3)), result.copies)
        assertEquals(listOf(1L, 3L, 2L), doc.layers.map { it.id.value })
        assertEquals(LayerId(3), doc.activeLayerId)
        assertEquals(0.5f, doc.activeLayer.opacity)
        assertFalse(doc.activeLayer.locked)
        assertEquals(4L, doc.nextLayerId)
    }

    @Test
    fun `Verschieben aendert die Reihenfolge und begrenzt das Ziel`() {
        val doc = newDocument().addLayer("b").addLayer("c")
        assertEquals(listOf(3L, 1L, 2L), doc.moveLayer(LayerId(3), LayerId(1), Placement.Below).layers.map { it.id.value })
        assertEquals(listOf(2L, 3L, 1L), doc.moveLayer(LayerId(1), LayerId(3), Placement.Above).layers.map { it.id.value })
        assertSame(doc, doc.moveLayer(LayerId(2), LayerId(1), Placement.Above))
        assertSame(doc, doc.moveLayer(LayerId(2), LayerId(2), Placement.Below))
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

    // --- Gruppen, Masken und Ebenenoptionen (Spec 04 §2–6) ---

    /** 1 | Gruppe 4 (2, 3) | 5, aktiv 3. */
    private fun grouped(): Document = newDocument().addLayer("b").addLayer("c")
        .groupLayers(listOf(LayerId(2), LayerId(3)), "G")
        .let { it.selectLayer(LayerId(4)).addLayer("e").selectLayer(LayerId(3)) }

    @Test
    fun `Gruppieren legt die Gruppe ueber ihren Inhalt`() {
        val doc = grouped()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), doc.layers.map { it.id.value })
        assertTrue(doc.layer(LayerId(4))!!.isGroup)
        assertEquals(LayerId(4), doc.layer(LayerId(2))!!.parentId)
        assertEquals(LayerId(4), doc.layer(LayerId(3))!!.parentId)
        assertNull(doc.layer(LayerId(5))!!.parentId)
        assertEquals(1, doc.depth(LayerId(3)))
        assertEquals(1, doc.subtreeStart(LayerId(4)))
        // Neue Ebene über einer Ebene in der Gruppe landet in der Gruppe.
        assertEquals(LayerId(4), doc.addLayer("x").activeLayer.parentId)
    }

    @Test
    fun `Gruppe nimmt Inhalt aus anderen Gruppen mit und bleibt zusammenhaengend`() {
        val doc = grouped().groupLayers(listOf(LayerId(1), LayerId(3)), "H")
        assertEquals(listOf(2L, 1L, 3L, 6L, 4L, 5L), doc.layers.map { it.id.value })
        assertEquals(LayerId(6), doc.layer(LayerId(1))!!.parentId)
        assertEquals(LayerId(4), doc.layer(LayerId(6))!!.parentId)
    }

    @Test
    fun `zerrissene Gruppen werden abgelehnt`() {
        val g = Layer(LayerId(2), "G", kind = LayerKind.Group)
        val a = Layer(LayerId(1), "a", parentId = LayerId(2))
        val b = Layer(LayerId(3), "b")
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(g, a), a.id) }  // Gruppe unter dem Inhalt
        assertThrows<IllegalArgumentException> {
            Document(id, 10, 10, listOf(a, b, Layer(LayerId(4), "c", parentId = LayerId(2)), g), a.id)
        }
        assertThrows<IllegalArgumentException> { Document(id, 10, 10, listOf(g), g.id) }  // keine Rasterebene
        assertThrows<IllegalArgumentException> { Layer(LayerId(5), "G", kind = LayerKind.Group, clipping = true) }
        // Gültig: Gruppe direkt über ihrem Inhalt.
        Document(id, 10, 10, listOf(a, g, b), a.id)
    }

    @Test
    fun `Verschieben in und aus Gruppen nimmt den Inhalt mit`() {
        val doc = grouped()
        val into = doc.moveLayer(LayerId(1), LayerId(4), Placement.Into)
        assertEquals(listOf(2L, 3L, 1L, 4L, 5L), into.layers.map { it.id.value })
        assertEquals(LayerId(4), into.layer(LayerId(1))!!.parentId)
        val out = doc.moveLayer(LayerId(2), LayerId(5), Placement.Above)
        assertNull(out.layer(LayerId(2))!!.parentId)
        assertEquals(listOf(1L, 3L, 4L, 5L, 2L), out.layers.map { it.id.value })
        val groupDown = doc.moveLayer(LayerId(4), LayerId(1), Placement.Below)
        assertEquals(listOf(2L, 3L, 4L, 1L, 5L), groupDown.layers.map { it.id.value })
        assertSame(doc, doc.moveLayer(LayerId(4), LayerId(2), Placement.Above))  // nicht in sich selbst
    }

    @Test
    fun `Gruppe loeschen und duplizieren betrifft den ganzen Inhalt`() {
        val doc = grouped()
        val deleted = doc.deleteLayer(LayerId(4))
        assertEquals(listOf(1L, 5L), deleted.layers.map { it.id.value })
        assertEquals(LayerId(1), deleted.activeLayerId)
        val dup = doc.addMask(LayerId(3)).duplicateLayer(LayerId(4))
        // Neue Ids: Ebene 2 → 7, Ebene 3 → 8 (Maske 6 → 9), Gruppe → 10.
        assertEquals(listOf(1L, 2L, 3L, 4L, 7L, 8L, 10L, 5L), dup.document.layers.map { it.id.value })
        assertEquals(LayerId(10), dup.document.layer(LayerId(8))!!.parentId)
        assertEquals(LayerId(9), dup.document.layer(LayerId(8))!!.mask!!.id)
        assertEquals(
            listOf(LayerId(2) to LayerId(7), LayerId(3) to LayerId(8), LayerId(6) to LayerId(9)),
            dup.copies,
        )
        assertFalse(newDocument().canDelete(LayerId(1)))
    }

    @Test
    fun `Zusammenfuehren bleibt in einer Gruppe und Gruppen werden mitgenommen`() {
        val doc = grouped()
        val inGroup = doc.mergeDown(LayerId(3))
        assertEquals(listOf(LayerId(2), LayerId(3)), inGroup.sources)
        assertEquals(listOf(1L, 2L, 4L, 5L), inGroup.document.layers.map { it.id.value })
        val withGroup = doc.selectLayer(LayerId(5)).mergeLayers(listOf(LayerId(1), LayerId(5)))
        assertEquals(listOf(LayerId(1), LayerId(4), LayerId(5)), withGroup.sources)
        assertEquals(listOf(1L), withGroup.document.layers.map { it.id.value })
        assertEquals(LayerId(1), withGroup.document.activeLayerId)
    }

    @Test
    fun `Glaetten macht die Gruppe zur Rasterebene mit ihrer Fuellmethode`() {
        val doc = grouped().setOpacity(LayerId(4), 0.5f).setBlendMode(LayerId(4), BlendMode.Screen)
        val result = doc.flattenGroup(LayerId(4))
        assertEquals(listOf(LayerId(2), LayerId(3)), result.sources)
        assertEquals(LayerId(4), result.target)
        val flat = result.document.layer(LayerId(4))!!
        assertFalse(flat.isGroup)
        assertEquals(BlendMode.Screen, flat.blendMode)
        assertEquals(0.5f, flat.opacity)
        assertEquals(listOf(1L, 4L, 5L), result.document.layers.map { it.id.value })
        assertEquals(LayerId(4), result.document.activeLayerId)
        // Durchreichen wird Normal.
        assertEquals(BlendMode.Normal, grouped().flattenGroup(LayerId(4)).document.layer(LayerId(4))!!.blendMode)
        val passThrough = grouped().setBlendMode(LayerId(4), BlendMode.Multiply).setPassThrough(LayerId(4))
        assertTrue(passThrough.layer(LayerId(4))!!.passThrough)
    }

    @Test
    fun `Maske anlegen auswaehlen und entfernen`() {
        val doc = newDocument().addLayer("b").addMask(LayerId(2))
        assertEquals(LayerMask(LayerId(3)), doc.layer(LayerId(2))!!.mask)
        assertTrue(doc.maskSelected)
        assertEquals(LayerId(3), doc.paintTargetId)
        assertEquals(listOf(LayerId(1), LayerId(2), LayerId(3)), doc.pixelLayerIds)
        assertEquals(LayerId(2), doc.maskOwner(LayerId(3))!!.id)
        assertEquals(LayerId(2), doc.selectLayer(LayerId(2)).paintTargetId)
        assertFalse(doc.setMaskVisible(LayerId(2), false).layer(LayerId(2))!!.mask!!.visible)
        val removed = doc.deleteMask(LayerId(2))
        assertNull(removed.layer(LayerId(2))!!.mask)
        assertFalse(removed.maskSelected)
        assertEquals(4L, removed.nextLayerId)
        assertThrows<IllegalArgumentException> { doc.addMask(LayerId(2)) }
    }

    @Test
    fun `Alpha-Sperre Clipping und eine einzige Referenz`() {
        val doc = newDocument().addLayer("b").setAlphaLock(LayerId(2), true).setClipping(LayerId(2), true)
            .setReference(LayerId(1), true)
        assertTrue(doc.layer(LayerId(2))!!.alphaLock)
        assertTrue(doc.layer(LayerId(2))!!.clipping)
        assertEquals(LayerId(1), doc.referenceLayer!!.id)
        val moved = doc.setReference(LayerId(2), true)
        assertEquals(LayerId(2), moved.referenceLayer!!.id)
        assertFalse(moved.layer(LayerId(1))!!.reference)
        assertNull(moved.setReference(LayerId(2), false).referenceLayer)
    }

    @Test
    fun `Sichtbarkeit und Sperre wirken ueber Gruppen`() {
        val doc = grouped().setVisible(LayerId(4), false).setLocked(LayerId(4), true)
        assertFalse(doc.isShown(LayerId(3)))
        assertTrue(doc.isShown(LayerId(5)))
        assertTrue(doc.isLockedEffectively(LayerId(2)))
        assertTrue(doc.isInside(LayerId(2), LayerId(4)))
        assertTrue(doc.setCollapsed(LayerId(4), true).layer(LayerId(4))!!.collapsed)
    }

    @Test
    fun `Nach unten kombinieren bildet eine Gruppe`() {
        val doc = newDocument().addLayer("b").combineDown(LayerId(2), "G")
        assertEquals(listOf(1L, 2L, 3L), doc.layers.map { it.id.value })
        assertTrue(doc.layer(LayerId(3))!!.isGroup)
        assertEquals(listOf(LayerId(1), LayerId(2)), doc.children(LayerId(3)).map { it.id })
    }

    @Test
    fun `Solo zeigt nur die Ebene, ihre Gruppen und bei Gruppen ihren Inhalt`() {
        val doc = grouped()
        assertFalse(doc.isSoloHidden(LayerId(1)), "ohne Solo ist nichts verborgen")
        val soloLayer = doc.setSolo(LayerId(2))
        assertEquals(LayerId(2), soloLayer.soloLayer!!.id)
        assertFalse(soloLayer.isSoloHidden(LayerId(2)))
        assertFalse(soloLayer.isSoloHidden(LayerId(4)), "die Gruppe darüber bleibt")
        assertTrue(soloLayer.isSoloHidden(LayerId(3)))
        assertTrue(soloLayer.isSoloHidden(LayerId(1)))
        assertTrue(soloLayer.isSoloHidden(LayerId(5)))
        val soloGroup = doc.setSolo(LayerId(4))
        assertFalse(soloGroup.isSoloHidden(LayerId(2)))
        assertFalse(soloGroup.isSoloHidden(LayerId(3)))
        assertTrue(soloGroup.isSoloHidden(LayerId(5)))
        // Die Sichtbarkeit selbst bleibt unberührt; gelöschte Solo-Ebene zählt als aus.
        assertTrue(soloLayer.layers.all { it.visible })
        val gone = soloLayer.deleteLayer(LayerId(2))
        assertNull(gone.soloLayer)
        assertFalse(gone.isSoloHidden(LayerId(1)))
        assertNull(soloLayer.setSolo(null).soloLayerId)
    }

    @Test
    fun `Farbmarkierung an Ebene und Gruppe uebersteht Duplizieren, Zusammenfuehren und Glaetten`() {
        val doc = grouped().setTag(listOf(LayerId(1), LayerId(4)), LayerTag.Blue)
        assertEquals(listOf(LayerId(1), LayerId(4)), doc.layers.filter { it.tag == LayerTag.Blue }.map { it.id })
        assertEquals(LayerTag.Blue, doc.duplicateLayer(LayerId(1)).document.activeLayer.tag)
        assertEquals(LayerTag.Blue, doc.duplicateLayer(LayerId(4)).document.activeLayer.tag, "Gruppe")
        assertEquals(LayerTag.Blue, doc.flattenGroup(LayerId(4)).document.layer(LayerId(4))!!.tag)
        val two = newDocument().addLayer("b").setTag(listOf(LayerId(1)), LayerTag.Red).setTag(listOf(LayerId(2)), LayerTag.Green)
        assertEquals(LayerTag.Red, two.mergeDown(LayerId(2)).document.layers.single().tag, "wie der Name von der unteren")
        assertNull(two.setTag(listOf(LayerId(1)), null).layer(LayerId(1))!!.tag)
        assertNull(LayerTag.fromKey("pink"))
    }

    @Test
    fun `Deckkraft fuer mehrere Ebenen laesst die uebrigen in Ruhe`() {
        val doc = newDocument().addLayer("b").addLayer("c").setOpacity(listOf(LayerId(1), LayerId(3)), 0.4f)
        assertEquals(listOf(0.4f, 1f, 0.4f), doc.layers.map { it.opacity })
        assertEquals(1f, doc.setOpacity(listOf(LayerId(1)), 7f).layer(LayerId(1))!!.opacity)
        assertThrows<IllegalArgumentException> { doc.setOpacity(listOf(LayerId(9)), 0.4f) }
    }

    @Test
    fun `Private Ebenen und Duplizieren mehrerer Ebenen`() {
        val doc = newDocument().addLayer("b").addLayer("c").setPrivate(LayerId(2), true)
        assertTrue(doc.layer(LayerId(2))!!.isPrivate)
        assertThrows<IllegalArgumentException> { grouped().setPrivate(LayerId(4), true) }
        val result = doc.duplicateLayers(listOf(LayerId(3), LayerId(1)))
        // Jede Kopie direkt über ihrem Original, in der Reihenfolge des Stapels.
        assertEquals(listOf(1L, 4L, 2L, 3L, 5L), result.document.layers.map { it.id.value })
        assertEquals(listOf(LayerId(1) to LayerId(4), LayerId(3) to LayerId(5)), result.copies)
        assertEquals(LayerId(5), result.document.activeLayerId)
        assertTrue(doc.duplicateLayer(LayerId(2)).document.layer(LayerId(4))!!.isPrivate, "Kopie bleibt privat")
        // Gruppe mitgewählt: ihr Inhalt wird mit ihr kopiert, nicht zusätzlich.
        val g = grouped().duplicateLayers(listOf(LayerId(4), LayerId(2)))
        assertEquals(8, g.document.layers.size)
    }
}
