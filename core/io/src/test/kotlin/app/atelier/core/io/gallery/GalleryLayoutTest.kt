package app.atelier.core.io.gallery

import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GalleryLayoutTest {

    private val ids = List(5) { DocumentId.random() }
    private val canvases = ids.mapIndexed { i, id ->
        CanvasInfo(id, name = "Bild ${'E' - i}", modified = 100L + i, created = 50L - i)
    }
    private fun k(i: Int) = ids[i].value
    private fun keys(l: GalleryLayout) = l.arrange(canvases).map { it.key }

    @Test
    fun `neue Leinwaende stehen vorne, nach Aenderung`() {
        assertEquals(listOf(k(4), k(3), k(2), k(1), k(0)), keys(GalleryLayout()))
        val layout = GalleryLayout(order = listOf(k(0), k(1), "weg"))
        assertEquals(listOf(k(4), k(3), k(2), k(0), k(1)), keys(layout))
    }

    @Test
    fun `umsortieren und sortieren`() {
        val moved = GalleryLayout().move(canvases, k(0), k(4))
        assertEquals(listOf(k(0), k(4), k(3), k(2), k(1)), keys(moved))
        assertEquals(GallerySort.Manual, moved.sort)
        assertEquals(listOf(k(4), k(3), k(2), k(1), k(0)), keys(moved.copy(sort = GallerySort.Name)))
        assertEquals(listOf(k(0), k(1), k(2), k(3), k(4)), keys(moved.copy(sort = GallerySort.Created)))
    }

    @Test
    fun `stapeln, hinzufuegen, herausnehmen und aufloesen`() {
        // k(1) auf k(3) ziehen: neuer Stack an der Stelle von k(3).
        var l = GalleryLayout().stack(canvases, listOf(k(1)), target = k(3), newId = "stack-a", name = "Stack")
        assertEquals(listOf(k(4), "stack-a", k(2), k(0)), keys(l))
        assertEquals(listOf(k(3), k(1)), l.stack("stack-a")!!.items)
        // weitere Leinwand auf den Stack
        l = l.stack(canvases, listOf(k(0)), target = "stack-a")
        assertEquals(listOf(k(3), k(1), k(0)), l.stack("stack-a")!!.items)
        // innerhalb des Stacks umsortieren
        l = l.move(canvases, k(0), k(3))
        assertEquals(listOf(k(0), k(3), k(1)), l.stack("stack-a")!!.items)
        // Auswahl „Stapeln" ohne Ziel: Stack + Leinwand → neuer Stack ohne Verschachtelung
        val merged = l.stack(canvases, listOf(k(2), "stack-a"), target = null, newId = "stack-b")
        assertEquals(listOf(k(4), "stack-b"), keys(merged))
        assertEquals(setOf(k(0), k(1), k(2), k(3)), merged.stack("stack-b")!!.items.toSet())
        assertTrue(merged.stack("stack-a") == null)
        // herausnehmen: hinter den Stack; der letzte macht den Stack leer
        l = l.unstack(canvases, listOf(k(3)))
        assertEquals(listOf(k(4), "stack-a", k(3), k(2)), keys(l))
        l = l.unstack(canvases, listOf(k(0), k(1)))
        assertEquals(listOf(k(4), k(0), k(1), k(3), k(2)), keys(l))
        assertTrue(l.stacks.isEmpty())
    }

    @Test
    fun `geloeschte Leinwaende verschwinden, Kopie steht neben dem Original`(@TempDir dir: File) {
        var l = GalleryLayout().stack(canvases, listOf(k(1)), target = k(2), newId = "stack-a")
        val fewer = canvases.filter { it.id != ids[2] && it.id != ids[1] }
        assertEquals(listOf(k(4), k(3), k(0)), l.arrange(fewer).map { it.key })
        val copy = CanvasInfo(DocumentId.random(), "Kopie", modified = 999)
        l = l.placeCopy(canvases + copy, k(1), copy.id.value)
        assertEquals(listOf(k(2), k(1), copy.id.value), l.stack("stack-a")!!.items)
        val store = GalleryLayoutStore(File(dir, "galerie.json"))
        store.save(l)
        assertEquals(l, store.load())
        File(dir, "galerie.json").writeText("{kaputt")
        assertEquals(GalleryLayout(), store.load())
    }
}
