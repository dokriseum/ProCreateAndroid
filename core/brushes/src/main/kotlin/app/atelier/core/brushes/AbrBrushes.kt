package app.atelier.core.brushes

import app.atelier.core.io.formats.ReadGuard
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushStyle
import java.io.IOException

/**
 * Import von Photoshop-Pinseldateien `.abr` (Spec 09 §2): nur die Pinselspitzen (Sampled Tips), jede wird ein
 * eigener Pinsel mit dieser Form. Version 1/2 (Kopf mit Anzahl, Typ 2 = Spitze) und 6/7/10 (`8BIM`-Abschnitte,
 * Spitzen in `samp`, Namen und Abstand in `desc`). Berechnete Spitzen und alle übrigen Einstellungen werden
 * übergangen. Bilder 8 oder 16 Bit, roh oder PackBits; lange Kante höchstens [MAX_SIDE] (größere werden verkleinert).
 * Der Wert 255 deckt voll, wie Weiß in den eigenen Formbildern.
 */
object AbrBrushes {
    const val MAX_SIDE = 2048
    private const val MAX_TIPS = 1000
    private const val MAX_PIXELS = 25_000_000L

    /** Version im Kopf passt (ZIP-Dateien beginnen mit „PK" und fallen nie hierunter). */
    fun looksLike(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val v = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        return when (v) {
            1, 2 -> true
            6, 7, 10 -> String(bytes, 4, 4, Charsets.ISO_8859_1) == "8BIM"
            else -> false
        }
    }

    /**
     * @param fallbackName Set-Name, wenn die Datei mehrere Spitzen hat (die Datei selbst nennt keinen), etwa der Dateiname.
     * @throws IOException wenn keine Spitze lesbar ist.
     */
    fun read(bytes: ByteArray, fallbackName: String? = null): BrushArchive.Contents =
        ReadGuard.run("ABR-Datei") { readAll(bytes, fallbackName) }

    private fun readAll(bytes: ByteArray, fallbackName: String?): BrushArchive.Contents {
        val r = Reader(bytes)
        val tips = try {
            when (val version = r.u16()) {
                1, 2 -> readV12(r, version)
                6, 7, 10 -> readV6(r)
                else -> throw IOException("Unbekannte ABR-Version $version")
            }
        } catch (e: IndexOutOfBoundsException) {
            throw IOException("ABR-Datei abgeschnitten", e)
        }
        if (tips.isEmpty()) throw IOException("Keine Pinselspitzen in der ABR-Datei")
        val brushes = tips.mapIndexed { i, tip ->
            val style = BrushStyle().let { d -> d.copy(spacing = tip.spacing?.coerceIn(0.01f, 4f) ?: d.spacing) }
            BrushArchive.Entry(
                Brush(id = "", name = tip.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Spitze ${i + 1}", style = style),
                mapOf(BrushArchive.Slot.Shape to tip.image),
            )
        }
        return BrushArchive.Contents(if (brushes.size > 1) fallbackName.orEmpty() else null, brushes)
    }

    private class Tip(val image: BrushImage, val name: String?, val spacing: Float?)

    private fun readV12(r: Reader, version: Int): List<Tip> {
        val count = r.u16()
        val tips = mutableListOf<Tip>()
        repeat(count.coerceAtMost(MAX_TIPS)) {
            val type = r.u16()
            val size = r.s32()
            if (size < 0 || size > r.remaining) throw IOException("ABR-Eintrag zu lang")
            val end = r.pos + size
            if (type == 2) {
                r.s32() // unbekannt
                val spacing = r.u16()
                val name = if (version == 2) r.unicode() else null
                r.skip(1 + 8) // Glättung, kurze Grenzen
                runCatching { sampled(r, end) }.getOrNull()?.let { image ->
                    tips += Tip(image, name, spacing.takeIf { it > 0 }?.let { it / 100f })
                }
            }
            r.pos = end
        }
        return tips
    }

    private fun readV6(r: Reader): List<Tip> {
        val sub = r.u16()
        if (sub != 1 && sub != 2) throw IOException("Unbekannte ABR-Unterversion $sub")
        val sections = mutableMapOf<String, IntRange>()
        while (r.remaining >= 12) {
            if (r.ascii(4) != "8BIM") break
            val key = r.ascii(4)
            val len = r.s32()
            if (len < 0 || len > r.remaining) throw IOException("ABR-Abschnitt $key zu lang")
            sections.putIfAbsent(key, r.pos until r.pos + len)
            r.pos += len
            while (r.pos % 4 != 0 && r.remaining > 0) r.pos++ // auf 4 Bytes aufgefüllt
        }
        val samp = sections["samp"] ?: throw IOException("ABR ohne Pinselspitzen")
        val presets = sections["desc"]?.let { presets(r.bytes, it) }.orEmpty()
        val tips = mutableListOf<Tip>()
        r.pos = samp.first
        val sampEnd = samp.last + 1
        while (sampEnd - r.pos >= 4 && tips.size < MAX_TIPS) {
            val size = r.s32()
            if (size <= 0 || size > sampEnd - r.pos) break
            val start = r.pos
            var end = start + size
            while ((end - start) % 4 != 0 && end < sampEnd) end++
            val keyLen = r.u8()
            val key = r.ascii(keyLen.coerceAtMost(start + size - r.pos))
            r.pos = start + if (sub == 1) 47 else 301 // Schlüssel (37 Bytes) und unbekannte Felder
            runCatching { sampled(r, start + size) }.getOrNull()?.let { image ->
                val preset = presets[key]
                tips += Tip(image, preset?.first, preset?.second)
            }
            r.pos = end
        }
        return tips
    }

    /** Grenzen (lang), Tiefe, Kompression, Bild – gemeinsamer Teil beider Versionen. */
    private fun sampled(r: Reader, end: Int): BrushImage {
        val top = r.s32()
        val left = r.s32()
        val bottom = r.s32()
        val right = r.s32()
        val depth = r.u16()
        val compression = r.u8()
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_PIXELS) throw IOException("ABR-Spitze mit ungültiger Größe")
        if (depth != 8 && depth != 16) throw IOException("ABR-Tiefe $depth")
        val bpp = depth / 8
        val rowBytes = w * bpp
        val raw = ByteArray(rowBytes * h)
        when (compression) {
            0 -> {
                if (raw.size > end - r.pos) throw IOException("ABR-Spitze abgeschnitten")
                System.arraycopy(r.bytes, r.pos, raw, 0, raw.size)
            }
            1 -> {
                val counts = IntArray(h) { r.u16() }
                for (y in 0 until h) {
                    val rowEnd = r.pos + counts[y]
                    if (rowEnd > end) throw IOException("ABR-Spitze abgeschnitten")
                    packBits(r.bytes, r.pos, rowEnd, raw, y * rowBytes, rowBytes)
                    r.pos = rowEnd
                }
            }
            else -> throw IOException("ABR-Kompression $compression")
        }
        val gray = if (bpp == 1) raw else ByteArray(w * h) { raw[it * 2] } // 16 Bit: oberes Byte (Big Endian)
        return shrink(BrushImage(w, h, gray))
    }

