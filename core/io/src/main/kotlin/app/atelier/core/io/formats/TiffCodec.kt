package app.atelier.core.io.formats

import app.atelier.core.io.WorkStep
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Seite eines TIFF: RGBA8 premultiplied, Zeile 0 oben. */
class TiffPage(val width: Int, val height: Int, val pixels: ByteArray)

/**
 * TIFF (Spec 09 §2–3), eigener Codec für Baseline-TIFF.
 *
 * Schreiben: eine Seite RGBA mit geradem Alpha (ExtraSamples = 2), 8 oder 16 Bit je Kanal, Deflate-komprimiert in
 * Streifen zu 64 Zeilen, Auflösung in DPI. 16 Bit erweitert die 8-Bit-Werte der Leinwand (v · 257) oder nimmt die
 * volle Tiefe einer 16-Bit-Leinwand ([writeHalf]). CMYK-Leinwände: [writeCmyk] (Photometric 5, ohne Alpha).
 *
 * Lesen: alle Seiten (IFD-Kette), Graustufen, RGB, Palette, mit oder ohne Alpha (assoziiert oder nicht), 8 oder
 * 16 Bit (16 auf 8 gekürzt), Streifen oder Kacheln, ohne Kompression, PackBits, LZW oder Deflate, horizontale
 * Vorhersage bei 8 Bit, CMYK über das Druckmodell der App ([CmykModel.Coated]). Andere Varianten (JPEG im TIFF,
 * getrennte Ebenen, Farbauszüge ohne CMYK) werden abgelehnt.
 */
object TiffCodec {

    private const val ROWS_PER_STRIP = 64

    /** So viele Einzelwerte darf eine Seite in ihren Tags haben (Streifen, Palette). */
    private const val MAX_TAG_VALUES = 4_000_000L

    // ---------------------------------------------------------------- Schreiben

    /** [premultiplied] RGBA8 → TIFF RGBA (16 Bit: v · 257). */
    fun write(width: Int, height: Int, premultiplied: ByteArray, sixteenBit: Boolean, dpi: Int): ByteArray {
        val straight = Alpha.straighten(premultiplied)
        return writeRgba(width, height, if (sixteenBit) 16 else 8, dpi) { i -> (straight[i].toInt() and 0xFF) * 257 }
    }

    /**
     * 16-Bit-Leinwand (Spec 01 §2): [half] RGBA16F premultiplied (8 Byte je Pixel, Halbfloat little endian) → TIFF RGBA
     * mit 16 Bit je Kanal in voller Tiefe.
     */
    fun writeHalf(width: Int, height: Int, half: ByteArray, dpi: Int): ByteArray {
        val straight = Straight.ofHalf(half)
        return writeRgba(width, height, 16, dpi) { i -> straight.unorm16(i) }
    }

    /**
     * CMYK-Leinwand (Spec 09 §2): das Bild auf weißem Papier (ohne Transparenz) mit [model] separiert, TIFF CMYK
     * (Photometric 5, InkSet 1) mit 8 oder 16 Bit. Quelle [premultiplied] RGBA8 oder, wenn gesetzt, [half] RGBA16F.
     */
    fun writeCmyk(
        width: Int,
        height: Int,
        premultiplied: ByteArray,
        half: ByteArray?,
        model: CmykModel,
        sixteenBit: Boolean,
        dpi: Int,
    ): ByteArray {
        val bits = if (sixteenBit) 16 else 8
        val cmyk = FloatArray(4)
        return writeImage(width, height, samples = 4, bits = bits, photometric = 5, alpha = false, dpi = dpi) { y, row ->
            for (x in 0 until width) {
                val p = y * width + x
                if (half != null) {
                    // Auf Weiß: premultiplied + (1 − a)
                    val a = HalfBytes.channel(half, p * 4 + 3).coerceIn(0f, 1f)
                    fun flat(c: Int) = (HalfBytes.channel(half, p * 4 + c) + 1f - a).coerceIn(0f, 1f)
                    model.separateYn(model.yn(flat(0)), model.yn(flat(1)), model.yn(flat(2)), cmyk)
                } else {
                    val a = premultiplied[p * 4 + 3].toInt() and 0xFF
                    fun flat(c: Int) = ((premultiplied[p * 4 + c].toInt() and 0xFF) + 255 - a).coerceAtMost(255)
                    model.separateYn(model.yn8[flat(0)], model.yn8[flat(1)], model.yn8[flat(2)], cmyk)
                }
                for (c in 0 until 4) {
                    val v = cmyk[c]
                    if (sixteenBit) row.put16(x * 4 + c, Math.round(v * 65535f)) else row[x * 4 + c] = Math.round(v * 255f).toByte()
                }
            }
        }
    }

