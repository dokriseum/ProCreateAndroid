package app.atelier.prefs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.spokenAs
import kotlin.math.roundToInt

/** Farbe um die Leinwand herum, wenn nichts anderes gewählt ist (dunkle Arbeitsfläche des Kerns). */
const val DEFAULT_WORKSPACE = 0xFF1C1C1E.toInt()

private val WORKSPACE_COLORS = listOf(
    null to R.string.interface_color_default,
    0xFF000000.toInt() to R.string.interface_color_black,
    0xFF808080.toInt() to R.string.interface_color_grey,
    0xFFC8C8C8.toInt() to R.string.interface_color_light_grey,
    0xFFFFFFFF.toInt() to R.string.interface_color_white,
)

/** Aktionen › Einstellungen › Oberfläche (Spec 13 §8.1): Malfläche frei halten, Größe und Farbe der Umgebung. */
@Composable
fun InterfacePanel(
    settings: InterfaceSettings,
    onChange: (InterfaceSettings) -> Unit,
    currentArgb: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PanelFrame(R.string.actions_interface, "interface-panel", onClose, modifier) {
        Setting(R.string.interface_auto_hide, R.string.interface_auto_hide_hint, "interface-auto-hide", settings.autoHideBars) {
            onChange(settings.copy(autoHideBars = it))
        }
        if (settings.autoHideBars) {
            Text(stringResource(R.string.interface_pause, settings.autoHidePauseMs / 1000f), style = MaterialTheme.typography.bodyLarge)
            Slider(
                value = settings.autoHidePauseMs.toFloat(),
                onValueChange = { onChange(settings.copy(autoHidePauseMs = (it / 100f).roundToInt() * 100)) },
                valueRange = InterfaceSettings.MIN_HIDE_PAUSE_MS.toFloat()..InterfaceSettings.MAX_HIDE_PAUSE_MS.toFloat(),
                modifier = Modifier.testTag("interface-pause"),
            )
        }
        Setting(R.string.interface_keep_panels, R.string.interface_keep_panels_hint, "interface-keep-panels", settings.keepPanelsOpen) {
            onChange(settings.copy(keepPanelsOpen = it))
        }
        Setting(R.string.interface_edges, R.string.interface_edges_hint, "interface-edges", settings.keepEdgesFree) {
            onChange(settings.copy(keepEdgesFree = it))
        }
        Setting(R.string.interface_undo_hints, R.string.interface_undo_hints_hint, "interface-undo-hints", settings.undoHints) {
            onChange(settings.copy(undoHints = it))
        }
        // Erst beim Loslassen übernehmen: sonst wandert der Regler unter dem Finger weg, während alles mitwächst.
        var scale by remember(settings.interfaceScale) { mutableFloatStateOf(settings.interfaceScale) }
        Text(stringResource(R.string.interface_scale, (scale * 100).roundToInt()), style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = scale,
            onValueChange = { scale = (it * 20f).roundToInt() / 20f },
            onValueChangeFinished = { onChange(settings.copy(interfaceScale = scale)) },
            valueRange = InterfaceSettings.MIN_SCALE..InterfaceSettings.MAX_SCALE,
            modifier = Modifier.testTag("interface-scale"),
        )
        Text(stringResource(R.string.interface_color), style = MaterialTheme.typography.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((argb, name) in WORKSPACE_COLORS) {
                ColorChoice(argb ?: DEFAULT_WORKSPACE, stringResource(name), settings.workspaceColor == argb, "interface-color-${argb ?: "default"}") {
                    onChange(settings.copy(workspaceColor = argb))
                }
            }
            val own = settings.workspaceColor?.takeIf { c -> WORKSPACE_COLORS.none { it.first == c } }
            if (own != null) ColorChoice(own, stringResource(R.string.interface_color_own), true, "interface-color-own") {}
            TextButton(
                onClick = { onChange(settings.copy(workspaceColor = currentArgb or (0xFF shl 24))) },
                modifier = Modifier.testTag("interface-color-current"),
            ) { Text(stringResource(R.string.interface_color_current)) }
        }
    }
}

@Composable
private fun ColorChoice(argb: Int, name: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .spokenAs(name)
            .testTag(tag),
    ) {
        val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        Box(Modifier.size(34.dp).clip(CircleShape).background(Color(argb)).border(if (selected) 3.dp else 1.dp, ring, CircleShape))
    }
}
