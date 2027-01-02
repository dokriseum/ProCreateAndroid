package app.atelier.adjust

import app.atelier.spokenAs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.AdjustmentKind
import kotlin.math.PI
import kotlin.math.roundToInt

/** Bezeichnung einer Anpassung im Menü und im Bedienfeld. */
fun adjustmentLabel(kind: AdjustmentKind): Int = when (kind) {
    AdjustmentKind.HueSaturationBrightness -> R.string.adjust_hsb
    AdjustmentKind.ColorBalance -> R.string.adjust_color_balance
    AdjustmentKind.Curves -> R.string.adjust_curves
    AdjustmentKind.GradientMap -> R.string.adjust_gradient_map
    AdjustmentKind.GaussianBlur -> R.string.adjust_gaussian
    AdjustmentKind.MotionBlur -> R.string.adjust_motion
    AdjustmentKind.Sharpen -> R.string.adjust_sharpen
    AdjustmentKind.Noise -> R.string.adjust_noise
    AdjustmentKind.PerspectiveBlur -> R.string.adjust_perspective_blur
    AdjustmentKind.Bloom -> R.string.adjust_bloom
    AdjustmentKind.Glitch -> R.string.adjust_glitch
    AdjustmentKind.Halftone -> R.string.adjust_halftone
    AdjustmentKind.ChromaticAberration -> R.string.adjust_chromatic
    AdjustmentKind.Clone -> R.string.adjust_clone
    AdjustmentKind.Liquify -> R.string.adjust_liquify
    AdjustmentKind.Posterize -> R.string.adjust_posterize
    AdjustmentKind.BlackWhite -> R.string.adjust_black_white
    AdjustmentKind.Temperature -> R.string.adjust_temperature
    AdjustmentKind.Vibrance -> R.string.adjust_vibrance
    AdjustmentKind.Outline -> R.string.adjust_outline
    AdjustmentKind.LineArt -> R.string.adjust_line_art
    AdjustmentKind.Pixelate -> R.string.adjust_pixelate
}

/**
 * Menü der Anpassungen (Zauberstab, Spec 07): Modus Ebene/Stift oben, darunter Farbanpassungen und Filter.
 */
@Composable
fun AdjustMenu(expanded: Boolean, onDismiss: () -> Unit, onSelect: (AdjustmentKind, AdjustMode) -> Unit) {
    var mode by remember { mutableStateOf(AdjustMode.Layer) }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.testTag("adjust-menu")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
            FilterChip(
                selected = mode == AdjustMode.Layer, onClick = { mode = AdjustMode.Layer },
                label = { Text(stringResource(R.string.adjust_mode_layer)) }, modifier = Modifier.testTag("adjust-mode-Layer"),
            )
            FilterChip(
                selected = mode == AdjustMode.Pen, onClick = { mode = AdjustMode.Pen },
                label = { Text(stringResource(R.string.adjust_mode_pen)) }, modifier = Modifier.testTag("adjust-mode-Pen"),
            )
        }
        val groups = listOf<Pair<Int, (AdjustmentKind) -> Boolean>>(
            R.string.adjust_group_color to { it.isColor },
            R.string.adjust_group_filters to { !it.isColor && !it.isTool },
            R.string.adjust_group_tools to { it.isTool },
        )
        for ((title, member) in groups) {
            HorizontalDivider()
            Text(
                stringResource(title), style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            for (kind in AdjustmentKind.entries.filter(member)) {
                DropdownMenuItem(
                    text = { Text(stringResource(adjustmentLabel(kind))) },
                    onClick = {
                        onDismiss()
                        // Klonen malt immer, Verflüssigen wirkt immer auf die Ebene.
                        onSelect(kind, if (kind == AdjustmentKind.Clone) AdjustMode.Pen else if (kind == AdjustmentKind.Liquify) AdjustMode.Layer else mode)
                    },
                    modifier = Modifier.testTag("adjust-${kind.name}"),
                )
            }
        }
    }
}

/**
 * Bedienfeld einer laufenden Anpassung (Spec 07): Name und Hauptwert in Prozent („Zum Anpassen ziehen"), Modus
 * Ebene/Stift, die Regler der Anpassung, dazu Vorschau (halten = vorher), Zurücksetzen, Abbrechen, Anwenden.
 */
