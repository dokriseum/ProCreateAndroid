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
import app.atelier.core.ui.AlertDialog
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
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
import app.atelier.core.io.settings.QuickActionCategory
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
 * Aktion aus, langes Drücken belegt es neu (Katalog nach Gruppen); Tippen auf den Titel in der Mitte zeigt die Profile
 * (wechseln, neu, umbenennen, löschen), Doppeltippen benennt das aktuelle um. [highlighted] markiert beim Gleiten (Halten, zum Feld ziehen, loslassen) das Feld unter dem Finger. Ein Tipp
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
    activeSet: Int = 0,
    onRenameSet: (Int, String) -> Unit = { _, _ -> },
    onDeleteSet: (Int) -> Unit = {},
) {
    val density = LocalDensity.current
    val radius = with(density) { QUICK_MENU_RADIUS.toPx() }
    val slot = with(density) { QUICK_MENU_SLOT.toPx() }
    val mid = with(density) { QUICK_MENU_CENTER.toPx() }
    val c = QuickMenuMath.clampCenter(center, radius + slot / 2, width, height)
    var choosingSet by remember { mutableStateOf(false) }
    var assigning by remember { mutableStateOf<Int?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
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
                    QuickActionCategory.entries.forEach { category ->
                        if (category != QuickActionCategory.None) {
                            HorizontalDivider()
                            Text(
                                stringResource(categoryLabel(category)),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        QuickAction.entries.filter { it.category == category }.forEach { a ->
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
        }
        Box(
            Modifier
                .offset { IntOffset((c.x - mid / 2).roundToInt(), (c.y - mid / 2).roundToInt()) }
                .size(QUICK_MENU_CENTER)
                .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f), CircleShape)
                .pointerInput(set.name) {
                    detectTapGestures(onTap = { choosingSet = true }, onDoubleTap = { renaming = set.name })
                }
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
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.quickmenu_rename_set)) },
                    onClick = {
                        choosingSet = false
                        renaming = set.name
                    },
                    modifier = Modifier.testTag("quickmenu-rename-set"),
                )
                if (setNames.size > 1) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.quickmenu_delete_set, set.name)) },
                        onClick = {
                            choosingSet = false
                            onDeleteSet(activeSet)
                        },
                        modifier = Modifier.testTag("quickmenu-delete-set"),
                    )
                }
            }
        }
    }
    renaming?.let { name ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.quickmenu_rename_set)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { renaming = it },
                    singleLine = true,
                    modifier = Modifier.testTag("quickmenu-rename-field"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameSet(activeSet, name)
                        renaming = null
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.testTag("quickmenu-rename-ok"),
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private fun categoryLabel(category: QuickActionCategory): Int = when (category) {
    QuickActionCategory.None -> R.string.quick_action_none
    QuickActionCategory.Guides -> R.string.quick_category_guides
    QuickActionCategory.View -> R.string.quick_category_view
    QuickActionCategory.Tools -> R.string.quick_category_tools
    QuickActionCategory.BrushColor -> R.string.quick_category_brush_color
    QuickActionCategory.Layers -> R.string.quick_category_layers
    QuickActionCategory.Clipboard -> R.string.quick_category_clipboard
    QuickActionCategory.History -> R.string.quick_category_history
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
        QuickAction.DrawingGuide -> R.string.quick_action_drawing_guide
        QuickAction.AssistedDrawing -> R.string.quick_action_assisted
        QuickAction.QuickShapeToggle -> R.string.quick_action_quickshape
        QuickAction.ActualSize -> R.string.quick_action_actual_size
        QuickAction.FitScreen -> R.string.quick_action_fit
        QuickAction.Reference -> R.string.quick_action_reference
        QuickAction.DynamicBrushScaling -> R.string.quick_action_dynamic_scaling
        QuickAction.LassoFill -> R.string.quick_action_lasso_fill
        QuickAction.ValueView -> R.string.view_values
        QuickAction.TraceLayers -> R.string.view_trace
        QuickAction.MirrorView -> R.string.view_mirror
        QuickAction.UprightView -> R.string.view_upright
        QuickAction.LockRotation -> R.string.view_lock_rotation
        QuickAction.SingleFingerPan -> R.string.quick_action_single_pan
        QuickAction.SingleFingerZoom -> R.string.quick_action_single_zoom
        QuickAction.Paint -> R.string.quick_action_paint
        QuickAction.Erase -> R.string.quick_action_erase
        QuickAction.Smudge -> R.string.quick_action_smudge
        QuickAction.Liquify -> R.string.quick_action_liquify
        QuickAction.Clone -> R.string.quick_action_clone
        QuickAction.Adjustments -> R.string.quick_action_adjustments
        QuickAction.HueSaturationBrightness -> R.string.quick_action_hsb
        QuickAction.ColorBalance -> R.string.quick_action_color_balance
        QuickAction.Curves -> R.string.quick_action_curves
        QuickAction.GaussianBlur -> R.string.quick_action_gaussian_blur
        QuickAction.BrushLibrary -> R.string.quick_action_brush_library
        QuickAction.PreviousBrush -> R.string.quick_action_previous_brush
        QuickAction.PreviousColor -> R.string.quick_action_previous_color
        QuickAction.ColorPanel -> R.string.quick_action_color_panel
        QuickAction.DeleteLayer -> R.string.quick_action_delete_layer
        QuickAction.SelectLayerContent -> R.string.quick_action_select_content
        QuickAction.LayerSelect -> R.string.quick_action_layer_select
        QuickAction.Solo -> R.string.quick_action_solo
        QuickAction.LayersPanel -> R.string.quick_action_layers_panel
        QuickAction.CutPaste -> R.string.copy_menu_cut_paste
        QuickAction.AddText -> R.string.quick_action_add_text
        QuickAction.PageAssist -> R.string.actions_page_assist
        QuickAction.AnimationAssist -> R.string.quick_action_animation_assist
        QuickAction.ProjectCanvas -> R.string.prefs_project_canvas
        QuickAction.NextPage -> R.string.quick_action_next_page
        QuickAction.PreviousPage -> R.string.quick_action_previous_page
        QuickAction.QuickShapeStroke -> R.string.quick_action_quickshape_stroke
        QuickAction.NextFrame -> R.string.quick_action_next_frame
        QuickAction.PreviousFrame -> R.string.quick_action_previous_frame
        QuickAction.OnionSkin -> R.string.quick_action_onion_skin
        QuickAction.LayerOpacity -> R.string.quick_action_layer_opacity
    },
)
