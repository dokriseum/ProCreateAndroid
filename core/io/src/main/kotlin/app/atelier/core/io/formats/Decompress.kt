package app.atelier.core.io.formats

import java.io.IOException

/** Komprimierte Daten sind beschädigt oder größer als erwartet. */
class DecompressException(message: String) : IOException(message)

/**
 * LZO1X-Entpacken (Interop-Import, Spec 09 §2: Kacheln in `.procreate`). Sicher: jeder Lese- und Schreibzugriff
 * wird geprüft, die Ausgabe ist auf [maxOut] Bytes begrenzt. Liefert die entpackten Bytes in tatsächlicher Länge.
 */
object Lzo1x {
    private const val M2_MAX_OFFSET = 0x0800

    fun decompress(src: ByteArray, maxOut: Int): ByteArray {
        val out = ByteArray(maxOut)
        var ip = 0
        var op = 0

        fun inByte(): Int {
            if (ip >= src.size) throw DecompressException("LZO: Eingabe zu Ende")
            return src[ip++].toInt() and 0xFF
        }
        fun literals(n: Int) {
            if (n < 0 || n > src.size - ip) throw DecompressException("LZO: Literale außerhalb")
            if (n > out.size - op) throw DecompressException("LZO: Ausgabe zu groß")
            System.arraycopy(src, ip, out, op, n)
            ip += n
            op += n
        }
        fun copyMatch(pos: Int, n: Int) {
            if (pos < 0 || pos >= op) throw DecompressException("LZO: Rückverweis außerhalb")
            if (n > out.size - op) throw DecompressException("LZO: Ausgabe zu groß")
            // Überlappend Byte für Byte (Wiederholungen).
            for (k in 0 until n) out[op + k] = out[pos + k]
            op += n
        }
        fun extended(base: Int): Int {
            var t = 0
            while (true) {
                val b = inByte()
                if (b != 0) return t + base + b
                t += 255
                if (t > (1 shl 30)) throw DecompressException("LZO: Länge zu groß")
            }
        }

        // Zustand wie im Referenz-Entpacker: 0 = Schleifenanfang, 1 = nach Literalen, 2 = Treffer, 3 = Literale danach.
        var t: Int
        var state: Int
        val first = src.getOrNull(0)?.toInt()?.and(0xFF) ?: throw DecompressException("LZO: leer")
        if (first > 17) {
            ip = 1
            t = first - 17
            if (t < 4) {
                state = 3
            } else {
                literals(t)
                state = 1
            }
        } else {
            t = 0
            state = 0
        }
        while (true) {
            when (state) {
                0 -> {
                    t = inByte()
                    if (t >= 16) { state = 2; continue }
                    if (t == 0) t = extended(15)
                    literals(t + 3)
                    state = 1
                }
                1 -> {
                    t = inByte()
                    if (t >= 16) { state = 2; continue }
                    val pos = op - (1 + M2_MAX_OFFSET) - (t shr 2) - (inByte() shl 2)
                    copyMatch(pos, 3)
                    t = (src[ip - 2].toInt() and 3)
                    state = if (t == 0) 0 else 3
                }
                2 -> {
                    if (t >= 64) {
                        val pos = op - 1 - ((t shr 2) and 7) - (inByte() shl 3)
                        copyMatch(pos, (t shr 5) - 1 + 2)
                    } else if (t >= 32) {
                        var len = t and 31
                        if (len == 0) len = extended(31)
                        val b0 = inByte()
                        val b1 = inByte()
                        copyMatch(op - 1 - ((b0 shr 2) + (b1 shl 6)), len + 2)
                    } else if (t >= 16) {
                        var pos = op - ((t and 8) shl 11)
                        var len = t and 7
                        if (len == 0) len = extended(7)
                        val b0 = inByte()
                        val b1 = inByte()
                        pos -= (b0 shr 2) + (b1 shl 6)
                        if (pos == op) return out.copyOf(op)
                        pos -= 0x4000
                        copyMatch(pos, len + 2)
                    } else {
                        val pos = op - 1 - (t shr 2) - (inByte() shl 2)
                        copyMatch(pos, 2)
                    }
                    t = src[ip - 2].toInt() and 3
                    state = if (t == 0) 0 else 3
                }
                3 -> {
                    literals(t)
                    t = inByte()
                    state = 2
                }
            }
        }
    }
}

/** LZ4-Entpacken: Blockformat und Rahmenformat (Magie 0x184D2204), ohne Prüfsummen zu prüfen. */
object Lz4 {
    private const val FRAME_MAGIC = 0x184D2204
    private const val MAX_LENGTH = 1 shl 30

    fun isFrame(src: ByteArray): Boolean = src.size >= 7 && le32(src, 0) == FRAME_MAGIC

    fun decompressFrame(src: ByteArray, maxOut: Int): ByteArray {
        if (!isFrame(src)) throw DecompressException("LZ4: kein Rahmen")
        val flg = src[4].toInt() and 0xFF
        val blockChecksum = flg and 0x10 != 0
        val contentSize = flg and 0x08 != 0
        val dictId = flg and 0x01 != 0
        var ip = 6 + (if (contentSize) 8 else 0) + (if (dictId) 4 else 0) + 1
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            if (ip + 4 > src.size) throw DecompressException("LZ4: Rahmen zu Ende")
            val raw = le32(src, ip)
            ip += 4
            if (raw == 0) break
            val uncompressed = raw and Int.MIN_VALUE != 0
            val size = raw and Int.MAX_VALUE
            if (size > src.size - ip) throw DecompressException("LZ4: Block außerhalb")
            val block = src.copyOfRange(ip, ip + size)
            val data = if (uncompressed) block else decompressBlock(block, maxOut - out.size())
            if (data.size > maxOut - out.size()) throw DecompressException("LZ4: Ausgabe zu groß")
            out.write(data)
            ip += size + if (blockChecksum) 4 else 0
        }
        return out.toByteArray()
    }

    fun decompressBlock(src: ByteArray, maxOut: Int): ByteArray {
        val out = ByteArray(maxOut)
        var ip = 0
        var op = 0
        fun length(base: Int): Int {
            var len = base
            if (base == 15) {
                while (true) {
                    if (ip >= src.size) throw DecompressException("LZ4: Länge zu Ende")
                    val b = src[ip++].toInt() and 0xFF
                    len += b
                    if (len > MAX_LENGTH) throw DecompressException("LZ4: Länge zu groß")
                    if (b != 255) break
                }
            }
            return len
        }
        while (ip < src.size) {
            val token = src[ip++].toInt() and 0xFF
            val lit = length(token shr 4)
            if (lit > src.size - ip || lit > out.size - op) throw DecompressException("LZ4: Literale außerhalb")
            System.arraycopy(src, ip, out, op, lit)
            ip += lit
            op += lit
            if (ip >= src.size) break  // letzte Sequenz ohne Treffer
            if (ip + 2 > src.size) throw DecompressException("LZ4: Versatz fehlt")
            val offset = (src[ip].toInt() and 0xFF) or ((src[ip + 1].toInt() and 0xFF) shl 8)
            ip += 2
            val len = length(token and 0xF) + 4
            val pos = op - offset
            if (offset == 0 || pos < 0) throw DecompressException("LZ4: Rückverweis außerhalb")
            if (len > out.size - op) throw DecompressException("LZ4: Ausgabe zu groß")
            for (k in 0 until len) out[op + k] = out[pos + k]
            op += len
        }
        return out.copyOf(op)
    }

    private fun le32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
}
