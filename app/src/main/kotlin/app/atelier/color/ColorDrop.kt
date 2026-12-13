package app.atelier.color

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.hypot

/**
 * ColorDrop (Spec 05 §3, R03 §1.8) ohne Android-Abhängigkeit: die Farbe wird vom Farbknopf auf die Leinwand gezogen.
 *
 * - Loslassen über der Leinwand füllt sofort an dieser Stelle.
 * - Bleibt der Finger [holdMillis] ruhig liegen, beginnt eine Vorschau; seitliches Ziehen ändert dann den Schwellwert
 *   (rechts mehr, links weniger, [spanPx] Pixel für die ganze Spanne), die Vorschau folgt. Loslassen übernimmt.
 * - Der Schwellwert bleibt für die nächste Füllung gemerkt.
 *
 * Punkte in Oberflächenpixeln der Leinwand.
 */
class ColorDrop(
    private val actions: Actions,
    private val holdMillis: Long = HOLD_MILLIS,
    private val spanPx: Float = 600f,
    private val slopPx: Float = 12f,
) {
    interface Actions {
        /** Vorschau an (x, y); false, wenn die aktive Ebene nicht gefüllt werden kann. */
        fun preview(x: Float, y: Float, threshold: Float): Boolean
        fun commit()
        fun cancel()
    }

    var dragging by mutableStateOf(false)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set

    /** Vorschau läuft, seitliches Ziehen ändert den Schwellwert. */
    var adjusting by mutableStateOf(false)
        private set

    /** Schwellwert 0..1 (100 % wirkt im Kern als 97,6 %). */
    var threshold by mutableFloatStateOf(DEFAULT_THRESHOLD)
        private set

    private var restX = 0f
    private var restY = 0f
    private var restSince = 0L
    private var anchorX = 0f
    private var anchorThreshold = 0f
    private var fillX = 0f
    private var fillY = 0f

    /** Gemerkten Schwellwert übernehmen (aus den Einstellungen). */
    fun restore(threshold: Float) {
        if (!adjusting) this.threshold = threshold.coerceIn(0f, 1f)
    }

    fun start(x: Float, y: Float, nowMillis: Long) {
        dragging = true
        adjusting = false
        this.x = x
        this.y = y
        rest(x, y, nowMillis)
    }

    fun move(x: Float, y: Float, nowMillis: Long) {
        if (!dragging) return
        this.x = x
        this.y = y
        if (adjusting) {
            val next = (anchorThreshold + (x - anchorX) / spanPx).coerceIn(0f, 1f)
            if (abs(next - threshold) >= 0.005f) {
                threshold = next
                actions.preview(fillX, fillY, threshold)
            }
        } else if (hypot(x - restX, y - restY) > slopPx) {
            rest(x, y, nowMillis)
        }
    }

    /** Regelmäßig aufrufen: erkennt das Ruhen des Fingers. [onCanvas] = Punkt liegt auf der Leinwand. */
    fun poll(nowMillis: Long, onCanvas: Boolean) {
        if (!dragging || adjusting || !onCanvas || nowMillis - restSince < holdMillis) return
        if (actions.preview(restX, restY, threshold)) {
            adjusting = true
            fillX = restX
            fillY = restY
            anchorX = x
            anchorThreshold = threshold
        } else {
            restSince = Long.MAX_VALUE / 2  // nicht füllbar: nicht immer wieder versuchen
        }
    }

    /** Loslassen; true, wenn gefüllt wurde. */
    fun end(onCanvas: Boolean): Boolean {
        if (!dragging) return false
        dragging = false
        if (adjusting) {
            adjusting = false
            actions.commit()
            return true
        }
        if (onCanvas && actions.preview(x, y, threshold)) {
            actions.commit()
            return true
        }
        return false
    }

    fun cancel() {
        if (adjusting) actions.cancel()
        dragging = false
        adjusting = false
    }

    private fun rest(x: Float, y: Float, nowMillis: Long) {
        restX = x
        restY = y
        restSince = nowMillis
    }

    companion object {
        const val HOLD_MILLIS = 400L
        const val DEFAULT_THRESHOLD = 0.25f
    }
}
