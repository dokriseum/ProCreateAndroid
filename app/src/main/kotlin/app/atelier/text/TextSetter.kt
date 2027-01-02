package app.atelier.text

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.text.TextPaint
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextRun
import app.atelier.core.document.TextStyle
import java.text.Bidi
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * Eigener Satz für das, was StaticLayout nicht kann (Spec 13 §7.4): Kerning zwischen zwei Zeichen und vertikaler Text.
 * Glyphen, Verbindungen und Ersatzschriften kommen weiter von Android ([Canvas.drawTextRun]); hier entstehen Umbruch,
 * Reihenfolge und Lage der Stücke. Waagerecht folgen Zeilenhöhe und Umbruch den Regeln von StaticLayout.
 *
 * „Längs" ist die Schreibrichtung: waagerecht x, vertikal y. Vertikal stehen chinesische, japanische und koreanische
 * Zeichen aufrecht, alles andere liegt um 90° nach rechts gedreht; Spalten laufen von rechts nach links.
 */
internal class TextSetter(private val content: TextContent, fonts: (TextStyle) -> android.graphics.Typeface, private val dpi: Int) : TextSetting {
    private val shown = content.shown()
    private val chars = shown.text.toCharArray()
    private val vertical = content.vertical
    private val paints = shown.runs.associate { it.style to TextRenderer.paint(it.style, fonts(it.style), dpi) }
    private val basePaint = TextRenderer.paint(content.style, fonts(content.style), dpi)

    /** Zusammen gezeichnete Zeichen [start] bis vor [end]; [gap] = Kerning zum nächsten Stück. */
    private class Piece(
        val start: Int, val end: Int, val level: Int, val style: TextStyle, val paint: TextPaint, val upright: Boolean,
        /** Umgebung für Schriften, die Zeichen verbinden. */
        val contextStart: Int, val contextEnd: Int, var gap: Float = 0f,
    ) {
        val rtl get() = level % 2 == 1
    }

    private class Line(
        val pieces: List<Piece>, val rtl: Boolean, val length: Float, val lastOfParagraph: Boolean,
        /** Maße aller Schnitte der Zeile. */
        val metrics: List<Paint.FontMetricsInt>,
    ) {
        /** Längs: Anfang der Zeile; quer: Grundlinie bzw. Mitte der Spalte. */
        var along = 0f
        var across = 0f
    }

    private val advances = FloatArray(chars.size)
    private val lines = ArrayList<Line>()
    override val width: Int
    override val height: Int

    init {
        var start = 0
        while (true) {
            val end = shown.text.indexOf('\n', start).let { if (it < 0) chars.size else it }
            setParagraph(start, end)
            if (end == chars.size) break
            start = end + 1
        }
        val extent = if (content.wrapWidth > 0f) max(1, content.wrapWidth.toInt()) else ceil(lines.maxOf { it.length }).toInt() + 1
        var across = 0
        lines.forEachIndexed { i, line ->
            // Erste und letzte Zeile mit dem Rand der Schrift, wie StaticLayout.
            val ascent = line.metrics.minOf { if (i == 0 && !vertical) it.top else it.ascent }
            val descent = line.metrics.maxOf { if (i == lines.lastIndex && !vertical) it.bottom else it.descent }
            val natural = descent - ascent
            val extra = (natural * (content.lineSpacing - 1f)).let { if (it >= 0) (it + 0.5f).toInt() else -(-it + 0.5f).toInt() }
            line.across = if (vertical) across + natural / 2f else (across - ascent).toFloat()
            across += natural + if (i == lines.lastIndex) 0 else extra
            line.along = start(line, extent)
        }
        val depth = max(1, across)
        width = if (vertical) depth else extent
        height = if (vertical) extent else depth
        if (vertical) lines.forEach { it.across = depth - it.across }
    }

