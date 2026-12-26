package app.atelier.core.io.formats

import app.atelier.core.document.TextAlign
import kotlin.math.abs

/**
 * Inhalt einer Textebene aus einer Datei, bevor eine Schrift dazu gefunden ist. Maße in Bildpixeln; [left]/[top] ist die
 * linke obere Ecke der gerasterten Schrift, [wrapWidth] die Breite des Textrahmens (0 = kein Umbruch).
 */
data class ImportedText(
    val text: String,
    /** PostScript-Name der Schrift, z. B. „Roboto-Bold". */
    val fontName: String,
    val sizePx: Float,
    /** ARGB, nicht premultiplied. */
    val color: Int,
    val align: TextAlign = TextAlign.Left,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val uppercase: Boolean = false,
    /** Laufweite in em. */
    val tracking: Float = 0f,
    /** Zeilenabstand als Vielfaches der Schriftgröße. */
    val leading: Float = 1.2f,
    val left: Float = 0f,
    val top: Float = 0f,
    val wrapWidth: Float = 0f,
    /** Eine Textebene der App kann den Text so zeigen: eine Schrift, eine Farbe, nicht gedreht oder verzerrt. */
    val simple: Boolean = true,
) {
    fun scaled(f: Float) = copy(sizePx = sizePx * f, left = left * f, top = top * f, wrapWidth = wrapWidth * f)
}

/** Textebenen in PSD: der Abschnitt `TySh` mit Lage, Text und den Schriftdaten (`EngineData`). */
internal object PsdText {

    /** Liest `TySh` ab [r].pos bis [end]; null, wenn sich daraus kein Text gewinnen lässt. */
    fun read(r: ByteReader, end: Int, left: Int, top: Int, cmyk: Boolean): ImportedText? = try {
        ReadGuard.run("PSD-Text") { parse(r, end, left, top, cmyk) }
    } catch (e: java.io.IOException) {
        null  // die gerasterten Pixel sind ja da
    }

    private fun parse(r: ByteReader, end: Int, left: Int, top: Int, cmyk: Boolean): ImportedText? {
        if (r.u16() != 1) return null
        val m = DoubleArray(6) { Double.fromBits(r.s64()) }  // xx, xy, yx, yy, tx, ty
        r.u16()  // Textversion 50
        val descriptor = Descriptor(r, end).read()
        val text = (descriptor["Txt "] as? String)?.trimEnd('\u0000')?.replace("\r\n", "\n")?.replace('\r', '\n')
            ?.replace('\u0003', '\n')?.trimEnd('\n') ?: return null
        val raw = descriptor["EngineData"] as? ByteArray ?: return null
        if (text.isBlank()) return null
        val engine = EngineData(raw).read()
        val dict = engine.map("EngineDict") ?: return null
        val resources = engine.map("ResourceDict") ?: engine.map("DocumentResources") ?: return null
        val fonts = resources.list("FontSet").map { (it as? Map<*, *>)?.get("Name") as? String }
        val runs = dict.map("StyleRun")?.list("RunArray").orEmpty()
            .mapNotNull { run -> run.map("StyleSheet")?.map("StyleSheetData") }
        if (runs.isEmpty()) return null
        // Fehlende Werte stehen im Standardstil der Datei.
        val normal = resources.list("StyleSheetSet").firstOrNull().map("StyleSheetData").orEmpty()
        val styles = runs.map { style(normal + it, fonts, cmyk) }
        val s = styles.first() ?: return null
        val paragraph = dict.map("ParagraphRun")?.list("RunArray")?.firstOrNull().map("ParagraphSheet")?.map("Properties")
        val shape = dict.map("Rendered")?.map("Shapes")?.list("Children")?.firstOrNull().map("Cookie")?.map("Photoshop")
        val box = shape?.list("BoxBounds")?.mapNotNull { (it as? Number)?.toFloat() }?.takeIf { it.size == 4 && shape.number("ShapeType") == 1f }
        val scale = m[3].toFloat()
        val upright = abs(m[1]) < 1e-3 && abs(m[2]) < 1e-3 && scale > 0f && abs(m[0] - m[3]) < 0.02 * abs(m[3])
        val size = s.size * scale
        if (!size.isFinite() || size <= 0f || size > 30_000f) return null
        return ImportedText(
            text = text, fontName = s.font, sizePx = size, color = s.color,
            align = when (paragraph?.number("Justification")?.toInt() ?: 0) {
                0 -> TextAlign.Left
                1 -> TextAlign.Right
                2 -> TextAlign.Center
                else -> TextAlign.Justify
            },
            bold = s.bold, italic = s.italic, underline = s.underline, uppercase = s.caps, tracking = s.tracking,
            leading = s.leading, left = left.toFloat(), top = top.toFloat(),
            wrapWidth = box?.let { (it[2] - it[0]) * scale }?.takeIf { it.isFinite() && it > 0f } ?: 0f,
            simple = upright && styles.all { it == s },
        )
    }

