package app.atelier.selection

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Auswahlmodus der unteren Leiste (Spec 06 §1). */
enum class SelectionMode { Automatic, Freehand, Rectangle, Ellipse }

/** Was der Auswahl-Werkzeug mit der Leinwand macht; Punkte in Oberflächenkoordinaten. */
interface SelectionActions {
    /** Geschlossene Fläche (x/y abwechselnd) hinzufügen bzw. entfernen. */
    fun selectPolygon(points: FloatArray, subtract: Boolean)

    /** Automatisch: Fläche um ([x], [y]); [continuing] = dieselbe Geste mit neuem Schwellwert (ersetzt die Vorschau). */
    fun selectFlood(x: Float, y: Float, threshold: Float, subtract: Boolean, continuing: Boolean)

    /** Eine Auswahl-Geste ist fertig. */
    fun selectionGestureEnded()
}

/**
 * Gesten des Auswahl-Werkzeugs (Spec 06 §1), unabhängig von Android-Ereignissen:
 * - **Automatisch:** Tippen wählt die Fläche, waagerecht ziehen ändert den Schwellwert (wie ColorDrop).
 * - **Freihand:** Ziehen zeichnet ein Lasso; Tippen setzt Polygonpunkte, Tippen auf den Startpunkt schließt.
 * - **Rechteck / Ellipse:** aufziehen; ein zweiter Finger macht aus der Ellipse einen Kreis.
 *
 * [slop] ist die Bewegung in Pixeln, ab der ein Tippen zum Ziehen wird; [thresholdRange] die waagerechte Strecke für
 * 0 → 100 % Schwellwert.
 */
