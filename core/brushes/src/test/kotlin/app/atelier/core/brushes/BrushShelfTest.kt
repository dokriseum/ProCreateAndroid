package app.atelier.core.brushes

import app.atelier.engine.BrushTool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

/** Bibliotheken, Set-Symbole, Kopieren und Suche (R02 §2). */
class BrushShelfTest {

    private fun ids(prefix: String): IdSource {
        var n = 0
        return IdSource { "$prefix-${++n}" }
    }

    private val start = StarterBrushes.library()

    @Test
    fun `Startpinsel liegen in der Hauptbibliothek`() {
        assertEquals(listOf(BrushShelf(BrushShelf.MAIN, BrushShelf.MAIN_NAME)), start.shelves)
        assertEquals(start.sets, start.setsOf())
        assertEquals(BrushShelf.MAIN, start.shelfOf("start-hb-bleistift")?.id)
    }

    @Test
    fun `neue Bibliothek mit eigenem Set, Sets und Import landen in der geoeffneten`() {
        val (lib, id) = start.addShelf("Meine", "Erstes Set", ids("n"))!!
        assertEquals(id, lib.currentShelf)
        assertEquals(listOf("Erstes Set"), lib.setsOf().map { it.name })
        assertNull(start.addShelf(".x", "Set"))

        val withSet = lib.addSet("Zweites", ids("s"))
        assertEquals(listOf("Zweites", "Erstes Set"), withSet.setsOf().map { it.name })
        assertEquals(start.sets.size, withSet.setsOf(BrushShelf.MAIN).size)

        val brush = start.brush("start-hb-bleistift")!!
        val (imported, setId) = withSet.importBrushes(null, listOf(brush), ids("i"))!!
        assertEquals(id, imported.set(setId)!!.library)
        assertTrue(imported.setsOf(BrushShelf.MAIN).none { it.name == BrushLibrary.IMPORTED_SET })

        assertSame(imported, imported.openShelf("unbekannt"))
        assertEquals(BrushShelf.MAIN, imported.openShelf(BrushShelf.MAIN).currentShelf)
    }

    @Test
    fun `Bibliothek umbenennen, duplizieren und loeschen`() {
        val renamed = start.renameShelf(BrushShelf.MAIN, "Haupt")
        assertEquals("Haupt", renamed.shelf(BrushShelf.MAIN)!!.name)
        assertSame(renamed, renamed.renameShelf(BrushShelf.MAIN, "/"))

        val marked = renamed.remember("start-hb-bleistift", BrushTool.Paint, ToolValues(0.3f, 0.5f, sizeMarks = listOf(0.3f)))
        val (copy, copyId) = marked.duplicateShelf(BrushShelf.MAIN, ids("d"))!!
        assertEquals(listOf("Haupt", "Haupt 2"), copy.shelves.map { it.name })
        assertEquals(start.sets.size, copy.setsOf(copyId).size)
        assertEquals(start.brushes.size * 2, copy.brushes.size)
        val copiedPencil = copy.setsOf(copyId).first().brushIds.first()
        assertEquals(start.brush("start-hb-bleistift")!!.name, copy.brush(copiedPencil)!!.name)
        assertEquals(listOf(0.3f), copy.values(copiedPencil, BrushTool.Paint).sizeMarks)

        assertFalse(start.canDeleteShelf(BrushShelf.MAIN), "die einzige Bibliothek bleibt")
        val opened = copy.openShelf(copyId)
        val deleted = opened.deleteShelf(copyId)
        assertEquals(listOf(BrushShelf.MAIN), deleted.shelves.map { it.id })
        assertEquals(BrushShelf.MAIN, deleted.currentShelf)
        assertEquals(start.brushes.size, deleted.brushes.size)
        BrushTool.entries.forEach { assertTrue(deleted.selectedBrush(it).id in deleted.brushes) }
    }

    @Test
    fun `Bibliothek nur mit allen Pinseln laesst sich nicht loeschen`() {
        val (lib, id) = start.addShelf("Leer", "Set", ids("n"))!!
        // Alle Pinsel in die neue Bibliothek verschieben: die Hauptbibliothek ist dann leer, die neue unlöschbar.
        val target = lib.setsOf(id).first().id
        val moved = lib.brushes.keys.fold(lib) { acc, b -> acc.move(b, target) }
        assertFalse(moved.canDeleteShelf(id))
        assertTrue(moved.canDeleteShelf(BrushShelf.MAIN))
    }

