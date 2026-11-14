package app.atelier.brushstudio

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushNames
import app.atelier.core.brushes.BrushTextures
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushStyle
import app.atelier.engine.GrainMode
import app.atelier.engine.Modulation
import app.atelier.engine.PenDynamics
import app.atelier.engine.RenderMode
import app.atelier.engine.ShapeInput
import app.atelier.engine.Taper
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Kategorien des Pinselstudios in der Reihenfolge von Spec 03 §3; [available] = schon einstellbar. */
enum class StudioCategory(@StringRes val label: Int, val available: Boolean = true) {
    StrokePath(R.string.studio_cat_stroke_path),
    Stabilization(R.string.studio_cat_stabilization),
    Taper(R.string.studio_cat_taper),
    Shape(R.string.studio_cat_shape),
    Grain(R.string.studio_cat_grain),
    Rendering(R.string.studio_cat_rendering),
    WetMix(R.string.studio_cat_wet_mix, available = false),
    ColorDynamics(R.string.studio_cat_color_dynamics, available = false),
    Dynamics(R.string.studio_cat_dynamics, available = false),
    Pencil(R.string.studio_cat_pencil),
    Properties(R.string.studio_cat_properties),
    Materials(R.string.studio_cat_materials, available = false),
    Preview(R.string.studio_cat_preview),
    About(R.string.studio_cat_about),
}

/** Koppelbare Parameter (Spec 03 §3.0, §3.10) mit Zugriff auf ihre Modulation in [PenDynamics]. */
enum class Coupling(
    @StringRes val label: Int,
    val get: (PenDynamics) -> Modulation,
    val set: (PenDynamics, Modulation) -> PenDynamics,
) {
    Size(R.string.studio_coupling_size, { it.size }, { d, m -> d.copy(size = m) }),
    Flow(R.string.studio_flow, { it.flow }, { d, m -> d.copy(flow = m) }),
    Roundness(R.string.studio_roundness, { it.roundness }, { d, m -> d.copy(roundness = m) }),
    GrainDepth(R.string.studio_grain_depth, { it.grainDepth }, { d, m -> d.copy(grainDepth = m) }),
    SpacingJitter(R.string.studio_spacing_jitter, { it.spacingJitter }, { d, m -> d.copy(spacingJitter = m) }),
    JitterLateral(R.string.studio_jitter_lateral, { it.jitterLateral }, { d, m -> d.copy(jitterLateral = m) }),
    JitterLinear(R.string.studio_jitter_linear, { it.jitterLinear }, { d, m -> d.copy(jitterLinear = m) }),
    Scatter(R.string.studio_scatter, { it.scatter }, { d, m -> d.copy(scatter = m) }),
}

/**
 * Pinselstudio (Spec 03 §3): Vollbild mit drei Spalten – Kategorien, Einstellungen, Testpad. Bearbeitet eine Kopie
 * von [initial]; „Fertig" gibt sie an [onDone], „Abbrechen" verwirft sie. [original] ist der ursprüngliche Stand
 * eines Startpinsels (für „Pinsel zurücksetzen"), [now] liefert die Uhrzeit für Zurücksetzpunkte.
 */
