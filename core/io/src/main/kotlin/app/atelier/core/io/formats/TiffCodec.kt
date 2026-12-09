package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Seite eines TIFF: RGBA8 premultiplied, Zeile 0 oben. */
class TiffPage(val width: Int, val height: Int, val pixels: ByteArray)

/**
 * TIFF (Spec 09 §2–3), eigener Codec für Baseline-TIFF.
 *
 * Schreiben: eine Seite RGBA mit geradem Alpha (ExtraSamples = 2), 8 oder 16 Bit je Kanal, Deflate-komprimiert in
 * Streifen zu 64 Zeilen, Auflösung in DPI. 16 Bit erweitert die 8-Bit-Werte der Leinwand (v · 257).
 *
 * Lesen: alle Seiten (IFD-Kette), Graustufen, RGB, Palette, mit oder ohne Alpha (assoziiert oder nicht), 8 oder
 * 16 Bit (16 auf 8 gekürzt), Streifen oder Kacheln, ohne Kompression, PackBits, LZW oder Deflate, horizontale
 * Vorhersage bei 8 Bit. Andere Varianten (CMYK, JPEG im TIFF, getrennte Ebenen) werden abgelehnt.
 */
object TiffCodec {

    private const val ROWS_PER_STRIP = 64

    // ---------------------------------------------------------------- Schreiben

    /** [premultiplied] RGBA8 → TIFF. */
    fun write(width: Int, height: Int, premultiplied: ByteArray, sixteenBit: Boolean, dpi: Int): ByteArray {
        val straight = Alpha.straighten(premultiplied)
        val bytesPerSample = if (sixteenBit) 2 else 1
        val rowBytes = width * 4 * bytesPerSample
        val strips = ArrayList<ByteArray>()
        var y = 0
        while (y < height) {
            val rows = minOf(ROWS_PER_STRIP, height - y)
            val raw = ByteArray(rows * rowBytes)
            for (r in 0 until rows) for (x in 0 until width * 4) {
                val v = straight[((y + r) * width) * 4 + x]
                if (sixteenBit) {
                    raw[r * rowBytes + x * 2] = v  // Little-Endian: v · 257 = (v, v)
                    raw[r * rowBytes + x * 2 + 1] = v
                } else {
                    raw[r * rowBytes + x] = v
                }
            }
            strips += deflate(raw)
            y += rows
        }
        val entries = 13
        val ifdSize = 2 + entries * 12 + 4
        val headerSize = 8
        var cursor = headerSize + ifdSize
        val bitsOffset = cursor; cursor += 8
        val resolutionOffset = cursor; cursor += 16
        val offsetsOffset = cursor; cursor += 4 * strips.size
        val countsOffset = cursor; cursor += 4 * strips.size
        val dataOffset = cursor

        val w = ByteWriter(littleEndian = true)
        w.ascii("II"); w.u16(42); w.u32(headerSize)
        w.u16(entries)
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            w.u16(tag); w.u16(type); w.u32(count)
            if (type == 3 && count == 1) { w.u16(value); w.u16(0) } else w.u32(value)
        }
        val bits = if (sixteenBit) 16 else 8
        entry(256, 4, 1, width)                 // ImageWidth
        entry(257, 4, 1, height)                // ImageLength
        entry(258, 3, 4, bitsOffset)            // BitsPerSample
        entry(259, 3, 1, 8)                     // Compression: Deflate
        entry(262, 3, 1, 2)                     // RGB
        entry(273, 4, strips.size, if (strips.size == 1) dataOffset else offsetsOffset)  // StripOffsets
        entry(277, 3, 1, 4)                     // SamplesPerPixel
        entry(278, 4, 1, ROWS_PER_STRIP)        // RowsPerStrip
        entry(279, 4, strips.size, if (strips.size == 1) strips[0].size else countsOffset)  // StripByteCounts
        entry(282, 5, 1, resolutionOffset)      // XResolution
        entry(283, 5, 1, resolutionOffset + 8)  // YResolution
        entry(296, 3, 1, 2)                     // Zoll
        entry(338, 3, 1, 2)                     // ExtraSamples: gerades Alpha
        w.u32(0)
        repeat(4) { w.u16(bits) }
        repeat(2) { w.u32(dpi.coerceAtLeast(1)); w.u32(1) }
        var offset = dataOffset
        for (s in strips) { w.u32(offset); offset += s.size }
        for (s in strips) w.u32(s.size)
        for (s in strips) w.bytes(s)
        return w.toByteArray()
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater(6)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream(raw.size / 2 + 64)
        val buf = ByteArray(64 * 1024)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- Lesen

    private class Ifd(val tags: Map<Int, LongArray>, val next: Long)

    /** Größe der ersten Seite, ohne Pixel zu lesen. */
    fun size(data: ByteArray): Pair<Int, Int> {
        val r = reader(data)
        val ifd = readIfd(r, r.u32())
        return dims(ifd)
    }

