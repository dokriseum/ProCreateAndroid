package app.atelier.core.io

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/** Datensicherheit (Spec 13 §1.2): früherer Stand, volles Gerät, Abbruch an jeder Stelle, Galerie prüfen. */
class CanvasStoreSafetyTest {

    @TempDir
    lateinit var root: File

    /** Abbruch des Prozesses: anders als bei einem Schreibfehler räumt danach niemand auf. */
    private class Killed : Error()

    private val doc = Document.create(DocumentId.random(), 600, 600, "Ebene 1").addLayer("Ebene 2")
    private val store by lazy { CanvasStore(root) }

    private fun tile(layer: Long, index: Int, value: Int) = TileBlob(
        LayerId(layer), index,
        ByteArray(20) { value.toByte() }.also { b ->
            "ATT1".toByteArray().copyInto(b)
            val w = if (index % 3 == 2) 88 else 256
            val h = if (index / 3 == 2) 88 else 256
            b[4] = w.toByte(); b[5] = (w shr 8).toByte(); b[6] = h.toByte(); b[7] = (h shr 8).toByte()
            for (i in 8..11) b[i] = 0
        },
    )

    private val first = listOf(tile(1, 0, 1), tile(1, 1, 2), tile(2, 4, 3))
    private val change = listOf(tile(1, 1, 9), TileBlob(LayerId(2), 4, ByteArray(0)))
    private val second = setOf(tile(1, 0, 1), tile(1, 1, 9))

    private fun tiles(s: CanvasStore = CanvasStore(root)) = s.load(doc.id).tiles.toSet()
    private fun files() = store.directory(doc.id).walkTopDown().filter { it.name.endsWith(".lz4") }.map { it.name }.sorted().toList()
    private fun leftovers() = store.directory(doc.id).walkTopDown().filter { it.name.endsWith(".neu") }.toList()

    private fun seed() {
        root.listFiles()!!.forEach { it.deleteRecursively() }
        CanvasStore(root).save(doc, "Bild", null, first, now = 1, thumbnail = byteArrayOf(1))
    }

    @Test
    fun `frueherer Stand teilt unveraenderte Tiles und laesst sich zurueckholen und wieder tauschen`() {
        seed()
        assertNull(store.previousState(doc.id))
        assertTrue(store.save(doc, "Bild", null, change, now = 2, thumbnail = byteArrayOf(2), keepPrevious = true))
        assertEquals(listOf("0_0-1.lz4", "1_0-1.lz4", "1_0-2.lz4", "1_1-1.lz4"), files(), "nur das Geänderte doppelt")
        assertTrue(store.list().single().hasPrevious)
        assertEquals(1, store.previousState(doc.id)!!.modified)
        assertArrayEquals(byteArrayOf(1), store.previousState(doc.id)!!.thumbnail!!.readBytes())
        assertEquals(second, tiles())

        store.rename(doc.id, "Neuer Name")
        store.restorePrevious(doc.id, now = 3)
        assertEquals(first.toSet(), tiles())
        assertEquals("Neuer Name", store.list().single().name)
        assertArrayEquals(byteArrayOf(1), store.thumbnailFile(doc.id).readBytes())
        assertEquals(2, store.previousState(doc.id)!!.modified)

        store.restorePrevious(doc.id, now = 4)
        assertEquals(second, tiles())
        // Danach weitermalen darf keine Datei des früheren Stands überschreiben.
        store.save(doc, "", null, listOf(tile(1, 1, 7)), now = 5)
        store.restorePrevious(doc.id, now = 6)
        assertEquals(first.toSet(), tiles())
    }

    @Test
    fun `ohne Aenderung am Bild und nach leerem Stand bleibt der fruehere`() {
        seed()
        val colors = CanvasColors(listOf(1f, 1f, 1f), listOf(0f, 0f, 1f), emptyList())
        assertFalse(store.save(doc, "", colors, emptyList(), now = 2, keepPrevious = true), "nur Farben: später noch einmal")
        assertNull(store.previousState(doc.id))
        val empty = first.map { TileBlob(it.layer, it.tile, ByteArray(0)) }
        assertTrue(store.save(doc, "", null, empty, now = 3, keepPrevious = true))
        assertTrue(store.save(doc, "", null, change, now = 4, keepPrevious = true))
        assertEquals(1, store.previousState(doc.id)!!.modified.toInt().coerceAtMost(1))
        store.restorePrevious(doc.id, now = 5)
        assertEquals(first.toSet(), tiles(), "der leere Stand hat den guten nicht ersetzt")
    }

