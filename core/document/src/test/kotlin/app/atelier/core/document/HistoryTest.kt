package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HistoryTest {

    private val doc1 = Document.create(DocumentId.random(), 64, 64, "Ebene 1")
    private val doc2 = doc1.addLayer("Ebene 2")
    private val doc3 = doc2.addLayer("Ebene 3")

    @Test
    fun `Rueckgaengig und Wiederholen in Stapelreihenfolge`() {
        val history = History()
        history.push(DocumentStep(HistoryLabel.AddLayer, doc1, doc2))
        history.push(StrokeStep(5, LayerId(2)))
        assertEquals(StrokeStep(5, LayerId(2)), history.undo())
        assertEquals(HistoryLabel.AddLayer, history.undo()!!.label)
        assertNull(history.undo())
        assertEquals(HistoryLabel.AddLayer, history.redo()!!.label)
        assertTrue(history.canRedo)
    }

    @Test
    fun `Modus-Kennung wandert mit den Schritten`() {
        val history = History(capacity = 3)
        history.push(StrokeStep(1, LayerId(1)))
        history.push(StrokeStep(2, LayerId(1)), group = 7)
        history.push(StrokeStep(3, LayerId(1)), group = 7)
        assertEquals(7L, history.undoGroup)
        history.undo()
        assertEquals(7L, history.redoGroup)
        assertEquals(7L, history.undoGroup)
        history.undo()
        history.undo()
        assertEquals(0L, history.undoGroup)
        assertEquals(0L, history.redoGroup)
        history.redo()
        assertEquals(0L, history.undoGroup)
        // Über die Kapazität hinaus fallen Schritt und Kennung gemeinsam heraus.
        history.push(StrokeStep(4, LayerId(1)), group = 9)
        history.push(StrokeStep(5, LayerId(1)), group = 9)
        history.push(StrokeStep(6, LayerId(1)), group = 9)
        assertEquals(3, history.undoCount)
        repeat(3) { assertEquals(9L, history.undoGroup); history.undo() }
        assertEquals(0L, history.undoGroup)
    }

    @Test
    fun `neuer Schritt verwirft alles Wiederholbare`() {
        val history = History()
        history.push(StrokeStep(1, LayerId(1)))
        history.push(StrokeStep(2, LayerId(1)))
        history.undo()
        history.push(StrokeStep(3, LayerId(1)))
        assertFalse(history.canRedo)
        assertEquals(setOf(1L, 3L), history.reachableRecords())
    }

    @Test
    fun `Tiefe ist begrenzt und aelteste fallen heraus`() {
        val history = History(capacity = 3)
        for (record in 1L..5L) history.push(StrokeStep(record, LayerId(1)))
        assertEquals(3, history.undoCount)
        assertEquals(setOf(3L, 4L, 5L), history.reachableRecords())
        assertThrows<IllegalArgumentException> { History(0) }
    }

    @Test
    fun `gleiche Zusammenfassungsschluessel werden zu einem Schritt`() {
        val history = History()
        val a = doc2.setOpacity(LayerId(2), 0.8f)
        val b = a.setOpacity(LayerId(2), 0.5f)
        history.push(DocumentStep(HistoryLabel.Opacity, doc2, a, coalesceKey = "opacity-2"))
        history.push(DocumentStep(HistoryLabel.Opacity, a, b, coalesceKey = "opacity-2"))
        assertEquals(1, history.undoCount)
        val step = history.undo() as DocumentStep
        assertEquals(doc2, step.before)  // Ausgangszustand vor dem ersten Ziehen
        assertEquals(b, step.after)
        history.redo()
        history.push(DocumentStep(HistoryLabel.Opacity, b, b.setOpacity(LayerId(2), 0.1f), coalesceKey = "opacity-1"))
        assertEquals(2, history.undoCount)  // anderer Schlüssel: eigener Schritt
    }

    @Test
    fun `erreichbare Ebenen umfassen alle Zustaende in beiden Richtungen`() {
        val history = History()
        history.push(DocumentStep(HistoryLabel.AddLayer, doc1, doc2))
        history.push(DocumentStep(HistoryLabel.AddLayer, doc2, doc3))
        history.undo()
        // Aktuell doc2; Ebene 3 lebt nur noch im Wiederholbaren, muss aber erreichbar bleiben.
        assertEquals(setOf(LayerId(1), LayerId(2), LayerId(3)), history.reachableLayers(doc2))
        history.push(DocumentStep(HistoryLabel.Visibility, doc2, doc2.setVisible(LayerId(1), false)))
        assertEquals(setOf(LayerId(1), LayerId(2)), history.reachableLayers(doc2))
    }

    @Test
    fun `aeltesten Schritt verwerfen laesst mindestens einen`() {
        val history = History()
        history.push(StrokeStep(1, LayerId(1)))
        history.push(StrokeStep(2, LayerId(1)))
        assertTrue(history.dropOldest())
        assertFalse(history.dropOldest())
        assertEquals(setOf(2L), history.reachableRecords())
    }
}
