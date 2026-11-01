package app.atelier.canvas

import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.LayerId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CanvasControllerTest {

    /** Zeichnet die Aufrufe in Reihenfolge auf. */
    private class RecordingRenderer : DocumentRenderer {
        val calls = mutableListOf<String>()
        var last: Document? = null
        override fun setDocument(document: Document) {
            last = document
            calls += "doc(" + document.layers.joinToString(",") { it.id.value.toString() } + ")"
        }
        override fun copyLayerPixels(from: LayerId, to: LayerId) {
            calls += "copy($from>$to)"
        }
        override fun mergeLayerPixels(sources: List<LayerId>, target: LayerId) {
            calls += "merge(${sources.joinToString(",")}>$target)"
        }
        override fun clearLayerPixels(id: LayerId) {
            calls += "clear($id)"
        }
    }

    private val renderer = RecordingRenderer()
    private val changes = mutableListOf<Document>()
    private fun controller() = CanvasController(
        Document.create(DocumentId.random(), 2048, 2048, "Ebene 1"),
        renderer,
        layerName = { "Ebene $it" },
        onChange = { changes += it },
    )

    @Test
    fun `Startdokument wird sofort uebergeben`() {
        controller()
        assertEquals(listOf("doc(1)"), renderer.calls)
    }

    @Test
    fun `Duplizieren uebergibt erst den Stapel, dann die Pixel`() {
        val c = controller()
        c.duplicate(LayerId(1))
        assertEquals(listOf("doc(1)", "doc(1,2)", "copy(1>2)"), renderer.calls)
        assertEquals(LayerId(2), c.document.activeLayerId)
        assertEquals("Ebene 1", c.document.activeLayer.name)  // Kopie behält den Namen
    }

    @Test
    fun `Zusammenfuehren uebergibt erst die Pixel, dann den Stapel ohne die obere Ebene`() {
        val c = controller()
        c.addLayer()
        c.setBlendMode(LayerId(2), BlendMode.Multiply)
        renderer.calls.clear()
        assertTrue(c.mergeDown(LayerId(2)))
        assertEquals(listOf("merge(1,2>1)", "doc(1)"), renderer.calls)
        assertEquals(LayerId(1), c.document.activeLayerId)
        assertEquals(BlendMode.Normal, c.document.activeLayer.blendMode)
    }

    @Test
    fun `Pinch fuehrt auch die Ebenen dazwischen zusammen`() {
        val c = controller()
        repeat(3) { c.addLayer() }  // Ebenen 1..4
        renderer.calls.clear()
        assertTrue(c.merge(setOf(LayerId(4), LayerId(2))))
        assertEquals(listOf("merge(2,3,4>2)", "doc(1,2)"), renderer.calls)
    }

    @Test
    fun `Gesperrte Ebenen werden nicht geloescht, geleert oder zusammengefuehrt`() {
        val c = controller()
        c.addLayer()
        c.setLocked(LayerId(2), true)
        renderer.calls.clear()
        assertFalse(c.delete(LayerId(2)))
        assertFalse(c.clear(LayerId(2)))
        assertFalse(c.mergeDown(LayerId(2)))
        assertFalse(c.merge(setOf(LayerId(1), LayerId(2))))
        assertTrue(renderer.calls.isEmpty())
        assertEquals(2, c.document.layers.size)
    }

    @Test
    fun `letzte Ebene laesst sich nicht loeschen`() {
        val c = controller()
        assertFalse(c.canDelete(LayerId(1)))
        assertFalse(c.delete(LayerId(1)))
        c.addLayer()
        assertTrue(c.delete(LayerId(2)))
        assertEquals(listOf(LayerId(1)), c.document.layers.map { it.id })
    }

    @Test
    fun `Leeren aendert das Dokument nicht`() {
        val c = controller()
        changes.clear()
        assertTrue(c.clear(LayerId(1)))
        assertEquals(listOf("doc(1)", "clear(1)"), renderer.calls)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun `Umbenennen ignoriert leere Namen und schneidet Leerraum ab`() {
        val c = controller()
        c.rename(LayerId(1), "   ")
        assertEquals("Ebene 1", c.document.activeLayer.name)
        c.rename(LayerId(1), "  Skizze ")
        assertEquals("Skizze", c.document.activeLayer.name)
    }

    @Test
    fun `unveraenderte Dokumente werden nicht erneut uebergeben`() {
        val c = controller()
        c.select(LayerId(1))
        c.setVisible(LayerId(1), true)
        assertEquals(listOf("doc(1)"), renderer.calls)
        assertTrue(changes.isEmpty())
    }
}
