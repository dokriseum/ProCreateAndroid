package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Was das Pinselstudio am Modell braucht (Spec 03 §3.11, §3.13). */
class BrushStudioModelTest {

    private val start = StarterBrushes.library()
    private val brushId = start.sets.first().brushIds.first()

    @Test
    fun `Grenzen bilden den Slider auf einen Ausschnitt ab`() {
        val limits = BrushLimits(minSize = 0.2f, maxSize = 0.6f, minOpacity = 0.5f, maxOpacity = 1f)
        assertEquals(0.2f, limits.size(0f), 1e-6f)
        assertEquals(0.4f, limits.size(0.5f), 1e-6f)
        assertEquals(0.6f, limits.size(1f), 1e-6f)
        assertEquals(0.75f, limits.opacity(0.5f), 1e-6f)
        assertEquals(0.6f, limits.size(2f), 1e-6f, "Slider wird begrenzt")
        assertEquals(0.3f, BrushLimits(minSize = 0.6f, maxSize = 0.2f).size(0.25f), 1e-6f, "vertauscht = dazwischen")
        assertEquals(0.37f, BrushLimits().size(0.37f), 1e-6f, "ohne Grenzen unverändert")
    }

    @Test
    fun `ein Zuruecksetzpunkt haelt den Stand fest und setzt ohne Namen zurueck`() {
        val brush = start.brush(brushId)!!
        val marked = brush.withResetPoint(now = 1000L)
        val point = marked.resetPoint!!
        assertEquals(1000L, point.created)
        assertNull(point.brush.resetPoint, "kein verschachtelter Punkt")

        val edited = marked.copy(name = "Mein Stift", style = marked.style.copy(spacing = 2f, fallOff = 0.4f), size = 0.9f)
        val reset = edited.resetTo(point.brush)
        assertEquals("Mein Stift", reset.name)
        assertEquals(brush.style, reset.style)
        assertEquals(brush.size, reset.size)
        assertEquals(point, reset.resetPoint)

        val replaced = edited.withResetPoint(now = 2000L)
        assertEquals(2000L, replaced.resetPoint!!.created, "genau einer: der neue ersetzt den alten")
        assertEquals(0.4f, replaced.resetPoint!!.brush.style.fallOff)
    }

    @Test
    fun `Bibliothek uebernimmt bearbeitete Pinsel und legt neue an`() {
        val brush = start.brush(brushId)!!
        assertSame(start, start.update(brush), "unverändert")
        assertSame(start, start.update(brush.copy(name = "  ")), "Name unzulässig")
        assertSame(start, start.update(brush.copy(id = "unbekannt")))
        val edited = start.update(brush.copy(name = "  Neu  ", style = BrushStyle(count = 3)))
        assertEquals("Neu", edited.brush(brushId)!!.name)
        assertEquals(3, edited.brush(brushId)!!.style.count)

        val setId = start.sets[1].id
        val result = start.addBrush(setId, "Neuer Pinsel", now = 42L, ids = { "neu-1" })
        assertNotNull(result)
        val (added, id) = result!!
        assertEquals("neu-1", id)
        assertEquals(id, added.set(setId)!!.brushIds.last())
        assertEquals(42L, added.brush(id)!!.created)
        val (again, second) = added.addBrush(setId, "Neuer Pinsel", now = 43L, ids = { "neu-2" })!!
        assertEquals("Neuer Pinsel 2", again.brush(second)!!.name)
        assertNull(start.addBrush("kein-set", "x", 0L))
    }

    @Test
    fun `Startpinsel kennen ihren Ursprung, Kopien nicht`() {
        val original = start.original(brushId)
        assertEquals(StarterBrushes.brushes[brushId], original)
        val copy = start.duplicate(brushId, ids = { "kopie" })
        assertNull(copy.original("kopie"))
    }

    @Test
    fun `neue Felder ueberstehen Speichern und Laden`() {
        val brush = start.brush(brushId)!!.copy(
            author = "A. Künstler", created = 7L, limits = BrushLimits(maxSize = 0.5f),
            style = BrushStyle(fallOff = 0.3f),
        ).withResetPoint(9L)
        val library = start.update(brush)
        val loaded = BrushLibraryStore.decode(BrushLibraryStore.encode(library))
        assertEquals(brush, loaded.brush(brushId))
        assertTrue(!BrushLibraryStore.encode(start).contains("resetPoint"), "Standardwerte bleiben weg")
    }
}