    @Test
    fun `Zuschneiden bewahrt Groesse und Auswahlen des frueheren Stands`() {
        seed()
        store.saveSelections(doc.id, listOf(ByteArray(600 * 600) { 1 }))
        val small = doc.copy(width = 256, height = 256)
        store.save(small, "", null, listOf(tile(1, 0, 5)), now = 2, replaceAll = true, keepPrevious = true)
        assertTrue(store.loadSelections(doc.id, 256 * 256).isEmpty())
        store.restorePrevious(doc.id, now = 3)
        val back = store.load(doc.id)
        assertEquals(600, back.document.width)
        assertEquals(first.toSet(), back.tiles.toSet())
        assertEquals(1, store.loadSelections(doc.id, 600 * 600).size)
        assertNull(store.list().single().thumbnail?.takeIf { it.readBytes().contentEquals(byteArrayOf(2)) })
    }

    /** Lässt [action] bei jedem Schritt einmal scheitern, bis sie durchläuft; [check] bekommt, ob sie gelang. */
    private fun failEverywhere(error: () -> Throwable, action: (CanvasStore) -> Unit, prepare: () -> Unit, check: (Int, Boolean) -> Unit) {
        var at = 0
        while (true) {
            prepare()
            var step = 0
            val failing = CanvasStore(root, beforeStep = { if (step++ == at) throw error() })
            val done = try {
                action(failing)
                true
            } catch (e: IOException) {
                false
            } catch (e: Killed) {
                false
            }
            check(at, done)
            if (step <= at) break
            at++
        }
        assertTrue(at > 5, "nur $at Stellen geprüft")
    }

    private val saves = listOf<(CanvasStore) -> Unit>(
        { it.save(doc, "", null, change, now = 3, thumbnail = byteArrayOf(3), keepPrevious = true) },
        { it.save(doc, "", null, second.toList(), now = 3, thumbnail = byteArrayOf(3), replaceAll = true, keepPrevious = true) },
    )

    @Test
    fun `volles Geraet an jeder Stelle des Speicherns laesst genau einen vollstaendigen Stand`() {
        for (save in saves) {
            failEverywhere({ IOException("ENOSPC") }, save, ::seed) { at, done ->
                val now = tiles()
                assertTrue(now == first.toSet() || now == second, "Stelle $at: $now")
                if (!done && now == first.toSet()) {
                    assertEquals(3, files().size, "Stelle $at: Reste ${files()}")
                }
                assertTrue(leftovers().isEmpty(), "Stelle $at: ${leftovers()}")
                // Mit wieder freiem Platz gelingt derselbe Aufruf.
                save(CanvasStore(root))
                assertEquals(second, tiles(), "Stelle $at")
            }
        }
    }

    @Test
    fun `Abbruch an jeder Stelle des Speicherns laesst einen vollstaendigen Stand`() {
        for (save in saves) {
            failEverywhere(::Killed, save, ::seed) { at, _ ->
                val now = tiles()
                assertTrue(now == first.toSet() || now == second, "Stelle $at: $now")
                save(CanvasStore(root))
                assertEquals(second, tiles(), "Stelle $at")
                assertTrue(leftovers().isEmpty(), "Stelle $at: ${leftovers()}")
            }
        }
    }

    @Test
    fun `Abbruch beim Wiederherstellen verliert keinen der beiden Staende`() {
        val prepare = {
            seed()
            CanvasStore(root).save(doc, "", null, change, now = 2, keepPrevious = true)
            Unit
        }
        for (error in listOf<() -> Throwable>(::Killed, { IOException("ENOSPC") })) {
            failEverywhere(error, { it.restorePrevious(doc.id, now = 3) }, prepare) { at, _ ->
                val fresh = CanvasStore(root)
                val now = tiles(fresh)
                fresh.restorePrevious(doc.id, now = 4)
                assertEquals(setOf(first.toSet(), second), setOf(now, tiles()), "Stelle $at")
            }
        }
    }

