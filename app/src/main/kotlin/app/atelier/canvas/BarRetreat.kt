package app.atelier.canvas

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned

/** Leisten, die beim Malen zurücktreten können. */
enum class RetreatBar { Top, Side, Bottom }

/**
 * Automatisches Vollbild (Spec 13 §8.1): während eines Strichs treten die Leisten zurück, die die Leinwand verdecken.
 * Eine Leiste, auf der gerade ein Finger liegt (□ halten, Regler ziehen), bleibt stehen.
 */
class BarRetreat {
    var hidden by mutableStateOf(emptySet<RetreatBar>())
        private set

    private val bounds = mutableMapOf<RetreatBar, Rect>()
    private val held = mutableSetOf<RetreatBar>()

    /** Lage in Oberflächenpixeln; bleibt gemerkt, solange die Leiste ausgeblendet ist. */
    fun place(bar: RetreatBar, rect: Rect) {
        bounds[bar] = rect
    }

    /** Die Leiste gibt es gerade nicht. */
    fun remove(bar: RetreatBar) {
        bounds -= bar
        held -= bar
    }

    fun hold(bar: RetreatBar, down: Boolean) {
        if (down) held += bar else held -= bar
    }

    /** Ein Strich läuft; [canvas] sind die Ecken der Leinwand auf der Oberfläche der Reihe nach, null = sie füllt alles. */
    fun strokeRunning(canvas: List<Offset>?) {
        val covering = bounds.filter { (bar, rect) -> bar !in held && (canvas == null || overlaps(canvas, rect)) }.keys
        if (!hidden.containsAll(covering)) hidden = hidden + covering
    }

    fun showAll() {
        if (hidden.isNotEmpty()) hidden = emptySet()
    }

    /** Liegt der Punkt auf einer Leiste, die gerade ausgeblendet ist? */
    fun hiddenAt(point: Offset): Boolean = hidden.any { bounds[it]?.contains(point) == true }

    companion object {
        /** Überschneiden sich ein konvexes Viereck und ein Rechteck? Trennende Achse über die Kanten beider. */
        fun overlaps(quad: List<Offset>, rect: Rect): Boolean {
            if (rect.isEmpty) return false
            val corners = listOf(rect.topLeft, rect.topRight, rect.bottomRight, rect.bottomLeft)
            val axes = listOf(Offset(1f, 0f), Offset(0f, 1f)) + quad.indices.map { i ->
                val edge = quad[(i + 1) % quad.size] - quad[i]
                Offset(-edge.y, edge.x)
            }
            return axes.none { axis ->
                val a = quad.map { it.x * axis.x + it.y * axis.y }
                val b = corners.map { it.x * axis.x + it.y * axis.y }
                a.max() <= b.min() || b.max() <= a.min()
            }
        }
    }
}

/**
 * Leiste, die mit [retreat] zurücktritt: sie blendet aus und wird dann nicht mehr platziert, damit die Leinwand darunter
 * die Berührungen bekommt. [origin] ist die Lage der Oberfläche im Fenster, [shiftY] eine eigene Verschiebung der Leiste.
 */
@Composable
fun Modifier.retreating(retreat: BarRetreat, bar: RetreatBar, origin: () -> Offset, shiftY: () -> Float = { 0f }): Modifier {
    val alpha by animateFloatAsState(if (bar in retreat.hidden) 0f else 1f, tween(FADE_MS), label = "Leiste")
    return this
        .onGloballyPositioned { c ->
            if (c.isAttached) retreat.place(bar, c.boundsInRoot().translate(Offset(0f, shiftY()) - origin()))
        }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                val shown = alpha
                if (shown > 0f) placeable.placeWithLayer(0, 0) { this.alpha = shown }
            }
        }
        .pointerInput(retreat, bar) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                retreat.hold(bar, true)
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                } finally {
                    retreat.hold(bar, false)
                }
            }
        }
}

private const val FADE_MS = 120
