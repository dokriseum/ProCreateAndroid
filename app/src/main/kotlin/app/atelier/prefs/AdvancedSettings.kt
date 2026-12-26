package app.atelier.prefs

import app.atelier.spokenAs
import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.keys.KeyboardShortcuts
import kotlin.math.roundToInt

/**
 * Erweiterte Einstellungen (R01 §8.3, Aktionen › Hilfe): Ansicht pro Leinwand merken, Leinwand innerhalb der
 * Oberfläche einpassen, Vereinfachtes Rückgängig, Maximale Geschwindigkeitsdistanz und Zeitraffer global aus.
 * Sprache und Berechtigungen regelt Android in den App-Einstellungen des Systems.
 */
@Composable
fun AdvancedSettingsPanel(
    settings: InterfaceSettings,
    onChange: (InterfaceSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PanelFrame(R.string.help_advanced, "advanced-panel", onClose, modifier) {
        Setting(R.string.advanced_remember_view, R.string.advanced_remember_view_hint, "advanced-remember-view", settings.rememberCanvasView) {
            onChange(settings.copy(rememberCanvasView = it))
        }
        Setting(R.string.advanced_fit_inside, R.string.advanced_fit_inside_hint, "advanced-fit-inside", settings.fitWithinInterface) {
            onChange(settings.copy(fitWithinInterface = it))
        }
        Setting(R.string.advanced_simplified_undo, R.string.advanced_simplified_undo_hint, "advanced-simplified-undo", settings.simplifiedUndo) {
            onChange(settings.copy(simplifiedUndo = it))
        }
        Setting(R.string.advanced_timelapse_off, R.string.advanced_timelapse_off_hint, "advanced-timelapse-off", settings.timelapseDisabled) {
            onChange(settings.copy(timelapseDisabled = it))
        }
        Text(stringResource(R.string.advanced_speed_distance, settings.speedDistancePx), style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = settings.speedDistancePx.toFloat(),
            onValueChange = { onChange(settings.copy(speedDistancePx = (it / 50f).roundToInt() * 50)) },
            valueRange = InterfaceSettings.MIN_SPEED_DISTANCE.toFloat()..InterfaceSettings.MAX_SPEED_DISTANCE.toFloat(),
            modifier = Modifier.testTag("advanced-speed-distance"),
        )
        Text(
            stringResource(R.string.advanced_speed_distance_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Übersicht der Tastaturkürzel (Aktionen › Hilfe; dieselbe Liste zeigt Android beim Halten von Meta). */
@Composable
fun ShortcutOverview(onClose: () -> Unit, modifier: Modifier = Modifier) {
    PanelFrame(R.string.keys_title, "shortcut-panel", onClose, modifier) {
        KeyboardShortcuts.overview.forEach { (group, entries) ->
            Text(
                stringResource(group),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
            entries.forEach { e ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(stringResource(e.label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(keyLabel(e), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Lokales Protokoll (Aktionen › Hilfe): erst ansehen, dann teilen oder löschen. [text] = null, solange es geladen wird. */
@Composable
fun LogPanel(text: String?, onShare: () -> Unit, onClear: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    PanelFrame(R.string.help_log, "log-panel", onClose, modifier) {
        Text(
            stringResource(R.string.log_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val empty = text.isNullOrEmpty()
        Row {
            TextButton(onClick = onShare, enabled = !empty, modifier = Modifier.testTag("log-share")) {
                Text(stringResource(R.string.gallery_share))
            }
            TextButton(onClick = onClear, enabled = !empty, modifier = Modifier.testTag("log-clear")) {
                Text(stringResource(R.string.gallery_delete))
            }
        }
        if (text != null) {
            Text(
                // Neueste Zeile zuerst: sie interessiert beim Ansehen am meisten.
                if (empty) stringResource(R.string.log_empty) else text.lines().asReversed().joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("log-text"),
            )
        }
    }
}

@Composable
private fun keyLabel(e: KeyboardShortcuts.Entry): String {
    val parts = mutableListOf<String>()
    if (e.modifiers and KeyEvent.META_CTRL_ON != 0) parts += stringResource(R.string.key_ctrl)
    if (e.modifiers and KeyEvent.META_SHIFT_ON != 0) parts += stringResource(R.string.key_shift)
    parts += when (e.keyCode) {
        KeyEvent.KEYCODE_DEL -> stringResource(R.string.key_backspace)
        KeyEvent.KEYCODE_SPACE -> stringResource(R.string.key_space)
        KeyEvent.KEYCODE_COMMA -> ","
        KeyEvent.KEYCODE_SEMICOLON -> ";"
        KeyEvent.KEYCODE_LEFT_BRACKET -> "["
        KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (e.keyCode - KeyEvent.KEYCODE_0)).toString()
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (e.keyCode - KeyEvent.KEYCODE_A)).toString()
        else -> KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_")
    }
    return parts.joinToString(" + ")
}

@Composable
internal fun PanelFrame(title: Int, tag: String, onClose: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.width(560.dp).testTag(tag),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("$tag-close")) { Text(stringResource(R.string.pressure_done)) }
            }
            content()
        }
    }
}

@Composable
internal fun Setting(title: Int, hint: Int, tag: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.spokenAs(stringResource(title)).testTag(tag))
    }
}
