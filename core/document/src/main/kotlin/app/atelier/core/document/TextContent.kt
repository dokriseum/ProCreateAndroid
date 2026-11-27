package app.atelier.core.document

/** Ausrichtung des Texts im Rahmen (Spec 08 §4). */
enum class TextAlign { Left, Center, Right, Justify }

/**
 * Inhalt einer Textebene (Spec 08 §4). Die Pixel der Ebene werden daraus erzeugt, solange sie nicht gerastert ist;
 * Rückgängig, Wiederholen und Laden zeichnen sie daher einfach neu.
 *
 * [x]/[y] = linke obere Ecke des Rahmens in Leinwandpixeln, [wrapWidth] = Umbruchbreite (0 = kein Umbruch).
 * Größe in Punkt (über die DPI der Leinwand in Pixel), Laufweite in em, Zeilenabstand als Faktor.
 */
data class TextContent(
    val text: String = DEFAULT_TEXT,
    /** Systemfamilie (z. B. „sans-serif") oder importierte Schrift „file:<Dateiname>". */
    val font: String = DEFAULT_FONT,
    val sizePt: Float = DEFAULT_SIZE_PT,
    /** ARGB, nicht premultiplied. */
    val color: Int = 0xFF000000.toInt(),
    val align: TextAlign = TextAlign.Left,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** Nur Kontur statt Füllung. */
    val outline: Boolean = false,
    /** Großbuchstaben anzeigen; der Text selbst bleibt unverändert. */
    val uppercase: Boolean = false,
    val tracking: Float = 0f,
    val lineSpacing: Float = 1f,
    /** Grundlinie in Punkt nach oben verschoben. */
    val baseline: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val wrapWidth: Float = 0f,
) {
    init {
        require(sizePt > 0f) { "Schriftgröße muss positiv sein" }
        require(wrapWidth >= 0f) { "Umbruchbreite darf nicht negativ sein" }
    }

    /** Was gezeichnet wird. */
    val displayText: String get() = if (uppercase) text.uppercase() else text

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
        private const val MAX_NAME = 32
    }
}