    @Test
    fun `Kopieren behaelt Namen und Marken, Original bleibt`() {
        val values = ToolValues(0.4f, 0.7f, opacityMarks = listOf(0.7f))
        val lib = start.remember("start-hb-bleistift", BrushTool.Erase, values)
        val target = lib.sets[3].id
        val (copied, id) = lib.copyTo("start-hb-bleistift", target, ids("c"))!!
        assertEquals("c-1", id)
        assertEquals(lib.brush("start-hb-bleistift")!!.name, copied.brush(id)!!.name)
        assertEquals(target, copied.findSet(id)!!.id)
        assertEquals(lib.sets[0].id, copied.findSet("start-hb-bleistift")!!.id)
        assertEquals(values, copied.values(id, BrushTool.Erase))
        assertNull(lib.copyTo("start-hb-bleistift", "fehlt"))
    }

    @Test
    fun `Set-Symbol gewaehlt oder erstes Emoji im Namen`() {
        assertEquals("🎨", BrushIcons.firstEmoji("Mal 🎨 Set ✏️"))
        assertEquals("✏️", BrushIcons.firstEmoji("✏️ Stifte"))
        assertEquals("👩‍🎨", BrushIcons.firstEmoji("x👩‍🎨y"))
        assertEquals("👍🏽", BrushIcons.firstEmoji("👍🏽"))
        assertNull(BrushIcons.firstEmoji("Kohle und Kreide"))

        val set = start.sets[0].id
        val named = start.renameSet(set, "🖌 Pinsel")
        assertEquals("🖌", named.set(set)!!.displayIcon)
        val chosen = named.setIcon(set, " ⭐ ")
        assertEquals("⭐", chosen.set(set)!!.displayIcon)
        assertSame(chosen, chosen.setIcon(set, "zu viel Text hier"))
        assertEquals("🖌", chosen.setIcon(set, null).set(set)!!.displayIcon)
    }

    @Test
    fun `Suche gruppiert nach Bibliothek und Sets, ohne Akzente`() {
        val (lib, id) = start.addShelf("Zweite", "Öle", ids("n"))!!
        val other = lib.setsOf(id).first().id
        val (withCopy, copyId) = lib.copyTo("start-hb-bleistift", other, ids("c"))!!
        val back = withCopy.openShelf(BrushShelf.MAIN)

        val result = back.search("  BLEISTIFT ")
        assertTrue("start-hb-bleistift" in result.here)
        assertTrue(result.here.none { it == copyId })
        assertEquals(listOf(id), result.elsewhere.map { it.first.id })
        assertEquals(listOf(copyId), result.elsewhere.single().second)

        val sets = back.search("ole")
        assertTrue(other in sets.sets, "„ole“ findet das Set „Öle“")
        assertTrue(back.search(" ").isEmpty)
        assertTrue(back.search("gibt es nicht").isEmpty)
    }

    @Test
    fun `alte Datei ohne Bibliotheken und unbekannte Bibliothek werden repariert`() {
        val dir = Files.createTempDirectory("shelf").toFile()
        val store = BrushLibraryStore(java.io.File(dir, "lib.json"))
        val (lib, id) = start.addShelf("Zweite", "Set", ids("n"))!!
        val iconed = lib.setIcon(lib.setsOf(id).first().id, "🌊")
        store.save(iconed)
        val loaded = store.load()
        assertEquals(iconed.shelves, loaded.shelves)
        assertEquals(id, loaded.currentShelf)
        assertEquals("🌊", loaded.setsOf(id).first().icon)

        // Ohne Angaben (Datei vor M2-BR-10): alles in der Hauptbibliothek; Standardwerte stehen nicht in der Datei.
        val plain = BrushLibraryStore.encode(start)
        assertFalse("\"library\"" in plain || "shelves" in plain)
        val broken = iconed.copy(shelves = iconed.shelves.take(1), currentShelf = id).repaired()
        assertEquals(BrushShelf.MAIN, broken.currentShelf)
        assertTrue(broken.sets.all { it.library == BrushShelf.MAIN })
        dir.deleteRecursively()
    }
}
