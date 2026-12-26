package app.atelier.core.input

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Größe und Deckkraft mit der anderen Hand, solange der Stift schwebt (Spec 13 §2.1): zwei Finger spreizen ändert die
 * Größe, gemeinsam nach oben oder unten ziehen die Deckkraft. Was zuerst über die Schwelle kommt, gilt bis zum Abheben.
 * Beide Finger müssen kurz nacheinander aufsetzen ([WINDOW_MS]), damit eine abgelegte Hand nichts verstellt.
 */
class HoverAdjust(private val touchSlop: Float) {
    private enum class Mode { None, Size, Opacity }

    private val ids = IntArray(2) { -1 }
    private val xs = FloatArray(2)
    private val ys = FloatArray(2)
    private var mode = Mode.None
    private var lastSpan = 0f
    private var lastY = 0f
    private var firstMs = 0L

    val active: Boolean get() = ids[0] >= 0 && ids[1] >= 0

    /** Mindestens ein Finger liegt schon neben dem schwebenden Stift. */
    val started: Boolean get() = ids[0] >= 0 || ids[1] >= 0

    fun owns(id: Int): Boolean = id >= 0 && (ids[0] == id || ids[1] == id)

    /** Finger aufgesetzt; true, wenn er zur Geste gehört (höchstens zwei). */
    fun down(id: Int, x: Float, y: Float, timeMs: Long): Boolean {
        val slot = ids.indexOf(-1)
        if (slot < 0) return false
        if (ids[0] < 0 && ids[1] < 0) firstMs = timeMs else if (timeMs - firstMs > WINDOW_MS) return false
        ids[slot] = id
        xs[slot] = x
        ys[slot] = y
        if (active) {
            mode = Mode.None
            lastSpan = span()
            lastY = centerY()
        }
        return true
    }

    fun move(id: Int, x: Float, y: Float) {
        val slot = ids.indexOf(id)
        if (slot < 0) return
        xs[slot] = x
        ys[slot] = y
    }

    /** Nach allen Bewegungen eines Events: meldet den Schritt seit dem letzten Aufruf. */
    fun step(onSize: (scale: Float) -> Unit, onDrag: (upPx: Float) -> Unit) {
        if (!active) return
        val span = span()
        val y = centerY()
        if (mode == Mode.None) {
            mode = when {
                abs(span - lastSpan) > touchSlop -> Mode.Size
                abs(y - lastY) > touchSlop -> Mode.Opacity
                else -> return
            }
            // Ab der Schwelle zählen, sonst springt der Wert.
            lastSpan = span
            lastY = y
            return
        }
        if (mode == Mode.Size && span > MIN_SPAN && lastSpan > MIN_SPAN && span != lastSpan) onSize(span / lastSpan)
        if (mode == Mode.Opacity && y != lastY) onDrag(lastY - y)
        lastSpan = span
        lastY = y
    }

    fun up(id: Int) {
        val slot = ids.indexOf(id)
        if (slot >= 0) ids[slot] = -1
        mode = Mode.None
    }

    fun reset() {
        ids.fill(-1)
        mode = Mode.None
    }

    private fun span() = hypot(xs[1] - xs[0], ys[1] - ys[0])

    private fun centerY() = (ys[0] + ys[1]) / 2f

    private companion object {
        const val MIN_SPAN = 8f
        const val WINDOW_MS = 300L
    }
}