@Composable
fun AdjustPanel(
    settings: AdjustSettings,
    onChange: (AdjustSettings) -> Unit,
    onPreview: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
    onReset: () -> Unit = { onChange(settings.reset()) },
    /** Aktuelle Malfarbe, zur Wahl für Kontur und freigestellte Linien. */
    currentColor: Int = 0xFF000000.toInt(),
    /** false bei Filterebenen: sie wirken immer ganz, begrenzt nur durch ihre Maske. */
    modeChoice: Boolean = true,
) {
    val current by rememberUpdatedState(settings)
    Surface(
        modifier = modifier.testTag("adjust-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(adjustmentLabel(settings.kind)), style = MaterialTheme.typography.titleSmall)
                if (settings.hasMainValue) {
                    Text(
                        stringResource(R.string.adjust_drag_hint, settings.mainPercent),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF2F80ED))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .testTag("adjust-percent"),
                    )
                }
                if (modeChoice && !settings.modeFixed) {
                    FilterChip(
                        selected = settings.mode == AdjustMode.Layer,
                        onClick = { onChange(current.copy(mode = AdjustMode.Layer)) },
                        label = { Text(stringResource(R.string.adjust_mode_layer)) },
                        modifier = Modifier.testTag("adjust-panel-mode-Layer"),
                    )
                    FilterChip(
                        selected = settings.mode == AdjustMode.Pen,
                        onClick = { onChange(current.copy(mode = AdjustMode.Pen)) },
                        label = { Text(stringResource(R.string.adjust_mode_pen)) },
                        modifier = Modifier.testTag("adjust-panel-mode-Pen"),
                    )
                }
            }
            AdjustControls(settings, currentColor, onChange)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Halten zeigt das Bild vorher.
                Text(
                    stringResource(R.string.adjust_preview),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                onPreview(true)
                                do {
                                    val event = awaitPointerEvent()
                                } while (event.changes.any { it.pressed })
                                onPreview(false)
                            }
                        }
                        .testTag("adjust-preview"),
                )
                TextButton(onClick = onReset, modifier = Modifier.testTag("adjust-reset")) {
                    Text(stringResource(R.string.adjust_reset))
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.testTag("adjust-cancel")) {
                    Text(stringResource(R.string.adjust_cancel))
                }
                Button(onClick = onApply, modifier = Modifier.testTag("adjust-apply")) {
                    Text(stringResource(R.string.adjust_apply))
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, tag: String, onValue: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(170.dp), style = MaterialTheme.typography.bodyMedium)
        Slider(value = value, onValueChange = onValue, valueRange = range, modifier = Modifier.width(320.dp).testTag(tag))
    }
}

