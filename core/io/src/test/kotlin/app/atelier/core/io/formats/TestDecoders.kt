package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Inflater

/** Ein Bild aus einer GIF- oder PNG-Datei: ARGB je Bildpunkt (gerade, nicht vormultipliziert), Wartezeit. */
class DecodedFrame(val width: Int, val height: Int, val argb: IntArray, val delay: Int = 0) {
    fun at(x: Int, y: Int) = argb[y * width + x]
}

/** Unabhängiger, schlichter GIF-Leser für die Tests: Bilder, Wartezeiten, Schleife (GIF89a, LZW nach Spezifikation). */
class GifFile(bytes: ByteArray) {
    val frames = ArrayList<DecodedFrame>()
    var loops = false
        private set

    init {
        val b = ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        require(String(bytes, 0, 6, Charsets.US_ASCII) == "GIF89a")
        b.position(6)
        val width = b.short.toInt() and 0xFFFF
        val height = b.short.toInt() and 0xFFFF
        val packed = b.get().toInt() and 0xFF
        b.get()
        b.get()
        var global: IntArray? = null
        if (packed and 0x80 != 0) global = table(b, 1 shl ((packed and 7) + 1))
        var delay = 0
        var transparent = -1
        loop@ while (b.hasRemaining()) {
            when (b.get().toInt() and 0xFF) {
                0x21 -> {
                    val label = b.get().toInt() and 0xFF
                    val blocks = subBlocks(b)
                    if (label == 0xF9) {
                        delay = (blocks[1].toInt() and 0xFF) or ((blocks[2].toInt() and 0xFF) shl 8)
                        transparent = if (blocks[0].toInt() and 1 != 0) blocks[3].toInt() and 0xFF else -1
                    }
                    if (label == 0xFF && String(blocks, 0, 11, Charsets.US_ASCII) == "NETSCAPE2.0") loops = true
                }
                0x2C -> {
                    b.short
                    b.short
                    val fw = b.short.toInt() and 0xFFFF
                    val fh = b.short.toInt() and 0xFFFF
                    val p = b.get().toInt() and 0xFF
                    val colors = if (p and 0x80 != 0) table(b, 1 shl ((p and 7) + 1)) else global!!
                    val minSize = b.get().toInt() and 0xFF
                    val indices = lzw(subBlocks(b), minSize, fw * fh)
                    val argb = IntArray(fw * fh) { i ->
                        val k = indices[i].toInt() and 0xFF
                        if (k == transparent) 0 else 0xFF000000.toInt() or colors[k]
                    }
                    frames += DecodedFrame(fw, fh, argb, delay)
                    require(fw == width && fh == height)
                }
                0x3B -> break@loop
                else -> error("Unbekannter Block")
            }
        }
    }

    private fun table(b: ByteBuffer, n: Int) = IntArray(n) {
        ((b.get().toInt() and 0xFF) shl 16) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() and 0xFF)
    }

    private fun subBlocks(b: ByteBuffer): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val n = b.get().toInt() and 0xFF
            if (n == 0) return out.toByteArray()
            val chunk = ByteArray(n)
            b.get(chunk)
            out.write(chunk)
        }
    }

    private fun lzw(data: ByteArray, minSize: Int, count: Int): ByteArray {
        val clear = 1 shl minSize
        val end = clear + 1
        val prefix = IntArray(4096)
        val suffix = ByteArray(4096)
        val length = IntArray(4096)
        for (i in 0 until clear) {
            suffix[i] = i.toByte()
            length[i] = 1
        }
        val out = ByteArray(count)
        var pos = 0
        var size = minSize + 1
        var next = end + 1
        var previous = -1
        var bitPos = 0
        fun read(): Int {
            var v = 0
            for (k in 0 until size) {
                val byte = bitPos ushr 3
                if (byte >= data.size) return end
                if ((data[byte].toInt() shr (bitPos and 7)) and 1 != 0) v = v or (1 shl k)
                bitPos++
            }
            return v
        }
        fun emit(code: Int): Byte {
            val n = length[code]
            var c = code
            var first = 0.toByte()
            for (k in n - 1 downTo 0) {
                if (pos + k < count) out[pos + k] = suffix[c]
                if (k == 0) first = suffix[c]
                c = prefix[c]
            }
            pos += n
            return first
        }
        while (pos < count) {
            val code = read()
            if (code == clear) {
                size = minSize + 1
                next = end + 1
                previous = -1
                continue
            }
            if (code == end) break
            if (previous < 0) {
                emit(code)
                previous = code
                continue
            }
            val first: Byte
            if (code < next) {
                first = emit(code)
                if (next < 4096) {
                    prefix[next] = previous
                    suffix[next] = first
                    length[next] = length[previous] + 1
                    next++
                }
            } else {
                require(code == next) { "Ungültiger Code $code (nächster $next)" }
                // KwKwK: Präfix + sein erstes Zeichen.
                var c = previous
                while (length[c] > 1) c = prefix[c]
                prefix[next] = previous
                suffix[next] = suffix[c]
                length[next] = length[previous] + 1
                next++
                emit(code)
            }
            previous = code
            if (next == (1 shl size) && size < 12) size++
        }
        require(pos >= count) { "Zu wenige Bildpunkte: $pos von $count" }
        return out
    }
}

