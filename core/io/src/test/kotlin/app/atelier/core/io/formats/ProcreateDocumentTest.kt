package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** `.procreate` lesen (Spec 09 §2) an selbst gebauten Dateien. */
class ProcreateDocumentTest {

    private val w = 100
    private val h = 70
    private val tile = 64

    /** Unterste Ebene: rötlicher Verlauf links; deckend. */
    private val bottom = image { x, y -> if (x < 60) intArrayOf(200, x * 3, y * 3, 255) else intArrayOf(0, 0, 0, 0) }

    /** Obere Ebene: halbdurchsichtiges Blau oben links (premultiplied), überlappt die untere. */
    private val top = image { x, y -> if (x in 10..49 && y in 5..29) intArrayOf(0, 0, 100, 128) else intArrayOf(0, 0, 0, 0) }

    private fun image(f: (Int, Int) -> IntArray) = ByteArray(w * h * 4).also { px ->
        for (y in 0 until h) for (x in 0 until w) f(x, y).forEachIndexed { c, v -> px[(y * w + x) * 4 + c] = v.toByte() }
    }

    /** Kacheln einer Ebene (Bild vor der Drehung) nach der Anordnung; leere Kacheln fehlen wie im Original. */
    private fun tiles(uuid: String, canvas: ByteArray, bottomRows: Boolean, flipTiles: Boolean): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        val cols = (w + tile - 1) / tile
        val rows = (h + tile - 1) / tile
        for (row in 0 until rows) for (col in 0 until cols) {
            val tw = if (col == cols - 1) w - col * tile else tile
            val th = if (row == rows - 1) h - row * tile else tile
            val data = ByteArray(tw * th * 4)
            for (ly in 0 until th) {
                // Zeile ly der Kachelfläche von oben; im Speicher ggf. von unten.
                val y = if (bottomRows) h - (row * tile) - th + ly else row * tile + ly
                val stored = if (flipTiles) th - 1 - ly else ly
                System.arraycopy(canvas, (y * w + col * tile) * 4, data, stored * tw * 4, tw * 4)
            }
            if (data.all { it == 0.toByte() }) continue
            out["$uuid/$col~$row.chunk"] = TestLzo.compress(data)
        }
        return out
    }

    private fun color(vararg c: Float): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply { c.forEach { putFloat(it) } }.array()

    internal class Built(val entries: Map<String, ByteArray>)

    internal fun build(
        bottomRows: Boolean = false,
        flipTiles: Boolean = false,
        bottomFirst: Boolean = false,
        thumbnail: Boolean = false,
        group: Boolean = false,
        withMask: Boolean = false,
    ): Built {
        val a = TestArchive()
        val files = LinkedHashMap<String, ByteArray>()
        files += tiles("AAA", bottom, bottomRows, flipTiles)
        files += tiles("BBB", top, bottomRows, flipTiles)
        val mask = if (withMask) {
            val m = image { x, _ -> if (x < 50) intArrayOf(255, 255, 255, 255) else intArrayOf(0, 0, 0, 255) }
            files += tiles("MMM", m, bottomRows, flipTiles)
            a.obj("SilicaLayer", mapOf("UUID" to a.string("MMM")))
        } else null
        val la = a.obj("SilicaLayer", buildMap {
            put("UUID", a.string("AAA")); put("name", a.string("Grund")); put("opacity", 1.0); put("hidden", false); put("blend", 0L)
            if (mask != null) put("mask", mask)
        })
        val lb = a.obj("SilicaLayer", mapOf("UUID" to a.string("BBB"), "name" to a.string("Blau"), "opacity" to 0.5, "hidden" to false,
            "blend" to 1L, "clipped" to true))
        val hidden = a.obj("SilicaLayer", mapOf("UUID" to a.string("CCC"), "name" to a.string("Versteckt"), "hidden" to true))
        val topFirst = listOf(hidden, lb, la)
        val list = if (group) {
            val g = a.obj("SilicaGroup", mapOf("name" to a.string("Gruppe"), "children" to a.array(listOf(lb, la))))
            listOf(hidden, g)
        } else topFirst
        val doc = a.obj("SilicaDocument", mapOf(
            "size" to a.string("{$w, $h}"),
            "tileSize" to tile.toLong(),
            "layers" to a.array(if (bottomFirst) list.reversed() else list),
            "backgroundHidden" to false,
            "backgroundColor" to color(0.2f, 0.4f, 0.6f, 1f),
        ))
        files[ProcreateDocument.ARCHIVE] = Plist.writeBinary(a.build(doc))
        if (thumbnail) files["QuickLook/Thumbnail.png"] = "thumb".toByteArray()
        return Built(files)
    }

    /** Erwartetes Gesamtbild (Normal-Mischung) mit Hintergrund. */
    private fun composite(bottomPx: ByteArray, topPx: ByteArray, topOpacity: Float, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            val bg = floatArrayOf(51f, 102f, 153f, 255f)
            fun over(px: ByteArray, o: Float) {
                val a = (px[i * 4 + 3].toInt() and 0xFF) * o / 255f
                for (c in 0..3) bg[c] = (px[i * 4 + c].toInt() and 0xFF) * o + bg[c] * (1 - a)
            }
            over(bottomPx, 1f)
            over(topPx, topOpacity)
            for (c in 0..3) out[i * 4 + c] = bg[c].toInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    @Test
    fun ebenenEigenschaftenUndHintergrundOhneVorschau() {
        val img = ProcreateDocument.read(build().entries, decodePng = null, backgroundName = "Hintergrundfarbe")
        assertEquals(w, img.width)
        assertEquals(h, img.height)
        assertEquals(listOf("Hintergrundfarbe", "Grund", "Blau", "Versteckt"), img.layers.map { it.name })
        val bg = img.layers[0].pixels!!
        assertEquals(listOf(51, 102, 153, 255), (0..3).map { bg[it].toInt() and 0xFF })
        assertArrayEquals(bottom, img.layers[1].pixels)
        assertArrayEquals(top, img.layers[2].pixels)
        val blau = img.layers[2]
        assertEquals(0.5f, blau.opacity)
        assertEquals(BlendMode.Multiply, blau.blendMode)
        assertTrue(blau.clipping)
        assertFalse(img.layers[3].visible)
        assertTrue(img.layers[3].pixels!!.all { it == 0.toByte() })
    }

    @Test
    fun gruppenUndMasken() {
        val img = ProcreateDocument.read(build(group = true, withMask = true).entries, null, "BG")
        assertEquals(listOf("BG", "Grund", "Blau", "Gruppe", "Versteckt"), img.layers.map { it.name })
        assertEquals(3, img.layers[1].parent)
        assertEquals(3, img.layers[2].parent)
        assertTrue(img.layers[3].group)
        assertEquals(-1, img.layers[4].parent)
        val mask = img.layers[1].mask!!
        assertEquals(255, mask[10].toInt() and 0xFF)
        assertEquals(0, mask[80].toInt() and 0xFF)
        assertNull(img.layers[2].mask)
    }

    @Test
    fun anordnungWirdAmVorschaubildErkannt() {
        // Kachelzeile 0 unten, Ebenen von unten aufgelistet, Leinwand gedreht (Breite ↔ Höhe getauscht).
        fun transpose(px: ByteArray) = ByteArray(px.size).also { out ->
            for (y in 0 until w) for (x in 0 until h) System.arraycopy(px, (x * w + y) * 4, out, (y * h + x) * 4, 4)
        }
        val expectedBottom = transpose(bottom)
        val expectedTop = transpose(top)
        val thumb = RgbaImage(h, w, composite(expectedBottom, expectedTop, 0.5f, h, w))
        val built = build(bottomRows = true, bottomFirst = true, thumbnail = true)
        val img = ProcreateDocument.read(built.entries, decodePng = { thumb }, backgroundName = "BG")
        assertEquals(h, img.width)
        assertEquals(w, img.height)
        assertEquals(listOf("BG", "Grund", "Blau", "Versteckt"), img.layers.map { it.name })
        assertArrayEquals(expectedBottom, img.layers[1].pixels)
        assertArrayEquals(expectedTop, img.layers[2].pixels)
    }

    @Test
    fun ohneArchivOderMitKaputtemArchivFehler() {
        assertThrows<UnsupportedImageException> { ProcreateDocument.read(mapOf("x" to ByteArray(1)), null, "") }
        assertThrows<UnsupportedImageException> {
            ProcreateDocument.read(mapOf(ProcreateDocument.ARCHIVE to "kaputt".toByteArray()), null, "")
        }
        assertTrue(ProcreateDocument.isProcreate(ZipEntries.names(zipOf(build().entries))))
        assertEquals(w to h, ProcreateDocument.size(build().entries.getValue(ProcreateDocument.ARCHIVE)))
    }
}