@Composable
private fun AdjustControls(s: AdjustSettings, currentColor: Int, onChange: (AdjustSettings) -> Unit) {
    val pct = { v: Float -> (v * 100).roundToInt() }
    when (s.kind) {
        AdjustmentKind.HueSaturationBrightness -> {
            LabeledSlider(stringResource(R.string.adjust_hue, (s.hue * 180).roundToInt()), s.hue, -1f..1f, "adjust-hue") { onChange(s.copy(hue = it)) }
            LabeledSlider(stringResource(R.string.adjust_saturation, pct(s.saturation)), s.saturation, -1f..1f, "adjust-saturation") {
                onChange(s.copy(saturation = it))
            }
            LabeledSlider(stringResource(R.string.adjust_brightness, pct(s.brightness)), s.brightness, -1f..1f, "adjust-brightness") {
                onChange(s.copy(brightness = it))
            }
        }
        AdjustmentKind.ColorBalance -> {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(R.string.adjust_shadows, R.string.adjust_midtones, R.string.adjust_highlights).forEachIndexed { i, label ->
                    FilterChip(
                        selected = s.balanceRange == i, onClick = { onChange(s.copy(balanceRange = i)) },
                        label = { Text(stringResource(label)) }, modifier = Modifier.testTag("adjust-range-$i"),
                    )
                }
            }
            listOf(R.string.adjust_cyan_red, R.string.adjust_magenta_green, R.string.adjust_yellow_blue).forEachIndexed { k, label ->
                val index = s.balanceRange * 3 + k
                LabeledSlider(stringResource(label, pct(s.balance[index])), s.balance[index], -1f..1f, "adjust-balance-$k") { v ->
                    onChange(s.copy(balance = s.balance.toMutableList().also { it[index] = v }))
                }
            }
        }
        AdjustmentKind.Curves -> {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    CurveChannel.Master to R.string.adjust_channel_gamma, CurveChannel.Red to R.string.adjust_channel_red,
                    CurveChannel.Green to R.string.adjust_channel_green, CurveChannel.Blue to R.string.adjust_channel_blue,
                ).forEach { (channel, label) ->
                    FilterChip(
                        selected = s.curveChannel == channel, onClick = { onChange(s.copy(curveChannel = channel)) },
                        label = { Text(stringResource(label)) }, modifier = Modifier.testTag("adjust-channel-${channel.name}"),
                    )
                }
            }
            CurveEditor(s.curves.getValue(s.curveChannel), s.curveChannel) { onChange(s.withCurve(it)) }
        }
        AdjustmentKind.GradientMap -> {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AdjustSettings.GRADIENT_PRESETS.forEachIndexed { i, preset ->
                    val selected = s.gradient == i
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 28.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Brush.horizontalGradient(*preset.stops.map { (p, c) -> p to Color(c) }.toTypedArray()))
                            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(6.dp))
                            .clickable { onChange(s.copy(gradient = i)) }
                            .testTag("adjust-gradient-$i"),
                    )
                }
            }
            LabeledSlider(stringResource(R.string.adjust_strength, pct(s.gradientStrength)), s.gradientStrength, 0f..1f, "adjust-strength") {
                onChange(s.copy(gradientStrength = it))
            }
        }
        AdjustmentKind.GaussianBlur, AdjustmentKind.Sharpen ->
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
        AdjustmentKind.MotionBlur -> {
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            val degrees = Math.floorMod((s.angle * 180 / PI).roundToInt(), 360)
            LabeledSlider(stringResource(R.string.adjust_direction, degrees), degrees.toFloat(), 0f..359f, "adjust-direction") {
                onChange(s.copy(angle = (it * PI / 180).toFloat()))
            }
        }
        AdjustmentKind.Noise -> {
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            LabeledSlider(stringResource(R.string.adjust_noise_scale, pct(s.noiseScale)), s.noiseScale, 0f..1f, "adjust-noise-scale") {
                onChange(s.copy(noiseScale = it))
            }
            LabeledSlider(stringResource(R.string.adjust_noise_octaves, s.noiseOctaves), s.noiseOctaves.toFloat(), 1f..8f, "adjust-noise-octaves") {
                onChange(s.copy(noiseOctaves = it.roundToInt()))
            }
            LabeledSlider(stringResource(R.string.adjust_noise_turbulence, pct(s.noiseTurbulence)), s.noiseTurbulence, 0f..1f, "adjust-noise-turbulence") {
                onChange(s.copy(noiseTurbulence = it))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(NoiseType.Clouds to R.string.adjust_noise_clouds, NoiseType.Billows to R.string.adjust_noise_billows, NoiseType.Ridges to R.string.adjust_noise_ridges)
                    .forEach { (type, label) ->
                        FilterChip(
                            selected = s.noiseType == type, onClick = { onChange(s.copy(noiseType = type)) },
                            label = { Text(stringResource(label)) }, modifier = Modifier.testTag("adjust-noise-${type.name}"),
                        )
                    }
                Text(stringResource(R.string.adjust_noise_overlay), modifier = Modifier.padding(start = 8.dp))
                Switch(checked = s.noiseOverlay, onCheckedChange = { onChange(s.copy(noiseOverlay = it)) }, modifier = Modifier.spokenAs(stringResource(R.string.adjust_noise_overlay)).testTag("adjust-noise-overlay"))
                TextButton(onClick = { onChange(s.copy(seed = s.seed + 1)) }, modifier = Modifier.testTag("adjust-noise-seed")) {
                    Text(stringResource(R.string.adjust_noise_new))
                }
            }
        }
        AdjustmentKind.PerspectiveBlur -> {
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            Choices(
                listOf(false to R.string.adjust_positional, true to R.string.adjust_directional), s.directional, "adjust-directional",
            ) { onChange(s.copy(directional = it)) }
            if (s.directional) DirectionSlider(s, onChange)
            Hint(R.string.adjust_focus_hint)
        }
        AdjustmentKind.Bloom -> {
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            LabeledSlider(stringResource(R.string.adjust_transition, pct(s.bloomTransition)), s.bloomTransition, 0f..0.95f, "adjust-bloom-transition") {
                onChange(s.copy(bloomTransition = it))
            }
            LabeledSlider(stringResource(R.string.adjust_size, pct(s.bloomSize)), s.bloomSize, 0f..1f, "adjust-bloom-size") { onChange(s.copy(bloomSize = it)) }
            LabeledSlider(stringResource(R.string.adjust_burn, pct(s.bloomBurn)), s.bloomBurn, 0f..1f, "adjust-bloom-burn") { onChange(s.copy(bloomBurn = it)) }
        }
        AdjustmentKind.Glitch -> {
            Choices(
                listOf(
                    GlitchType.Artifact to R.string.adjust_glitch_artifact, GlitchType.Wave to R.string.adjust_glitch_wave,
                    GlitchType.Signal to R.string.adjust_glitch_signal, GlitchType.Diverge to R.string.adjust_glitch_diverge,
                ),
                s.glitchType, "adjust-glitch",
            ) { onChange(s.copy(glitchType = it)) }
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            LabeledSlider(stringResource(R.string.adjust_block_size, pct(s.glitchBlock)), s.glitchBlock, 0f..1f, "adjust-glitch-block") {
                onChange(s.copy(glitchBlock = it))
            }
            LabeledSlider(stringResource(R.string.adjust_zoom, pct(s.glitchZoom)), s.glitchZoom, 0f..1f, "adjust-glitch-zoom") { onChange(s.copy(glitchZoom = it)) }
            TextButton(onClick = { onChange(s.copy(seed = s.seed + 1)) }, modifier = Modifier.testTag("adjust-glitch-seed")) {
                Text(stringResource(R.string.adjust_noise_new))
            }
        }
        AdjustmentKind.Halftone -> {
            Choices(
                listOf(
                    HalftoneType.FullColor to R.string.adjust_halftone_full, HalftoneType.ScreenPrint to R.string.adjust_halftone_screen,
                    HalftoneType.Newspaper to R.string.adjust_halftone_newspaper,
                ),
                s.halftoneType, "adjust-halftone",
            ) { onChange(s.copy(halftoneType = it)) }
            LabeledSlider(stringResource(R.string.adjust_size, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
        }
        AdjustmentKind.ChromaticAberration -> {
            Choices(
                listOf(false to R.string.adjust_chroma_perspective, true to R.string.adjust_chroma_displace), s.chromaDisplace, "adjust-chroma",
            ) { onChange(s.copy(chromaDisplace = it)) }
            LabeledSlider(stringResource(R.string.adjust_amount, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            if (s.chromaDisplace) {
                DirectionSlider(s, onChange)
            } else {
                LabeledSlider(stringResource(R.string.adjust_falloff, pct(s.chromaFalloff)), s.chromaFalloff, 0f..1f, "adjust-chroma-falloff") {
                    onChange(s.copy(chromaFalloff = it))
                }
            }
            LabeledSlider(stringResource(R.string.adjust_transparency, pct(s.chromaTransparency)), s.chromaTransparency, 0f..1f, "adjust-chroma-transparency") {
                onChange(s.copy(chromaTransparency = it))
            }
            if (!s.chromaDisplace) Hint(R.string.adjust_focus_hint)
        }
        AdjustmentKind.Clone -> Hint(R.string.adjust_clone_hint)
        AdjustmentKind.Liquify -> {
            val modes = listOf(
                LiquifyMode.Push to R.string.adjust_liquify_push, LiquifyMode.TwirlLeft to R.string.adjust_liquify_twirl_left,
                LiquifyMode.TwirlRight to R.string.adjust_liquify_twirl_right, LiquifyMode.Pinch to R.string.adjust_liquify_pinch,
                LiquifyMode.Expand to R.string.adjust_liquify_expand, LiquifyMode.Crystals to R.string.adjust_liquify_crystals,
                LiquifyMode.Edge to R.string.adjust_liquify_edge, LiquifyMode.Reconstruct to R.string.adjust_liquify_reconstruct,
            )
            Choices(modes, s.liquifyMode, "adjust-liquify") { onChange(s.copy(liquifyMode = it)) }
            // Zwei Regler je Zeile, damit das Feld wenig von der Leinwand verdeckt.
            Row {
                LabeledSlider(stringResource(R.string.adjust_size, pct(s.liquifySize)), s.liquifySize, 0f..1f, "adjust-liquify-size") {
                    onChange(s.copy(liquifySize = it))
                }
                LabeledSlider(stringResource(R.string.adjust_pressure, pct(s.liquifyPressure)), s.liquifyPressure, 0f..1f, "adjust-liquify-pressure") {
                    onChange(s.copy(liquifyPressure = it))
                }
            }
            Row {
                LabeledSlider(stringResource(R.string.adjust_distortion, pct(s.liquifyDistortion)), s.liquifyDistortion, 0f..1f, "adjust-liquify-distortion") {
                    onChange(s.copy(liquifyDistortion = it))
                }
                LabeledSlider(stringResource(R.string.adjust_liquify_amount, pct(s.liquifyAmount)), s.liquifyAmount, 0f..1f, "adjust-liquify-amount") {
                    onChange(s.copy(liquifyAmount = it))
                }
            }
        }
        AdjustmentKind.Posterize -> {
            val levels = if (s.posterizeLevels == 0) stringResource(R.string.adjust_levels_off) else stringResource(R.string.adjust_levels, s.posterizeLevels)
            LabeledSlider(levels, s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
        }
        AdjustmentKind.BlackWhite -> {
            LabeledSlider(stringResource(R.string.adjust_strength, pct(s.grayStrength)), s.grayStrength, 0f..1f, "adjust-strength") {
                onChange(s.copy(grayStrength = it))
            }
            val labels = listOf(
                R.string.adjust_mix_red, R.string.adjust_mix_yellow, R.string.adjust_mix_green,
                R.string.adjust_mix_cyan, R.string.adjust_mix_blue, R.string.adjust_mix_magenta,
            )
            // Zwei Regler je Zeile, damit das Feld wenig von der Leinwand verdeckt.
            for (pair in GrayMix.entries.chunked(2)) {
                Row {
                    for (mix in pair) {
                        val i = mix.ordinal
                        LabeledSlider(stringResource(labels[i], pct(s.grayMix[i])), s.grayMix[i], -1f..2f, "adjust-mix-${mix.name}") { v ->
                            onChange(s.copy(grayMix = s.grayMix.toMutableList().also { it[i] = v }))
                        }
                    }
                }
            }
        }
        AdjustmentKind.Temperature -> {
            LabeledSlider(stringResource(R.string.adjust_cold_warm, pct(s.temperature)), s.temperature, -1f..1f, "adjust-temperature") {
                onChange(s.copy(temperature = it))
            }
            LabeledSlider(stringResource(R.string.adjust_green_magenta, pct(s.tint)), s.tint, -1f..1f, "adjust-tint") { onChange(s.copy(tint = it)) }
        }
        AdjustmentKind.Vibrance -> {
            LabeledSlider(stringResource(R.string.adjust_vibrance_value, pct(s.vibrance)), s.vibrance, -1f..1f, "adjust-vibrance") {
                onChange(s.copy(vibrance = it))
            }
            LabeledSlider(stringResource(R.string.adjust_saturation, pct(s.saturation)), s.saturation, -1f..1f, "adjust-saturation") {
                onChange(s.copy(saturation = it))
            }
        }
        AdjustmentKind.Outline -> {
            LabeledSlider(stringResource(R.string.adjust_width, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
            Choices(
                listOf(
                    OutlinePosition.Outside to R.string.adjust_outline_outside, OutlinePosition.Center to R.string.adjust_outline_center,
                    OutlinePosition.Inside to R.string.adjust_outline_inside,
                ),
                s.outlinePosition, "adjust-outline",
            ) { onChange(s.copy(outlinePosition = it)) }
            InkColors(s.inkColor, currentColor) { onChange(s.copy(inkColor = it)) }
        }
        AdjustmentKind.LineArt -> {
            LabeledSlider(stringResource(R.string.adjust_paper, pct(s.linePaper)), s.linePaper, 0f..1f, "adjust-paper") { onChange(s.copy(linePaper = it)) }
            LabeledSlider(stringResource(R.string.adjust_contrast, pct(s.lineContrast)), s.lineContrast, 0f..1f, "adjust-contrast") {
                onChange(s.copy(lineContrast = it))
            }
            Choices(
                listOf(false to R.string.adjust_line_own, true to R.string.adjust_line_single), s.lineSingleColor, "adjust-line-single",
            ) { onChange(s.copy(lineSingleColor = it)) }
            if (s.lineSingleColor) InkColors(s.inkColor, currentColor) { onChange(s.copy(inkColor = it)) }
        }
        AdjustmentKind.Pixelate ->
            LabeledSlider(stringResource(R.string.adjust_size, pct(s.amount)), s.amount, 0f..1f, "adjust-amount") { onChange(s.copy(amount = it)) }
    }
}

/** Farbwahl für Kontur und Linien: aktuelle Malfarbe, Schwarz, Weiß. Eine andere Farbe entsteht über den Farbwähler. */
@Composable
private fun InkColors(selected: Int, current: Int, onSelect: (Int) -> Unit) {
    // Ist die Malfarbe gewählt und ändert sie sich (Farbwähler neben dem Feld), zieht die Wahl mit.
    val latest by rememberUpdatedState(selected)
    var previous by remember { mutableIntStateOf(current) }
    LaunchedEffect(current) {
        if (current != previous && latest == (previous or 0xFF000000.toInt())) onSelect(current or 0xFF000000.toInt())
        previous = current
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val options = listOf(
            Triple("current", current or 0xFF000000.toInt(), R.string.adjust_ink_current),
            Triple("black", 0xFF000000.toInt(), R.string.adjust_ink_black),
            Triple("white", 0xFFFFFFFF.toInt(), R.string.adjust_ink_white),
        )
        // Gleicht die Malfarbe Schwarz oder Weiß, ist nur ihr Feld markiert.
        val chosen = options.indexOfFirst { it.second == selected }
        options.forEachIndexed { i, (tag, argb, label) ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .selectable(selected = i == chosen, role = Role.RadioButton) { onSelect(argb) }
                    .spokenAs(stringResource(label))
                    .testTag("adjust-ink-$tag"),
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (i == chosen) 3.dp else 1.dp, if (i == chosen) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape),
                )
            }
        }
        Hint(R.string.adjust_ink_hint)
    }
}

@Composable
private fun <T> Choices(options: List<Pair<T, Int>>, selected: T, tag: String, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((value, label) in options) {
            FilterChip(
                selected = value == selected, onClick = { onSelect(value) },
                label = { Text(stringResource(label)) }, modifier = Modifier.testTag("$tag-$value"),
            )
        }
    }
}

@Composable
private fun DirectionSlider(s: AdjustSettings, onChange: (AdjustSettings) -> Unit) {
    val degrees = Math.floorMod((s.angle * 180 / PI).roundToInt(), 360)
    LabeledSlider(stringResource(R.string.adjust_direction, degrees), degrees.toFloat(), 0f..359f, "adjust-direction") {
        onChange(s.copy(angle = (it * PI / 180).toFloat()))
    }
}

@Composable
private fun Hint(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Größe der Markierungen für Punkt und Klonquelle (Bildschirm), auch für das Greifen. */
val ADJUST_MARKER_RADIUS = 28.dp

/**
 * Markierungen über der Leinwand (Bildschirmkoordinaten): Punkt der perspektivischen Unschärfe bzw. Aberration und
 * Quelle des Klonens.
 */
@Composable
fun AdjustOverlay(settings: AdjustSettings, focusScreen: Offset?, sourceScreen: Offset?) {
    Canvas(modifier = Modifier.fillMaxSize().testTag("adjust-overlay")) {
        val r = ADJUST_MARKER_RADIUS.toPx()
        if (focusScreen != null) {
            drawCircle(Color.Black.copy(alpha = 0.5f), radius = r, center = focusScreen, style = Stroke(width = 5f))
            drawCircle(Color.White, radius = r, center = focusScreen, style = Stroke(width = 3f))
            drawCircle(Color(0xFF2F80ED), radius = r * 0.25f, center = focusScreen)
            if (settings.kind == AdjustmentKind.PerspectiveBlur && settings.directional) {
                val tip = focusScreen + Offset(kotlin.math.cos(settings.angle), kotlin.math.sin(settings.angle)) * (r * 2.2f)
                drawLine(Color.White, focusScreen, tip, strokeWidth = 4f)
            }
        }
        if (sourceScreen != null) {
            drawCircle(Color.Black.copy(alpha = 0.5f), radius = r, center = sourceScreen, style = Stroke(width = 5f))
            drawCircle(Color.White, radius = r, center = sourceScreen, style = Stroke(width = 3f))
            drawLine(Color.White, sourceScreen - Offset(r * 0.4f, 0f), sourceScreen + Offset(r * 0.4f, 0f), strokeWidth = 3f)
            drawLine(Color.White, sourceScreen - Offset(0f, r * 0.4f), sourceScreen + Offset(0f, r * 0.4f), strokeWidth = 3f)
        }
    }
}

/**
 * Kurven-Editor (Spec 07): Tippen fügt einen Knoten hinzu (höchstens 11), Ziehen verschiebt den nächsten Knoten,
 * doppelt Tippen auf einen inneren Knoten entfernt ihn.
 */
@Composable
private fun CurveEditor(points: List<Offset>, channel: CurveChannel, onChange: (List<Offset>) -> Unit) {
    val latest by rememberUpdatedState(points)
    var dragIndex by remember { mutableIntStateOf(-1) }
    val color = when (channel) {
        CurveChannel.Master -> Color.White
        CurveChannel.Red -> Color(0xFFE53935)
        CurveChannel.Green -> Color(0xFF43A047)
        CurveChannel.Blue -> Color(0xFF1E88E5)
    }
    Canvas(
        modifier = Modifier
            .size(width = 320.dp, height = 200.dp)
            .background(Color(0xFF1E1E22))
            .pointerInput(channel) {
                detectTapGestures(
                    onTap = { pos ->
                        val p = Offset(pos.x / size.width, 1f - pos.y / size.height)
                        if (latest.size < AdjustSettings.MAX_CURVE_POINTS) onChange(latest + p)
                    },
                    onDoubleTap = { pos ->
                        val p = Offset(pos.x / size.width, 1f - pos.y / size.height)
                        val i = latest.indices.minByOrNull { (latest[it] - p).getDistance() } ?: return@detectTapGestures
                        if (i != 0 && i != latest.lastIndex && latest.size > 2) onChange(latest.filterIndexed { k, _ -> k != i })
                    },
                )
            }
            .pointerInput(channel) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val p = Offset(pos.x / size.width, 1f - pos.y / size.height)
                        dragIndex = latest.indices.minByOrNull { (latest[it] - p).getDistance() } ?: -1
                    },
                    onDrag = { change, _ ->
                        val i = dragIndex
                        if (i < 0) return@detectDragGestures
                        change.consume()
                        val p = Offset(change.position.x / size.width, 1f - change.position.y / size.height)
                        onChange(latest.toMutableList().also { it[i] = p })
                    },
                    onDragEnd = { dragIndex = -1 },
                )
            }
            .testTag("adjust-curve"),
    ) {
        for (k in 1..3) {
            drawLine(Color.Gray.copy(alpha = 0.4f), Offset(size.width * k / 4, 0f), Offset(size.width * k / 4, size.height))
            drawLine(Color.Gray.copy(alpha = 0.4f), Offset(0f, size.height * k / 4), Offset(size.width, size.height * k / 4))
        }
        val lut = AdjustSettings.curveLut(points)
        val path = Path()
        for (i in 0 until 256) {
            val x = i / 255f * size.width
            val y = (1f - lut[i]) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f))
        for (p in points) {
            val c = Offset(p.x * size.width, (1f - p.y) * size.height)
            drawCircle(Color.White, radius = 9f, center = c)
            drawCircle(color, radius = 6f, center = c)
        }
    }
    Box(Modifier.height(2.dp))
}
