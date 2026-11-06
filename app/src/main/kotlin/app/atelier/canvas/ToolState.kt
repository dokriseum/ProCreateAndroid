package app.atelier.canvas

import app.atelier.engine.BrushTool
import kotlin.math.abs

/**
 * Malwerkzeuge der oberen Leiste rechts (Spec 02 §1.2). Alle drei nutzen vorerst denselben Pinsel; eigene Pinsel je
 * Werkzeug und „mit aktuellem Pinsel übernehmen" folgen mit der Pinselbibliothek (M1-BR-06).
 */
enum class Tool {
    Paint,
    Smudge,
    Erase,
    ;

    /** Entsprechung in der Engine. */
    val brushTool: BrushTool
        get() = when (this) {
            Paint -> BrushTool.Paint
            Smudge -> BrushTool.Smudge
            Erase -> BrushTool.Erase
        }
}

/**
 * Größe und Deckkraft eines Werkzeugs als Slider-Werte 0..1 samt gespeicherter Marken
 * (Spec 02 §1.3, Ergänzungen: bis 4 + 4 Marken; pro Pinsel folgt mit der Pinselbibliothek M1-BR-06).
 */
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

/**
 * Zustand der Werkzeugwahl: aktives Werkzeug, Werte je Werkzeug und aktuelle Farbe. Unveränderlich; jede Änderung
 * liefert einen neuen Zustand.
 */
data class ToolState(
    val tool: Tool = Tool.Paint,
    val values: Map<Tool, ToolValues> = Tool.entries.associateWith { ToolValues() },
    val colorArgb: Int = DEFAULT_COLOR,
) {
    val current: ToolValues get() = values.getValue(tool)

    fun select(tool: Tool) = copy(tool = tool)

    fun withSize(size: Float) = update { it.copy(size = size.coerceIn(0f, 1f)) }

    fun withOpacity(opacity: Float) = update { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    /** Setzt eine Größen-Marke am Wert oder entfernt die Marke in seiner Nähe. */
    fun toggleSizeMark(value: Float) = update { it.copy(sizeMarks = toggleMark(it.sizeMarks, value)) }

    fun toggleOpacityMark(value: Float) = update { it.copy(opacityMarks = toggleMark(it.opacityMarks, value)) }

    /** Durchmesser bei vollem Druck in Leinwandpixeln. */
    val brushDiameter: Float get() = brushDiameter(current.size)

    private fun update(change: (ToolValues) -> ToolValues) = copy(values = values + (tool to change(current)))

    companion object {
        const val DEFAULT_COLOR = 0xFF14141A.toInt()
        const val MAX_MARKS = 4

        /** Abstand, in dem ein Wert als „an der Marke" gilt (Entfernen, Einrasten). */
        const val MARK_RADIUS = 0.02f

        const val MIN_DIAMETER = 1f
        const val MAX_DIAMETER = 500f

        /**
         * Slider-Wert → Durchmesser. Quadratisch, damit kleine Größen fein einstellbar bleiben: die untere Hälfte
         * des Sliders deckt 1–125 px ab.
         */
        fun brushDiameter(size: Float): Float {
            val s = size.coerceIn(0f, 1f)
            return MIN_DIAMETER + (MAX_DIAMETER - MIN_DIAMETER) * s * s
        }

        internal fun toggleMark(marks: List<Float>, value: Float): List<Float> {
            val near = marks.indexOfFirst { abs(it - value) <= MARK_RADIUS }
            return when {
                near >= 0 -> marks.filterIndexed { i, _ -> i != near }
                marks.size >= MAX_MARKS -> marks
                else -> (marks + value).sorted()
            }
        }
    }
}

/** Rechenregeln der Seitenleisten-Slider, getrennt von Compose testbar. */
object SliderMath {
    /** Ab diesem seitlichen Abstand vom Slider (in px) beginnt die Feinjustierung. */
    const val FINE_START_PX = 48f

    /** Seitlicher Abstand, ab dem eine Bewegung nur noch ein Zehntel bewirkt. */
    const val FINE_FULL_PX = 480f
    const val FINE_MIN_FACTOR = 0.1f

    /** Wert zu einer Position auf dem Slider: oben 1, unten 0. */
    fun valueAt(y: Float, length: Float): Float = if (length <= 0f) 0f else (1f - y / length).coerceIn(0f, 1f)

    /** Position eines Werts auf dem Slider. */
    fun positionOf(value: Float, length: Float): Float = (1f - value.coerceIn(0f, 1f)) * length

    /**
     * Faktor für vertikale Bewegungen beim Ziehen, abhängig vom seitlichen Abstand zum Slider
     * („je weiter weg, desto feiner"): 1 nahe am Slider, linear fallend bis 0,1.
     */
    fun fineFactor(sideDistance: Float): Float {
        val d = abs(sideDistance)
        if (d <= FINE_START_PX) return 1f
        val t = ((d - FINE_START_PX) / (FINE_FULL_PX - FINE_START_PX)).coerceIn(0f, 1f)
        return 1f - (1f - FINE_MIN_FACTOR) * t
    }

    /** Wert nach einer vertikalen Bewegung um dy px (nach unten positiv). */
    fun drag(value: Float, dy: Float, length: Float, sideDistance: Float): Float {
        if (length <= 0f) return value
        return (value - dy / length * fineFactor(sideDistance)).coerceIn(0f, 1f)
    }

    /** Rastet auf eine Marke ein, wenn der Wert nahe genug liegt. */
    fun snap(value: Float, marks: List<Float>): Float =
        marks.minByOrNull { abs(it - value) }?.takeIf { abs(it - value) <= ToolState.MARK_RADIUS } ?: value
}
