package app.atelier.color

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.hypot

/**
 * Umfärben (R03 §1.9) ohne Android-Abhängigkeit. Ein Fadenkreuz steht auf der Leinwand; ein Finger irgendwo auf der
 * Leinwand schiebt es (relativ, so verdeckt der Finger die Stelle nicht), die Farbe darunter wird in der aktiven
 * Ebene samt ähnlicher Töne ([flood]) als Vorschau in die aktuelle Farbe umgefärbt. Antippen übernimmt und beginnt
 * einen neuen Durchgang; [finish] übernimmt und beendet. Flut und Farbe lassen sich jederzeit ändern, die Vorschau
 * folgt. Punkte in Oberflächenpixeln der Leinwand.
 */
class Recolor(
    private val actions: Actions,
    private val slopPx: Float = 12f,
) {
    interface Actions {
        /** Vorschau an (x, y) mit Flut 0..1; false, wenn die aktive Ebene nicht umgefärbt werden kann. */
        fun preview(x: Float, y: Float, flood: Float): Boolean
        fun commit()
        fun cancel()
    }

    var active by mutableStateOf(false)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    var flood by mutableFloatStateOf(DEFAULT_FLOOD)
        private set

    /** Eine Vorschau steht und wartet aufs Übernehmen. */
    var previewing by mutableStateOf(false)
        private set

    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var moved = false

    /** Beginnen mit dem Fadenkreuz bei (x, y), z. B. der Leinwandmitte. */
    fun begin(x: Float, y: Float, flood: Float = this.flood) {
        active = true
        previewing = false
        this.x = x
        this.y = y
        this.flood = flood.coerceIn(0f, 1f)
    }

    fun down(x: Float, y: Float) {
        if (!active) return
        downX = x
        downY = y
        startX = this.x
        startY = this.y
        moved = false
    }

    fun move(x: Float, y: Float) {
        if (!active) return
        if (!moved && hypot(x - downX, y - downY) <= slopPx) return
        moved = true
        this.x = startX + (x - downX)
        this.y = startY + (y - downY)
        refresh()
    }

    /** Finger hoch: ohne Bewegung (Tippen) übernimmt die stehende Vorschau. */
    fun up() {
        if (!active || moved) return
        commitPending()
    }

    fun changeFlood(value: Float) {
        flood = value.coerceIn(0f, 1f)
        if (previewing) refresh()
    }

    /** Die aktuelle Farbe hat sich geändert: eine stehende Vorschau mit der neuen Farbe neu rechnen. */
    fun colorChanged() {
        if (active && previewing) refresh()
    }

    /** Die Vorschau ist von außen verschwunden (Rückgängig, Wiederholen). */
    fun previewDropped() {
        previewing = false
    }

    /** Übernehmen und beenden. */
    fun finish() {
        if (!active) return
        commitPending()
        active = false
    }

    fun cancel() {
        if (previewing) actions.cancel()
        previewing = false
        active = false
    }

    private fun commitPending() {
        if (!previewing) return
        actions.commit()
        previewing = false
    }

    private fun refresh() {
        previewing = actions.preview(x, y, flood)
    }

    companion object {
        const val DEFAULT_FLOOD = 0.25f
    }
}