    private data class Style(
        val font: String, val size: Float, val color: Int, val bold: Boolean, val italic: Boolean,
        val underline: Boolean, val caps: Boolean, val tracking: Float, val leading: Float,
    )

    private fun style(m: Map<*, *>, fonts: List<String?>, cmyk: Boolean): Style? {
        val font = fonts.getOrNull(m.number("Font")?.toInt() ?: 0) ?: return null
        val size = m.number("FontSize") ?: 12f
        val auto = m["AutoLeading"] as? Boolean ?: true
        val leading = if (auto) 1.2f else (m.number("Leading") ?: 0f).let { if (it > 0f && size > 0f) it / size else 1.2f }
        return Style(
            font, size, color(m.map("FillColor")?.list("Values").orEmpty(), cmyk),
            bold = m["FauxBold"] == true, italic = m["FauxItalic"] == true, underline = m["Underline"] == true,
            caps = m.number("FontCaps") == 2f, tracking = (m.number("Tracking") ?: 0f) / 1000f, leading = leading,
        )
    }

    /** Deckung zuerst, dann Grau, RGB oder CMYK (0..1); [cmyk] nur zur Sicherheit bei fünf Werten. */
    private fun color(values: List<Any?>, cmyk: Boolean): Int {
        val v = values.mapNotNull { (it as? Number)?.toFloat()?.coerceIn(0f, 1f) }
        fun b(f: Float) = Math.round(f * 255f)
        return when {
            v.size == 5 && cmyk -> 0xFF000000.toInt() or CmykModel.Coated.print8(b(v[1]), b(v[2]), b(v[3]), b(v[4]))
            v.size >= 4 -> (b(v[0]) shl 24) or (b(v[1]) shl 16) or (b(v[2]) shl 8) or b(v[3])
            v.size == 2 -> (b(v[0]) shl 24) or (b(v[1]) * 0x010101)
            else -> 0xFF000000.toInt()
        }
    }

    private fun Any?.map(key: String): Map<*, *>? = (this as? Map<*, *>)?.get(key) as? Map<*, *>
    private fun Map<*, *>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()
    private fun Map<*, *>.number(key: String): Float? = (this[key] as? Number)?.toFloat()?.takeIf { it.isFinite() }

    /** Deskriptor von Photoshop; Schlüssel wie in der Datei. Nur gelesen, was die Textebene braucht, der Rest wird übersprungen. */
    private class Descriptor(private val r: ByteReader, private val end: Int) {
        fun read(): Map<String, Any?> {
            r.u32()  // Version 16
            return body(0)
        }

        private fun body(depth: Int): Map<String, Any?> {
            if (depth > 32) throw UnsupportedImageException("Deskriptor zu tief")
            unicode()
            key()
            val n = r.len32()
            val out = LinkedHashMap<String, Any?>()
            repeat(n) {
                if (r.pos >= end) throw UnsupportedImageException("Deskriptor zu lang")
                out[key()] = value(r.ascii(4), depth)
            }
            return out
        }

