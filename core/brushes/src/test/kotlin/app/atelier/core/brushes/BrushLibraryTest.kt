package app.atelier.core.brushes

import app.atelier.engine.BrushTool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrushLibraryTest {

    private fun ids(prefix: String): IdSource {
        var n = 0
        return IdSource { "$prefix-${++n}" }
    }

    private val start = StarterBrushes.library()
    private val all = start.sets.flatMap { it.brushIds }

    @Test
    fun `Zuletzt verwendet haelt hoechstens acht, neueste zuerst`() {
        var library = start
        all.take(10).forEach { library = library.select(BrushTool.Paint, it) }
        assertEquals(all.take(10).reversed().take(8), library.recentEntries)
        library = library.select(BrushTool.Erase, all[5])
        assertEquals(all[5], library.recentEntries.first())
        assertEquals(8, library.recentEntries.size)
        assertEquals(all[5], library.selected[BrushTool.Erase])
        assertSame(library, library.select(BrushTool.Paint, "unbekannt"))
    }

    @Test
    fun `Angeheftete bleiben oben und fallen nicht heraus`() {
        var library = start.select(BrushTool.Paint, all[0]).pin(all[0])
        all.drop(1).take(12).forEach { library = library.select(BrushTool.Paint, it) }
        assertEquals(all[0], library.recentEntries.first())
        assertTrue(library.isPinned(all[0]))
        assertEquals(8, library.recentEntries.size)
        library = library.unpin(all[0])
        assertFalse(library.isPinned(all[0]))
        assertEquals(all[0], library.recentEntries.first(), "gelöst bleibt vorn, bis Neueres kommt")
        library = library.removeRecent(all[0])
        assertFalse(all[0] in library.recentEntries)
        assertTrue(all[0] in library.brushes, "nur aus „Zuletzt“ entfernt")
    }

    @Test
    fun `Slider-Werte gelten je Pinsel und Werkzeug`() {
        val pen = start.brush("start-fineliner")!!
        assertEquals(ToolValues(pen.size, pen.opacity), start.values(pen.id, BrushTool.Paint))
        assertEquals(BrushLibrary.DEFAULT_SMUDGE_STRENGTH, start.values(pen.id, BrushTool.Smudge).opacity)
        assertEquals(1f, start.values(pen.id, BrushTool.Erase).opacity)
        val custom = ToolValues(0.5f, 0.3f, sizeMarks = listOf(0.5f))
        val library = start.remember(pen.id, BrushTool.Erase, custom)
        assertEquals(custom, library.values(pen.id, BrushTool.Erase))
        assertEquals(ToolValues(pen.size, pen.opacity), library.values(pen.id, BrushTool.Paint))
        assertSame(library, library.remember(pen.id, BrushTool.Erase, custom))
    }

    @Test
    fun `Duplizieren legt eine nummerierte Kopie direkt darunter an`() {
        val id = "start-gouache"
        val values = ToolValues(0.7f, 0.4f)
        val library = start.remember(id, BrushTool.Paint, values).duplicate(id, ids("kopie"))
        val set = library.findSet(id)!!
        assertEquals(set.brushIds.indexOf(id) + 1, set.brushIds.indexOf("kopie-1"))
        assertEquals("Gouache 2", library.brush("kopie-1")!!.name)
        assertEquals(start.brush(id)!!.style, library.brush("kopie-1")!!.style)
        assertEquals(values, library.values("kopie-1", BrushTool.Paint))
        assertEquals("Gouache 3", library.duplicate("kopie-1", ids("x")).brush("x-1")!!.name)
    }

    @Test
    fun `Loeschen raeumt ueberall auf und waehlt einen Ersatz`() {
        val id = StarterBrushes.DEFAULT_ERASE
        val library = start.select(BrushTool.Paint, id).pin(id).remember(id, BrushTool.Paint, ToolValues()).delete(id)
        assertNull(library.brush(id))
        assertFalse(library.sets.any { id in it.brushIds })
        assertFalse(id in library.recentEntries)
        assertTrue(library.memory.keys.none { it.startsWith(id) })
        assertEquals(library.sets.first().brushIds.first(), library.selected[BrushTool.Erase])
        assertEquals(library.selected[BrushTool.Erase], library.selected[BrushTool.Paint])
    }

    @Test
    fun `der letzte Pinsel bleibt`() {
        var library = start
        for (set in start.sets.drop(1)) library = library.deleteSet(set.id)
        val last = library.sets.single().brushIds
        last.dropLast(1).forEach { library = library.delete(it) }
        val only = library.brushes.keys.single()
        assertFalse(library.canDelete(only))
        assertSame(library, library.delete(only))
        assertFalse(library.canDeleteSet(library.sets.single().id))
    }

    @Test
    fun `Sets anlegen, umbenennen, loeschen und Pinsel verschieben`() {
        var library = start.addSet("Meine Pinsel", ids("set"))
        assertEquals("set-1", library.sets.first().id)
        assertSame(library, library.addSet(" ", ids("set")))
        library = library.renameSet("set-1", "  Lieblinge ")
        assertEquals("Lieblinge", library.set("set-1")!!.name)
        library = library.move("start-gras", "set-1")
        assertEquals(listOf("start-gras"), library.set("set-1")!!.brushIds)
        assertFalse(library.set("start-set-struktur")!!.brushIds.contains("start-gras"))
        library = library.move("start-punkte", "set-1", 0)
        assertEquals(listOf("start-punkte", "start-gras"), library.set("set-1")!!.brushIds)
        library = library.deleteSet("set-1")
        assertNull(library.brush("start-gras"), "Löschen eines Sets löscht seine Pinsel")
        assertEquals(start.sets.size, library.sets.size)
    }

    @Test
    fun `Namensregeln`() {
        assertEquals("Neu", start.rename("start-gras", " Neu ").brush("start-gras")!!.name)
        for (bad in listOf("", "   ", ".versteckt", "a/b", "a:b", "x".repeat(65))) {
            assertSame(start, start.rename("start-gras", bad), bad)
        }
        assertEquals("Gras 2", BrushNames.numbered("Gras", listOf("Gras")))
        assertEquals("Gras 3", BrushNames.numbered("Gras 2", listOf("Gras", "Gras 2")))
    }

    @Test
    fun `Reparieren entfernt tote Verweise und ergaenzt die Auswahl`() {
        val broken = start.copy(
            sets = start.sets.map { it.copy(brushIds = it.brushIds + "fehlt") } + BrushSet("doppelt", "D", listOf(all[0])),
            recent = listOf("fehlt", all[1]),
            pinned = listOf("fehlt"),
            selected = mapOf(BrushTool.Paint to "fehlt"),
            memory = mapOf("fehlt/Paint" to ToolValues(), "${all[2]}/Paint" to ToolValues(0.9f)),
            brushes = start.brushes + ("lose" to Brush("lose", "Lose")),
        ).repaired()
        assertFalse(broken.sets.any { "fehlt" in it.brushIds })
        assertEquals(1, broken.sets.count { all[0] in it.brushIds }, "jeder Pinsel in genau einem Set")
        assertTrue("lose" in broken.sets.first().brushIds)
        assertEquals(listOf(all[1]), broken.recent)
        assertTrue(broken.pinned.isEmpty())
        assertEquals(BrushTool.entries.toSet(), broken.selected.keys)
        assertTrue(broken.selected.values.all { it in broken.brushes })
        assertEquals(setOf("${all[2]}/Paint"), broken.memory.keys)
    }
}
