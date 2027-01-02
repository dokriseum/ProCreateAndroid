package app.atelier.share

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.Document
import app.atelier.core.document.FilterContent
import app.atelier.core.io.formats.PsdCodec
import app.atelier.core.document.DocumentId
import app.atelier.core.document.Paper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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

    /** Papier (Spec 13 §3.2): unter dem Bild sichtbar, im Export abschaltbar, Farbe deckt es zu. */
    @Test
    fun papierKommtMitOderNicht() = runBlocking {
        val doc = Document.create(DocumentId.random(), 300, 200, "Ebene 1").setPaper(Paper("raster", visibility = 1f))
        // Obere Hälfte rot, untere leer.
        val half = ByteArray(300 * 200 * 4) { i -> if (i < 300 * 100 * 4 && (i % 4 == 0 || i % 4 == 3)) 0xFF.toByte() else 0 }
        val saved = OffscreenCanvas.compose(doc, listOf(doc.activeLayerId to half), 128)!!
        suspend fun shades(paper: Boolean, y: Int): Set<Int> {
            val png = OffscreenCanvas.export(doc, saved.tiles, ExportOptions(ExportFormat.Png, paper = paper), 132, "Hintergrund")!!
            val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
            return (0 until 300).map { bitmap.getPixel(it, y) }.toSet()
        }
        assertTrue("Struktur sichtbar", shades(true, 150).size > 1)
        assertEquals(setOf(0xFFFFFFFF.toInt()), shades(false, 150))
        assertEquals("Farbe deckt", setOf(0xFFFF0000.toInt()), shades(true, 50))
    }

    /** Filterebenen (Spec 13 §5.2): im Bild wie in der PSD eingerechnet, das Original bleibt ausgeblendet erhalten. */
    @Test
    fun filterebeneStecktInBildUndPsd() = runBlocking {
        val invert = FilterContent.of(AdjustmentKind.Curves, mapOf("master" to listOf(0f, 1f, 1f, 0f)))
        val doc = Document.create(DocumentId.random(), 300, 200, "Ebene 1").addFilterLayer(invert, "Kurven")
        val red = ByteArray(300 * 200 * 4) { i -> if (i % 4 == 0 || i % 4 == 3) 0xFF.toByte() else 0 }
        val saved = OffscreenCanvas.compose(doc, listOf(doc.layers.first().id to red), 128)!!
        val png = OffscreenCanvas.export(doc, saved.tiles, ExportOptions(ExportFormat.Png), 132, "Hintergrund")!!
        assertEquals(0xFF00FFFF.toInt(), BitmapFactory.decodeByteArray(png, 0, png.size).getPixel(150, 100))
        val psd = PsdCodec.read(OffscreenCanvas.export(doc, saved.tiles, ExportOptions(ExportFormat.Psd), 132, "Hintergrund")!!)
        assertEquals(listOf("Hintergrund", "Ebene 1", "Kurven"), psd.layers.map { it.name })
        assertEquals(listOf(true, false, true), psd.layers.map { it.visible })
        fun pixel(layer: Int) = psd.layers[layer].pixels!!.copyOfRange(0, 4).map { it.toInt() and 0xFF }
        assertEquals(listOf(255, 0, 0, 255), pixel(1))
        assertEquals(listOf(0, 255, 255, 255), pixel(2))
    }
}