    /** Linker Rand der Zeile. Ganze Pixel wie in Layout.draw, damit Text beim ersten Kerning nicht verrutscht. */
    private fun start(line: Line, extent: Int): Float {
        val whole = line.length.toInt()
        return when (physicalAlign(line.rtl)) {
            TextAlign.Center -> if (line.rtl) {
                ((extent - (-whole and 1.inv())) shr 1) - line.length
            } else {
                ((extent - (whole and 1.inv())) shr 1).toFloat()
            }
            TextAlign.Right -> if (line.rtl) extent - line.length else (extent - whole).toFloat()
            else -> if (line.rtl) whole - line.length else 0f
        }
    }

    /** „Links" heißt bei selbsttätiger Richtung Zeilenanfang, wie in StaticLayout; sonst wirklich links. */
    private fun physicalAlign(rtl: Boolean): TextAlign {
        val auto = content.direction == TextDirection.Auto
        return when (content.align) {
            TextAlign.Center -> TextAlign.Center
            TextAlign.Left -> if (auto && rtl) TextAlign.Right else TextAlign.Left
            TextAlign.Right -> if (auto && rtl) TextAlign.Left else TextAlign.Right
            TextAlign.Justify -> if (rtl) TextAlign.Right else TextAlign.Left
        }
    }

    private fun setParagraph(from: Int, to: Int) {
        if (from == to) {
            // Leere Zeile: Höhe nach dem Stil an dieser Stelle.
            val style = shown.runs.firstOrNull { from in it.start until it.end }?.style ?: shown.runs.lastOrNull()?.style
            val paint = style?.let(paints::getValue) ?: basePaint
            addLine(emptyList(), content.direction == TextDirection.RightToLeft, 0f, true, paint)
            return
        }
        val flag = when (content.direction) {
            TextDirection.Auto -> Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT
            TextDirection.LeftToRight -> Bidi.DIRECTION_LEFT_TO_RIGHT
            TextDirection.RightToLeft -> Bidi.DIRECTION_RIGHT_TO_LEFT
        }
        val bidi = Bidi(chars, from, null, 0, to - from, flag)
        val clusters = boundaries(BreakIterator.getCharacterInstance(Locale.getDefault()), from, to)
        val pieces = (0 until bidi.runCount).flatMap { r ->
            val start = from + bidi.getRunStart(r)
            val end = from + bidi.getRunLimit(r)
            shown.runs.filter { it.end > start && it.start < end }.flatMap { run ->
                split(maxOf(start, run.start), minOf(end, run.end), run, bidi.getRunLevel(r), start, end, clusters)
            }
        }
        pieces.forEach(::measure)
        pieces.zipWithNext { a, b -> if (a.style.kerning != 0f) a.gap += pairCorrection(a, b) }
        breakLines(pieces, from, to, clusters, !bidi.baseIsLeftToRight())
    }

    private fun boundaries(breaks: BreakIterator, from: Int, to: Int): List<Int> {
        breaks.setText(String(chars, from, to - from))
        return generateSequence(breaks.first()) { breaks.next().takeIf { n -> n != BreakIterator.DONE } }.map { it + from }.toList()
    }

    /** Ein Stück je Stil; nach jedem Zeichen mit Kerning und um jedes aufrechte Zeichen wird getrennt. */
    private fun split(from: Int, to: Int, run: TextRun, level: Int, contextStart: Int, contextEnd: Int, clusters: List<Int>): List<Piece> {
        val paint = paints.getValue(run.style)
        val kerned = run.style.kerning * paint.textSize
        val inner = clusters.filter { it in (from + 1) until to }
        val out = ArrayList<Piece>()
        var start = from
        for ((i, end) in (inner + to).withIndex()) {
            val upright = vertical && isUpright(if (i == 0) from else inner[i - 1], paint)
            val nextUpright = vertical && end < to && isUpright(end, paint)
            if (end == to || upright || nextUpright || kerned != 0f) {
                out += Piece(start, end, level, run.style, paint, upright, contextStart, contextEnd, gap = kerned)
                start = end
            }
        }
        return out
    }