    @Test
    fun `zwei Stores sehen die Aenderungen des anderen`() {
        // Galerie und Leinwand haben je einen eigenen; ein veraltetes Manifest würde beim Umbenennen den Inhalt ersetzen.
        val gallery = CanvasStore(root)
        gallery.create(doc, "", dpi = 132, now = 1)
        CanvasStore(root).save(doc, "", null, first, now = 2)
        gallery.rename(doc.id, "Umbenannt")
        assertEquals(first.toSet(), tiles())
    }

    @Test
    fun `vollstaendig uebergebene Ebenen verlieren fehlende Tiles`() {
        seed()
        store.save(doc, "", null, listOf(tile(1, 0, 1)), now = 2, completeLayers = listOf(LayerId(1)))
        assertEquals(setOf(tile(1, 0, 1), tile(2, 4, 3)), tiles())
    }

    @Test
    fun `Duplizieren nimmt den frueheren Stand nicht mit`() {
        seed()
        store.save(doc, "", null, change, now = 2, keepPrevious = true)
        val copy = DocumentId.random()
        store.duplicate(doc.id, copy, "Kopie", now = 3)
        assertNull(store.previousState(copy))
        assertEquals(second, store.load(copy).tiles.toSet())
        assertEquals(2, store.directory(copy).walkTopDown().count { it.name.endsWith(".lz4") })
    }

    @Test
    fun `Galerie pruefen nimmt den frueheren Stand oder baut aus Tiles neu`() {
        seed()
        store.save(doc, "Bild", null, change, now = 2, keepPrevious = true)
        val manifest = File(store.directory(doc.id), CanvasStore.MANIFEST)
        assertEquals(GalleryCheck(1, 0, 0), store.checkAll(now = 9) { "E$it" })

        manifest.writeText("{ kaputt")
        assertThrows<CanvasLoadException> { CanvasStore(root).load(doc.id) }
        assertEquals(GalleryCheck(1, 1, 0), CanvasStore(root).checkAll(now = 9) { "E$it" })
        assertEquals(first.toSet(), tiles())
        assertEquals("{ kaputt", File(store.directory(doc.id), CanvasStore.BROKEN).readText())

        CanvasStore(root).restorePrevious(doc.id, now = 9)
        assertTrue(tile(1, 1, 9) in tiles(), "das neuere Tile ist nicht verloren")

        manifest.delete()
        File(store.directory(doc.id), CanvasStore.PREVIOUS).delete()
        assertEquals(GalleryCheck(1, 1, 0), CanvasStore(root).checkAll(now = 9) { "E$it" })
        val rebuilt = CanvasStore(root).load(doc.id)
        assertEquals(listOf("E1", "E2"), rebuilt.document.layers.map { it.name })
        assertEquals(512 to 512, rebuilt.document.width to rebuilt.document.height, "bis zum äußersten Tile")
        // Mit 2 statt 3 Spalten hat das Tile 1_1 den Index 3.
        assertEquals(setOf(tile(1, 0, 1), tile(1, 1, 9), tile(2, 3, 3)), rebuilt.tiles.toSet())
        CanvasStore(root).save(rebuilt.document, "", null, listOf(tile(1, 0, 8)), now = 10)
        assertTrue(tile(1, 0, 8) in tiles())
    }

    @Test
    fun `Galerie pruefen laesst Fremdes und Neueres in Ruhe`() {
        seed()
        val dir = store.directory(doc.id)
        val manifest = File(dir, CanvasStore.MANIFEST)
        val newer = manifest.readText().replace("\"version\": 2", "\"version\": 99")
        assertTrue("99" in newer)
        manifest.writeText(newer)
        assertEquals(GalleryCheck(1, 0, 0), CanvasStore(root).checkAll(now = 9) { "" })
        assertEquals(newer, manifest.readText())
        manifest.writeText("x")
        File(dir, "layers").deleteRecursively()
        assertEquals(GalleryCheck(1, 0, 1), CanvasStore(root).checkAll(now = 9) { "" })
        assertEquals("x", manifest.readText())
        assertEquals(GalleryCheck(0, 0, 0), CanvasStore(root).checkAll(now = 9, except = setOf(doc.id)) { "" })
    }
}
