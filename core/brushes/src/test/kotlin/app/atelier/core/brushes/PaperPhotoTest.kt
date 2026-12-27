package app.atelier.core.brushes

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs
import kotlin.random.Random

/** Foto → Papierkachel (Spec 13 §3.2). */
class PaperPhotoTest {

    /** Weiches Rauschen (Struktur etwa 6 Pixel) auf einem kräftigen Helligkeitsverlauf von links nach rechts. */
    private fun photo(width: Int, height: Int): ByteArray {
        val random = Random(4)
        val cells = Array(height / 6 + 2) { FloatArray(width / 6 + 2) { random.nextFloat() } }
        return ByteArray(width * height) { i ->
            val x = i % width / 6f
            val y = i / width / 6f
            val fx = x - x.toInt()
            val fy = y - y.toInt()
            val row = cells[y.toInt()]
            val next = cells[y.toInt() + 1]
            val n = (row[x.toInt()] * (1 - fx) + row[x.toInt() + 1] * fx) * (1 - fy) + (next[x.toInt()] * (1 - fx) + next[x.toInt() + 1] * fx) * fy
            (60 + 100f * (i % width) / width + 40 * n).toInt().toByte()
        }
    }

    private fun at(image: app.atelier.engine.BrushImage, x: Int, y: Int) = image.gray[y * image.width + x].toInt() and 0xFF

    @Test
    fun `Kachel ist quadratisch, gespreizt und hoechstens 512 Pixel`() {
        val tile = PaperPhoto.tile(photo(900, 700), 900, 700)
        assertEquals(PaperPhoto.SIDE, tile.width)
        assertEquals(PaperPhoto.SIDE, tile.height)
        val values = tile.gray.map { it.toInt() and 0xFF }
        assertEquals(0, values.min())
        assertEquals(255, values.max())
        assertEquals(160, PaperPhoto.tile(photo(200, 300), 200, 300).width, "kleine Fotos werden nicht vergrößert")
    }

    @Test
    fun `Raender schliessen nahtlos an`() {
        val tile = PaperPhoto.tile(photo(640, 640), 640, 640)
        val last = tile.width - 1
        fun step(a: (Int) -> Int, b: (Int) -> Int) = (0..last).map { abs(a(it) - b(it)) }.average()
        val inside = step({ at(tile, 200, it) }, { at(tile, 201, it) })
        assertTrue(step({ at(tile, last, it) }, { at(tile, 0, it) }) < inside * 1.6, "links/rechts")
        assertTrue(step({ at(tile, it, last) }, { at(tile, it, 0) }) < inside * 1.6, "oben/unten")
    }

    @Test
    fun `Ungleichmaessige Beleuchtung verschwindet`() {
        val tile = PaperPhoto.tile(photo(640, 640), 640, 640)
        fun mean(from: Int, to: Int) = (0 until tile.height).flatMap { y -> (from until to).map { at(tile, it, y) } }.average()
        val third = tile.width / 3
        assertEquals(mean(0, third), mean(2 * third, tile.width), 20.0)
    }

    @Test
    fun `Einfarbiges Foto nimmt ueberall Farbe an, zu kleines wird abgelehnt`() {
        assertTrue(PaperPhoto.tile(ByteArray(100 * 100) { 90 }, 100, 100).gray.all { it == (-1).toByte() })
        assertThrows<IllegalArgumentException> { PaperPhoto.tile(ByteArray(39 * 100), 39, 100) }
    }

    @Test
    fun `Eingebaute Texturen behalten beim Anmelden ihre Id`() {
        assertEquals(BrushImageIds.idOf("papier"), BrushImageIds.register("papier"))
        assertEquals(BrushImageIds.register("korn-test"), BrushImageIds.idOf("korn-test"))
    }
}
