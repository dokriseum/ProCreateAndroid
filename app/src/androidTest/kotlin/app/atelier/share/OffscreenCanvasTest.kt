package app.atelier.share

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Leinwand ohne Bildschirm (Spec 01 §3, §5): Import ins Speicherformat und Export daraus. */
@RunWith(AndroidJUnit4::class)
class OffscreenCanvasTest {

    @Test
    fun pixelHineinTilesHeraus_undWiederAlsPng() = runBlocking {
        val doc = Document.create(DocumentId.random(), 300, 200, "Ebene 1")
        val red = ByteArray(300 * 200 * 4) { i -> if (i % 4 == 0 || i % 4 == 3) 0xFF.toByte() else 0 }
        val saved = OffscreenCanvas.compose(doc, listOf(doc.activeLayerId to red), 128)
        assertNotNull("Tiles aus dem Kern", saved)
        assertNotNull("Vorschaubild", saved!!.thumbnail)
        val png = OffscreenCanvas.export(doc, saved.tiles, ExportOptions(ExportFormat.Png), 132, "Hintergrund")
        assertNotNull("PNG", png)
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png!!.size)
        assertEquals(300, bitmap.width)
        assertEquals(0xFFFF0000.toInt(), bitmap.getPixel(150, 100))
    }
}
