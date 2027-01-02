package app.atelier.layers

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Bild einer eingeklappten Gruppe (Spec 13 §5.1) aus 4 × 1 Pixel großen Vorschaubildern. */
@RunWith(AndroidJUnit4::class)
class GroupPreviewTest {
    private val images = mutableMapOf<LayerId, Bitmap>()

    private fun image(id: Long, vararg colors: Int) {
        images[LayerId(id)] = createBitmap(4, 1).apply { setPixels(colors, 0, 4, 0, 0, 4, 1) }
    }

    /** Ebenen 1 (außerhalb), 2 und 3 in der Gruppe 4. */
    private val document = Document.create(DocumentId.random(), 400, 100, "1").addLayer("2").addLayer("3")
        .groupLayers(listOf(LayerId(2), LayerId(3)), "Gruppe")

    private fun pixels(doc: Document): List<String> {
        val image = GroupPreview.compose(doc, LayerId(4), images::get)!!
        return (0 until 4).map { String.format("%08x", image.getPixel(it, 0)) }
    }

    private val red = "ffff0000"
    private val blue = "ff0000ff"
    private val none = "00000000"

    @Test
    fun nurDerInhaltDerGruppeObenLiegtOben() {
        assertNull(GroupPreview.compose(document, LayerId(4), images::get))
        image(1, Color.GREEN, Color.GREEN, Color.GREEN, Color.GREEN)
        assertNull("nur außerhalb", GroupPreview.compose(document, LayerId(4), images::get))
        image(2, Color.RED, Color.RED, 0, 0)
        image(3, 0, Color.BLUE, Color.BLUE, 0)
        assertEquals(listOf(red, blue, blue, none), pixels(document))
        assertEquals("ausgeblendet", listOf(red, red, none, none), pixels(document.setVisible(LayerId(3), false)))
        assertEquals("beschnitten", listOf(red, blue, none, none), pixels(document.setClipping(LayerId(3), true)))
        val hiddenBase = document.setClipping(LayerId(3), true).setVisible(LayerId(2), false)
        assertEquals("Basis ausgeblendet", listOf(none, none, none, none), pixels(hiddenBase))
        assertEquals("ohne Basis", listOf(red, red, none, none), pixels(document.setClipping(LayerId(2), true).setVisible(LayerId(3), false)))
    }

    @Test
    fun maskeDeckkraftUndFuellmethodeWirken() {
        image(2, Color.RED, Color.RED, Color.RED, Color.RED)
        image(3, Color.BLUE, Color.BLUE, Color.BLUE, 0)
        // Maske an Ebene 3: schwarz verbirgt, weiß und unbemalt zeigen.
        image(5, Color.BLACK, Color.WHITE, 0, 0)
        val masked = document.addMask(LayerId(3))
        assertEquals(listOf(red, blue, blue, red), pixels(masked))
        assertEquals(listOf(blue, blue, blue, red), pixels(masked.setMaskVisible(LayerId(3), false)))
        assertEquals("Multiplizieren", "ff000000", pixels(document.setBlendMode(LayerId(3), BlendMode.Multiply))[0])
        val half = Color.valueOf(GroupPreview.compose(document.setOpacity(LayerId(3), 0.5f), LayerId(4), images::get)!!.getPixel(0, 0))
        assertEquals(0.5f, half.red(), 0.01f)
        assertEquals(0.5f, half.blue(), 0.01f)
    }
}
