package app.atelier.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.engine.QuickShapeInfo
import app.atelier.engine.ShapeType

/** Griffradius der Formbearbeitung auf dem Bildschirm. */
val SHAPE_HANDLE_RADIUS = 9.dp

/** Fangbereich um einen Griff. */
val SHAPE_HANDLE_GRAB = 28.dp

/**
 * Banner nach dem Einrasten (Spec 08 §2): „Form bearbeiten" bietet die Griffe an; im Bearbeiten zeigt er den Typ, den
 * formabhängigen Knopf (Kreis, Ellipse, 15°, gleichseitig, Quadrat) und „Fertig".
 */
@Composable
fun QuickShapeBanner(
    shape: QuickShapeInfo,
    editing: Boolean,
    onEdit: () -> Unit,
    onPerfect: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.testTag("quickshape-banner"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Row(modifier = Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!editing) {
                TextButton(onClick = onEdit, modifier = Modifier.testTag("quickshape-edit")) {
                    Text(stringResource(R.string.quickshape_edit))
                }
            } else {
                Text(
                    stringResource(typeName(shape.type)),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp).testTag("quickshape-type"),
                )
                if (shape.canPerfect) {
                    TextButton(onClick = onPerfect, modifier = Modifier.testTag("quickshape-perfect")) {
                        Text(stringResource(perfectLabel(shape.type)))
                    }
                }
                TextButton(onClick = onDone, modifier = Modifier.testTag("quickshape-done")) {
                    Text(stringResource(R.string.quickshape_done))
                }
            }
        }
    }
}

/** Griffe der Form in Bildschirmkoordinaten. */
@Composable
fun QuickShapeHandles(handles: List<Offset>) {
    Canvas(modifier = Modifier.fillMaxSize().testTag("quickshape-handles")) {
        val r = SHAPE_HANDLE_RADIUS.toPx()
        for (h in handles) {
            drawCircle(Color.Black.copy(alpha = 0.45f), radius = r + 1.5f, center = h)
            drawCircle(Color.White, radius = r, center = h)
            drawCircle(Color(0xFF2F80ED), radius = r, center = h, style = Stroke(width = 3f))
        }
    }
}

fun typeName(type: ShapeType): Int = when (type) {
    ShapeType.Line -> R.string.quickshape_type_line
    ShapeType.Arc -> R.string.quickshape_type_arc
    ShapeType.Polyline -> R.string.quickshape_type_polyline
    ShapeType.Ellipse -> R.string.quickshape_type_ellipse
    ShapeType.Circle -> R.string.quickshape_type_circle
    ShapeType.Triangle -> R.string.quickshape_type_triangle
    ShapeType.Quad -> R.string.quickshape_type_quad
}

fun perfectLabel(type: ShapeType): Int = when (type) {
    ShapeType.Line, ShapeType.Polyline, ShapeType.Arc -> R.string.quickshape_perfect_snap
    ShapeType.Ellipse -> R.string.quickshape_perfect_circle
    ShapeType.Circle -> R.string.quickshape_perfect_ellipse
    ShapeType.Triangle -> R.string.quickshape_perfect_triangle
    ShapeType.Quad -> R.string.quickshape_perfect_square
}

/**
 * Berührungen beim Bearbeiten einer Form (Bildschirmkoordinaten): Griff ziehen verschiebt ihn, Ziehen in der Form
 * skaliert sie gleichmäßig um ihre Mitte, Tippen daneben beendet das Bearbeiten.
 */
class ShapeEditTouch(private val grabPx: Float) {
    sealed interface Edit {
        data class MoveHandle(val index: Int, val screen: Offset) : Edit
        data class Scale(val factor: Float) : Edit
        data object Finish : Edit
    }

    private var handle = -1
    private var scaling = false
    private var center = Offset.Zero
    private var last = Offset.Zero

    /** Beginn einer Berührung; Finish, wenn sie neben der Form liegt. */
    fun down(p: Offset, handles: List<Offset>): Edit? {
        handle = -1
        scaling = false
        if (handles.isEmpty()) return Edit.Finish
        val nearest = handles.indices.minBy { (handles[it] - p).getDistance() }
        if ((handles[nearest] - p).getDistance() <= grabPx) {
            handle = nearest
            return null
        }
        center = handles.fold(Offset.Zero) { acc, h -> acc + h } / handles.size.toFloat()
        val reach = handles.maxOf { (it - center).getDistance() }
        if ((p - center).getDistance() <= reach * INSIDE_FACTOR + grabPx * 0.5f) {
            scaling = true
            last = p
            return null
        }
        return Edit.Finish
    }

    fun move(p: Offset): Edit? {
        if (handle >= 0) return Edit.MoveHandle(handle, p)
        if (!scaling) return null
        val before = (last - center).getDistance()
        val now = (p - center).getDistance()
        // Zu nah an der Mitte ist der Faktor zu empfindlich.
        if (before < MIN_SCALE_DISTANCE || now < MIN_SCALE_DISTANCE) return null
        last = p
        return Edit.Scale(now / before)
    }

    fun up() {
        handle = -1
        scaling = false
    }

    private companion object {
        /** Wie weit „in der Form" über die Griffe hinausreicht. */
        const val INSIDE_FACTOR = 1.1f
        const val MIN_SCALE_DISTANCE = 6f
    }
}
