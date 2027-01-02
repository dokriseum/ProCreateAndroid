package app.atelier.quickmenu

import app.atelier.spokenAs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.settings.GestureFunction
import app.atelier.core.io.settings.GestureSettings
import app.atelier.core.io.settings.GestureTrigger
import app.atelier.core.io.settings.PalmRejection
import kotlin.math.roundToInt

/** Gelb des Warnsymbols bei Konflikten. */
private val CONFLICT = Color(0xFFF2B600)

/**
 * Gestensteuerung (Spec 02 §3.1): links die Kategorien (mit Warnsymbol, wenn eine ihrer Belegungen im Konflikt steht),
 * rechts die Auslöser der gewählten Kategorie, je einzeln an/aus, und bei Halte-Auslösern die Verzögerung. „Allgemein"
 * enthält Malen mit Finger, Fingermalen bei Stifteingabe, Rückgängig mit Fingern und die Handflächenerkennung.
 */
@Composable
fun GestureSettingsPanel(
    settings: GestureSettings,
    onChange: (GestureSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onScreenshotHint: () -> Unit = {},
) {
    // null = Allgemein
    var category by rememberSaveable { mutableStateOf<GestureFunction?>(GestureFunction.entries.first()) }
    val conflicts = settings.conflicts
    Surface(
        modifier = modifier.width(720.dp).heightIn(max = 560.dp).testTag("gesture-settings"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
        tonalElevation = 6.dp,
    ) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.gestures_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("gesture-settings-done")) { Text(stringResource(R.string.gestures_done)) }
            }
            Row(Modifier.heightIn(max = 500.dp)) {
                Column(Modifier.width(240.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                    GestureFunction.entries.forEach { f ->
                        CategoryRow(
                            label = stringResource(functionLabel(f)),
                            selected = category == f,
                            conflict = f.triggers.any { it in conflicts && it in settings.binding(f).triggers },
                            tag = "gesture-category-${f.name}",
                        ) { category = f }
                    }
                    CategoryRow(stringResource(R.string.gestures_general), category == null, false, "gesture-category-General") {
                        category = null
                    }
                }
                VerticalDivider(Modifier.fillMaxHeight())
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val f = category
                    if (f == null) {
                        General(settings, onChange, onScreenshotHint)
                    } else {
                        val binding = settings.binding(f)
                        f.triggers.forEach { t ->
                            SwitchRow(
                                label = stringResource(triggerLabel(t)),
                                checked = t in binding.triggers,
                                conflict = t in conflicts && t in binding.triggers,
                                tag = "gesture-${f.name}-${t.name}",
                            ) { onChange(settings.toggled(f, t, it)) }
                        }
                        if (f == GestureFunction.Eyedropper) {
                            SwitchRow(
                                label = stringResource(R.string.gestures_eyedropper_layer),
                                checked = settings.eyedropperLayerOnly,
                                conflict = false,
                                tag = "gesture-Eyedropper-layer-only",
                            ) { onChange(settings.copy(eyedropperLayerOnly = it)) }
                        }
                        if (f.onPress) {
                            Text(
                                stringResource(R.string.gestures_press_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        if (f.triggers.any { it.holds }) {
                            val delay = settings.delayMs(f)
                            Text(
                                stringResource(R.string.gestures_delay, delay / 1000f),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Slider(
                                value = delay.toFloat(),
                                onValueChange = { onChange(settings.withDelay(f, (it / 50f).roundToInt() * 50)) },
                                valueRange = GestureSettings.MIN_DELAY_MS.toFloat()..GestureSettings.MAX_DELAY_MS.toFloat(),
                                modifier = Modifier.testTag("gesture-${f.name}-delay"),
                            )
                        }
                        if (f.triggers.any { it in conflicts && it in binding.triggers }) {
                            Text(
                                stringResource(R.string.gestures_conflict_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun General(settings: GestureSettings, onChange: (GestureSettings) -> Unit, onScreenshotHint: () -> Unit) {
    SwitchRow(stringResource(R.string.gestures_finger_painting), settings.fingerPainting, false, "gesture-finger-painting") {
        onChange(settings.copy(fingerPainting = it))
    }
    SwitchRow(stringResource(R.string.gestures_finger_off_stylus), settings.fingerOffWithStylus, false, "gesture-finger-off-stylus") {
        onChange(settings.copy(fingerOffWithStylus = it))
    }
    SwitchRow(stringResource(R.string.gestures_finger_undo), settings.fingerUndo, false, "gesture-finger-undo") {
        onChange(settings.copy(fingerUndo = it))
    }
    Text(stringResource(R.string.gestures_palm), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PalmRejection.entries.forEach { p ->
            FilterChip(
                selected = settings.palmRejection == p,
                onClick = { onChange(settings.copy(palmRejection = p)) },
                label = {
                    Text(
                        stringResource(
                            when (p) {
                                PalmRejection.Off -> R.string.gestures_palm_off
                                PalmRejection.Standard -> R.string.gestures_palm_standard
                                PalmRejection.Fine -> R.string.gestures_palm_fine
                            },
                        ),
                    )
                },
                modifier = Modifier.testTag("gesture-palm-${p.name}"),
            )
        }
    }
    TextButton(onClick = onScreenshotHint, modifier = Modifier.testTag("gesture-screenshot-hint")) {
        Text(stringResource(R.string.gestures_screenshot_link))
    }
}

@Composable
private fun CategoryRow(label: String, selected: Boolean, conflict: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (conflict) ConflictMark(tag)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, conflict: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (conflict) ConflictMark(tag)
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.padding(start = 8.dp).spokenAs(label).testTag(tag))
    }
}

@Composable
private fun ConflictMark(tag: String) {
    val description = stringResource(R.string.gestures_conflict)
    Text(
        "⚠",
        color = CONFLICT,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.size(24.dp).semantics { contentDescription = description }.testTag("$tag-conflict"),
    )
}

fun functionLabel(f: GestureFunction): Int = when (f) {
    GestureFunction.Smudge -> R.string.gestures_fn_smudge
    GestureFunction.Erase -> R.string.gestures_fn_erase
    GestureFunction.AssistedDrawing -> R.string.gestures_fn_assisted
    GestureFunction.Eyedropper -> R.string.gestures_fn_eyedropper
    GestureFunction.QuickShape -> R.string.gestures_fn_quickshape
    GestureFunction.QuickMenu -> R.string.gestures_fn_quickmenu
    GestureFunction.Fullscreen -> R.string.gestures_fn_fullscreen
    GestureFunction.ClearLayer -> R.string.gestures_fn_clear_layer
    GestureFunction.CopyPaste -> R.string.gestures_fn_copy_paste
    GestureFunction.LayerSelect -> R.string.gestures_fn_layer_select
    GestureFunction.Undo -> R.string.gestures_fn_undo
    GestureFunction.PreviousBrush -> R.string.gestures_fn_previous_brush
}

fun triggerLabel(t: GestureTrigger): Int = when (t) {
    GestureTrigger.Touch -> R.string.gestures_tr_touch
    GestureTrigger.ModifyTap -> R.string.gestures_tr_modify_tap
    GestureTrigger.ModifyStylus -> R.string.gestures_tr_modify_stylus
    GestureTrigger.ModifyTouch -> R.string.gestures_tr_modify_touch
    GestureTrigger.TouchHold -> R.string.gestures_tr_touch_hold
    GestureTrigger.DrawHold -> R.string.gestures_tr_draw_hold
    GestureTrigger.StylusPrimary -> R.string.gestures_tr_stylus_primary
    GestureTrigger.StylusSecondary -> R.string.gestures_tr_stylus_secondary
    GestureTrigger.FourFingerTap -> R.string.gestures_tr_four_finger_tap
    GestureTrigger.ThreeFingerScrub -> R.string.gestures_tr_three_finger_scrub
    GestureTrigger.ThreeFingerSwipe -> R.string.gestures_tr_three_finger_swipe
}