        private fun key(): String {
            val n = r.len32()
            return r.ascii(if (n == 0) 4 else n)
        }

        private fun unicode(): String {
            val n = r.len32()
            r.require(n)
            return String(CharArray(n) { r.u16().toChar() }).trimEnd('\u0000')
        }

        private fun value(type: String, depth: Int): Any? = when (type) {
            "TEXT" -> unicode()
            "tdta" -> r.bytes(r.len32())
            "Objc", "GlbO" -> body(depth + 1)
            "VlLs" -> {
                val n = r.len32()
                r.require(n)
                List(n) { value(r.ascii(4), depth + 1) }
            }
            "doub" -> Double.fromBits(r.s64())
            "UntF" -> { r.skip(4); Double.fromBits(r.s64()) }
            "long" -> r.s32()
            "comp" -> r.s64()
            "bool" -> r.u8() != 0
            "enum" -> { key(); key() }
            "type", "GlbC" -> { unicode(); key() }
            "alis" -> { r.skip(r.len32()); null }
            else -> throw UnsupportedImageException("Deskriptor-Typ $type")
        }
    }

    /** Schriftdaten in einer PDF-ähnlichen Schreibweise: `<< /Name wert >>`, `[ … ]`, `(Text)`, Zahlen, true/false. */
    internal class EngineData(private val b: ByteArray) {
        private var i = 0

        fun read(): Map<*, *> = value(0) as? Map<*, *> ?: throw UnsupportedImageException("Schriftdaten")

        private fun at(k: Int) = if (k < b.size) b[k].toInt().toChar() else '\u0000'

        private fun space() {
            while (i < b.size && b[i] in 0..32) i++
        }

        private fun value(depth: Int): Any? {
            if (depth > 64) throw UnsupportedImageException("Schriftdaten zu tief")
            space()
            if (i >= b.size) throw UnsupportedImageException("Schriftdaten zu Ende")
            return when {
                at(i) == '<' && at(i + 1) == '<' -> {
                    i += 2
                    val out = LinkedHashMap<String, Any?>()
                    while (true) {
                        space()
                        if (at(i) == '>' && at(i + 1) == '>') { i += 2; break }
                        if (at(i) != '/') throw UnsupportedImageException("Schriftdaten: Name erwartet")
                        i++
                        out[word()] = value(depth + 1)
                    }
                    out
                }
                at(i) == '[' -> {
                    i++
                    val out = ArrayList<Any?>()
                    while (true) {
                        space()
                        if (at(i) == ']') { i++; break }
                        out += value(depth + 1)
                    }
                    out
                }
                at(i) == '(' -> string()
                at(i) == '/' -> { i++; word() }
                else -> when (val w = word()) {
                    "true" -> true
                    "false" -> false
                    "" -> throw UnsupportedImageException("Schriftdaten: Zeichen ${at(i)}")
                    else -> w.toDoubleOrNull()
                }
            }
        }

        private fun word(): String {
            val start = i
            while (i < b.size && b[i] !in 0..32 && at(i) !in "[]()<>/") i++
            return String(b, start, i - start, Charsets.ISO_8859_1)
        }

        /** Text in Klammern, meist UTF-16 mit Bytefolge am Anfang; `\` schützt Klammern und sich selbst. */
        private fun string(): String {
            i++
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                if (i >= b.size) throw UnsupportedImageException("Schriftdaten: Text ohne Ende")
                val c = at(i)
                if (c == ')') { i++; break }
                if (c == '\\' && i + 1 < b.size) i++
                out.write(b[i++].toInt())
            }
            val raw = out.toByteArray()
            return if (raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()) String(raw, 2, raw.size - 2, Charsets.UTF_16BE)
            else String(raw, Charsets.ISO_8859_1)
        }
    }
}
