package app.atelier.color

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import app.atelier.canvas.ColorDrag
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Ausgang des ersten Abschnitts einer Berührung auf einem Palettenfeld. */
private enum class SwatchGesture { Tap, Hold, Drag, Other }

/**
 * Berührung auf einem Palettenfeld (Spec 05 §1.5, R03 §1.6): Tippen, Halten oder – nur wenn [onDrag] gesetzt ist und
 * das Feld eine Farbe hat ([draggable]) – Ziehen (SwatchDrop). Ziehen beginnt erst bei überwiegend seitlicher
 * Bewegung; senkrechte bleibt dem Rollen der Liste. Punkte für [onDrag] kommen über [toRoot] in Root-Koordinaten.
 */
internal suspend fun PointerInputScope.swatchGestures(
    draggable: () -> Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onDrag: ((ColorDrag) -> Unit)?,
    toRoot: (Offset) -> Offset,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val slop = viewConfiguration.touchSlop
        var last: PointerInputChange = down
        val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull SwatchGesture.Other
                last = change
                if (!change.pressed) return@withTimeoutOrNull if (change.isConsumed) SwatchGesture.Other else SwatchGesture.Tap
                if (change.isConsumed) return@withTimeoutOrNull SwatchGesture.Other  // die Liste rollt
                val d = change.position - down.position
                if (onDrag != null && draggable() && abs(d.x) > slop && abs(d.x) >= abs(d.y)) {
                    change.consume()
                    return@withTimeoutOrNull SwatchGesture.Drag
                }
                if (d.getDistance() > slop) return@withTimeoutOrNull SwatchGesture.Other
            }
            @Suppress("UNREACHABLE_CODE")
            SwatchGesture.Other
        } ?: SwatchGesture.Hold
        when (outcome) {
            SwatchGesture.Tap -> {
                last.consume()
                onTap()
            }
            SwatchGesture.Hold -> {
                onHold()
                // Rest der Berührung schlucken.
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                }
            }
            SwatchGesture.Drag -> {
                val drag = onDrag ?: return@awaitEachGesture
                drag(ColorDrag.Start(toRoot(last.position)))
                var ended = false
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) {
                            ended = true
                            drag(ColorDrag.End)
                            break
                        }
                        drag(ColorDrag.Move(toRoot(change.position)))
                    }
                } finally {
                    if (!ended) drag(ColorDrag.Cancel)
                }
            }
            SwatchGesture.Other -> Unit
        }
    }
}