    /** Alle Seiten, höchstens [maxPages]. */
    fun read(data: ByteArray, maxPages: Int = 64): List<TiffPage> {
        val r = reader(data)
        var offset = r.u32()
        val pages = ArrayList<TiffPage>()
        val seen = HashSet<Long>()
        while (offset != 0L && pages.size < maxPages && seen.add(offset)) {
            val ifd = readIfd(r, offset)
            pages += decode(data, ifd, r.littleEndian)
            offset = ifd.next
        }
        if (pages.isEmpty()) throw UnsupportedImageException("Keine Seite")
        return pages
    }

    private fun reader(data: ByteArray): ByteReader {
        val r = ByteReader(data)
        val order = r.ascii(2)
        r.littleEndian = when (order) {
            "II" -> true
            "MM" -> false
            else -> throw UnsupportedImageException("Kein TIFF")
        }
        if (r.u16() != 42) throw UnsupportedImageException("BigTIFF wird nicht unterstützt")
        return r
    }

    private fun readIfd(r: ByteReader, offset: Long): Ifd {
        if (offset >= r.data.size) throw UnsupportedImageException("IFD außerhalb")
        r.pos = offset.toInt()
        val n = r.u16()
        val tags = HashMap<Int, LongArray>()
        repeat(n) {
            val tag = r.u16()
            val type = r.u16()
            val count = r.len32()
            val size = when (type) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9, 13 -> 4; 5, 10, 12 -> 8; 16, 17, 18 -> 8; else -> 1 } * count
            val valuePos = r.pos
            val at = if (size <= 4) valuePos else r.len32()
            r.pos = valuePos + 4
            if (count in 1..1_000_000 && at.toLong() + size <= r.data.size) {
                val v = ByteReader(r.data, at, r.littleEndian)
                tags[tag] = LongArray(count) {
                    when (type) {
                        3 -> v.u16().toLong()
                        4, 13 -> v.u32()
                        5 -> { val num = v.u32(); val den = v.u32(); if (den == 0L) 0 else num / den }
                        else -> v.u8().toLong()
                    }
                }
            }
        }
        val next = if (r.remaining >= 4) r.u32() else 0L
        return Ifd(tags, next)
    }

    private fun dims(ifd: Ifd): Pair<Int, Int> {
        val w = ifd.tags[256]?.firstOrNull()?.toInt() ?: 0
        val h = ifd.tags[257]?.firstOrNull()?.toInt() ?: 0
        if (w <= 0 || h <= 0 || w > 30000 || h > 30000) throw UnsupportedImageException("Größe")
        return w to h
    }

    private fun decode(data: ByteArray, ifd: Ifd, little: Boolean): TiffPage {
        val (width, height) = dims(ifd)
        val t = ifd.tags
        val compression = t[259]?.first()?.toInt() ?: 1
        val photometric = t[262]?.first()?.toInt() ?: 1
        val samples = t[277]?.first()?.toInt() ?: 1
        val bits = t[258]?.first()?.toInt() ?: 1
        val planar = t[284]?.first()?.toInt() ?: 1
        val predictor = t[317]?.first()?.toInt() ?: 1
        val extra = t[338]?.firstOrNull()?.toInt() ?: 0
        if (bits != 8 && bits != 16) throw UnsupportedImageException("Bittiefe $bits")
        if (planar != 1) throw UnsupportedImageException("Getrennte Ebenen")
        if (photometric !in listOf(0, 1, 2, 3)) throw UnsupportedImageException("Farbmodell $photometric")
        if (compression !in listOf(1, 5, 8, 32946, 32773)) throw UnsupportedImageException("Kompression $compression")
        val bps = bits / 8
        val pixelBytes = samples * bps

        val tiled = t.containsKey(322)
        val blockW = if (tiled) t[322]!!.first().toInt() else width
        val blockH = if (tiled) (t[323]?.first()?.toInt() ?: height) else (t[278]?.first()?.toInt() ?: height).coerceIn(1, height)
        val offsets = (if (tiled) t[324] else t[273]) ?: throw UnsupportedImageException("Keine Bilddaten")
        val counts = (if (tiled) t[325] else t[279]) ?: throw UnsupportedImageException("Keine Bilddaten")
        val across = (width + blockW - 1) / blockW
        val raw = ByteArray(width * height * pixelBytes)
        val blockRowBytes = blockW * pixelBytes
        for (b in offsets.indices) {
            val bx = if (tiled) (b % across) * blockW else 0
            val by = if (tiled) (b / across) * blockH else b * blockH
            if (by >= height) break
            val rows = if (tiled) blockH else minOf(blockH, height - by)
            val expected = blockRowBytes * rows
            val start = offsets[b].toInt()
            val length = minOf(counts.getOrElse(b) { 0 }.toInt(), data.size - start)
            if (start < 0 || length <= 0) continue
            val block = decompress(data, start, length, expected, compression)
            if (predictor == 2) {
                for (y in 0 until rows) for (x in pixelBytes until blockRowBytes) {
                    if (bps == 1) block[y * blockRowBytes + x] = (block[y * blockRowBytes + x] + block[y * blockRowBytes + x - pixelBytes]).toByte()
                }
            }
            for (y in 0 until rows) {
                val cy = by + y
                if (cy >= height) break
                val n = minOf(blockW, width - bx) * pixelBytes
                System.arraycopy(block, y * blockRowBytes, raw, (cy * width + bx) * pixelBytes, n)
            }
        }
        val palette = t[320]
        val out = ByteArray(width * height * 4)
        fun sample(i: Int, s: Int): Int {
            val p = i * pixelBytes + s * bps
            return if (bps == 1) raw[p].toInt() and 0xFF
            else (if (little) raw[p + 1] else raw[p]).toInt() and 0xFF
        }
        val colorSamples = when (photometric) { 2 -> 3; else -> 1 }
        val hasAlpha = samples > colorSamples
        val associated = extra == 1
        for (i in 0 until width * height) {
            val o = i * 4
            when (photometric) {
                0, 1 -> {
                    var g = sample(i, 0)
                    if (photometric == 0) g = 255 - g
                    out[o] = g.toByte(); out[o + 1] = g.toByte(); out[o + 2] = g.toByte()
                }
                2 -> for (c in 0..2) out[o + c] = sample(i, c).toByte()
                3 -> {
                    val idx = if (bps == 1) raw[i * pixelBytes].toInt() and 0xFF else sample(i, 0)
                    val pal = palette ?: throw UnsupportedImageException("Palette fehlt")
                    val n = pal.size / 3
                    for (c in 0..2) out[o + c] = ((pal.getOrElse(c * n + idx) { 0 } shr 8).toInt()).toByte()
                }
            }
            out[o + 3] = if (hasAlpha) sample(i, colorSamples).toByte() else 0xFF.toByte()
        }
        val pixels = if (hasAlpha && associated) out else Alpha.premultiply(out)
        return TiffPage(width, height, pixels)
    }

    private fun decompress(data: ByteArray, start: Int, length: Int, expected: Int, compression: Int): ByteArray {
        val out = ByteArray(expected)
        when (compression) {
            1 -> System.arraycopy(data, start, out, 0, minOf(length, expected))
            32773 -> PackBits.decode(data, start, start + length, out, 0, expected)
            8, 32946 -> {
                val inflater = Inflater()
                inflater.setInput(data, start, length)
                try { inflater.inflate(out) } catch (e: java.util.zip.DataFormatException) {
                    throw UnsupportedImageException("Deflate beschädigt")
                } finally { inflater.end() }
            }
            5 -> Lzw.decode(data, start, length, out)
        }
        return out
    }
}

