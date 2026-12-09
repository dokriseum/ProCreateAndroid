package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LayeredDocumentTest {

    private val px = ByteArray(4 * 4 * 4)

    @Test
    fun `Dokument mit Gruppen, Masken und festen Ids`() {
        val image = LayeredImage(
            4, 4,
            listOf(
                ImageLayer("A", px, clipping = true),          // unterste: Clipping ohne Basis entfällt
                ImageLayer("", px, parent = 3, mask = ByteArray(16)),
                ImageLayer("C", px, parent = 3, clipping = true, blendMode = BlendMode.Overlay),
                ImageLayer("G", null, group = true, passThrough = true, visible = false),
                ImageLayer("D", px, mask = ByteArray(16), maskVisible = false),
            ),
        )
        val doc = LayeredDocument.toDocument(image, DocumentId.random()) { "Ebene $it" }
        assertEquals(5, doc.layers.size)
        assertFalse(doc.layers[0].clipping)
        assertEquals("Ebene 2", doc.layers[1].name)
        assertEquals(LayerId(4), doc.layers[1].parentId)
        assertTrue(doc.layers[2].clipping)
        assertEquals(BlendMode.Overlay, doc.layers[2].blendMode)
        assertTrue(doc.layers[3].isGroup)
        assertFalse(doc.layers[3].visible)
        assertEquals(LayerId(5), doc.activeLayerId)
        assertEquals(LayerId(6), doc.layers[1].mask?.id)
        assertEquals(LayerId(7), doc.layers[4].mask?.id)
        assertFalse(doc.layers[4].mask!!.visible)
        assertEquals(8L, doc.nextLayerId)

        val targets = LayeredDocument.targets(image)
        assertEquals(listOf(0, 1, 2, 4), targets.map { it.index })
        assertEquals(LayerId(6), targets[1].mask)
        assertNull(targets[0].mask)
    }

    @Test
    fun `Maske hin und zurueck wie im Kern`() {
        val mask = byteArrayOf(0, 100, 255.toByte())
        assertEquals(mask.toList(), LayeredDocument.maskValues(LayeredDocument.maskPixels(mask)).toList())
        // leere (transparente) Maske ist sichtbar
        assertEquals(255, LayeredDocument.maskValues(ByteArray(4))[0].toInt() and 0xFF)
    }
}
