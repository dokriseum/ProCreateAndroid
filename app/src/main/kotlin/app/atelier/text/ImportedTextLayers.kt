package app.atelier.text

import android.graphics.Rect
import app.atelier.core.document.TextContent
import app.atelier.core.io.formats.ImportedText
import java.nio.ByteBuffer

/**
 * Textebenen aus anderen Programmen (Spec 13 §1.5): ist die Schrift da und kann eine Textebene den Text so zeigen, wird
 * sie eine; sonst bleibt das gerasterte Bild, und [missing] nennt den Grund für den Hinweis.
 */
class ImportedTextLayers(private val fonts: FontLibrary, private val dpi: Int) {
    /** Schriften, die fehlen (PostScript-Namen). */
    val missing = LinkedHashSet<String>()

    /** Als Bild übernommene Textebenen, gleich aus welchem Grund. */
    var rasterized = 0
        private set

    fun content(text: ImportedText): TextContent? {
        val match = fonts.match(text.fontName)
        if (match == null) missing += text.fontName
        if (match == null || !text.simple) {
            rasterized++
            return null
        }
        val base = TextContent(
            text = text.text, font = match.id, sizePt = (text.sizePx * 72f / dpi).coerceAtLeast(0.1f), color = text.color,
            align = text.align, weight = if (text.bold || match.bold) TextContent.BOLD else TextContent.NORMAL,
            italic = text.italic || match.italic, underline = text.underline,
            uppercase = text.uppercase, tracking = text.tracking, wrapWidth = text.wrapWidth,
        )
        // Der Zeilenabstand der Datei bezieht sich auf die Schriftgröße, hier auf die Zeilenhöhe der Schrift.
        val natural = TextRenderer.paint(base.style, fonts.typeface(base.style), dpi).fontSpacing
        val spaced = if (natural > 0f) base.copy(lineSpacing = (text.leading * text.sizePx / natural).coerceIn(0.5f, 3f)) else base
        // Die Datei nennt die linke obere Ecke der Schrift selbst, nicht die des Rahmens.
        val layout = TextRenderer.layout(spaced, fonts::typeface, dpi)
        val shown = spaced.displayText
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        val ink = Rect()
        for (line in 0 until layout.lineCount) {
            layout.paint.getTextBounds(shown, layout.getLineStart(line), layout.getLineVisibleEnd(line), ink)
            if (ink.isEmpty) continue
            left = minOf(left, layout.getLineLeft(line) + ink.left)
            top = minOf(top, (layout.getLineBaseline(line) + ink.top).toFloat())
        }
        if (left == Float.MAX_VALUE) return spaced.copy(x = text.left, y = text.top)
        return spaced.copy(x = text.left - left, y = text.top - top)
    }
}

/** Gefundene Schrift; Schnitte, die nur im Namen stehen, als Schalter. */
data class FontMatch(val id: String, val bold: Boolean = false, val italic: Boolean = false)

/** Systemschriften, die hinter den Familien von Android stehen; [name] ist ein PostScript-Name wie „Roboto-Bold". */
internal fun systemFont(name: String): FontMatch? {
    val family = name.substringBefore('-').lowercase()
    var style = name.substringAfter('-', "Regular").lowercase()
    val italic = style.endsWith("italic") || style.endsWith("oblique")
    if (italic) style = style.removeSuffix("italic").removeSuffix("oblique").ifEmpty { "regular" }
    val bold = style == "bold"
    val plain = bold || style == "regular"
    val id = when (family) {
        "roboto" -> when {
            plain -> "sans-serif"
            style == "light" -> "sans-serif-light"
            style == "medium" -> "sans-serif-medium"
            else -> null
        }
        "robotocondensed" -> "sans-serif-condensed".takeIf { plain }
        "notoserif" -> "serif".takeIf { plain }
        "droidsansmono" -> "monospace".takeIf { style == "regular" }
        "cutivemono" -> "serif-monospace".takeIf { style == "regular" }
        "comingsoon" -> "casual".takeIf { style == "regular" }
        "dancingscript" -> "cursive".takeIf { plain }
        "carroisgothicsc" -> "sans-serif-smallcaps".takeIf { style == "regular" }
        else -> null
    }
    return id?.let { FontMatch(it, bold, italic) }
}

/** PostScript-Name (Tabelle `name`, Eintrag 6) einer TTF-, OTF- oder TTC-Datei; null, wenn er fehlt oder unlesbar ist. */
internal fun postScriptName(font: ByteBuffer): String? = try {
    // ByteBuffer liest von Haus aus Big Endian, wie die Datei.
    fun u16(at: Int) = font.getShort(at).toInt() and 0xFFFF
    val start = if (font.getInt(0) == 0x74746366) font.getInt(12) else 0  // „ttcf": erste Schrift der Sammlung
    val table = (0 until u16(start + 4)).map { start + 12 + it * 16 }.firstOrNull { font.getInt(it) == 0x6E616D65 }  // „name"
    table?.let { entry ->
        val base = font.getInt(entry + 8)
        val strings = base + u16(base + 4)
        (0 until u16(base + 2)).map { base + 6 + it * 12 }.filter { u16(it + 6) == 6 }.firstNotNullOfOrNull { record ->
            val length = u16(record + 8)
            val at = strings + u16(record + 10)
            val raw = ByteArray(length) { font.get(at + it) }
            val platform = u16(record)
            String(raw, if (platform == 1) Charsets.ISO_8859_1 else Charsets.UTF_16BE).takeIf { it.isNotBlank() }
        }
    }
} catch (e: IndexOutOfBoundsException) {
    null
}
