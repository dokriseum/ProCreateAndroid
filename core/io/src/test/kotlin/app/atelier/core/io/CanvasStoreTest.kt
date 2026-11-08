package app.atelier.core.io

import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CanvasStoreTest {

    @TempDir
    lateinit var root: File

    private val store by lazy { CanvasStore(root, "test") }

    /** 600 × 300: 3 × 2 Tiles. */
    private fun document(): Document = Document.create(DocumentId.random(), 600, 300, "Ebene 1")
        .addLayer("Ebene 2")
        .setBlendMode(LayerId(2), BlendMode.Multiply)
        .setOpacity(LayerId(2), 0.5f)
        .setLocked(LayerId(1), true)

    private fun blob(layer: Long, tile: Int, vararg bytes: Int) =
        TileBlob(LayerId(layer), tile, ByteArray(bytes.size) { bytes[it].toByte() })

    private val colors = CanvasColors(listOf(10f, 1f, 1f), listOf(0f, 0f, 1f), listOf(0xFFFF0000.toInt()))

    private fun tileFiles(doc: Document, layer: Long) =
        File(store.directory(doc.id), "layers/$layer/tiles").listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun `Speichern und Laden ergeben Dokument, Farben und Tiles`() {
        val doc = document()
        store.save(doc, "Skizze", colors, listOf(blob(1, 0, 1, 2), blob(2, 4, 3), blob(2, 5, 4, 5, 6)), now = 1000)
        val loaded = store.load(doc.id)
        assertEquals(doc, loaded.document)
        assertEquals("Skizze", loaded.name)
        assertEquals(colors, loaded.colors)
        assertEquals(1000, loaded.created)
        assertEquals(
            setOf(blob(1, 0, 1, 2), blob(2, 4, 3), blob(2, 5, 4, 5, 6)),
            loaded.tiles.toSet(),
        )
        assertEquals(listOf("1_1-1.lz4", "2_1-1.lz4"), tileFiles(doc, 2), "Tile 4 = (1, 1), Tile 5 = (2, 1)")
    }

    @Test
    fun `inkrementell, leere Tiles und entfernte Ebenen raeumen auf`() {
        val doc = document()
        store.save(doc, "", null, listOf(blob(1, 0, 1), blob(2, 1, 2), blob(2, 2, 3)), now = 1)
        // Nur Tile 1 von Ebene 2 ändert sich, Tile 2 wird leer.
        store.save(doc, "", null, listOf(blob(2, 1, 9), blob(2, 2)), now = 2)
        assertEquals(listOf("1_0-2.lz4"), tileFiles(doc, 2))
        assertEquals(listOf("0_0-1.lz4"), tileFiles(doc, 1), "unverändert bleibt die alte Datei")
        assertEquals(setOf(blob(1, 0, 1), blob(2, 1, 9)), store.load(doc.id).tiles.toSet())

        val without = doc.setLocked(LayerId(1), false).deleteLayer(LayerId(1))
        store.save(without, "", null, emptyList(), now = 3)
        assertFalse(File(store.directory(doc.id), "layers/1").exists())
        assertEquals(listOf(LayerId(2)), store.load(doc.id).document.layers.map { it.id })
        assertEquals(1, store.load(doc.id).created, "Erstellzeit bleibt")
    }

    @Test
    fun `Ebenen ohne gespeicherte Tiles muessen ganz uebergeben werden`() {
        val doc = document()
        assertEquals(listOf(LayerId(1), LayerId(2)), store.layersWithoutTiles(doc), "neue Leinwand")
        store.save(doc, "", null, emptyList(), now = 1)
        assertTrue(store.layersWithoutTiles(doc).isEmpty())
        val more = doc.addLayer("Ebene 3")
        assertEquals(listOf(LayerId(3)), store.layersWithoutTiles(more))
        // Auch ein frischer Store (nach Neustart) liest es aus der Datei.
        assertEquals(listOf(LayerId(3)), CanvasStore(root).layersWithoutTiles(more))
    }

    @Test
    fun `abgebrochenes Speichern hinterlaesst den alten Stand`() {
        val doc = document()
        store.save(doc, "alt", null, listOf(blob(1, 0, 1)), now = 1)
        val dir = store.directory(doc.id)
        // Abbruch nach dem Schreiben neuer Tiles, vor dem Manifest: halbe Datei und neue Tiles liegen herum.
        File(dir, "layers/1/tiles/0_0-2.lz4").writeBytes(byteArrayOf(7))
        File(dir, "manifest.json.neu").writeText("{ halb")
        val fresh = CanvasStore(root)
        assertEquals("alt", fresh.load(doc.id).name)
        assertEquals(listOf(blob(1, 0, 1)), fresh.load(doc.id).tiles)
        fresh.save(doc, "neu", null, emptyList(), now = 2)
        assertFalse(File(dir, "manifest.json.neu").exists())
        assertFalse(File(dir, "layers/1/tiles/0_0-2.lz4").exists(), "Waise entfernt")
    }

    @Test
    fun `Liste nach Aenderung, neuere Formate und Unlesbares`() {
        val a = document()
        val b = document()
        store.save(a, "A", null, emptyList(), now = 5)
        store.save(b, "B", null, emptyList(), now = 9)
        assertEquals(listOf("B", "A"), store.list().map { it.name })
        File(root, "kaputt").mkdirs()
        File(root, "kaputt/manifest.json").writeText("nein")
        assertEquals(2, store.list().size)

        val manifest = File(store.directory(a.id), CanvasStore.MANIFEST)
        manifest.writeText(manifest.readText().replace("\"version\": 1", "\"version\": 7"))
        assertThrows<CanvasLoadException> { CanvasStore(root).load(a.id) }
        manifest.writeText("{}")
        assertThrows<CanvasLoadException> { CanvasStore(root).load(a.id) }
    }
}