@Composable
fun BrushStudio(
    initial: Brush,
    original: Brush?,
    colorArgb: Int,
    images: Map<Int, BrushImage>?,
    thumbnail: (String) -> ImageBitmap?,
    onDone: (Brush) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    now: () -> Long = System::currentTimeMillis,
    testpad: @Composable (Brush, Modifier) -> Unit = { b, m -> Testpad(b, colorArgb, images, m) },
) {
    var brush by remember(initial.id) { mutableStateOf(initial) }
    var category by rememberSaveable { mutableStateOf(StudioCategory.StrokePath) }
    var modulating by remember { mutableStateOf<Coupling?>(null) }
    val edit: (Brush) -> Unit = { brush = it }
    val style: (BrushStyle.() -> BrushStyle) -> Unit = { change -> brush = brush.copy(style = brush.style.change()) }
    val nameOk = BrushNames.clean(brush.name) != null

    Surface(modifier = modifier.fillMaxSize().testTag("brush-studio"), color = MaterialTheme.colorScheme.surface) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.studio_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    brush.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp).weight(1f),
                )
                // Zeichenflächen-Einstellungen (R02): alle Änderungen dieser Sitzung zurücknehmen.
                TextButton(
                    onClick = { brush = initial },
                    enabled = brush != initial,
                    modifier = Modifier.testTag("studio-revert"),
                ) { Text(stringResource(R.string.studio_revert)) }
                TextButton(onClick = onCancel, modifier = Modifier.testTag("studio-cancel")) {
                    Text(stringResource(R.string.studio_cancel))
                }
                Button(onClick = { onDone(brush) }, enabled = nameOk, modifier = Modifier.testTag("studio-done")) {
                    Text(stringResource(R.string.studio_done))
                }
            }
            HorizontalDivider()
            Row(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    for (c in StudioCategory.entries) CategoryRow(c, c == category) { category = c }
                }
                VerticalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("studio-settings"),
                ) {
                    Text(stringResource(category.label), style = MaterialTheme.typography.titleLarge)
                    when (category) {
                        StudioCategory.StrokePath -> StrokePathSettings(brush.style, style) { modulating = it }
                        StudioCategory.Stabilization -> StabilizationSettings(brush.style, style)
                        StudioCategory.Taper -> TaperSettings(brush.style, style)
                        StudioCategory.Shape -> ShapeSettings(brush, edit, thumbnail) { modulating = it }
                        StudioCategory.Grain -> GrainSettings(brush, edit, thumbnail) { modulating = it }
                        StudioCategory.Rendering -> RenderingSettings(brush.style, style) { modulating = it }
                        StudioCategory.Pencil -> PencilSettings(brush.style) { modulating = it }
                        StudioCategory.Properties -> PropertiesSettings(brush, edit)
                        StudioCategory.Preview -> PreviewSettings(brush, edit)
                        StudioCategory.About -> AboutSettings(brush, original, now, edit)
                        StudioCategory.WetMix, StudioCategory.ColorDynamics, StudioCategory.Dynamics,
                        StudioCategory.Materials -> Hint(stringResource(R.string.studio_later))
                    }
                    Spacer(Modifier.height(24.dp))
                }
                VerticalDivider()
                testpad(brush, Modifier.weight(1.1f).fillMaxHeight().padding(12.dp))
            }
        }
    }

    modulating?.let { coupling ->
        ModulationDialog(
            title = stringResource(coupling.label),
            modulation = coupling.get(brush.style.dynamics),
            onChange = { m -> style { copy(dynamics = coupling.set(dynamics, m)) } },
            onDismiss = { modulating = null },
        )
    }
}

