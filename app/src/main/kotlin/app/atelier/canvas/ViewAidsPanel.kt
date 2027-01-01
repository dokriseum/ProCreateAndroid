package app.atelier.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import app.atelier.brushstudio.Hint
import app.atelier.brushstudio.ParamSlider
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.spokenAs
import kotlin.math.roundToInt

/** Was gerade eingeschaltet ist; gilt, bis die Leinwand geschlossen wird. */
data class ViewAidsState(val values: Boolean = false, val trace: Boolean = false, val mirrored: Boolean = false)

/**
 * Ansicht (Spec 13 §2.2): Werteansicht, Durchpausen, Spiegeln, Drehung und Glättung. Alles nur für den Bildschirm, die
 * Leinwand und was sie verlässt bleiben unverändert. [canTrace] = false beim Animieren und auf 3D-Modellen, [flat] =
 * false in der 3D-Ansicht, die nichts davon zeigt.
 */
@Composable
fun ViewAidsPanel(
    state: ViewAidsState,
    settings: InterfaceSettings,
    canTrace: Boolean,
    flat: Boolean,
    onState: (ViewAidsState) -> Unit,
    onSettings: (InterfaceSettings) -> Unit,
    onUpright: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.width(480.dp).testTag("view-aids"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.view_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("view-close")) { Text(stringResource(R.string.view_close)) }
            }
            Hint(stringResource(if (flat) R.string.view_hint else R.string.view_hint_3d))
            ViewSwitch(stringResource(R.string.view_values), state.values, "view-values", flat) { onState(state.copy(values = it)) }
            if (state.values) {
                ParamSlider(
                    stringResource(R.string.view_contrast),
                    settings.valueContrast,
                    { onSettings(settings.copy(valueContrast = (it * 20).roundToInt() / 20f)) },
                    "view-contrast",
                    range = InterfaceSettings.MIN_CONTRAST..InterfaceSettings.MAX_CONTRAST,
                    format = ::percent,
                )
            }
            ViewSwitch(stringResource(R.string.view_trace), state.trace && canTrace, "view-trace", flat && canTrace) { onState(state.copy(trace = it)) }
            if (flat && !canTrace) Hint(stringResource(R.string.view_trace_unavailable))
            if (state.trace && canTrace) {
                ParamSlider(
                    stringResource(R.string.view_trace_strength),
                    settings.traceStrength,
                    { onSettings(settings.copy(traceStrength = (it * 20).roundToInt() / 20f)) },
                    "view-trace-strength",
                    range = InterfaceSettings.MIN_TRACE..1f,
                    format = ::percent,
                )
            }
            ViewSwitch(stringResource(R.string.view_mirror), state.mirrored, "view-mirror", flat) { onState(state.copy(mirrored = it)) }
            ViewSwitch(stringResource(R.string.view_lock_rotation), settings.lockRotation, "view-lock-rotation") {
                onSettings(settings.copy(lockRotation = it))
            }
            ViewSwitch(stringResource(R.string.view_flick), settings.flickToFit, "view-flick") { onSettings(settings.copy(flickToFit = it)) }
            ViewSwitch(stringResource(R.string.view_smooth), settings.smoothZoom, "view-smooth") { onSettings(settings.copy(smoothZoom = it)) }
            OutlinedButton(onClick = onUpright, enabled = flat, modifier = Modifier.testTag("view-upright")) {
                Text(stringResource(R.string.view_upright))
            }
        }
    }
}

private fun percent(value: Float) = "${(value * 100).roundToInt()} %"

@Composable
private fun ViewSwitch(label: String, checked: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.spokenAs(label).testTag(tag))
    }
}
