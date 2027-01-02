package app.atelier.share

import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.FilterContent
import app.atelier.core.document.LayerId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** PSD kennt unsere Filterebenen nicht (Spec 13 §5.2): was stattdessen in die Datei kommt. */
class PsdPlanTest {
    private val filter = FilterContent.of(AdjustmentKind.ColorBalance)
    private val one = Document.create(DocumentId.random(), 100, 100, "1")
    private fun plan(doc: Document) = CanvasExporter.psdPlan(doc)
    private fun ids(doc: Document) = plan(doc).map { it.layer.id.value }

    @Test
    fun `ohne Filter unveraendert`() {
        val doc = one.addLayer("2").setClipping(LayerId(2), true).setVisible(LayerId(1), false)
        assertEquals(listOf(1L, 2L), ids(doc))
        assertEquals(listOf(false, true), plan(doc).map { it.visible })
        assertEquals(listOf(false, true), plan(doc).map { it.clipping })
        assertTrue(plan(doc).none { it.filtered })
    }

    @Test
    fun `oberster Filter wird zum Bild, darunter ausgeblendet`() {
        val doc = one.addFilterLayer(filter, "F").addLayer("3").addFilterLayer(filter, "G").addLayer("5").setClipping(LayerId(5), true)
        assertEquals(listOf(1L, 3L, 4L, 5L), ids(doc), "der verdeckte Filter entfällt")
        assertEquals(listOf(false, false, true, true), plan(doc).map { it.visible })
        assertFalse(plan(doc).last().clipping, "über einer Filterebene ist Clipping inaktiv")
    }

    @Test
    fun `wirkungslose Filter entfallen`() {
        val doc = one.addFilterLayer(filter, "F").setVisible(LayerId(2), false).addFilterLayer(FilterContent("neu"), "G")
        assertEquals(listOf(1L), ids(doc))
        assertTrue(plan(doc).single().visible)
    }

    @Test
    fun `beschnittener Filter steckt in der Basis, in einer Gruppe bleibt das Uebrige`() {
        val clipped = one.addFilterLayer(filter, "F").setClipping(LayerId(2), true)
        assertEquals(listOf(1L), ids(clipped))
        assertTrue(plan(clipped).single().filtered)

        val grouped = one.addLayer("2").addFilterLayer(filter, "F").groupLayers(listOf(LayerId(2), LayerId(3)), "G")
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(grouped))
        assertEquals(listOf(true, false, true, true), plan(grouped).map { it.visible })
        assertFalse(plan(grouped).last().passThrough, "der Filter wirkt nur in der Gruppe")
    }
}