@Composable
private fun CategoryRow(category: StudioCategory, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Text(
        stringResource(category.label),
        style = MaterialTheme.typography.bodyLarge,
        color = if (category.available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("studio-category-${category.name}"),
    )
}

// --- Kategorien ---

private typealias StyleEdit = (BrushStyle.() -> BrushStyle) -> Unit

@Composable
private fun CoupledSlider(
    coupling: Coupling,
    style: BrushStyle,
    value: Float,
    onChange: (Float) -> Unit,
    tag: String,
    onModulate: (Coupling) -> Unit,
    enabled: Boolean = true,
) {
    ParamSlider(
        stringResource(coupling.label), value, onChange, tag,
        enabled = enabled,
        coupled = coupling.get(style.dynamics).active,
        onValueTap = { onModulate(coupling) },
    )
}

@Composable
private fun StrokePathSettings(s: BrushStyle, edit: StyleEdit, onModulate: (Coupling) -> Unit) {
    ParamSlider(
        stringResource(R.string.studio_spacing), StudioScales.spacingSlider(s.spacing),
        { edit { copy(spacing = StudioScales.spacing(it)) } }, "spacing",
    )
    CoupledSlider(Coupling.SpacingJitter, s, s.spacingJitter, { edit { copy(spacingJitter = it) } }, "spacing-jitter", onModulate)
    CoupledSlider(Coupling.JitterLateral, s, s.jitterLateral, { edit { copy(jitterLateral = it) } }, "jitter-lateral", onModulate)
    CoupledSlider(Coupling.JitterLinear, s, s.jitterLinear, { edit { copy(jitterLinear = it) } }, "jitter-linear", onModulate)
    ParamSlider(stringResource(R.string.studio_fall_off), s.fallOff, { edit { copy(fallOff = it) } }, "fall-off")
    Hint(stringResource(R.string.studio_value_tap_hint))
}

@Composable
private fun StabilizationSettings(s: BrushStyle, edit: StyleEdit) {
    SectionTitle(stringResource(R.string.studio_streamline))
    ParamSlider(stringResource(R.string.studio_amount), s.streamLine, { edit { copy(streamLine = it) } }, "streamline")
    ParamSlider(stringResource(R.string.studio_pressure), s.streamLinePressure, { edit { copy(streamLinePressure = it) } }, "streamline-pressure")
    SectionTitle(stringResource(R.string.studio_stabilization))
    ParamSlider(stringResource(R.string.studio_amount), s.stabilization, { edit { copy(stabilization = it) } }, "stabilization")
    SectionTitle(stringResource(R.string.studio_motion_filter))
    ParamSlider(stringResource(R.string.studio_amount), s.motionFilter, { edit { copy(motionFilter = it) } }, "motion-filter")
    ParamSlider(stringResource(R.string.studio_expression), s.motionExpression, { edit { copy(motionExpression = it) } }, "motion-expression")
}

@Composable
private fun TaperSettings(s: BrushStyle, edit: StyleEdit) {
    SectionTitle(stringResource(R.string.studio_taper_pen))
    TaperBlock(s.pressureTaper, "pen") { t -> edit { copy(pressureTaper = t) } }
    SectionTitle(stringResource(R.string.studio_taper_touch))
    TaperBlock(s.touchTaper, "touch") { t -> edit { copy(touchTaper = t) } }
}

@Composable
private fun TaperBlock(taper: Taper, tag: String, onChange: (Taper) -> Unit) {
    // „Größe verknüpfen" (§3.3): Anfang und Ende gleich lang; reine Bedienung, daher nicht im Pinsel gespeichert.
    var linked by remember(tag) { mutableStateOf(taper.start == taper.end) }
    ParamSlider(
        stringResource(R.string.studio_taper_start), taper.start,
        { onChange(if (linked) taper.copy(start = it, end = it) else taper.copy(start = it)) }, "taper-$tag-start",
    )
    ParamSlider(
        stringResource(R.string.studio_taper_end), taper.end,
        { onChange(if (linked) taper.copy(start = it, end = it) else taper.copy(end = it)) }, "taper-$tag-end",
    )
    ToggleRow(stringResource(R.string.studio_taper_link), linked, { on ->
        linked = on
        if (on) onChange(taper.copy(end = taper.start))
    }, "taper-$tag-link")
    ParamSlider(stringResource(R.string.studio_taper_size), taper.size, { onChange(taper.copy(size = it)) }, "taper-$tag-size")
    ParamSlider(stringResource(R.string.studio_taper_opacity), taper.opacity, { onChange(taper.copy(opacity = it)) }, "taper-$tag-opacity")
    ParamSlider(stringResource(R.string.studio_taper_tip), taper.tip, { onChange(taper.copy(tip = it)) }, "taper-$tag-tip")
}

@Composable
private fun ShapeSettings(brush: Brush, edit: (Brush) -> Unit, thumbnail: (String) -> ImageBitmap?, onModulate: (Coupling) -> Unit) {
    val s = brush.style
    fun style(change: BrushStyle.() -> BrushStyle) = edit(brush.copy(style = s.change()))
    ImageChoice(
        stringResource(R.string.studio_shape_source),
        BrushTextures.names.filter(BrushTextures::isShape),
        brush.shape,
        { edit(brush.copy(shape = it)) },
        thumbnail,
        stringResource(R.string.studio_shape_round),
        "shape",
    )
    ToggleRow(stringResource(R.string.studio_invert), s.invertShape, { style { copy(invertShape = it) } }, "invert-shape", enabled = brush.shape != null)
    ParamSlider(
        stringResource(R.string.studio_hardness), s.hardness, { style { copy(hardness = it) } }, "hardness",
        enabled = brush.shape == null,
    )
    ChoiceRow(
        stringResource(R.string.studio_shape_input),
        listOf(ShapeInput.Touch to stringResource(R.string.studio_input_touch), ShapeInput.Azimuth to stringResource(R.string.studio_input_azimuth)),
        s.shapeInput, { style { copy(shapeInput = it) } }, "shape-input",
    )
    ParamSlider(stringResource(R.string.studio_rotation), s.rotation, { style { copy(rotation = it) } }, "rotation", range = -1f..1f, format = ::signedPercent)
    CoupledSlider(Coupling.Scatter, s, s.scatter, { style { copy(scatter = it) } }, "scatter", onModulate)
    ParamSlider(
        stringResource(R.string.studio_count), s.count.toFloat(), { style { copy(count = it.roundToInt().coerceIn(1, BrushStyle.MAX_COUNT)) } }, "count",
        range = 1f..BrushStyle.MAX_COUNT.toFloat(), steps = BrushStyle.MAX_COUNT - 2, format = { it.roundToInt().toString() },
    )
    ParamSlider(stringResource(R.string.studio_count_jitter), s.countJitter, { style { copy(countJitter = it) } }, "count-jitter", enabled = s.count > 1)
    ToggleRow(stringResource(R.string.studio_randomized), s.randomized, { style { copy(randomized = it) } }, "randomized")
    ToggleRow(stringResource(R.string.studio_flip_x), s.flipX, { style { copy(flipX = it) } }, "flip-x")
    ToggleRow(stringResource(R.string.studio_flip_y), s.flipY, { style { copy(flipY = it) } }, "flip-y")
    CoupledSlider(Coupling.Roundness, s, s.roundness, { style { copy(roundness = it) } }, "roundness", onModulate)
    Hint(stringResource(R.string.studio_shape_later))
}

@Composable
private fun GrainSettings(brush: Brush, edit: (Brush) -> Unit, thumbnail: (String) -> ImageBitmap?, onModulate: (Coupling) -> Unit) {
    val s = brush.style
    fun style(change: BrushStyle.() -> BrushStyle) = edit(brush.copy(style = s.change()))
    val has = brush.grain != null
    val moving = s.grainMode == GrainMode.Moving
    ImageChoice(
        stringResource(R.string.studio_grain_source),
        BrushTextures.names.filterNot(BrushTextures::isShape),
        brush.grain,
        { edit(brush.copy(grain = it)) },
        thumbnail,
        stringResource(R.string.studio_grain_none),
        "grain",
    )
    ChoiceRow(
        stringResource(R.string.studio_grain_mode),
        listOf(GrainMode.Moving to stringResource(R.string.studio_grain_moving), GrainMode.Textured to stringResource(R.string.studio_grain_textured)),
        s.grainMode, { style { copy(grainMode = it) } }, "grain-mode", enabled = has,
    )
    ParamSlider(stringResource(R.string.studio_grain_movement), s.grainMovement, { style { copy(grainMovement = it) } }, "grain-movement", enabled = has && moving)
    ParamSlider(
        stringResource(R.string.studio_grain_scale), StudioScales.grainScaleSlider(s.grainScale),
        { style { copy(grainScale = StudioScales.grainScale(it)) } }, "grain-scale",
        enabled = has, format = { StudioScales.factor(StudioScales.grainScale(it)) },
    )
    ParamSlider(
        stringResource(R.string.studio_rotation), s.grainRotation, { style { copy(grainRotation = it) } }, "grain-rotation",
        enabled = has && moving, range = -1f..1f, format = ::signedPercent,
    )
    CoupledSlider(Coupling.GrainDepth, s, s.grainDepth, { style { copy(grainDepth = it) } }, "grain-depth", onModulate, enabled = has)
    ParamSlider(stringResource(R.string.studio_grain_depth_min), s.grainDepthMin, { style { copy(grainDepthMin = it) } }, "grain-depth-min", enabled = has)
    ParamSlider(stringResource(R.string.studio_grain_depth_jitter), s.grainDepthJitter, { style { copy(grainDepthJitter = it) } }, "grain-depth-jitter", enabled = has)
    ParamSlider(stringResource(R.string.studio_grain_offset_jitter), s.grainOffsetJitter, { style { copy(grainOffsetJitter = it) } }, "grain-offset-jitter", enabled = has)
    Hint(stringResource(R.string.studio_grain_later))
}

@Composable
private fun RenderingSettings(s: BrushStyle, edit: StyleEdit, onModulate: (Coupling) -> Unit) {
    val modes = listOf(
        RenderMode.LightGlaze to R.string.studio_render_light_glaze,
        RenderMode.UniformGlaze to R.string.studio_render_uniform_glaze,
        RenderMode.IntenseGlaze to R.string.studio_render_intense_glaze,
        RenderMode.HeavyGlaze to R.string.studio_render_heavy_glaze,
        RenderMode.UniformBlending to R.string.studio_render_uniform_blending,
        RenderMode.IntenseBlending to R.string.studio_render_intense_blending,
    ).map { (m, r) -> m to stringResource(r) }
    ChoiceRow(stringResource(R.string.studio_render_mode), modes, s.renderMode, { edit { copy(renderMode = it) } }, "render-mode")
    SectionTitle(stringResource(R.string.studio_blending))
    CoupledSlider(Coupling.Flow, s, s.flow, { edit { copy(flow = it) } }, "flow", onModulate)
    Hint(stringResource(R.string.studio_rendering_later))
}

@Composable
private fun PencilSettings(s: BrushStyle, onModulate: (Coupling) -> Unit) {
    Hint(stringResource(R.string.studio_pencil_intro))
    for (coupling in Coupling.entries) {
        val m = coupling.get(s.dynamics)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onModulate(coupling) }
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .testTag("studio-coupling-${coupling.name}"),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(coupling.label), style = MaterialTheme.typography.bodyLarge)
            Text(
                couplingSummary(m),
                style = MaterialTheme.typography.bodyMedium,
                color = if (m.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
        }
    }
    Hint(stringResource(R.string.studio_roll_hint))
}

