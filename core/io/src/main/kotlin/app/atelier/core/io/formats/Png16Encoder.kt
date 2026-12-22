package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * PNG mit 16 Bit je Kanal (Spec 09 §2): RGBA mit geradem Alpha, Big-Endian wie im Standard verlangt. Für 16-Bit-
 * Leinwände in voller Tiefe ([encodeHalf]), sonst die 8-Bit-Werte erweitert (v · 257). Zeilenfilter „Sub", die
 * Auflösung steht in pHYs.
 */
object Png16Encoder {

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)

    /** [premultiplied] RGBA8 → PNG RGBA 16 Bit. */
    fun encode(width: Int, height: Int, premultiplied: ByteArray, dpi: Int): ByteArray {
        val straight = Alpha.straighten(premultiplied)
        return encode(width, height, dpi) { i -> (straight[i].toInt() and 0xFF) * 257 }
    }

    /** [half] RGBA16F premultiplied (8 Byte je Pixel, little endian) → PNG RGBA 16 Bit in voller Tiefe. */
    fun encodeHalf(width: Int, height: Int, half: ByteArray, dpi: Int): ByteArray {
        val straight = Straight.ofHalf(half)
        return encode(width, height, dpi) { i -> straight.unorm16(i) }
    }

    private fun encode(width: Int, height: Int, dpi: Int, sample: (Int) -> Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        val header = ByteWriter(littleEndian = false)
        header.u32(width); header.u32(height)
        header.bytes(byteArrayOf(16, 6, 0, 0, 0))  // 16 Bit, RGBA, Deflate, Standardfilter, ohne Zeilensprung
        chunk(out, "IHDR", header.toByteArray())
        val ppm = Math.round(dpi.coerceAtLeast(1) / 0.0254)
        val phys = ByteWriter(littleEndian = false)
        phys.u32(ppm.toInt()); phys.u32(ppm.toInt()); phys.bytes(byteArrayOf(1))
        chunk(out, "pHYs", phys.toByteArray())

        val rowBytes = width * 8
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed, Deflater(6), 64 * 1024).use { z ->
            val row = ByteArray(rowBytes)
            val filtered = ByteArray(rowBytes + 1)
            filtered[0] = 1  // Sub: Differenz zum Pixel links
            for (y in 0 until height) {
                val base = y * width * 4
                for (i in 0 until width * 4) {
                    val v = sample(base + i)
                    row[i * 2] = (v shr 8).toByte()
                    row[i * 2 + 1] = v.toByte()
                }
                for (x in 0 until rowBytes) {
                    val left = if (x >= 8) row[x - 8].toInt() else 0
                    filtered[x + 1] = (row[x] - left).toByte()
                }
                z.write(filtered)
            }
        }
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val head = ByteWriter(littleEndian = false)
        head.u32(data.size)
        out.write(head.toByteArray())
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val tail = ByteWriter(littleEndian = false)
        tail.u32(crc.value.toInt())
        out.write(tail.toByteArray())
    }
}
