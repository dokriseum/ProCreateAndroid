package app.atelier.core.document

/** Ausrichtung des Texts im Rahmen (Spec 08 §4). */
enum class TextAlign { Left, Center, Right, Justify }

/** Schreibrichtung (Spec 13 §7.4); [Auto] = je Absatz nach dem ersten Zeichen mit eindeutiger Richtung. */
enum class TextDirection { Auto, LeftToRight, RightToLeft }

/**
 * Aussehen eines Zeichenbereichs (Spec 13 §7.4). Größe und Grundlinie in Punkt (über die DPI der Leinwand in Pixel),
 * Laufweite und Kerning in em.
 */
data class TextStyle(
    /** Systemfamilie (z. B. „sans-serif") oder importierte Schrift „file:<Dateiname>". */
    val font: String = TextContent.DEFAULT_FONT,
    val sizePt: Float = TextContent.DEFAULT_SIZE_PT,
    /** ARGB, nicht premultiplied. */
    val color: Int = 0xFF000000.toInt(),
    /** Schnitt von 100 (dünn) bis 900 (schwarz). */
    val weight: Int = TextContent.NORMAL,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** Nur Kontur statt Füllung. */
    val outline: Boolean = false,
    /** Großbuchstaben anzeigen; der Text selbst bleibt unverändert. */
    val uppercase: Boolean = false,
    val tracking: Float = 0f,
    /** Nach oben verschoben. */
    val baseline: Float = 0f,
    /** Zusätzlicher Abstand nach dem Zeichen, also zum nächsten. */
    val kerning: Float = 0f,
) {
    init {
        require(sizePt > 0f) { "Schriftgröße muss positiv sein" }
        require(weight in 1..1000) { "Schnitt außerhalb von 1 bis 1000" }
    }

    val bold: Boolean get() = weight >= TextContent.SEMI_BOLD
}

/** Zeichen [start] bis vor [end] in einem eigenen Stil. */
data class TextRun(val start: Int, val end: Int, val style: TextStyle)

/** Was gezeichnet wird: Text nach „Großbuchstaben" und die Stile, lückenlos vom ersten bis zum letzten Zeichen. */
class ShownText(val text: String, val runs: List<TextRun>)

/**
 * Inhalt einer Textebene (Spec 08 §4). Die Pixel der Ebene werden daraus erzeugt, solange sie nicht gerastert ist;
 * Rückgängig, Wiederholen und Laden zeichnen sie daher einfach neu.
 *
 * Schrift, Größe, Farbe und Auszeichnung hier gelten für alle Zeichen außerhalb von [runs]. Die Bereiche sind sortiert,
 * überlappen nicht, sind nie leer und nie gleich dem Grundstil; [restyled] und [edited] halten das ein.
 *
 * [x]/[y] = linke obere Ecke des Rahmens in Leinwandpixeln, [wrapWidth] = Umbruchlänge in Schreibrichtung (0 = kein
 * Umbruch), Zeilenabstand als Faktor.
 */