@Composable
private fun couplingSummary(m: Modulation): String {
    if (!m.active) return stringResource(R.string.studio_coupling_none)
    val parts = buildList {
        if (m.pressure != 0f) add(stringResource(R.string.studio_coupling_pressure, percent(m.pressure)))
        if (m.tilt != 0f) add(stringResource(R.string.studio_coupling_tilt, signedPercent(m.tilt)))
        if (m.roll != 0f) add(stringResource(R.string.studio_coupling_roll, signedPercent(m.roll)))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun PropertiesSettings(brush: Brush, edit: (Brush) -> Unit) {
    val l = brush.limits
    SectionTitle(stringResource(R.string.studio_behavior))
    ParamSlider(stringResource(R.string.studio_max_size), l.maxSize, { edit(brush.copy(limits = l.copy(maxSize = it))) }, "max-size")
    ParamSlider(stringResource(R.string.studio_min_size), l.minSize, { edit(brush.copy(limits = l.copy(minSize = it))) }, "min-size")
    ParamSlider(stringResource(R.string.studio_max_opacity), l.maxOpacity, { edit(brush.copy(limits = l.copy(maxOpacity = it))) }, "max-opacity")
    ParamSlider(stringResource(R.string.studio_min_opacity), l.minOpacity, { edit(brush.copy(limits = l.copy(minOpacity = it))) }, "min-opacity")
    Hint(stringResource(R.string.studio_limits_hint))
    SectionTitle(stringResource(R.string.studio_start_values))
    ParamSlider(stringResource(R.string.studio_start_size), brush.size, { edit(brush.copy(size = it)) }, "start-size")
    ParamSlider(stringResource(R.string.studio_start_opacity), brush.opacity, { edit(brush.copy(opacity = it)) }, "start-opacity")
    Hint(stringResource(R.string.studio_properties_later))
}

@Composable
private fun PreviewSettings(brush: Brush, edit: (Brush) -> Unit) {
    ParamSlider(
        stringResource(R.string.studio_preview_size), brush.previewScale, { edit(brush.copy(previewScale = it)) }, "preview-size",
        range = 0.25f..3f, format = StudioScales::factor,
    )
    Hint(stringResource(R.string.studio_preview_hint))
}

@Composable
private fun AboutSettings(brush: Brush, original: Brush?, now: () -> Long, edit: (Brush) -> Unit) {
    var confirm by remember { mutableStateOf<Pair<String, Brush>?>(null) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    OutlinedTextField(
        value = brush.name,
        onValueChange = { edit(brush.copy(name = it.take(BrushNames.MAX_LENGTH))) },
        label = { Text(stringResource(R.string.studio_name)) },
        isError = BrushNames.clean(brush.name) == null,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("studio-name"),
    )
    OutlinedTextField(
        value = brush.author,
        onValueChange = { edit(brush.copy(author = it.take(BrushNames.MAX_LENGTH))) },
        label = { Text(stringResource(R.string.studio_author)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("studio-author"),
    )
    Hint(
        if (brush.created > 0) stringResource(R.string.studio_created, format.format(Date(brush.created)))
        else stringResource(R.string.studio_created_starter),
    )

    SectionTitle(stringResource(R.string.studio_reset_points))
    OutlinedButton(onClick = { edit(brush.withResetPoint(now())) }, modifier = Modifier.testTag("studio-reset-new")) {
        Text(stringResource(R.string.studio_reset_new))
    }
    if (brush.resetPoint == null && original == null) Hint(stringResource(R.string.studio_reset_none))
    val resetLabel = stringResource(R.string.studio_reset_to)
    brush.resetPoint?.let { point ->
        val label = stringResource(R.string.studio_reset_point_from, format.format(Date(point.created)))
        ResetRow(label, resetLabel, "studio-reset-point") { confirm = label to point.brush }
    }
    if (original != null) {
        val label = stringResource(R.string.studio_reset_original)
        ResetRow(label, resetLabel, "studio-reset-original") { confirm = label to original }
    }
    Hint(stringResource(R.string.studio_about_later))

    confirm?.let { (label, state) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.studio_reset_title)) },
            text = { Text(stringResource(R.string.studio_reset_message, label)) },
            confirmButton = {
                TextButton(onClick = {
                    edit(brush.resetTo(state))
                    confirm = null
                }, modifier = Modifier.testTag("studio-reset-confirm")) { Text(resetLabel) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.studio_cancel)) } },
        )
    }
}

@Composable
private fun ResetRow(label: String, action: String, tag: String, onReset: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f)) { Text(label, style = MaterialTheme.typography.bodyMedium) }
        TextButton(onClick = onReset, modifier = Modifier.testTag(tag)) { Text(action) }
    }
}