    private fun isUpright(at: Int, paint: TextPaint): Boolean {
        val code = Character.codePointAt(chars, at)
        return when (UCharacter.getIntPropertyValue(code, UProperty.VERTICAL_ORIENTATION)) {
            UCharacter.VerticalOrientation.UPRIGHT, UCharacter.VerticalOrientation.TRANSFORMED_UPRIGHT -> true
            // Klammern und Längungszeichen: aufrecht nur, wenn die Schrift eine senkrechte Form dafür hat.
            UCharacter.VerticalOrientation.TRANSFORMED_ROTATED -> {
                val text = String(Character.toChars(code))
                val plain = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
                val turned = Rect().also { uprightPaint(paint).getTextBounds(text, 0, text.length, it) }
                plain != turned
            }
            else -> false
        }
    }

    private fun uprightPaint(paint: TextPaint) = TextPaint(paint).apply {
        fontFeatureSettings = "\"vert\""
        letterSpacing = 0f
        isUnderlineText = false
    }

    private fun measure(piece: Piece) {
        if (piece.upright) {
            advances[piece.start] = piece.paint.textSize * (1f + piece.style.tracking)
            return
        }
        piece.paint.getTextRunAdvances(
            chars, piece.start, piece.end - piece.start, piece.contextStart, piece.contextEnd - piece.contextStart, piece.rtl,
            advances, piece.start,
        )
    }

    /** Paarabstand der Schrift selbst, der durch das getrennte Zeichnen sonst verloren ginge. */
    private fun pairCorrection(a: Piece, b: Piece): Float {
        if (a.upright || b.upright || a.level != b.level || a.style.copy(kerning = 0f) != b.style.copy(kerning = 0f)) return 0f
        val both = a.paint.getTextRunAdvances(
            chars, a.start, b.end - a.start, a.contextStart, a.contextEnd - a.contextStart, a.rtl, null, 0,
        )
        return both - advance(a.start, a.end) - advance(b.start, b.end)
    }

    private fun advance(from: Int, to: Int): Float {
        var sum = 0f
        for (i in from until to) sum += advances[i]
        return sum
    }

    private fun isSpace(c: Char) = c == ' ' || c == '\t' || c == '\u3000'

    /** Länge der Zeichen ohne Leerraum am Ende und ohne Kerning danach. */
    private fun length(pieces: List<Piece>, from: Int, to: Int): Float {
        var end = to
        while (end > from && isSpace(chars[end - 1])) end--
        var sum = advance(from, end)
        for (p in pieces) if (p.end > from && p.end < end) sum += p.gap
        return sum
    }

    /** Füllt Zeile für Zeile; passt schon das erste Wort nicht, wird zwischen Zeichen getrennt. */
    private fun breakLines(pieces: List<Piece>, from: Int, to: Int, clusters: List<Int>, rtl: Boolean) {
        if (content.wrapWidth <= 0f) {
            addLine(pieces, rtl, length(pieces, from, to), true, null)
            return
        }
        val limit = max(1, content.wrapWidth.toInt()).toFloat()
        val words = boundaries(BreakIterator.getLineInstance(Locale.getDefault()), from, to)
        var start = from
        while (start < to) {
            fun lastFitting(stops: List<Int>) = stops.filter { it > start }.takeWhile { length(pieces, start, it) <= limit }.lastOrNull()
            val end = lastFitting(words) ?: lastFitting(clusters) ?: clusters.first { it > start }
            val part = pieces.filter { it.end > start && it.start < end }.map { p ->
                if (p.start >= start && p.end <= end) {
                    p
                } else {
                    val last = minOf(p.end, end)
                    Piece(maxOf(p.start, start), last, p.level, p.style, p.paint, p.upright, p.contextStart, p.contextEnd, if (last == p.end) p.gap else 0f)
                }
            }
            addLine(part, rtl, length(pieces, start, end), end == to, null)
            start = end
        }
    }

