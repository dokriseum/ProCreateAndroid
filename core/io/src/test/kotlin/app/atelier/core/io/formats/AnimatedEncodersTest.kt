package app.atelier.core.io.formats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class AnimatedEncodersTest {

    private val w = 40
    private val h = 30

    /** Premultiplied RGBA: links [left], rechts [right], beide deckend. */
    private fun split(left: Int, right: Int): ByteArray = ByteArray(w * h * 4).also { px ->
        for (y in 0 until h) for (x in 0 until w) {
            val c = if (x < w / 2) left else right
            val i = (y * w + x) * 4
            px[i] = (c shr 16).toByte()
            px[i + 1] = (c shr 8).toByte()
            px[i + 2] = c.toByte()
            px[i + 3] = 0xFF.toByte()
        }
    }

    @Test
    fun `GIF mit wenigen Farben bleibt genau, Wartezeiten und Schleife stimmen`() {
        val gif = GifEncoder(w, h, loop = true)
        gif.addFrame(split(0xFF0000, 0x00FF00), 8)
        gif.addFrame(split(0x0000FF, 0xFFFFFF), 25)
        gif.addFrame(split(0x123456, 0x000000), 100)
        val bytes = gif.finish()
        val file = GifFile(bytes)
        assertEquals(3, file.frames.size)
        assertEquals(listOf(8, 25, 100), file.frames.map { it.delay })
        val second = file.frames[1]
        assertEquals(0x0000FF, second.at(3, 3) and 0xFFFFFF)
        assertEquals(0xFFFFFF, second.at(w - 3, 3) and 0xFFFFFF)
        assertEquals(0x123456, file.frames[2].at(0, 0) and 0xFFFFFF)
        assertTrue(file.loops)
        // Einmal abspielen: ohne Wiederholungs-Erweiterung.
        val once = GifEncoder(w, h, loop = false).apply { addFrame(split(0, 0xFFFFFF), 10) }.finish()
        assertTrue(!GifFile(once).loops)
    }

    @Test
    fun `GIF mit vielen Farben wird angenaehert und Transparenz folgt der Schwelle`() {
        val rnd = Random(7)
        val px = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            val a = if (i % w < 10) 40 else 255  // linker Rand fast durchsichtig
            for (c in 0..2) px[i * 4 + c] = (rnd.nextInt(256) * a / 255).toByte()
            px[i * 4 + 3] = a.toByte()
        }
        for (dither in listOf(true, false)) {
            val bytes = GifEncoder(w, h, transparent = true, alphaThreshold = 128, dither = dither)
                .apply { addFrame(px, 10) }.finish()
            val image = GifFile(bytes).frames.single()
            assertEquals(0, image.at(2, 5) ushr 24, "unter der Schwelle durchsichtig")
            assertEquals(0xFF, image.at(20, 5) ushr 24, "darüber deckend")
            // Mittlerer Fehler je Kanal klein trotz 1200 zufälliger Farben auf 255 Einträgen.
            var err = 0L
            var n = 0
            for (y in 0 until h) for (x in 10 until w) {
                val i = (y * w + x) * 4
                val got = image.at(x, y)
                err += kotlin.math.abs(((got shr 16) and 0xFF) - (px[i].toInt() and 0xFF))
                n++
            }
            assertTrue(err / n < 24, "mittlerer Fehler ${err / n}")
        }
    }

    @Test
    fun `GIF mit grosser Flaeche durchlaeuft den Tabellenneustart`() {
        val big = 300
        val rnd = Random(3)
        val px = ByteArray(big * big * 4)
        for (i in 0 until big * big) {
            val v = rnd.nextInt(200)
            px[i * 4] = v.toByte()
            px[i * 4 + 1] = (v / 2).toByte()
            px[i * 4 + 2] = 30
            px[i * 4 + 3] = 0xFF.toByte()
        }
        val bytes = GifEncoder(big, big).apply { addFrame(px, 5) }.finish()
        val image = GifFile(bytes).frames.single()
        for (i in listOf(0, 12345, big * big - 1)) {
            assertEquals(px[i * 4].toInt() and 0xFF, (image.at(i % big, i / big) shr 16) and 0xFF, "Bildpunkt $i")
        }
    }

    @Test
    fun `APNG kuendigt Bilder an, das erste ist Standardbild, alle lassen sich lesen`() {
        val frames = listOf(split(0xFF0000, 0x00FF00), split(0x0000FF, 0xFFFFFF), split(0x808080, 0x102030))
        val apng = ApngEncoder(w, h, frames.size, loop = false, transparent = false)
        frames.forEachIndexed { i, f -> apng.addFrame(f, i + 1, 12) }
        val bytes = apng.finish()
        val chunks = pngChunks(bytes)
        assertEquals(listOf("IHDR", "acTL", "fcTL", "IDAT", "fcTL", "fdAT", "fcTL", "fdAT", "IEND"), chunks.map { it.first })
        val actl = ByteBuffer.wrap(chunks[1].second)
        assertEquals(3, actl.int)
        assertEquals(1, actl.int, "einmal abspielen")
        val delays = chunks.filter { it.first == "fcTL" }.map { ByteBuffer.wrap(it.second).let { b -> b.position(20); b.short.toInt() to b.short.toInt() } }
        assertEquals(listOf(1 to 12, 2 to 12, 3 to 12), delays)
        // Standardbild = erstes Bild.
        val first = decodePng(chunks[0].second, chunks[3].second)
        assertEquals(0xFF0000, first.at(1, 1) and 0xFFFFFF)
        // Drittes Bild: fdAT ohne Sequenznummer als IDAT in ein eigenes PNG legen.
        val third = decodePng(chunks[0].second, chunks[7].second.copyOfRange(4, chunks[7].second.size))
        assertEquals(0x808080, third.at(1, 1) and 0xFFFFFF)
        assertEquals(0x102030, third.at(w - 1, h - 1) and 0xFFFFFF)
    }

    @Test
    fun `APNG mit Transparenz behaelt die Deckung`() {
        val px = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            px[i * 4] = 64  // premultiplied: Rot 128 bei Deckung 128
            px[i * 4 + 3] = (if (i % w < w / 2) 128 else 0).toByte()
        }
        val bytes = ApngEncoder(w, h, 1).apply { addFrame(px, 1, 10) }.finish()
        val chunks = pngChunks(bytes)
        val image = decodePng(chunks[0].second, chunks.first { it.first == "IDAT" }.second)
        val left = image.at(1, 1)
        assertEquals(128, left ushr 24)
        assertEquals(128, (left shr 16) and 0xFF, "gerade Farbe")
        assertEquals(0, image.at(w - 1, 1) ushr 24)
    }

    @Test
    fun `GIF-Wartezeiten summieren keine Rundungsfehler und sind mindestens 2`() {
        // 12 fps: 8,33 cs je Bild – zwölf Bilder ergeben genau eine Sekunde.
        val d = GifEncoder.delays(List(12) { 1 }, 12)
        assertEquals(100, d.sum())
        assertTrue(d.all { it == 8 || it == 9 })
        // Gehalten: ein Bild über drei Frames.
        assertEquals(listOf(25, 8), GifEncoder.delays(listOf(3, 1), 12))
        // 60 fps: kürzer als 2 cs geht nicht.
        assertTrue(GifEncoder.delays(List(6) { 1 }, 60).all { it >= 2 })
    }
}