    /** RGBA mit geradem Alpha; [sample] liefert Kanal i (Pixel · 4 + Kanal) als 0…65535. */
    private fun writeRgba(width: Int, height: Int, bits: Int, dpi: Int, sample: (Int) -> Int): ByteArray =
        writeImage(width, height, samples = 4, bits = bits, photometric = 2, alpha = true, dpi = dpi) { y, row ->
            val base = y * width * 4
            for (i in 0 until width * 4) {
                val v = sample(base + i)
                if (bits == 16) row.put16(i, v) else row[i] = ((v + 128) / 257).toByte()
            }
        }

    private fun ByteArray.put16(sample: Int, v: Int) {
        this[sample * 2] = v.toByte()  // Little-Endian
        this[sample * 2 + 1] = (v shr 8).toByte()
    }

    /** Baseline-TIFF mit einer Seite in Deflate-Streifen; [fillRow] schreibt Zeile y (Rohdaten) nach row. */
    private fun writeImage(
        width: Int,
        height: Int,
        samples: Int,
        bits: Int,
        photometric: Int,
        alpha: Boolean,
        dpi: Int,
        fillRow: (Int, ByteArray) -> Unit,
    ): ByteArray {
        val rowBytes = width * samples * (bits / 8)
        val strips = ArrayList<ByteArray>()
        val row = ByteArray(rowBytes)
        var y = 0
        while (y < height) {
            val rows = minOf(ROWS_PER_STRIP, height - y)
            val raw = ByteArray(rows * rowBytes)
            for (r in 0 until rows) {
                fillRow(y + r, row)
                System.arraycopy(row, 0, raw, r * rowBytes, rowBytes)
            }
            strips += deflate(raw)
            y += rows
        }
        val entries = 13  // zuletzt ExtraSamples (RGBA) bzw. InkSet (CMYK)
        val ifdSize = 2 + entries * 12 + 4
        val headerSize = 8
        var cursor = headerSize + ifdSize
        val bitsOffset = cursor; cursor += 2 * samples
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
        entry(256, 4, 1, width)                 // ImageWidth
        entry(257, 4, 1, height)                // ImageLength
        entry(258, 3, samples, bitsOffset)      // BitsPerSample
        entry(259, 3, 1, 8)                     // Compression: Deflate
        entry(262, 3, 1, photometric)           // 2 = RGB, 5 = Separated (CMYK)
        entry(273, 4, strips.size, if (strips.size == 1) dataOffset else offsetsOffset)  // StripOffsets
        entry(277, 3, 1, samples)               // SamplesPerPixel
        entry(278, 4, 1, ROWS_PER_STRIP)        // RowsPerStrip
        entry(279, 4, strips.size, if (strips.size == 1) strips[0].size else countsOffset)  // StripByteCounts
        entry(282, 5, 1, resolutionOffset)      // XResolution
        entry(283, 5, 1, resolutionOffset + 8)  // YResolution
        entry(296, 3, 1, 2)                     // Zoll
        if (alpha) entry(338, 3, 1, 2) else entry(332, 3, 1, 1)  // ExtraSamples: gerades Alpha / InkSet: CMYK
        w.u32(0)
        repeat(samples) { w.u16(bits) }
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
    fun size(data: ByteArray): Pair<Int, Int> = ReadGuard.run("TIFF") {
        val r = reader(data)
        dims(readIfd(r, r.u32()))
    }

    /** Alle Seiten, höchstens [maxPages]. */
    fun read(data: ByteArray, maxPages: Int = 64, step: WorkStep = WorkStep.None): List<TiffPage> =
        ReadGuard.run("TIFF") { readPages(data, maxPages, step) }

    private fun readPages(data: ByteArray, maxPages: Int, step: WorkStep): List<TiffPage> {
        val r = reader(data)
        var used = 0L
        var offset = r.u32()
        val pages = ArrayList<TiffPage>()
        val seen = HashSet<Long>()
        while (offset != 0L && pages.size < maxPages && seen.add(offset)) {
            val ifd = readIfd(r, offset)
            // Die Zahl der Seiten steht nirgends: der Fortschritt nähert sich dem Ende nur an.
            step.at(pages.size / (pages.size + 4f))
            val (w, h) = dims(ifd)
            used += w.toLong() * h * 4
            ReadGuard.bytes(used)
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
        var values = 0L
        repeat(n) {
            val tag = r.u16()
            val type = r.u16()
            val count = r.len32()
            val size = count * when (type) { 3, 8 -> 2L; 4, 9, 13 -> 4L; 5, 10, 12, 16, 17, 18 -> 8L; else -> 1L }
            val valuePos = r.pos
            val at = if (size <= 4) valuePos else r.len32()
            r.pos = valuePos + 4
            values += count
            if (count in 1..1_000_000 && values <= MAX_TAG_VALUES && at + size <= r.data.size) {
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
        if (photometric !in listOf(0, 1, 2, 3, 5)) throw UnsupportedImageException("Farbmodell $photometric")
        if (photometric == 5 && (samples < 4 || (t[332]?.first()?.toInt() ?: 1) != 1)) {
            throw UnsupportedImageException("Farbauszüge ohne CMYK")
        }
        if (compression !in listOf(1, 5, 8, 32946, 32773)) throw UnsupportedImageException("Kompression $compression")
        if (samples !in 1..64) throw UnsupportedImageException("$samples Kanäle")
        if (photometric == 2 && samples < 3) throw UnsupportedImageException("$samples Kanäle")
        val bps = bits / 8
        val pixelBytes = samples * bps

        val tiled = t.containsKey(322)
        val blockW = if (tiled) t[322]!!.first().toInt() else width
        val blockH = if (tiled) (t[323]?.first()?.toInt() ?: height) else (t[278]?.first()?.toInt() ?: height).coerceIn(1, height)
        val offsets = (if (tiled) t[324] else t[273]) ?: throw UnsupportedImageException("Keine Bilddaten")
        val counts = (if (tiled) t[325] else t[279]) ?: throw UnsupportedImageException("Keine Bilddaten")
        if (blockW !in 1..65536 || blockH !in 1..65536) throw UnsupportedImageException("Kachelgröße ${blockW}x$blockH")
        ReadGuard.buffers(width, height, pixelBytes)
        ReadGuard.buffers(blockW, blockH, pixelBytes)
        ReadGuard.buffers(width, height, 4)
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
        val colorSamples = when (photometric) { 2 -> 3; 5 -> 4; else -> 1 }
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
                5 -> {
                    // Ohne eingebettetes Profil mit dem Druckmodell der App (wie die Druckvorschau).
                    val rgb = CmykModel.Coated.print8(sample(i, 0), sample(i, 1), sample(i, 2), sample(i, 3))
                    out[o] = (rgb shr 16).toByte(); out[o + 1] = (rgb shr 8).toByte(); out[o + 2] = rgb.toByte()
                }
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