/** PNG-Bilddaten (IHDR + zusammengehängte IDAT- bzw. fdAT-Daten) entfiltern: 8 Bit, RGB oder RGBA. */
fun decodePng(ihdr: ByteArray, data: ByteArray): DecodedFrame {
    val h = ByteBuffer.wrap(ihdr)
    val width = h.int
    val height = h.int
    require(h.get().toInt() == 8)
    val type = h.get().toInt()
    val channels = if (type == 6) 4 else 3
    val inflater = Inflater()
    inflater.setInput(data)
    val raw = ByteArray((width * channels + 1) * height)
    var n = 0
    while (n < raw.size && !inflater.finished()) n += inflater.inflate(raw, n, raw.size - n)
    inflater.end()
    val stride = width * channels
    val pixels = ByteArray(stride * height)
    for (y in 0 until height) {
        val filter = raw[y * (stride + 1)].toInt()
        for (x in 0 until stride) {
            val cur = raw[y * (stride + 1) + 1 + x].toInt() and 0xFF
            val left = if (x >= channels) pixels[y * stride + x - channels].toInt() and 0xFF else 0
            val up = if (y > 0) pixels[(y - 1) * stride + x].toInt() and 0xFF else 0
            val ul = if (y > 0 && x >= channels) pixels[(y - 1) * stride + x - channels].toInt() and 0xFF else 0
            val v = when (filter) {
                0 -> cur
                1 -> cur + left
                2 -> cur + up
                3 -> cur + (left + up) / 2
                4 -> {
                    val p = left + up - ul
                    val pa = kotlin.math.abs(p - left)
                    val pb = kotlin.math.abs(p - up)
                    val pc = kotlin.math.abs(p - ul)
                    cur + if (pa <= pb && pa <= pc) left else if (pb <= pc) up else ul
                }
                else -> error("Filter $filter")
            }
            pixels[y * stride + x] = v.toByte()
        }
    }
    val argb = IntArray(width * height) { i ->
        val o = i * channels
        val a = if (channels == 4) pixels[o + 3].toInt() and 0xFF else 255
        (a shl 24) or ((pixels[o].toInt() and 0xFF) shl 16) or ((pixels[o + 1].toInt() and 0xFF) shl 8) or (pixels[o + 2].toInt() and 0xFF)
    }
    return DecodedFrame(width, height, argb)
}

/** Chunks einer PNG-Datei (Typ, Daten). */
fun pngChunks(bytes: ByteArray): List<Pair<String, ByteArray>> {
    val b = ByteBuffer.wrap(bytes)
    b.position(8)
    val out = ArrayList<Pair<String, ByteArray>>()
    while (b.remaining() >= 12) {
        val len = b.int
        val type = ByteArray(4).also { b.get(it) }
        val data = ByteArray(len).also { b.get(it) }
        b.int
        out += String(type, Charsets.US_ASCII) to data
    }
    return out
}
