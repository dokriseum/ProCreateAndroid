package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream

/**
 * Animiertes GIF (Spec 08 §6, R04 §4.4): jedes Bild mit eigener Palette (höchstens 256 Farben, bei Transparenz 255 und
 * ein transparenter Eintrag), wahlweise mit Floyd-Steinberg-Fehlerstreuung. Bilder mit wenigen Farben behalten sie
 * genau. Eingabe RGBA8 premultiplied wie vom Kern, Zeile 0 oben, alle Bilder in [width] × [height].
 *
 * [loop]: endlos wiederholen (NETSCAPE-Erweiterung), sonst einmal abspielen. [transparent]: Bildpunkte mit einer Deckung
 * unter [alphaThreshold] (0..255) werden durchsichtig, alle anderen voll deckend; ohne Transparenz zählt die Farbe vor
 * Schwarz (premultiplied), also sollte das Bild dann deckend sein.
 */
class GifEncoder(
    val width: Int,
    val height: Int,
    private val loop: Boolean = true,
    private val transparent: Boolean = false,
    private val alphaThreshold: Int = 128,
    private val dither: Boolean = true,
) {
    private val out = ByteArrayOutputStream()
    private var frames = 0
    private var finished = false

    init {
        require(width in 1..0xFFFF && height in 1..0xFFFF) { "GIF-Größe 1..65535, war ${width}x$height" }
        require(alphaThreshold in 0..255) { "Alpha-Schwelle 0..255" }
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        le16(width)
        le16(height)
        out.write(0x70)  // keine globale Palette, 8 Bit Farbauflösung
        out.write(0)
        out.write(0)
        if (loop) {
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(byteArrayOf(3, 1, 0, 0, 0))  // 0 = endlos
        }
    }

    /** Ein Bild, das [delayCs] Hundertstelsekunden steht (mindestens 1; viele Programme zeigen unter 2 langsamer). */
    fun addFrame(rgba: ByteArray, delayCs: Int) {
        check(!finished) { "GIF ist schon abgeschlossen" }
        require(rgba.size == width * height * 4) { "Bild hat nicht ${width}x$height Bildpunkte" }
        val (palette, indices) = quantize(rgba)
        // Grafiksteuerung: Wartezeit, Transparenz; Bild vor dem nächsten löschen, damit Durchsichtiges nicht nachzieht.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4))
        val disposal = if (transparent) 2 else 1
        out.write((disposal shl 2) or (if (transparent) 1 else 0))
        le16(delayCs.coerceIn(1, 0xFFFF))
        out.write(if (transparent) TRANSPARENT_INDEX else 0)
        out.write(0)
        // Bildbeschreibung mit eigener Palette (256 Einträge).
        out.write(0x2C)
        le16(0)
        le16(0)
        le16(width)
        le16(height)
        out.write(0x80 or 7)
        val table = ByteArray(256 * 3)
        for (i in palette.indices) {
            table[i * 3] = (palette[i] shr 16).toByte()
            table[i * 3 + 1] = (palette[i] shr 8).toByte()
            table[i * 3 + 2] = palette[i].toByte()
        }
        out.write(table)
        out.write(8)
        writeSubBlocks(lzw(indices))
        frames++
    }

    /** Abschließen; liefert die Datei. */
    fun finish(): ByteArray {
        check(frames > 0) { "GIF ohne Bilder" }
        if (!finished) {
            out.write(0x3B)
            finished = true
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------ Farben

    /** Palette (RGB, bis zu 256) und Index je Bildpunkt. */
    private fun quantize(rgba: ByteArray): Pair<IntArray, ByteArray> {
        val n = width * height
        val opaque = BooleanArray(n)
        val rgb = IntArray(n)
        for (i in 0 until n) {
            val a = rgba[i * 4 + 3].toInt() and 0xFF
            opaque[i] = !transparent || a >= alphaThreshold.coerceAtLeast(1)
            rgb[i] = straight(rgba, i, a)
        }
        val slots = if (transparent) 255 else 256
        val first = if (transparent) 1 else 0  // Eintrag 0 ist durchsichtig
        // Wenige Farben: genau übernehmen.
        val exact = LinkedHashMap<Int, Int>()
        for (i in 0 until n) {
            if (!opaque[i]) continue
            if (exact.size > slots) break
            exact.getOrPut(rgb[i]) { exact.size }
        }
        val indices = ByteArray(n)
        if (exact.size <= slots) {
            val palette = IntArray(first + exact.size)
            for ((color, k) in exact) palette[first + k] = color
            for (i in 0 until n) indices[i] = (if (opaque[i]) first + exact.getValue(rgb[i]) else TRANSPARENT_INDEX).toByte()
            return palette to indices
        }
        val colors = medianCut(rgb, opaque, slots)
        val palette = IntArray(first + colors.size)
        colors.copyInto(palette, first)
        val lookup = IntArray(1 shl 15) { -1 }
        fun nearest(r: Int, g: Int, b: Int): Int {
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            val cached = lookup[key]
            if (cached >= 0) return cached
            var best = first
            var bestD = Int.MAX_VALUE
            for (k in first until palette.size) {
                val c = palette[k]
                val dr = ((c shr 16) and 0xFF) - r
                val dg = ((c shr 8) and 0xFF) - g
                val db = (c and 0xFF) - b
                val d = 3 * dr * dr + 4 * dg * dg + 2 * db * db
                if (d < bestD) {
                    bestD = d
                    best = k
                }
            }
            lookup[key] = best
            return best
        }
        if (!dither) {
            for (i in 0 until n) {
                val c = rgb[i]
                indices[i] = (if (opaque[i]) nearest((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF) else TRANSPARENT_INDEX).toByte()
            }
            return palette to indices
        }
        // Floyd-Steinberg: Fehler je Kanal auf die Nachbarn rechts und darunter verteilen (zwei Zeilen Puffer).
        var errCur = IntArray((width + 2) * 3)
        var errNext = IntArray((width + 2) * 3)
        for (y in 0 until height) {
            errNext.fill(0)
            for (x in 0 until width) {
                val i = y * width + x
                if (!opaque[i]) {
                    indices[i] = TRANSPARENT_INDEX.toByte()
                    continue
                }
                val c = rgb[i]
                val e = (x + 1) * 3
                val r = (((c shr 16) and 0xFF) + errCur[e] / 16).coerceIn(0, 255)
                val g = (((c shr 8) and 0xFF) + errCur[e + 1] / 16).coerceIn(0, 255)
                val b = ((c and 0xFF) + errCur[e + 2] / 16).coerceIn(0, 255)
                val k = nearest(r, g, b)
                indices[i] = k.toByte()
                val p = palette[k]
                val er = r - ((p shr 16) and 0xFF)
                val eg = g - ((p shr 8) and 0xFF)
                val eb = b - (p and 0xFF)
                spread(errCur, e + 3, er, eg, eb, 7)
                spread(errNext, e - 3, er, eg, eb, 3)
                spread(errNext, e, er, eg, eb, 5)
                spread(errNext, e + 3, er, eg, eb, 1)
            }
            val t = errCur
            errCur = errNext
            errNext = t
        }
        return palette to indices
    }

    private fun spread(err: IntArray, at: Int, r: Int, g: Int, b: Int, weight: Int) {
        err[at] += r * weight
        err[at + 1] += g * weight
        err[at + 2] += b * weight
    }

    // ------------------------------------------------------------ LZW

    /** LZW mit variabler Codelänge (Mindestlänge 8 Bit), Tabelle bis 4096 Einträge, dann Löschcode. */
    private fun lzw(indices: ByteArray): ByteArray {
        val bits = BitWriter()
        val clear = 256
        val end = 257
        var size = 9
        var next = 258
        // Präfix-Code · 256 + Zeichen → Code; offen adressiert.
        val keys = IntArray(HASH_SIZE) { -1 }
        val values = IntArray(HASH_SIZE)
        bits.write(clear, size)
        if (indices.isEmpty()) {
            bits.write(end, size)
            return bits.finish()
        }
        var prefix = indices[0].toInt() and 0xFF
        for (p in 1 until indices.size) {
            val c = indices[p].toInt() and 0xFF
            val key = (prefix shl 8) or c
            var h = (key * 0x9E3779B1.toInt()).ushr(32 - HASH_BITS)
            var found = -1
            while (keys[h] != -1) {
                if (keys[h] == key) {
                    found = values[h]
                    break
                }
                h = (h + 1) and (HASH_SIZE - 1)
            }
            if (found >= 0) {
                prefix = found
                continue
            }
            bits.write(prefix, size)
            if (next < MAX_CODES) {
                keys[h] = key
                values[h] = next
                if (next == (1 shl size) && size < 12) size++
                next++
            } else {
                bits.write(clear, size)
                keys.fill(-1)
                size = 9
                next = 258
            }
            prefix = c
        }
        bits.write(prefix, size)
        // Der Decoder legt nach diesem Code noch einen Eintrag an und wechselt dann womöglich die Länge.
        if (next < MAX_CODES && next == (1 shl size) && size < 12) size++
        bits.write(end, size)
        return bits.finish()
    }

    private class BitWriter {
        private val buffer = ByteArrayOutputStream()
        private var acc = 0L
        private var count = 0

        fun write(code: Int, size: Int) {
            acc = acc or (code.toLong() shl count)
            count += size
            while (count >= 8) {
                buffer.write((acc and 0xFF).toInt())
                acc = acc ushr 8
                count -= 8
            }
        }

        fun finish(): ByteArray {
            if (count > 0) buffer.write((acc and 0xFF).toInt())
            acc = 0
            count = 0
            return buffer.toByteArray()
        }
    }

    private fun writeSubBlocks(data: ByteArray) {
        var at = 0
        while (at < data.size) {
            val n = minOf(255, data.size - at)
            out.write(n)
            out.write(data, at, n)
            at += n
        }
        out.write(0)
    }

    private fun le16(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    companion object {
        private const val TRANSPARENT_INDEX = 0
        private const val MAX_CODES = 4096
        private const val HASH_BITS = 13
        private const val HASH_SIZE = 1 shl HASH_BITS

        /**
         * Wartezeiten in Hundertstelsekunden für Bilder, die [counts] Frames bei [fps] stehen. Gerundet wird auf der
         * Zeitachse, damit sich keine Fehler aufsummieren; mindestens 2, weil viele Programme kürzere als 1/10 s zeigen.
         */
        fun delays(counts: List<Int>, fps: Int): List<Int> {
            var frames = 0L
            var shown = 0L
            return counts.map { n ->
                frames += n
                val end = (frames * 100 + fps / 2) / fps
                val delay = (end - shown).coerceAtLeast(2)
                shown += delay
                delay.toInt()
            }
        }

        /** Gerade (nicht vormultiplizierte) Farbe als 0xRRGGBB. */
        internal fun straight(rgba: ByteArray, i: Int, a: Int): Int {
            val r = rgba[i * 4].toInt() and 0xFF
            val g = rgba[i * 4 + 1].toInt() and 0xFF
            val b = rgba[i * 4 + 2].toInt() and 0xFF
            if (a == 255 || a == 0) return (r shl 16) or (g shl 8) or b
            fun un(c: Int) = ((c * 255 + a / 2) / a).coerceAtMost(255)
            return (un(r) shl 16) or (un(g) shl 8) or un(b)
        }

        /**
         * Median-Cut: höchstens [count] Farben, die die deckenden Bildpunkte gut abdecken. Auf 5 Bit je Kanal
         * zusammengefasst; geteilt wird jeweils die Box mit der größten gewichteten Spannweite.
         */
        internal fun medianCut(rgb: IntArray, use: BooleanArray, count: Int): IntArray {
            val hist = IntArray(1 shl 15)
            for (i in rgb.indices) {
                if (!use[i]) continue
                val c = rgb[i]
                hist[(((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)]++
            }
            val keys = hist.indices.filter { hist[it] > 0 }.toIntArray()
            if (keys.isEmpty()) return intArrayOf(0)
            val boxes = ArrayList<IntArray>().apply { add(keys) }
            while (boxes.size < count) {
                var pick = -1
                var pickScore = 0L
                var axis = 0
                for ((b, box) in boxes.withIndex()) {
                    if (box.size < 2) continue
                    var weight = 0L
                    val lo = IntArray(3) { 31 }
                    val hi = IntArray(3)
                    for (k in box) {
                        weight += hist[k]
                        for (ch in 0..2) {
                            val v = (k shr (10 - ch * 5)) and 31
                            if (v < lo[ch]) lo[ch] = v
                            if (v > hi[ch]) hi[ch] = v
                        }
                    }
                    var ax = 0
                    for (ch in 1..2) if (hi[ch] - lo[ch] > hi[ax] - lo[ax]) ax = ch
                    val score = (hi[ax] - lo[ax]).toLong() * weight
                    if (score > pickScore) {
                        pickScore = score
                        pick = b
                        axis = ax
                    }
                }
                if (pick < 0) break
                val box = boxes[pick]
                val shift = 10 - axis * 5
                val sorted = box.sortedBy { (it shr shift) and 31 }
                val total = sorted.sumOf { hist[it].toLong() }
                var acc = 0L
                var cut = 1
                for ((j, k) in sorted.withIndex()) {
                    acc += hist[k]
                    if (acc * 2 >= total) {
                        cut = (j + 1).coerceIn(1, sorted.size - 1)
                        break
                    }
                }
                boxes[pick] = sorted.subList(0, cut).toIntArray()
                boxes.add(sorted.subList(cut, sorted.size).toIntArray())
            }
            return IntArray(boxes.size) { b ->
                var w = 0L
                var r = 0L
                var g = 0L
                var bl = 0L
                for (k in boxes[b]) {
                    val h = hist[k].toLong()
                    w += h
                    r += ((k shr 10) and 31) * h
                    g += ((k shr 5) and 31) * h
                    bl += (k and 31) * h
                }
                fun ch(sum: Long) = (((sum * 2 + w) / (2 * w)).toInt() shl 3) or 4
                (ch(r).coerceAtMost(255) shl 16) or (ch(g).coerceAtMost(255) shl 8) or ch(bl).coerceAtMost(255)
            }
        }
    }
}
