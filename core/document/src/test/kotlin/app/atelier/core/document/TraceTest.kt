package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Durchpausen (Spec 13 §2.2): welche Ebenen treten zurück? */
class TraceTest {
    private val base = Document.create(DocumentId.random(), 100, 100, "1").addLayer("2").addLayer("3")
    private fun ids(doc: Document) = doc.traceFactors(0.7f).keys.map { it.value }.toSet()

    @Test
    fun `alle ausser der aktiven treten zurueck`() {
        assertEquals(setOf(1L, 2L), ids(base))
        assertEquals(setOf(2L, 3L), ids(base.selectLayer(LayerId(1))))
        assertEquals(0.3f, base.traceFactors(0.7f).getValue(LayerId(1)), 1e-6f)
        assertTrue(base.traceFactors(0f).isEmpty())
    }

    @Test
    fun `Gruppen zaehlen einmal und bleiben voll, wenn die aktive Ebene darin liegt`() {
        val grouped = base.groupLayers(listOf(LayerId(1), LayerId(2)), "G")
        val group = grouped.layers.first { it.isGroup }.id
        // Durchreichen: der Inhalt tritt einzeln zurück, die Gruppe selbst bleibt.
        assertEquals(setOf(1L, 2L), ids(grouped.selectLayer(LayerId(3))))
        // Isoliert: die Gruppe als Ganzes.
        val isolated = grouped.setBlendMode(group, BlendMode.Normal)
        assertEquals(setOf(group.value), ids(isolated.selectLayer(LayerId(3))))
        // Aktive Ebene in der Gruppe: nur Geschwister und der Rest.
        assertEquals(setOf(2L, 3L), ids(isolated.selectLayer(LayerId(1))))
        // Gruppe aktiv: ihr Inhalt bleibt voll.
        assertEquals(setOf(3L), ids(isolated.selectLayer(group)))
    }

    @Test
    fun `beim Animieren aus`() {
        assertTrue(base.setAnimationAssist(true).traceFactors(0.7f).isEmpty())
    }
}
