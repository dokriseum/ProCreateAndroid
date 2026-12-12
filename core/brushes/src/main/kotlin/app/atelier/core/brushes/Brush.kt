package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import kotlinx.serialization.Serializable

/**
 * Ein Pinsel der Bibliothek (Spec 03 §1): Parameter, Form- und Körnungsbild und die Startwerte der Seitenleiste.
 * Malen, Wischen und Radieren nutzen denselben Pinsel.
 *
 * [shape] und [grain] benennen Bilder (siehe [BrushTextures]); `style.shape` und `style.grain` bleiben in der Datei 0
 * und werden erst beim Übergeben an die Engine gesetzt ([BrushImageIds]).
 */
@Serializable
data class Brush(
    val id: String,
    val name: String,
    val style: BrushStyle = BrushStyle(),
    val shape: String? = null,
    val grain: String? = null,
    /** Startwert des Größen-Sliders 0..1 (Seitenleiste). */
    val size: Float = ToolValues.DEFAULT_SIZE,
    /** Startwert des Deckkraft-Sliders 0..1 beim Malen. */
    val opacity: Float = 1f,
    /** Vorschau: Strichstärke relativ zur Vorschauhöhe, für sehr feine oder sehr breite Pinsel. */
    val previewScale: Float = 1f,
    /** Bereich, den Größen- und Deckkraft-Slider abbilden (Spec 03 §3.11). */
    val limits: BrushLimits = BrushLimits(),
    /** Über diesen Pinsel (§3.13): Autor und Erstellzeit (ms seit 1970; 0 = Startpinsel, unbekannt). */
    val author: String = "",
    val created: Long = 0L,
    /** Zurücksetzpunkt (§3.13, R02: genau einer pro Pinsel); null = keiner. */
    val resetPoint: BrushResetPoint? = null,
    /** Zweiter Teil eines Dual Brush (§3.14); null = Einzelpinsel. */
    val dual: BrushPart? = null,
) {
    val isDual: Boolean get() = dual != null

    /** Der zweite Teil als eigener Pinsel (gleiche Id und Seitenleisten-Werte), z. B. zum Bearbeiten im Studio. */
    fun secondaryView(): Brush? = dual?.let { copy(style = it.style, shape = it.shape, grain = it.grain, dual = null) }

    /** Übernimmt Parameter, Form und Körnung von [part] als zweiten Teil. */
    fun withSecondary(part: Brush): Brush =
        copy(dual = BrushPart(part.style, part.shape, part.grain, dual?.combineMode ?: 0))

    /** Stand ohne Zurücksetzpunkt, wie ein Zurücksetzpunkt ihn festhält. */
    fun snapshot(): Brush = copy(resetPoint = null)

    /** Hält den jetzigen Stand als Zurücksetzpunkt fest; ein vorhandener wird ersetzt. */
    fun withResetPoint(now: Long): Brush = copy(resetPoint = BrushResetPoint(now, snapshot()))

    /** Setzt alle Einstellungen auf [state] zurück; Id, Name und Zurücksetzpunkt bleiben. */
    fun resetTo(state: Brush): Brush = state.copy(id = id, name = name, resetPoint = resetPoint)
}

/**
 * Zweiter Teil eines Dual Brush (Spec 03 §3.14, R02 §5): eigene Parameter, Form und Körnung; [combineMode] ist der
 * Code einer Füllmethode (wie `atelier::BlendMode`, 0 = Normal), mit der er auf dem ersten Teil liegt.
 */
@Serializable
data class BrushPart(
    val style: BrushStyle = BrushStyle(),
    val shape: String? = null,
    val grain: String? = null,
    val combineMode: Int = 0,
)

/** Ein Zurücksetzpunkt: Zeitpunkt und Stand des Pinsels. */
@Serializable
data class BrushResetPoint(val created: Long, val brush: Brush)

/**
 * Pinselverhalten (Spec 03 §3.11): Größen- und Deckkraft-Slider der Seitenleiste bilden nur diesen Ausschnitt der
 * vollen Skala ab (Anteile 0..1). Vertauschte Grenzen gelten als Bereich zwischen beiden.
 */
@Serializable
data class BrushLimits(
    val minSize: Float = 0f,
    val maxSize: Float = 1f,
    val minOpacity: Float = 0f,
    val maxOpacity: Float = 1f,
) {
    /** Slider-Wert 0..1 → Wert auf der vollen Größenskala. */
    fun size(slider: Float): Float = map(slider, minSize, maxSize)

    /** Slider-Wert 0..1 → Deckkraft. */
    fun opacity(slider: Float): Float = map(slider, minOpacity, maxOpacity)

    private fun map(slider: Float, a: Float, b: Float): Float {
        val low = minOf(a, b).coerceIn(0f, 1f)
        val high = maxOf(a, b).coerceIn(0f, 1f)
        return low + (high - low) * slider.coerceIn(0f, 1f)
    }
}

