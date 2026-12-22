package app.atelier.core.io.formats

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.random.Random

class DecompressTest {

    private fun roundTrip(data: ByteArray, matches: Boolean = true) {
        val packed = TestLzo.compress(data, matches)
        assertArrayEquals(data, Lzo1x.decompress(packed, data.size + 16))
    }

    @Test
    fun lzoLiteraleUndTreffer() {
        roundTrip(ByteArray(0))
        roundTrip(byteArrayOf(7))
        roundTrip("abc".toByteArray())
        roundTrip("abcd".toByteArray())
        roundTrip("abcdabcdabcdabcdx".toByteArray())
        roundTrip(ByteArray(5000) { 42 })                       // lange Treffer mit Verlängerung
        roundTrip(ByteArray(3000) { (it * 31 % 251).toByte() }, matches = false)  // langer Literallauf
        val rnd = Random(5)
        repeat(30) {
            val n = rnd.nextInt(1, 4000)
            val alphabet = rnd.nextInt(2, 6)
            roundTrip(ByteArray(n) { rnd.nextInt(alphabet).toByte() })
        }
        // Kachel: Fläche mit wenigen Farben wie bei echten Ebenen.
        val tile = ByteArray(64 * 64 * 4) { i -> if ((i / 4) % 64 < 20) (i % 4 * 60).toByte() else 0 }
        val packed = TestLzo.compress(tile)
        assertTrue(packed.size < tile.size / 4, "packt: ${packed.size}")
        assertArrayEquals(tile, Lzo1x.decompress(packed, tile.size))
    }

    @Test
    fun lzoSchuetztVorUeberlaufUndRueckverweisen() {
        val packed = TestLzo.compress(ByteArray(1000) { 1 })
        assertThrows<DecompressException> { Lzo1x.decompress(packed, 100) }
        assertThrows<DecompressException> { Lzo1x.decompress(packed.copyOf(packed.size - 3), 2000) }
        // Treffer, bevor etwas geschrieben wurde.
        assertThrows<DecompressException> { Lzo1x.decompress(byteArrayOf(0x40, 0x00, 0x11, 0, 0), 100) }
    }

    @Test
    fun lz4BlockUndRahmen() {
        // "abcd", dann 8 Bytes ab Abstand 4, zuletzt Literal "x".
        val block = byteArrayOf(0x44, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 'd'.code.toByte(), 4, 0,
            0x10, 'x'.code.toByte())
        val expected = "abcdabcdabcdx".toByteArray()
        assertArrayEquals(expected, Lz4.decompressBlock(block, 64))
        val frame = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x40, 0x40, 0x00) +
            byteArrayOf(block.size.toByte(), 0, 0, 0) + block + byteArrayOf(0, 0, 0, 0)
        assertTrue(Lz4.isFrame(frame))
        assertArrayEquals(expected, Lz4.decompressFrame(frame, 64))
        assertThrows<DecompressException> { Lz4.decompressBlock(block, 5) }
    }
}