    private fun packBits(src: ByteArray, from: Int, to: Int, dst: ByteArray, at: Int, len: Int) {
        var i = from
        var o = at
        val stop = at + len
        while (i < to && o < stop) {
            val n = src[i++].toInt()
            if (n >= 0) {
                val c = minOf(n + 1, to - i, stop - o)
                System.arraycopy(src, i, dst, o, c)
                i += n + 1
                o += c
            } else if (n != -128) {
                if (i >= to) break
                val v = src[i++]
                val c = minOf(1 - n, stop - o)
                dst.fill(v, o, o + c)
                o += c
            }
        }
    }

    /** Flächengemittelt auf höchstens [MAX_SIDE] lange Kante. */
    private fun shrink(image: BrushImage): BrushImage {
        val long = maxOf(image.width, image.height)
        if (long <= MAX_SIDE) return image
        val f = (long + MAX_SIDE - 1) / MAX_SIDE
        val w = image.width / f
        val h = image.height / f
        if (w <= 0 || h <= 0) return image
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (dy in 0 until f) for (dx in 0 until f) sum += image.gray[(y * f + dy) * image.width + x * f + dx].toInt() and 0xFF
            out[y * w + x] = (sum / (f * f)).toByte()
        }
        return BrushImage(w, h, out)
    }

    /**
     * Namen und Abstand je Spitze aus dem Deskriptor in `desc`: sucht der Reihe nach die Schlüssel `Nm  ` (Text),
     * `Spcn` (Prozent) und `sampledData` (Text mit dem Schlüssel der Spitze). Ein Voreinstellungsblock endet mit
     * `sampledData`; sein erster Name und sein letzter Abstand gehören zu dieser Spitze.
     */
    private fun presets(bytes: ByteArray, range: IntRange): Map<String, Pair<String?, Float?>> {
        val out = mutableMapOf<String, Pair<String?, Float?>>()
        var name: String? = null
        var spacing: Float? = null
        var i = range.first
        val end = range.last + 1
        fun at(p: Int, s: String) = p + s.length <= end && s.indices.all { bytes[p + it] == s[it].code.toByte() }
        fun text(p: Int): String? {
            if (p + 4 > end) return null
            val n = Reader(bytes).also { it.pos = p }.s32()
            if (n < 0 || n > 4096 || p + 4 + n * 2 > end) return null
            return String(bytes, p + 4, n * 2, Charsets.UTF_16BE).trimEnd('\u0000')
        }
        while (i < end) {
            when {
                at(i, "Nm  TEXT") -> {
                    if (name == null) name = text(i + 8)
                    i += 8
                }
                at(i, "SpcnUntF#Prc") -> {
                    if (i + 20 <= end) spacing = Double.fromBits(Reader(bytes).also { it.pos = i + 12 }.s64()).toFloat() / 100f
                    i += 12
                }
                at(i, "sampledDataTEXT") -> {
                    text(i + 15)?.let { key -> out[key] = name to spacing?.takeIf { it.isFinite() && it > 0f } }
                    name = null
                    spacing = null
                    i += 15
                }
                else -> i++
            }
        }
        return out
    }

    private class Reader(val bytes: ByteArray) {
        var pos = 0
        val remaining get() = bytes.size - pos
        fun u8(): Int = bytes[pos++].toInt() and 0xFF
        fun u16(): Int = (u8() shl 8) or u8()
        fun s32(): Int = (u16() shl 16) or u16()
        fun s64(): Long = (s32().toLong() shl 32) or (s32().toLong() and 0xFFFFFFFFL)
        fun skip(n: Int) { pos += n }
        fun ascii(n: Int): String = String(bytes, pos, n, Charsets.ISO_8859_1).also { pos += n }
        fun unicode(): String {
            val n = s32()
            if (n < 0 || n * 2 > remaining) throw IOException("ABR-Name zu lang")
            return String(bytes, pos, n * 2, Charsets.UTF_16BE).trimEnd('\u0000').also { pos += n * 2 }
        }
    }
}