/**
 * Ein Pinselset: geordnete Pinsel-Ids, die Bibliothek ([BrushShelf]), zu der es gehört, und ein wählbares Symbol
 * (R02 §2.2). Ohne Symbol gilt das erste Emoji im Namen ([displayIcon]).
 */
@Serializable
data class BrushSet(
    val id: String,
    val name: String,
    val brushIds: List<String> = emptyList(),
    val library: String = BrushShelf.MAIN,
    val icon: String? = null,
) {
    /** Angezeigtes Symbol: das gewählte, sonst das erste Emoji im Namen, sonst keins. */
    val displayIcon: String? get() = icon ?: BrushIcons.firstEmoji(name)
}

/**
 * Eine Bibliothek im Sinne von R02 §2.1 (Bibliothek → Set → Pinsel). Die Sets verweisen über [BrushSet.library] auf
 * sie; [BrushLibrary] hält alle Bibliotheken zusammen mit Pinseln, Auswahl und Marken.
 */
@Serializable
data class BrushShelf(val id: String, val name: String) {
    companion object {
        /** Die Bibliothek mit den Startpinseln; Sets ohne Angabe gehören zu ihr. */
        const val MAIN = "main"
        const val MAIN_NAME = "Atelier"
    }
}

/** Symbole für Sets (R02 §2.2). */
object BrushIcons {
    /** Höchstlänge eines Symbols in UTF-16-Zeichen (ein Emoji mit Verbindern). */
    const val MAX_LENGTH = 16

    /** Bereinigtes Symbol oder null (leer, zu lang, Steuerzeichen). */
    fun clean(icon: String): String? {
        val t = icon.trim()
        return t.takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH && it.none(Char::isISOControl) && it.none(Char::isWhitespace) }
    }

    /** Erstes Emoji im Text samt Varianten-Wähler, Hautton und ZWJ-Folgen; null, wenn keins vorkommt. */
    fun firstEmoji(text: String): String? {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmoji(cp)) {
                var end = i + Character.charCount(cp)
                while (end < text.length) {
                    val next = text.codePointAt(end)
                    end += when {
                        next == VARIATION || next in SKIN_TONES -> Character.charCount(next)
                        next == ZWJ && end + 1 < text.length && isEmoji(text.codePointAt(end + 1)) ->
                            1 + Character.charCount(text.codePointAt(end + 1))
                        else -> break
                    }
                }
                return text.substring(i, end)
            }
            i += Character.charCount(cp)
        }
        return null
    }

    private fun isEmoji(cp: Int): Boolean =
        cp in 0x1F300..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x1F000..0x1F2FF || cp in 0x2B00..0x2BFF

    private const val VARIATION = 0xFE0F
    private const val ZWJ = 0x200D
    private val SKIN_TONES = 0x1F3FB..0x1F3FF
}

/**
 * Größe und Deckkraft eines Werkzeugs als Slider-Werte 0..1 samt Marken (Spec 02 §1.3, R02 §1: bis 4 + 4 Marken,
 * je Pinsel und Werkzeug getrennt).
 */
@Serializable
data class ToolValues(
    val size: Float = DEFAULT_SIZE,
    val opacity: Float = 1f,
    val sizeMarks: List<Float> = emptyList(),
    val opacityMarks: List<Float> = emptyList(),
) {
    companion object {
        const val DEFAULT_SIZE = 0.2f
    }
}

/** Namensregeln für Pinsel und Sets (R02 §2.2): nicht leer, kein Punkt am Anfang, keine Pfad-Sonderzeichen. */
object BrushNames {
    const val MAX_LENGTH = 64
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** Bereinigter Name oder null, wenn er unzulässig ist. */
    fun clean(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() || trimmed.length > MAX_LENGTH -> null
            trimmed.startsWith('.') -> null
            trimmed.any { it in FORBIDDEN || it.isISOControl() } -> null
            else -> trimmed
        }
    }

    /** „Name", „Name 2", „Name 3" … – der erste freie unter taken (Duplikate bekommen eine Nummer, R02 §2.2). */
    fun numbered(base: String, taken: Collection<String>): String {
        val stem = base.replace(Regex(" \\d+$"), "")
        var n = 2
        while ("$stem $n" in taken) n++
        return "$stem $n"
    }
}