    private fun addLine(logical: List<Piece>, rtl: Boolean, length: Float, lastOfParagraph: Boolean, empty: TextPaint?) {
        // Leerraum am Ende zählt nicht zur Zeile und würde bei gemischter Richtung mitten hinein geraten.
        val trimmed = logical.toMutableList()
        while (trimmed.size > 1 && (trimmed.last().start until trimmed.last().end).all { isSpace(chars[it]) }) trimmed.removeAt(trimmed.lastIndex)
        trimmed.lastOrNull()?.let { p ->
            var end = p.end
            while (end > p.start + 1 && isSpace(chars[end - 1])) end--
            if (end < p.end) trimmed[trimmed.lastIndex] = Piece(p.start, end, p.level, p.style, p.paint, p.upright, p.contextStart, p.contextEnd)
        }
        trimmed.lastOrNull()?.gap = 0f
        val order: Array<Any> = trimmed.toTypedArray()
        if (order.isNotEmpty()) Bidi.reorderVisually(ByteArray(order.size) { trimmed[it].level.toByte() }, 0, order, 0, order.size)
        val metrics = (empty?.let(::listOf) ?: logical.map { it.paint }.distinct()).map { it.fontMetricsInt }
        lines += Line(order.map { it as Piece }, rtl, length, lastOfParagraph, metrics)
    }

    override fun draw(canvas: Canvas) {
        for (line in lines) {
            val free = (if (vertical) height else width) - line.length
            val justify = content.align == TextAlign.Justify && !line.lastOfParagraph && free > 0f
            // Blocksatz: freier Platz auf die Leerzeichen, vertikal auch zwischen die aufrechten Zeichen.
            val spaces = line.pieces.sumOf { p -> (p.start until p.end).count { chars[it] == ' ' } }
            val joints = line.pieces.indices.count { it < line.pieces.lastIndex && line.pieces[it].upright }
            val stretch = if (justify && spaces + joints > 0) free / (spaces + joints) else 0f
            var along = if (stretch != 0f) 0f else line.along
            line.pieces.forEachIndexed { i, piece ->
                // In einem Stück von rechts nach links liegt das nächste Zeichen links davon.
                if (piece.rtl) along += piece.gap
                val inner = if (piece.upright) 0 else (piece.start until piece.end).count { chars[it] == ' ' }
                val length = advance(piece.start, piece.end) + inner * stretch
                drawPiece(canvas, line, piece, along, length, stretch)
                along += length
                if (piece.upright && i < line.pieces.lastIndex) along += stretch
                if (!piece.rtl) along += piece.gap
            }
        }
    }

    private fun drawPiece(canvas: Canvas, line: Line, piece: Piece, along: Float, length: Float, stretch: Float) {
        val shift = TextRenderer.points(piece.style.baseline, dpi)
        val count = piece.end - piece.start
        if (piece.upright) {
            val paint = uprightPaint(piece.paint)
            val size = paint.textSize
            val glyph = paint.getTextRunAdvances(chars, piece.start, count, piece.start, count, false, null, 0)
            canvas.drawTextRun(chars, piece.start, count, piece.start, count, line.across - glyph / 2f + shift, along + size * EM_ASCENT, false, paint)
            if (piece.style.underline) {
                // Vertikal steht die Linie links der Spalte, wie bei den gedrehten Zeichen.
                val x = line.across + shift - size * 0.5f - piece.paint.underlineThickness
                val fill = Paint(piece.paint).apply { style = Paint.Style.FILL }
                canvas.drawRect(x, along, x + max(1f, piece.paint.underlineThickness), along + length, fill)
            }
            return
        }
        val paint = if (stretch == 0f) piece.paint else TextPaint(piece.paint).apply { wordSpacing = stretch }
        val contextCount = piece.contextEnd - piece.contextStart
        if (!vertical) {
            canvas.drawTextRun(chars, piece.start, count, piece.contextStart, contextCount, along, line.across - shift, piece.rtl, paint)
            return
        }
        val metrics = paint.fontMetrics
        canvas.save()
        canvas.translate(line.across + (metrics.ascent + metrics.descent) / 2f + shift, along)
        canvas.rotate(90f)
        canvas.drawTextRun(chars, piece.start, count, piece.contextStart, contextCount, 0f, 0f, piece.rtl, paint)
        canvas.restore()
    }

    private companion object {
        /** Grundlinie im Geviert ostasiatischer Schriften. */
        const val EM_ASCENT = 0.88f
    }
}