class SelectionTool(
    private val actions: SelectionActions,
    private val slop: Float = 12f,
    private val closeRadius: Float = 36f,
    private val thresholdRange: Float = 800f,
) {
    var mode by mutableStateOf(SelectionMode.Freehand)
        private set

    /** Entfernen statt Hinzufügen. */
    var subtract by mutableStateOf(false)

    /** Schwellwert des automatischen Modus, 0..1. */
    var threshold by mutableFloatStateOf(DEFAULT_THRESHOLD)
        private set

    /** Vorschau der entstehenden Form (Oberflächenkoordinaten); [previewClosed] = als geschlossene Fläche zeichnen. */
    var preview by mutableStateOf<List<Offset>>(emptyList())
        private set
    var previewClosed by mutableStateOf(false)
        private set

    /** Läuft gerade eine automatische Auswahl (Schwellwert anzeigen)? */
    var adjustingThreshold by mutableStateOf(false)
        private set

    private var down = Offset.Zero
    private var dragging = false
    private var twoFingers = false
    private var startThreshold = DEFAULT_THRESHOLD
    private val polygon = mutableListOf<Offset>()  // Freihand: gesetzte Punkte bzw. Lasso
    private var tapPoints = false                  // Freihand: Polygon aus getippten Punkten

    fun selectMode(next: SelectionMode) {
        if (next == mode) return
        reset()
        mode = next
    }

    /** Laufende Geste und offene Polygonpunkte verwerfen. */
    fun reset() {
        polygon.clear()
        tapPoints = false
        dragging = false
        twoFingers = false
        adjustingThreshold = false
        preview = emptyList()
        previewClosed = false
    }

    fun onDown(x: Float, y: Float) {
        down = Offset(x, y)
        dragging = false
        twoFingers = false
        when (mode) {
            SelectionMode.Automatic -> {
                startThreshold = threshold
                adjustingThreshold = true
                actions.selectFlood(x, y, threshold, subtract, continuing = false)
            }
            SelectionMode.Freehand -> if (!tapPoints) polygon.clear()
            else -> Unit
        }
    }

    /** Ein weiterer Finger kam dazu (Ellipse: Kreis). */
    fun onSecondPointer() {
        twoFingers = true
    }

    fun onMove(x: Float, y: Float) {
        val p = Offset(x, y)
        if (!dragging && hypot(x - down.x, y - down.y) > slop) {
            dragging = true
            if (mode == SelectionMode.Freehand && !tapPoints) polygon += down
        }
        if (!dragging) return
        when (mode) {
            SelectionMode.Automatic -> {
                val next = (startThreshold + (x - down.x) / thresholdRange).coerceIn(0f, 1f)
                if (abs(next - threshold) >= THRESHOLD_STEP) {
                    threshold = next
                    actions.selectFlood(down.x, down.y, threshold, subtract, continuing = true)
                }
            }
            SelectionMode.Freehand -> {
                if (polygon.isEmpty() || hypot(x - polygon.last().x, y - polygon.last().y) >= LASSO_SPACING) polygon += p
                preview = polygon.toList()
                previewClosed = false
            }
            SelectionMode.Rectangle -> {
                preview = rectangle(down, p)
                previewClosed = true
            }
            SelectionMode.Ellipse -> {
                preview = ellipse(down, p, twoFingers)
                previewClosed = true
            }
        }
    }

    fun onUp(x: Float, y: Float) {
        val p = Offset(x, y)
        when (mode) {
            SelectionMode.Automatic -> {
                adjustingThreshold = false
                actions.selectionGestureEnded()
            }
            SelectionMode.Freehand -> {
                if (dragging) {
                    polygon += p
                    if (!tapPoints) finish(polygon.toList()) else preview = polygon.toList()
                } else if (tapPoints && polygon.size >= 3 && hypot(x - polygon.first().x, y - polygon.first().y) <= closeRadius) {
                    finish(polygon.toList())  // Tippen auf den Startpunkt schließt
                } else {
                    tapPoints = true
                    polygon += p
                    preview = polygon.toList()
                    previewClosed = false
                }
            }
            SelectionMode.Rectangle -> if (dragging) finish(rectangle(down, p)) else reset()
            SelectionMode.Ellipse -> if (dragging) finish(ellipse(down, p, twoFingers)) else reset()
        }
        dragging = false
    }

    fun onCancel() {
        if (mode == SelectionMode.Automatic && adjustingThreshold) actions.selectionGestureEnded()
        if (!tapPoints) reset()
        adjustingThreshold = false
    }

    private fun finish(points: List<Offset>) {
        val distinct = points.zipWithNext().count { (a, b) -> a != b } + 1
        if (distinct >= 3) {
            actions.selectPolygon(FloatArray(points.size * 2) { if (it % 2 == 0) points[it / 2].x else points[it / 2].y }, subtract)
            actions.selectionGestureEnded()
        }
        reset()
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.1f
        private const val THRESHOLD_STEP = 0.005f
        private const val LASSO_SPACING = 4f
        private const val ELLIPSE_SEGMENTS = 96

        fun rectangle(a: Offset, b: Offset): List<Offset> =
            listOf(Offset(a.x, a.y), Offset(b.x, a.y), Offset(b.x, b.y), Offset(a.x, b.y))

        /** Ellipse im Rechteck a–b; als Kreis mit dem größeren Halbmesser, ausgehend von der Ecke a. */
        fun ellipse(a: Offset, b: Offset, circle: Boolean): List<Offset> {
            var rx = abs(b.x - a.x) / 2f
            var ry = abs(b.y - a.y) / 2f
            if (circle) {
                rx = max(rx, ry)
                ry = rx
            }
            val cx = if (circle) a.x + (if (b.x >= a.x) rx else -rx) else (a.x + b.x) / 2f
            val cy = if (circle) a.y + (if (b.y >= a.y) ry else -ry) else (a.y + b.y) / 2f
            if (min(rx, ry) <= 0f) return emptyList()
            return List(ELLIPSE_SEGMENTS) {
                val t = 2.0 * PI * it / ELLIPSE_SEGMENTS
                Offset(cx + rx * cos(t).toFloat(), cy + ry * sin(t).toFloat())
            }
        }
    }
}
