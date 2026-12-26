package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream

/** Lesen aus einem Bytepuffer, Big- oder Little-Endian; zu kurze Daten werfen [UnsupportedImageException]. */
internal class ByteReader(val data: ByteArray, var pos: Int = 0, var littleEndian: Boolean = false) {
    val remaining: Int get() = data.size - pos

    fun require(n: Int) {
        if (n < 0 || pos < 0 || n > data.size - pos) throw UnsupportedImageException("Datei zu kurz")
    }

    fun u8(): Int {
        require(1)
        return data[pos++].toInt() and 0xFF
    }

    fun u16(): Int {
        require(2)
        val a = data[pos].toInt() and 0xFF
        val b = data[pos + 1].toInt() and 0xFF
        pos += 2
        return if (littleEndian) a or (b shl 8) else (a shl 8) or b
    }

    fun s16(): Int = u16().toShort().toInt()

    fun u32(): Long {
        require(4)
        var v = 0L
        for (i in 0 until 4) {
            val b = (data[pos + i].toLong() and 0xFF)
            v = if (littleEndian) v or (b shl (8 * i)) else (v shl 8) or b
        }
        pos += 4
        return v
    }

    fun s32(): Int = u32().toInt()

    fun s64(): Long = (u32() shl 32) or u32()

    /** Länge als Int; unsinnig große Werte gelten als beschädigt. */
    fun len32(): Int {
        val v = u32()
        if (v > Int.MAX_VALUE) throw UnsupportedImageException("Ungültige Länge")
        return v.toInt()
    }

    fun bytes(n: Int): ByteArray {
        require(n)
        val out = data.copyOfRange(pos, pos + n)
        pos += n
        return out
    }

    fun skip(n: Int) {
        require(n)
        pos += n
    }

    fun ascii(n: Int): String = String(bytes(n), Charsets.ISO_8859_1)
}

/** Schreiben Big-Endian (PSD) bzw. Little-Endian (TIFF). */
internal class ByteWriter(private val littleEndian: Boolean = false) {
    private val out = ByteArrayOutputStream()
    val size: Int get() = out.size()

    fun u8(v: Int) = out.write(v and 0xFF)

    fun u16(v: Int) {
        if (littleEndian) { u8(v); u8(v shr 8) } else { u8(v shr 8); u8(v) }
    }

    fun u32(v: Long) {
        if (littleEndian) for (i in 0 until 4) u8((v shr (8 * i)).toInt())
        else for (i in 3 downTo 0) u8((v shr (8 * i)).toInt())
    }

    fun u32(v: Int) = u32(v.toLong() and 0xFFFFFFFFL)

    fun bytes(b: ByteArray) = out.write(b)

    fun ascii(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))

    fun zeros(n: Int) = repeat(n) { u8(0) }

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** PackBits (PSD-RLE und TIFF-Kompression 32773). */
internal object PackBits {
    fun encode(src: ByteArray, from: Int, length: Int, out: ByteArrayOutputStream) {
        var i = from
        val end = from + length
        while (i < end) {
            // Wiederholung von mindestens 3 gleichen Bytes?
            var run = 1
            while (i + run < end && run < 128 && src[i + run] == src[i]) run++
            if (run >= 3) {
                out.write(1 - run)
                out.write(src[i].toInt())
                i += run
                continue
            }
            // Wörtlich bis zur nächsten Wiederholung
            val start = i
            var count = 0
            while (i < end && count < 128) {
                if (i + 2 < end && src[i] == src[i + 1] && src[i] == src[i + 2]) break
                i++
                count++
            }
            out.write(count - 1)
            out.write(src, start, count)
        }
    }

    /** Entpackt genau [expected] Bytes ab [from]; gibt die gelesene Länge zurück. */
    fun decode(src: ByteArray, from: Int, srcEnd: Int, dst: ByteArray, dstFrom: Int, expected: Int): Int {
        var i = from
        var o = dstFrom
        val oEnd = dstFrom + expected
        while (o < oEnd && i < srcEnd) {
            val n = src[i++].toInt()
            when {
                n >= 0 -> {
                    val count = minOf(n + 1, oEnd - o, srcEnd - i)
                    System.arraycopy(src, i, dst, o, count)
                    i += n + 1
                    o += count
                }
                n != -128 -> {
                    if (i >= srcEnd) break
                    val v = src[i++]
                    val count = minOf(1 - n, oEnd - o)
                    java.util.Arrays.fill(dst, o, o + count, v)
                    o += count
                }
            }
        }
        return i - from
    }
}
