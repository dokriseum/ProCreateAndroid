package app.atelier.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import kotlin.math.atan2
import kotlin.math.exp

/** Was ein einzelner Finger mit dem Einzelfinger-Begleiter tut (R01 §3); [None] = malen wie sonst. */
enum class SingleTouchMode { None, Pan, Zoom, Rotate }

/** Ansicht ändern mit einem Finger, ohne Mehrfingergesten (Spec 02 §3.1a). */
object SingleTouchView {
    /** Senkrechte Strecke in Pixeln, die den Zoom um den Faktor e ändert (nach oben = größer). */
    const val ZOOM_PX = 240f

    /**
     * Ansicht nach einem Zug von [from] nach [to] (Oberflächenpixel). Zoomen und Drehen wirken um die
     * Bildschirmmitte ([centerX], [centerY]), Verschieben folgt dem Finger.
     */
    fun drag(
        view: CanvasViewport,
        mode: SingleTouchMode,
        centerX: Float,
        centerY: Float,
        from: Offset,
        to: Offset,
    ): CanvasViewport = when (mode) {
        SingleTouchMode.None -> view
        SingleTouchMode.Pan -> view.transformed(centerX, centerY, to.x - from.x, to.y - from.y, 1f, 0f)
        SingleTouchMode.Zoom -> view.transformed(centerX, centerY, 0f, 0f, exp((from.y - to.y) / ZOOM_PX), 0f)
        SingleTouchMode.Rotate -> {
            val a = atan2(from.y - centerY, from.x - centerX)
            val b = atan2(to.y - centerY, to.x - centerX)
            view.transformed(centerX, centerY, 0f, 0f, 1f, b - a)
        }
    }
}

/**
 * Einzelfinger-Begleiter (Spec 02 §3.1a): verschiebbare Leiste mit Rückgängig, Wiederholen, Zoomen, Verschieben,
 * Drehen und Einpassen. Zoomen, Verschieben und Drehen schalten einen Modus, in dem ein Finger die Ansicht ändert,
 * bis derselbe Knopf erneut getippt wird. Der Griff links verschiebt die Leiste; [onMoved] meldet das Ende.
 */
@Composable
fun SingleTouchCompanion(
    mode: SingleTouchMode,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onMode: (SingleTouchMode) -> Unit,
    onFit: () -> Unit,
    onMoveBy: (Offset) -> Unit,
    onMoved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val moveBy by rememberUpdatedState(onMoveBy)
    val moved by rememberUpdatedState(onMoved)
    val gripLabel = stringResource(R.string.companion_move)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = modifier.testTag("companion"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(4.dp)) {
            Box(
                Modifier
                    .width(22.dp)
                    .height(40.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(onDragEnd = { moved() }, onDragCancel = { moved() }) { change, amount ->
                            change.consume()
                            moveBy(amount)
                        }
                    }
                    .semantics { contentDescription = gripLabel }
                    .testTag("companion-grip"),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 4.dp, height = 22.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
            }
            CompanionButton(stringResource(R.string.companion_undo), "companion-undo", enabled = canUndo, onClick = onUndo)
            CompanionButton(stringResource(R.string.companion_redo), "companion-redo", enabled = canRedo, onClick = onRedo)
            listOf(
                SingleTouchMode.Zoom to R.string.companion_zoom,
                SingleTouchMode.Pan to R.string.companion_pan,
                SingleTouchMode.Rotate to R.string.companion_rotate,
            ).forEach { (m, label) ->
                CompanionButton(
                    stringResource(label), "companion-${m.name.lowercase()}", selected = mode == m,
                    onClick = { onMode(if (mode == m) SingleTouchMode.None else m) },
                )
            }
            CompanionButton(stringResource(R.string.companion_fit), "companion-fit", onClick = onFit)
        }
    }
}

@Composable
private fun CompanionButton(text: String, tag: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = when {
            selected -> colors.onPrimary
            enabled -> colors.onSurface
            else -> colors.onSurface.copy(alpha = 0.38f)
        },
        modifier = Modifier
            .background(if (selected) colors.primary else colors.surface.copy(alpha = 0f), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag(tag),
    )
}
