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
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Galerie-Operationen des Stores (Spec 01). */
class CanvasStoreGalleryTest {

    @TempDir
    lateinit var root: File

    private val store by lazy { CanvasStore(root) }
    private fun doc(w: Int = 600, h: Int = 300) = Document.create(DocumentId.random(), w, h, "Ebene 1")

    @Test
    fun `Anlegen mit DPI, Speichern behaelt sie, Liste zeigt Masse und Vorschaubild`() {
        val d = doc()
        store.create(d, "", dpi = 300, now = 5)
        var info = store.list().single()
        assertEquals(600, info.width)
        assertEquals(300, info.height)
        assertEquals(300, info.dpi)
        assertNull(info.thumbnail)
        store.save(d, "", null, emptyList(), now = 6, thumbnail = byteArrayOf(1, 2, 3))
        info = store.list().single()
        assertEquals(300, info.dpi, "Speichern behält die DPI")
        assertArrayEquals(byteArrayOf(1, 2, 3), info.thumbnail!!.readBytes())
        store.save(d, "", null, emptyList(), now = 7)
        assertArrayEquals(byteArrayOf(1, 2, 3), store.thumbnailFile(d.id).readBytes(), "ohne neues bleibt das alte")
    }

    @Test
    fun `Umbenennen aendert nur den Namen`() {
        val d = doc()
        store.save(d, "Alt", null, listOf(TileBlob(LayerId(1), 0, byteArrayOf(5))), now = 10)
        store.rename(d.id, "Neu")
        val loaded = store.load(d.id)
        assertEquals("Neu", loaded.name)
        assertEquals(listOf(TileBlob(LayerId(1), 0, byteArrayOf(5))), loaded.tiles)
        assertEquals(10, store.list().single().modified)
    }

    @Test
    fun `Duplizieren ergibt eine unabhaengige Kopie`() {
        val d = doc()
        store.save(d, "Original", null, listOf(TileBlob(LayerId(1), 1, byteArrayOf(7))), now = 1, thumbnail = byteArrayOf(9))
        val copyId = DocumentId.random()
        store.duplicate(d.id, copyId, "Original Kopie", now = 50)
        val copy = store.load(copyId)
        assertEquals(copyId, copy.document.id)
        assertEquals("Original Kopie", copy.name)
        assertEquals(50, copy.created)
        assertEquals(listOf(TileBlob(LayerId(1), 1, byteArrayOf(7))), copy.tiles)
        assertArrayEquals(byteArrayOf(9), store.thumbnailFile(copyId).readBytes())
        assertEquals(listOf("Original Kopie", "Original"), store.list().map { it.name })

        // Änderungen an der Kopie lassen das Original unberührt.
        store.save(copy.document, "Original Kopie", null, listOf(TileBlob(LayerId(1), 1, byteArrayOf()))  , now = 60)
        assertTrue(store.load(copyId).tiles.isEmpty())
        assertEquals(1, store.load(d.id).tiles.size)
        store.delete(copyId)
        assertFalse(store.directory(copyId).exists())
        assertEquals(1, store.list().size)
    }

    @Test
    fun `halbe Kopien erscheinen nicht und werden aufgeraeumt`() {
        val d = doc()
        store.save(d, "A", null, emptyList(), now = 1)
        // Abgebrochenes Duplizieren: Ordner mit Endung, darin schon ein Manifest der Kopie.
        val half = File(root, DocumentId.random().value + ".neu")
        store.directory(d.id).copyRecursively(half)
        assertEquals(1, store.list().size)
        store.cleanUp()
        assertFalse(half.exists())
    }
}
