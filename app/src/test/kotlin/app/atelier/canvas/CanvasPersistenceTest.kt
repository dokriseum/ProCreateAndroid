package app.atelier.canvas

import app.atelier.color.ColorState
import app.atelier.color.Hsb
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import app.atelier.core.io.CanvasStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CanvasPersistenceTest {

    @TempDir
    lateinit var root: File

    private val exports = mutableListOf<List<LayerId>>()
    private var reply: List<TileBlob>? = emptyList()
    private val store by lazy { CanvasStore(root) }
    private val persistence by lazy {
        CanvasPersistence(store, { full -> exports += full; reply?.let { SaveData(it, byteArrayOf(9)) } }, Dispatchers.Unconfined, clock = { 42 })
    }
    private val doc = Document.create(DocumentId.random(), 512, 512, "Ebene 1")
    private val colors = ColorState(primary = Hsb(200f, 0.5f, 0.7f)).used(0xFF00FF00.toInt())

    @Test
    fun `erstes Speichern uebergibt alle Ebenen, danach nur Aenderungen`() = runBlocking {
        persistence.markChanged()
        reply = listOf(TileBlob(LayerId(1), 0, byteArrayOf(1, 2)))
        assertTrue(persistence.save(CanvasSnapshot(doc, "Test", colors)))
        assertFalse(persistence.dirty)
        assertEquals(listOf(listOf(LayerId(1))), exports)

        assertTrue(persistence.save(CanvasSnapshot(doc, "Test", colors)), "ohne Änderung nichts zu tun")
        assertEquals(1, exports.size)

        persistence.markChanged()
        reply = emptyList()
        persistence.save(CanvasSnapshot(doc.addLayer("Ebene 2"), "Test", colors))
        assertEquals(listOf(LayerId(2)), exports.last(), "nur die neue Ebene ganz")

        val loaded = store.load(doc.id)
        assertEquals(colors, loaded.colors!!.toColorState())
        assertEquals(listOf(TileBlob(LayerId(1), 0, byteArrayOf(1, 2))), loaded.tiles)
        assertTrue(store.thumbnailFile(doc.id).readBytes().contentEquals(byteArrayOf(9)), "Vorschaubild geschrieben")
    }

    @Test
    fun `fehlgeschlagenes Exportieren laesst die Aenderung vorgemerkt`() = runBlocking {
        persistence.markChanged()
        reply = null
        assertFalse(persistence.save(CanvasSnapshot(doc, "", colors)))
        assertTrue(persistence.dirty)
        reply = emptyList()
        assertTrue(persistence.save(CanvasSnapshot(doc, "", colors)))
        assertFalse(persistence.dirty)
    }

    @Test
    fun `nach einem Schreibfehler wird alles neu uebergeben`() = runBlocking {
        persistence.markChanged()
        persistence.save(CanvasSnapshot(doc, "", colors))
        // Leinwandordner durch eine Datei blockieren: Schreiben scheitert.
        store.directory(doc.id).deleteRecursively()
        store.directory(doc.id).writeText("blockiert")
        persistence.markChanged()
        assertFalse(persistence.save(CanvasSnapshot(doc, "", colors)))
        store.directory(doc.id).delete()
        assertTrue(persistence.save(CanvasSnapshot(doc, "", colors)))
        assertEquals(listOf(LayerId(1)), exports.last(), "alle Ebenen, obwohl die Datei sie kannte")
    }

    @Test
    fun `volles Geraet wird einmal gemeldet und erst nach einem Erfolg wieder`() = runBlocking {
        var full = false
        val filling = CanvasStore(root, beforeStep = { if (full) throw java.io.IOException("write failed: ENOSPC (No space left on device)") })
        val p = CanvasPersistence(filling, { SaveData(emptyList()) }, Dispatchers.Unconfined)
        suspend fun save(): Boolean {
            p.markChanged()
            return p.save(CanvasSnapshot(doc, "", colors))
        }
        assertTrue(save())
        assertEquals(null, p.takeProblem())
        full = true
        assertFalse(save())
        assertEquals(SaveProblem.DeviceFull, p.takeProblem())
        assertFalse(save())
        assertEquals(null, p.takeProblem(), "nicht noch einmal")
        assertEquals(SaveProblem.DeviceFull, p.problem)
        assertTrue(p.dirty)
        full = false
        assertTrue(save())
        assertEquals(null, p.problem)
        full = true
        assertFalse(save())
        assertEquals(SaveProblem.DeviceFull, p.takeProblem())
    }

    @Test
    fun `erste Aenderung nach dem Oeffnen behaelt den vorgefundenen Stand, spaetere nicht`() = runBlocking {
        fun tile(v: Int) = listOf(TileBlob(LayerId(1), 0, byteArrayOf(v.toByte())))
        store.save(doc, "", null, tile(1), now = 1)
        val p = CanvasPersistence(store, { SaveData(reply!!) }, Dispatchers.Unconfined, keepOpened = true)
        reply = emptyList()
        assertTrue(p.save(CanvasSnapshot(doc, "", colors), force = true))
        assertEquals(null, store.previousState(doc.id), "nur angesehen")
        for (v in 2..3) {
            p.markChanged()
            reply = tile(v)
            assertTrue(p.save(CanvasSnapshot(doc, "", colors)))
        }
        store.restorePrevious(doc.id, now = 9)
        assertEquals(tile(1), store.load(doc.id).tiles)
        // Vor dem Glätten: der zuletzt gespeicherte Stand.
        store.restorePrevious(doc.id, now = 10)
        p.keepLastSaved()
        p.markChanged()
        reply = tile(4)
        assertTrue(p.save(CanvasSnapshot(doc, "", colors)))
        store.restorePrevious(doc.id, now = 11)
        assertEquals(tile(3), store.load(doc.id).tiles)
    }

    @Test
    fun `Farben ueberstehen den Weg durch die Datei, Unsinn wird begrenzt`() {
        assertEquals(colors, colors.toCanvasColors().toColorState())
        val broken = app.atelier.core.io.CanvasColors(listOf(400f, 2f), listOf(), List(20) { it })
        val state = broken.toColorState()
        assertEquals(ColorState().primary, state.primary)
        assertEquals(10, state.history.size)
    }
}
