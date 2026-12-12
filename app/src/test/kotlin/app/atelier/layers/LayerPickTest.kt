package app.atelier.layers

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LayerPickTest {

    /** Ebene 1 links, 2 rechts, 3 überall; Gruppe 4 enthält 3. */
    private val doc = Document.create(DocumentId.random(), 100, 100, "Ebene 1").addLayer("Ebene 2").addLayer("Ebene 3")
        .groupLayers(listOf(LayerId(3)), "G")

    private val alpha: (LayerId, Float, Float) -> Int? = { id, u, _ ->
        when (id.value) {
            1L -> if (u < 0.5f) 255 else 0
            2L -> if (u >= 0.5f) 200 else 0
            3L -> 20
            else -> null
        }
    }

    @Test
    fun `oberste zuerst, nur mit Deckung`() {
        assertEquals(listOf(LayerId(3), LayerId(1)), LayerHitTest.layersAt(doc, 0.2f, 0.5f, alpha))
        assertEquals(listOf(LayerId(3), LayerId(2)), LayerHitTest.layersAt(doc, 0.8f, 0.5f, alpha))
        assertEquals(emptyList<LayerId>(), LayerHitTest.layersAt(doc, 1.2f, 0.5f, alpha), "außerhalb der Leinwand")
    }

    @Test
    fun `ausgeblendete, durch Solo verborgene und schwache Ebenen zaehlen nicht`() {
        assertEquals(listOf(LayerId(1)), LayerHitTest.layersAt(doc.setVisible(LayerId(4), false), 0.2f, 0.5f, alpha))
        assertEquals(listOf(LayerId(2)), LayerHitTest.layersAt(doc.setSolo(LayerId(2)), 0.8f, 0.5f, alpha))
        val faint: (LayerId, Float, Float) -> Int? = { id, _, _ -> if (id.value == 1L) LayerHitTest.ALPHA_THRESHOLD - 1 else null }
        assertEquals(emptyList<LayerId>(), LayerHitTest.layersAt(doc, 0.2f, 0.5f, faint))
    }

    @Test
    fun `Mitnehmen schreibt Pixel und Verwerfen raeumt auf`(@TempDir dir: File) {
        val source = DocumentId.random()
        val pixels = listOf("A" to ByteArray(8) { it.toByte() }, "B" to ByteArray(8))
        val load = LayerCarry.write(File(dir, "carry"), source, 2, 1, 132, pixels)
        assertEquals(listOf("A", "B"), load.items.map { it.name })
        assertEquals(source, load.source)
        LayerCarry.publish(load)
        assertEquals(load, LayerCarry.current)
        assertEquals(7, LayerCarry.read(load, load.items[0])!![7].toInt())
        // Neue Ladung ersetzt die alte samt Dateien.
        val next = LayerCarry.write(File(dir, "carry"), source, 1, 1, 132, listOf("C" to ByteArray(4)))
        LayerCarry.publish(next)
        assertNull(LayerCarry.read(load, load.items[1]), "alte Datei ist weg")
        LayerCarry.clear()
        assertNull(LayerCarry.current)
        assertNull(LayerCarry.read(next, next.items[0]))
    }
}
