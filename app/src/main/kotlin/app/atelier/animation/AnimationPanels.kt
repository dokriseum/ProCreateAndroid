package app.atelier.animation

import app.atelier.share.MediaSaver
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.atelier.core.ui.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.PlaybackMode
import app.atelier.spokenAs
import kotlin.math.roundToInt

/** Wählbare Zwiebelhaut-Farben (ARGB); Standard: vorherige rot, folgende grün. */
private val ONION_COLORS = listOf(
    AnimationSettings.DEFAULT_PREVIOUS, AnimationSettings.DEFAULT_NEXT, 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(),
    0xFFFB8C00.toInt(), 0xFF00ACC1.toInt(), 0xFF6D4C41.toInt(), 0xFF212121.toInt(),
)

/**
 * Einstellungen des Animationsassistenten (R04 §4.3): Wiedergabe, Frames pro Sekunde, Zwiebelhaut-Frames und
 * -Deckkraft, Primärframe mischen, Zwiebelhaut-Farben. Jede Änderung gilt sofort.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimationSettingsPanel(settings: AnimationSettings, onChange: (AnimationSettings) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        shadowElevation = 6.dp,
        modifier = modifier.width(380.dp).testTag("animation-settings-panel"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.animation_playback), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlaybackMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.playback == mode,
                        onClick = { onChange(settings.copy(playback = mode)) },
                        label = { Text(stringResource(playbackLabel(mode))) },
                        modifier = Modifier.testTag("animation-playback-${mode.name}"),
                    )
                }
            }
            LabeledSlider(
                stringResource(R.string.animation_fps), settings.fps.toString(), "animation-fps",
                settings.fps.toFloat(), AnimationSettings.MIN_FPS.toFloat()..AnimationSettings.MAX_FPS.toFloat(),
            ) { onChange(settings.copy(fps = it.roundToInt())) }
            LabeledSlider(
                stringResource(R.string.animation_onion_frames),
                if (settings.onionFrames == 0) stringResource(R.string.animation_hold_none) else settings.onionFrames.toString(),
                "animation-onion-frames", settings.onionFrames.toFloat(), 0f..AnimationSettings.MAX_ONION_FRAMES.toFloat(),
            ) { onChange(settings.copy(onionFrames = it.roundToInt())) }
            LabeledSlider(
                stringResource(R.string.animation_onion_opacity), "${(settings.onionOpacity * 100).roundToInt()} %",
                "animation-onion-opacity", settings.onionOpacity, 0f..1f,
            ) { onChange(settings.copy(onionOpacity = (it * 100).roundToInt() / 100f)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = stringResource(R.string.animation_blend_primary)
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.blendPrimary,
                    onCheckedChange = { onChange(settings.copy(blendPrimary = it)) },
                    modifier = Modifier.spokenAs(label).testTag("animation-blend-primary"),
                )
            }
            Text(stringResource(R.string.animation_onion_colors), style = MaterialTheme.typography.labelLarge)
            ColorChoice(stringResource(R.string.animation_previous_color), settings.previousColor, "animation-previous") {
                onChange(settings.copy(previousColor = it))
            }
            ColorChoice(stringResource(R.string.animation_next_color), settings.nextColor, "animation-next") {
                onChange(settings.copy(nextColor = it))
            }
        }
    }
}

private fun playbackLabel(mode: PlaybackMode) = when (mode) {
    PlaybackMode.Loop -> R.string.animation_loop
    PlaybackMode.PingPong -> R.string.animation_ping_pong
    PlaybackMode.Once -> R.string.animation_once
}

@Composable
private fun LabeledSlider(
    label: String,
    value: String,
    tag: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = current,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.spokenAs(label).testTag(tag),
        )
    }
}

@Composable
private fun ColorChoice(label: String, selected: Int, tag: String, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(120.dp))
        ONION_COLORS.forEachIndexed { i, color ->
            val chosen = color == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .semantics {
                        this.selected = chosen
                        contentDescription = "$label ${i + 1}"
                    }
                    .clickable(role = Role.RadioButton) { onPick(color) }
                    .testTag("$tag-$i"),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (chosen) 26.dp else 20.dp)
                        .background(Color(color), CircleShape)
                        .then(if (chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                )
            }
        }
    }
}

/**
 * Exportdialog (R04 §4.4): Format (nur die, die das Gerät kann), Frames pro Sekunde, Größe (Max. Auflösung /
 * Web-tauglich), Schleife und transparenter Hintergrund wo möglich, beim GIF Dithering und Alpha-Schwelle.
 * [summary] beschreibt Länge und Größe für die aktuelle Wahl.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimationExportDialog(
    formats: List<AnimationFormat>,
    initialFps: Int,
    summary: (AnimationExportOptions) -> String,
    busy: Boolean,
    onShare: (AnimationExportOptions) -> Unit,
    onSave: (AnimationExportOptions) -> Unit,
    onGallery: (AnimationExportOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var format by rememberSaveable { mutableStateOf(formats.first()) }
    var fps by rememberSaveable { mutableFloatStateOf(initialFps.toFloat()) }
    var web by rememberSaveable { mutableStateOf(true) }
    var loop by rememberSaveable { mutableStateOf(true) }
    var transparent by rememberSaveable { mutableStateOf(false) }
    var dither by rememberSaveable { mutableStateOf(true) }
    var alpha by rememberSaveable { mutableFloatStateOf(128f) }
    val options = AnimationExportOptions(
        format = format, fps = fps.roundToInt(), webReady = web, loop = loop && format.loops,
        transparent = transparent && format.transparency, dither = dither, alphaThreshold = alpha.roundToInt(),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.animation_export_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).testTag("animation-export")) {
                formats.forEach { f ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .selectable(selected = f == format, role = Role.RadioButton) { format = f }
                            .padding(vertical = 2.dp)
                            .testTag("animation-format-${f.name}"),
                    ) {
                        RadioButton(selected = f == format, onClick = null)
                        Text(stringResource(formatLabel(f)), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    FilterChip(selected = !web, onClick = { web = false }, label = { Text(stringResource(R.string.animation_size_max)) },
                        modifier = Modifier.testTag("animation-size-max"))
                    FilterChip(selected = web, onClick = { web = true }, label = { Text(stringResource(R.string.animation_size_web)) },
                        modifier = Modifier.testTag("animation-size-web"))
                }
                val fpsLabel = stringResource(R.string.animation_fps)
                Row(modifier = Modifier.padding(top = 6.dp)) {
                    Text(fpsLabel, modifier = Modifier.weight(1f))
                    Text(fps.roundToInt().toString())
                }
                Slider(
                    value = fps, onValueChange = { fps = it },
                    valueRange = AnimationSettings.MIN_FPS.toFloat()..AnimationSettings.MAX_FPS.toFloat(),
                    modifier = Modifier.spokenAs(fpsLabel).testTag("animation-export-fps"),
                )
                if (format.loops) DialogSwitch(stringResource(R.string.animation_export_loop), "animation-export-loop", loop) { loop = it }
                if (format.transparency) {
                    DialogSwitch(stringResource(R.string.animation_export_transparent), "animation-export-transparent", transparent) {
                        transparent = it
                    }
                }
                if (format == AnimationFormat.Gif) {
                    DialogSwitch(stringResource(R.string.animation_export_dither), "animation-export-dither", dither) { dither = it }
                    if (transparent) {
                        val alphaLabel = stringResource(R.string.animation_export_alpha)
                        Row {
                            Text(alphaLabel, modifier = Modifier.weight(1f))
                            Text("${(alpha / 2.55f).roundToInt()} %")
                        }
                        Slider(value = alpha, onValueChange = { alpha = it }, valueRange = 1f..255f,
                            modifier = Modifier.spokenAs(alphaLabel).testTag("animation-export-alpha"))
                    }
                }
                Text(
                    summary(options),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).testTag("animation-export-summary"),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onShare(options) }, enabled = !busy, modifier = Modifier.testTag("animation-export-share")) {
                Text(stringResource(R.string.actions_share))
            }
        },
        dismissButton = {
            Row {
                if (MediaSaver.supports(format.mimeType)) {
                    TextButton(onClick = { onGallery(options) }, enabled = !busy, modifier = Modifier.testTag("animation-export-gallery")) {
                        Text(stringResource(R.string.actions_gallery_short))
                    }
                }
                OutlinedButton(onClick = { onSave(options) }, enabled = !busy, modifier = Modifier.testTag("animation-export-save")) {
                    Text(stringResource(R.string.actions_save_short))
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("animation-export-cancel")) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun DialogSwitch(label: String, tag: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.spokenAs(label).testTag(tag))
    }
}

private fun formatLabel(format: AnimationFormat) = when (format) {
    AnimationFormat.Gif -> R.string.animation_format_gif
    AnimationFormat.Apng -> R.string.animation_format_apng
    AnimationFormat.Mp4 -> R.string.animation_format_mp4
    AnimationFormat.WebM -> R.string.animation_format_webm
    AnimationFormat.Hevc -> R.string.animation_format_hevc
    AnimationFormat.PngFrames -> R.string.animation_format_png
}