data class TextContent(
    val text: String = DEFAULT_TEXT,
    val font: String = DEFAULT_FONT,
    val sizePt: Float = DEFAULT_SIZE_PT,
    val color: Int = 0xFF000000.toInt(),
    val align: TextAlign = TextAlign.Left,
    val weight: Int = NORMAL,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val outline: Boolean = false,
    val uppercase: Boolean = false,
    val tracking: Float = 0f,
    val lineSpacing: Float = 1f,
    val baseline: Float = 0f,
    val kerning: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val wrapWidth: Float = 0f,
    val direction: TextDirection = TextDirection.Auto,
    /** Spalten von rechts nach links, Zeichen von oben nach unten. */
    val vertical: Boolean = false,
    val runs: List<TextRun> = emptyList(),
) {
    init {
        require(wrapWidth >= 0f) { "Umbruchlänge darf nicht negativ sein" }
        var last = 0
        for (run in runs) {
            require(run.start >= last && run.end > run.start && run.end <= text.length) { "Zeichenbereich passt nicht zum Text" }
            last = run.end
        }
    }

    /** Grundstil; prüft zugleich die Werte. */
    val style: TextStyle =
        TextStyle(font, sizePt, color, weight, italic, underline, outline, uppercase, tracking, baseline, kerning)

    fun withStyle(s: TextStyle) = copy(
        font = s.font, sizePt = s.sizePt, color = s.color, weight = s.weight, italic = s.italic, underline = s.underline,
        outline = s.outline, uppercase = s.uppercase, tracking = s.tracking, baseline = s.baseline, kerning = s.kerning,
    )

    /** Alle Stile, die vorkommen. */
    val styles: Set<TextStyle> get() = pieces().mapTo(LinkedHashSet()) { it.style }.ifEmpty { setOf(style) }

    fun styleAt(index: Int): TextStyle = runs.firstOrNull { index >= it.start && index < it.end }?.style ?: style

    /** Stil, mit dem an dieser Stelle weitergeschrieben wird: der des Zeichens davor. */
    fun typingStyle(at: Int): TextStyle = (if (text.isEmpty()) style else styleAt((at - 1).coerceIn(text.indices))).copy(kerning = 0f)

    /** Stil eines Bereichs ändern; jedes Zeichen behält, was [change] nicht anfasst. */
    fun restyled(start: Int, end: Int, change: (TextStyle) -> TextStyle): TextContent {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)
        if (from == to) return if (text.isEmpty()) withStyle(change(style)) else this
        return withPieces(text, pieces(0, from) + pieces(from, to).map { it.copy(style = change(it.style)) } + pieces(to, text.length))
    }

    /**
     * Neuer Text aus dem Eingabefeld. Was gleich blieb, behält seinen Stil; Eingefügtes bekommt [typed], sonst den Stil
     * des Ersetzten bzw. des Zeichens davor. [caret] = Schreibmarke danach, sie macht die Stelle eindeutig („aa" → „aaa").
     */
    fun edited(newText: String, caret: Int = newText.length, typed: TextStyle? = null): TextContent {
        if (newText == text) return this
        val shorter = minOf(text.length, newText.length)
        fun sameFromEnd(n: Int) = text[text.length - 1 - n] == newText[newText.length - 1 - n]
        var tail = 0
        while (tail < shorter && tail < newText.length - caret && sameFromEnd(tail)) tail++
        var head = 0
        while (head + tail < shorter && text[head] == newText[head]) head++
        while (head + tail < shorter && sameFromEnd(tail)) tail++
        val oldEnd = text.length - tail
        val newEnd = newText.length - tail
        val added = (typed ?: if (oldEnd > head) styleAt(head) else typingStyle(head)).copy(kerning = 0f)
        if (newText.isEmpty()) return copy(text = "", runs = emptyList()).withStyle(added)
        return withPieces(newText, pieces(0, head) + TextRun(head, newEnd, added) + pieces(oldEnd, text.length))
    }

    /** Lückenlose Bereiche zwischen zwei Stellen, der Grundstil eingeschlossen. */
    private fun pieces(from: Int = 0, to: Int = text.length): List<TextRun> = buildList {
        var at = from
        for (run in runs) {
            if (run.end <= from || run.start >= to) continue
            if (run.start > at) add(TextRun(at, run.start, style))
            add(TextRun(maxOf(run.start, from), minOf(run.end, to), run.style))
            at = minOf(run.end, to)
        }
        if (at < to) add(TextRun(at, to, style))
    }

    /** Setzt Text und aneinandergereihte Bereiche ein; von ihnen zählt nur die Länge. Ein einziger Stil wird Grundstil. */
    private fun withPieces(newText: String, pieces: List<TextRun>): TextContent {
        val merged = ArrayList<TextRun>()
        var at = 0
        for (piece in pieces) {
            val length = piece.end - piece.start
            if (length <= 0) continue
            val last = merged.lastOrNull()
            if (last != null && last.style == piece.style) {
                merged[merged.lastIndex] = last.copy(end = at + length)
            } else {
                merged += TextRun(at, at + length, piece.style)
            }
            at += length
        }
        val only = merged.singleOrNull()
        if (only != null) return copy(text = newText, runs = emptyList()).withStyle(only.style)
        return copy(text = newText, runs = merged.filter { it.style != style })
    }

    /** Was gezeichnet wird. Großschreibung kann länger sein („ß" → „SS"), die Bereiche wandern mit. */
    fun shown(): ShownText {
        val out = StringBuilder()
        val shownRuns = pieces().map { piece ->
            val start = out.length
            val part = text.substring(piece.start, piece.end)
            out.append(if (piece.style.uppercase) part.uppercase() else part)
            TextRun(start, out.length, piece.style)
        }
        return ShownText(out.toString(), shownRuns)
    }

    val displayText: String get() = shown().text

    /** Ebenenname aus dem Text: erste nicht leere Zeile, gekürzt. */
    fun layerName(fallback: String): String =
        text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let {
            if (it.length > MAX_NAME) it.take(MAX_NAME - 1) + "…" else it
        } ?: fallback

    companion object {
        const val DEFAULT_TEXT = "Text"
        const val DEFAULT_FONT = "sans-serif"
        const val DEFAULT_SIZE_PT = 48f
        const val MIN_SIZE_PT = 4f
        const val MAX_SIZE_PT = 600f
        const val FILE_PREFIX = "file:"
        const val NORMAL = 400
        const val SEMI_BOLD = 600
        const val BOLD = 700
        private const val MAX_NAME = 32

        /** Bereiche aus einer Datei: Unpassendes wird beschnitten oder verworfen statt das Laden scheitern zu lassen. */
        fun cleanRuns(length: Int, base: TextStyle, runs: List<TextRun>): List<TextRun> {
            var last = 0
            return runs.sortedBy { it.start }.mapNotNull { run ->
                val start = run.start.coerceIn(last, length)
                val end = run.end.coerceIn(start, length)
                if (end == start || run.style == base) return@mapNotNull null
                last = end
                TextRun(start, end, run.style)
            }
        }
    }
}