/** LZW wie in TIFF 6.0 (MSB zuerst, frühe Codeerweiterung). */
internal object Lzw {
    fun decode(src: ByteArray, start: Int, length: Int, out: ByteArray) {
        val prefix = IntArray(4096)
        val suffix = ByteArray(4096)
        for (i in 0 until 256) suffix[i] = i.toByte()
        val stack = ByteArray(4096)
        var next = 258
        var width = 9
        var bitPos = 0L
        val totalBits = length.toLong() * 8
        var old = -1
        var o = 0
        fun read(): Int {
            if (bitPos + width > totalBits) return 257
            var v = 0
            for (k in 0 until width) {
                val p = bitPos + k
                val bit = (src[start + (p shr 3).toInt()].toInt() shr (7 - (p and 7).toInt())) and 1
                v = (v shl 1) or bit
            }
            bitPos += width
            return v
        }
        fun emit(code: Int): Byte {
            var c = code
            var n = 0
            while (c >= 256) { stack[n++] = suffix[c]; c = prefix[c] }
            stack[n++] = suffix[c]
            val first = stack[n - 1]
            while (n > 0 && o < out.size) out[o++] = stack[--n]
            return first
        }
        while (o < out.size) {
            val code = read()
            if (code == 257) break
            if (code == 256) {
                next = 258; width = 9; old = -1
                continue
            }
            if (old < 0) {
                if (code > 255) break
                emit(code)
                old = code
                continue
            }
            val first: Byte
            if (code < next) {
                first = emit(code)
                if (next < 4096) { prefix[next] = old; suffix[next] = first; next++ }
            } else {
                // Code noch nicht in der Tabelle: alter Code + sein erstes Zeichen
                var c = old
                while (c >= 256) c = prefix[c]
                val f = suffix[c]
                if (next < 4096) { prefix[next] = old; suffix[next] = f; next++ }
                emit(next - 1)
            }
            old = code
            if (next + 1 >= (1 shl width) && width < 12) width++
        }
    }
}
