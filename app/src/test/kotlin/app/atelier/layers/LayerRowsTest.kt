package app.atelier.layers

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.Placement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LayerRowsTest {
    /**
     * Zeilen von oben: 5 · Gruppe 6 · 4 · 3 · Maske von 3 · 2 · 1 (4 und 3 in der Gruppe).
     */
    private val document = Document.create(DocumentId.random(), 100, 100, "1").addLayer("2").addLayer("3").addLayer("4").addLayer("5")
        .groupLayers(listOf(LayerId(3), LayerId(4)), "Gruppe").addMask(LayerId(3))
    private val rows = rowsOf(document)

    private fun drag(row: Int) = RowDrag(document, rows, row)

    private fun target(row: Int, by: Float) = drag(row).let { it.target(it.slot(by)) }

    @Test
    fun `Zeilen von oben nach unten, Masken unter ihrer Ebene`() {
        assertEquals(
            listOf("layer-5", "layer-6", "layer-4", "layer-3", "mask-3", "layer-2", "layer-1"), rows.map { it.key },
        )
        assertEquals(listOf(0, 0, 1, 1, 2, 0, 0), rows.map { it.depth })
        assertEquals(
            listOf("layer-5", "layer-6", "layer-2", "layer-1"), rowsOf(document.setCollapsed(LayerId(6), true)).map { it.key },
        )
    }

    @Test
    fun `Gruppe und Maske gehoeren zum gezogenen Block`() {
        assertEquals(1, drag(0).size)
        assertEquals(4, drag(1).size, "Gruppe, 4, 3 und die Maske")
        assertEquals(2, drag(3).size, "Ebene 3 mit Maske")
        // Gruppe um eine Zeile nach unten: unter Ebene 2, nicht in sich selbst.
        assertEquals(RowDrag.Target(LayerId(2), Placement.Below, 0), target(1, 1f))
        assertEquals(RowDrag.Target(LayerId(5), Placement.Above, 0), target(1, -1f))
    }

    @Test
    fun `Ziel sagt auch, ob die Ebene in der Gruppe landet`() {
        assertEquals(RowDrag.Target(LayerId(6), Placement.Into, 1), target(0, 1f), "unter die aufgeklappte Gruppe")
        assertEquals(RowDrag.Target(LayerId(4), Placement.Below, 1), target(0, 2f))
        assertEquals(RowDrag.Target(LayerId(6), Placement.Above, 0), target(6, -5f))
        assertNull(target(0, 0.4f), "bleibt, wo sie ist")
        assertEquals(RowDrag.Target(LayerId(1), Placement.Below, 0), target(0, 99f), "am Ende ist Schluss")
    }

    @Test
    fun `Zwischen Ebene und Maske passt nichts`() {
        // Von oben: hinter die Maske. Von unten: über die Ebene.
        assertEquals(4, drag(0).slot(3f))
        assertEquals(RowDrag.Target(LayerId(3), Placement.Below, 1), target(0, 3f))
        assertEquals(3, drag(6).slot(-2f))
        assertEquals(RowDrag.Target(LayerId(3), Placement.Above, 1), target(6, -2f))
    }

    @Test
    fun `Uebrige Zeilen machen Platz`() {
        val one = drag(0)  // Ebene 5 nach unten auf Platz 2
        assertEquals(listOf(-1, -1, 0, 0, 0, 0), (1..6).map { one.shift(it, 2) })
        val group = drag(1)  // vier Zeilen nach ganz oben bzw. hinter Ebene 2
        assertEquals(listOf(4, 0, 0), listOf(0, 5, 6).map { group.shift(it, 0) })
        assertEquals(listOf(0, -4, 0), listOf(0, 5, 6).map { group.shift(it, 2) })
        // Liegt der Block auf seinem alten Platz, verschiebt sich nichts.
        assertEquals(listOf(0, 0, 0), listOf(0, 5, 6).map { group.shift(it, 1) })
    }

    @Test
    fun `Auf einer Ebene zaehlt nur ihre Mitte, der eigene Inhalt nie`() {
        assertEquals(LayerId(6), drag(0).onto(1.1f))
        assertNull(drag(0).onto(1.4f))
        assertNull(drag(1).onto(1f))
        assertEquals(LayerId(2), drag(1).onto(4f))
        assertNull(drag(0).onto(40f))
    }
}
