package app.atelier.quickmenu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.settings.QuickAction
import app.atelier.core.io.settings.QuickMenuSet
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Geometrie des QuickMenus (Spec 02 §5): sechs Felder im Uhrzeigersinn ab oben um die Mitte. */
object QuickMenuMath {
    /** Mittelpunkt von Feld [index] relativ zur Mitte bei Radius [radius] (Bildschirm: y nach unten). */
    fun slotCenter(index: Int, radius: Float): Offset {
        val angle = -PI / 2 + index * 2 * PI / QuickMenuSet.SLOTS
        return Offset((cos(angle) * radius).toFloat(), (sin(angle) * radius).toFloat())
    }

    /**
     * Feld unter [point] beim Gleiten: der Sektor, in dem der Punkt liegt, sobald er mindestens [deadZone] von der
     * Mitte [center] entfernt ist; näher an der Mitte keins.
     */
    fun slotAt(center: Offset, point: Offset, deadZone: Float): Int? {
        val dx = point.x - center.x
        val dy = point.y - center.y
        if (hypot(dx, dy) < deadZone) return null
        // Winkel im Uhrzeigersinn ab oben, je Feld ein Sektor von 60° um seine Mitte.
        var a = atan2(dx, -dy).toDouble()
        if (a < 0) a += 2 * PI
        val sector = 2 * PI / QuickMenuSet.SLOTS
        return ((a + sector / 2) / sector).toInt() % QuickMenuSet.SLOTS
    }

    /** Mitte so verschieben, dass der ganze Ring (Außenradius [outer]) in [width] × [height] liegt. */
    fun clampCenter(center: Offset, outer: Float, width: Float, height: Float): Offset = Offset(
        center.x.coerceIn(outer, maxOf(outer, width - outer)),
        center.y.coerceIn(outer, maxOf(outer, height - outer)),
    )
}

/** Abstand der Feldmitten von der Mitte, Feld- und Mittelgröße. */
val QUICK_MENU_RADIUS = 104.dp
val QUICK_MENU_SLOT = 78.dp
val QUICK_MENU_CENTER = 86.dp

/**
 * QuickMenu (Spec 02 §5) um [center] (Pixel im Elternelement von [width] × [height]). Tippen auf ein Feld führt seine
 * Aktion aus, langes Drücken belegt es neu; Tippen auf den Titel in der Mitte wechselt das Set oder legt ein neues
 * an. [highlighted] markiert beim Gleiten (Halten, zum Feld ziehen, loslassen) das Feld unter dem Finger. Ein Tipp
 * daneben schließt das Menü.
 */
@Composable
fun QuickMenu(
    set: QuickMenuSet,
    setNames: List<String>,
    center: Offset,
    width: Float,
    height: Float,
    highlighted: Int?,
    onAction: (QuickAction) -> Unit,
    onAssign: (slot: Int, action: QuickAction) -> Unit,
    onSwitchSet: (Int) -> Unit,
    onNewSet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val radius = with(density) { QUICK_MENU_RADIUS.toPx() }
    val slot = with(density) { QUICK_MENU_SLOT.toPx() }
    val mid = with(density) { QUICK_MENU_CENTER.toPx() }
    val c = QuickMenuMath.clampCenter(center, radius + slot / 2, width, height)
    var choosingSet by remember { mutableStateOf(false) }
    var assigning by remember { mutableStateOf<Int?>(null) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .testTag("quickmenu"),
    ) {
        set.slots.forEachIndexed { i, action ->
            val p = c + QuickMenuMath.slotCenter(i, radius)
            Box(
                Modifier
                    .offset { IntOffset((p.x - slot / 2).roundToInt(), (p.y - slot / 2).roundToInt()) }
                    .size(QUICK_MENU_SLOT)
                    .background(
                        if (highlighted == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        CircleShape,
                    )
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape)
                    .pointerInput(action) {
                        detectTapGestures(
                            onTap = { if (action != QuickAction.None) onAction(action) else assigning = i },
                            onLongPress = { assigning = i },
                        )
                    }
                    .testTag("quickmenu-slot-$i"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    quickActionLabel(action),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    color = if (highlighted == i) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(6.dp),
                )
                DropdownMenu(expanded = assigning == i, onDismissRequest = { assigning = null }) {
                    QuickAction.entries.forEach { a ->
                        DropdownMenuItem(
                            text = { Text(quickActionLabel(a)) },
                            onClick = {
                                onAssign(i, a)
                                assigning = null
                            },
                            modifier = Modifier.testTag("quickmenu-assign-${a.name}"),
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .offset { IntOffset((c.x - mid / 2).roundToInt(), (c.y - mid / 2).roundToInt()) }
                .size(QUICK_MENU_CENTER)
                .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f), CircleShape)
                .pointerInput(Unit) { detectTapGestures { choosingSet = true } }
                .testTag("quickmenu-title"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                set.name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.padding(6.dp),
            )
            DropdownMenu(expanded = choosingSet, onDismissRequest = { choosingSet = false }) {
                setNames.forEachIndexed { i, name ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            onSwitchSet(i)
                            choosingSet = false
                        },
                        modifier = Modifier.testTag("quickmenu-set-$i"),
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.quickmenu_new_set)) },
                    onClick = {
                        onNewSet()
                        choosingSet = false
                    },
                    modifier = Modifier.testTag("quickmenu-new-set"),
                )
            }
        }
    }
}

@Composable
fun quickActionLabel(action: QuickAction): String = stringResource(
    when (action) {
        QuickAction.None -> R.string.quick_action_none
        QuickAction.NewLayer -> R.string.quick_action_new_layer
        QuickAction.DuplicateLayer -> R.string.quick_action_duplicate_layer
        QuickAction.MergeDown -> R.string.quick_action_merge_down
        QuickAction.ClearLayer -> R.string.quick_action_clear_layer
        QuickAction.FillLayer -> R.string.quick_action_fill_layer
        QuickAction.FlipHorizontal -> R.string.quick_action_flip_horizontal
        QuickAction.FlipVertical -> R.string.quick_action_flip_vertical
        QuickAction.Copy -> R.string.copy_menu_copy
        QuickAction.Cut -> R.string.copy_menu_cut
        QuickAction.Paste -> R.string.copy_menu_paste
        QuickAction.CopyAll -> R.string.copy_menu_copy_all
        QuickAction.CopyPaste -> R.string.copy_menu_duplicate
        QuickAction.AlphaLock -> R.string.quick_action_alpha_lock
        QuickAction.ClippingMask -> R.string.quick_action_clipping_mask
        QuickAction.HideLayer -> R.string.quick_action_hide_layer
        QuickAction.Select -> R.string.quick_action_select
        QuickAction.InvertSelection -> R.string.quick_action_invert_selection
        QuickAction.Deselect -> R.string.quick_action_deselect
        QuickAction.Transform -> R.string.quick_action_transform
        QuickAction.Eyedropper -> R.string.quick_action_eyedropper
        QuickAction.Recolor -> R.string.quick_action_recolor
        QuickAction.Undo -> R.string.history_undo
        QuickAction.Redo -> R.string.history_redo
        QuickAction.Fullscreen -> R.string.quick_action_fullscreen
        QuickAction.CopyPasteMenu -> R.string.quick_action_copy_menu
    },
)
