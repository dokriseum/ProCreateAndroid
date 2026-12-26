package app.atelier.brushstudio

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import app.atelier.spokenAs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import app.atelier.core.ui.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.engine.Curve
import app.atelier.engine.Modulation
import kotlin.math.abs
import kotlin.math.roundToInt

// Bausteine des Pinselstudios (Spec 03 §3): Slider-Zeilen, Schalter, Auswahl-Chips, Bildauswahl, Kurveneditor
// und der Dialog „Erweiterte Pinseleinstellungen" (§3.0).

/** Überschrift eines Abschnitts innerhalb einer Kategorie. */
@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

/** Hinweis in kleiner Schrift, z. B. für Einstellungen, die noch fehlen. */
@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(vertical = 6.dp),
    )
}

/**
 * Slider-Zeile: Name, Regler und Zahlenwert. [value] und [onChange] arbeiten auf der Reglerstellung in
 * [range]; [format] macht daraus den angezeigten Wert. Mit [onValueTap] öffnet ein Tipp auf den Zahlenwert die
 * erweiterten Einstellungen (§3.0); [coupled] markiert eine aktive Kopplung an den Stift.
 */
@Composable
internal fun ParamSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    format: (Float) -> String = ::percent,
    coupled: Boolean = false,
    onValueTap: (() -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(170.dp),
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.weight(1f).testTag("studio-$tag"),
        )
        val text = format(value) + if (coupled) " ✎" else ""
        val tapLabel = stringResource(R.string.studio_advanced)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (coupled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .width(72.dp)
                .padding(start = 8.dp)
                .then(
                    if (onValueTap != null && enabled) {
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClickLabel = tapLabel, onClick = onValueTap)
                            .testTag("studio-$tag-value")
                    } else {
                        Modifier
                    },
                )
                .padding(4.dp),
        )
    }
}

internal fun percent(v: Float) = "${(v * 100).roundToInt()} %"

internal fun signedPercent(v: Float): String {
    val p = (v * 100).roundToInt()
    return if (p > 0) "+$p %" else "$p %"
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, tag: String, enabled: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.spokenAs(label).testTag("studio-$tag"))
    }
}

/** Auswahl aus wenigen Möglichkeiten als Chips. */
@Composable
internal fun <T> ChoiceRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    tag: String,
    enabled: Boolean = true,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, (value, text) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(text) },
                    enabled = enabled,
                    modifier = Modifier.testTag("studio-$tag-$i"),
                )
            }
        }
    }
}

/**
 * Bildauswahl für Form oder Körnung: [names] mit Vorschau, optional „ohne" ([noneLabel]). Eigene Bilder ([custom], bei
 * großen Bibliotheken Tausende) stehen darunter in einer Zeile zum Schieben.
 */
@Composable
internal fun ImageChoice(
    label: String,
    names: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    thumbnail: (String) -> ImageBitmap?,
    noneLabel: String,
    tag: String,
    custom: List<String> = emptyList(),
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            ImageTile(noneLabel, null, selected == null, { onSelect(null) }, "studio-$tag-none")
            for (name in names) ImageTile(name, thumbnail(name), selected == name, { onSelect(name) }, "studio-$tag-$name")
        }
        if (custom.isNotEmpty()) {
            val customLabel = stringResource(R.string.studio_custom_image)
            LazyRow(
                state = rememberLazyListState(custom.indexOf(selected).coerceAtLeast(0)),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp).testTag("studio-$tag-custom"),
            ) {
                items(custom, key = { it }) { name ->
                    ImageTile(customLabel, thumbnail(name), selected == name, { onSelect(name) }, "studio-$tag-$name")
                }
            }
        }
    }
}

@Composable
private fun ImageTile(name: String, image: ImageBitmap?, selected: Boolean, onClick: () -> Unit, tag: String) {
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp)
            .testTag(tag)
            .semantics { contentDescription = name },
    ) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.size(56.dp))
        } else {
            Spacer(Modifier.size(56.dp))
        }
        Text(name, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Kurveneditor für den Druckgraphen (Spec 03 §3.0, R02 §3): x = Druck, y = Wirkung, beide 0..1. Punkte ziehen,
 * Tippen auf freie Stelle fügt einen Punkt ein (bis [Curve.MAX_POINTS]), Doppeltippen auf einen inneren Punkt
 * entfernt ihn. Die Endpunkte bleiben bei x = 0 bzw. 1. Die Diagonale wird als leere Kurve gemeldet.
 */
@Composable
internal fun CurveEditor(curve: Curve, onChange: (Curve) -> Unit, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf(-1) }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.studio_curve)

    fun points(c: Curve): List<Offset> =
        if (c.size < 2) listOf(Offset(0f, 0f), Offset(1f, 1f))
        else (0 until c.size).map { Offset(c.points[2 * it], c.points[2 * it + 1]) }

    fun emit(list: List<Offset>) {
        val flat = list.flatMap { listOf(it.x, it.y) }
        change(if (flat == listOf(0f, 0f, 1f, 1f)) Curve() else Curve(flat))
    }

    Canvas(
        modifier = modifier
            .size(240.dp)
            .border(1.dp, grid)
            .testTag("studio-curve")
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                fun toCurve(p: Offset) = Offset((p.x / size.width).coerceIn(0f, 1f), (1f - p.y / size.height).coerceIn(0f, 1f))
                fun nearest(p: Offset): Int {
                    val pts = points(current)
                    val c = toCurve(p)
                    val i = pts.indices.minByOrNull { (pts[it] - c).getDistance() } ?: -1
                    return if (i >= 0 && (pts[i] - c).getDistance() < 0.08f) i else -1
                }
                detectTapGestures(
                    onTap = { p ->
                        if (nearest(p) >= 0) return@detectTapGestures
                        val pts = points(current)
                        if (pts.size >= Curve.MAX_POINTS) return@detectTapGestures
                        val c = toCurve(p)
                        if (c.x <= 0f || c.x >= 1f) return@detectTapGestures
                        emit((pts + c).sortedBy { it.x })
                    },
                    onDoubleTap = { p ->
                        val i = nearest(p)
                        val pts = points(current)
                        if (i > 0 && i < pts.size - 1) emit(pts.filterIndexed { k, _ -> k != i })
                    },
                )
            }
            .pointerInput(Unit) {
                fun toCurve(p: Offset) = Offset((p.x / size.width).coerceIn(0f, 1f), (1f - p.y / size.height).coerceIn(0f, 1f))
                detectDragGestures(
                    onDragStart = { p ->
                        val pts = points(current)
                        val c = toCurve(p)
                        dragging = pts.indices.minByOrNull { (pts[it] - c).getDistance() }
                            ?.takeIf { (pts[it] - c).getDistance() < 0.1f } ?: -1
                    },
                    onDragEnd = { dragging = -1 },
                    onDragCancel = { dragging = -1 },
                    onDrag = { change, _ ->
                        val i = dragging
                        if (i < 0) return@detectDragGestures
                        change.consume()
                        val pts = points(current).toMutableList()
                        val c = toCurve(change.position)
                        // Endpunkte bleiben am Rand, innere Punkte zwischen ihren Nachbarn.
                        val x = when (i) {
                            0 -> 0f
                            pts.size - 1 -> 1f
                            else -> c.x.coerceIn(pts[i - 1].x, pts[i + 1].x)
                        }
                        pts[i] = Offset(x, c.y)
                        emit(pts)
                    },
                )
            },
    ) {
        for (k in 1..3) {
            val gx = size.width * k / 4f
            val gy = size.height * k / 4f
            drawLine(grid, Offset(gx, 0f), Offset(gx, size.height))
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy))
        }
        val pts = points(curve).map { Offset(it.x * size.width, (1f - it.y) * size.height) }
        val path = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (p in pts.drop(1)) lineTo(p.x, p.y)
        }
        drawPath(path, line, style = Stroke(width = 3.dp.toPx()))
        pts.forEachIndexed { i, p -> drawCircle(line, radius = if (i == dragging) 9.dp.toPx() else 6.dp.toPx(), center = p) }
    }
}

/**
 * Erweiterte Pinseleinstellungen eines Parameters (Spec 03 §3.0): Druck mit Kurve, Neigung mit Schwelle und
 * Drehung um die Stiftachse. Änderungen gelten sofort.
 */
@Composable
internal fun ModulationDialog(title: String, modulation: Modulation, onChange: (Modulation) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("studio-modulation-done")) { Text(stringResource(R.string.studio_done)) } },
        dismissButton = {
            TextButton(onClick = { onChange(Modulation()) }, modifier = Modifier.testTag("studio-modulation-reset")) {
                Text(stringResource(R.string.studio_modulation_off))
            }
        },
        title = { Text(title) },
        text = {
            // Scrollbar: auf kleineren Bildschirmen ist der Dialog höher als das Fenster.
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).testTag("studio-modulation")) {
                SectionTitle(stringResource(R.string.studio_pressure))
                ParamSlider(
                    stringResource(R.string.studio_amount), modulation.pressure,
                    { onChange(modulation.copy(pressure = it)) }, "mod-pressure",
                )
                CurveEditor(
                    modulation.pressureCurve,
                    { onChange(modulation.copy(pressureCurve = it)) },
                    modifier = Modifier.padding(vertical = 8.dp).align(Alignment.CenterHorizontally),
                )
                Hint(stringResource(R.string.studio_curve_hint))
                SectionTitle(stringResource(R.string.studio_tilt))
                ParamSlider(
                    stringResource(R.string.studio_amount), modulation.tilt,
                    { onChange(modulation.copy(tilt = it)) }, "mod-tilt", range = -1f..1f, format = ::signedPercent,
                )
                ParamSlider(
                    stringResource(R.string.studio_tilt_angle), Math.toDegrees(modulation.tiltAngle.toDouble()).toFloat(),
                    { onChange(modulation.copy(tiltAngle = Math.toRadians(it.toDouble()).toFloat())) }, "mod-tilt-angle",
                    range = 0f..90f, format = { "${it.roundToInt()}°" },
                )
                SectionTitle(stringResource(R.string.studio_roll))
                ParamSlider(
                    stringResource(R.string.studio_amount), modulation.roll,
                    { onChange(modulation.copy(roll = it)) }, "mod-roll", range = -1f..1f, format = ::signedPercent,
                )
                Hint(stringResource(R.string.studio_roll_hint))
            }
        },
    )
}

/** Wert-Abbildungen der Slider: Reglerstellung 0..1 ↔ Parameter. */
internal object StudioScales {
    private const val MIN_SPACING = 0.005f
    private const val MAX_SPACING = 4f

    /** Abstand: nicht linear, Regler 100 % ≈ 400 % des Durchmessers (Spec 03 §3.1). */
    fun spacing(slider: Float): Float {
        val s = slider.coerceIn(0f, 1f)
        return MIN_SPACING + (MAX_SPACING - MIN_SPACING) * s * s
    }

    fun spacingSlider(spacing: Float): Float =
        kotlin.math.sqrt(((spacing - MIN_SPACING) / (MAX_SPACING - MIN_SPACING)).coerceIn(0f, 1f))

    /** Körnungsgröße logarithmisch zwischen 1/8 und 8 Leinwandpixeln pro Bildpixel. */
    fun grainScale(slider: Float): Float = Math.pow(2.0, (slider.coerceIn(0f, 1f) * 6f - 3f).toDouble()).toFloat()

    fun grainScaleSlider(scale: Float): Float =
        ((kotlin.math.ln(scale.coerceIn(0.125f, 8f)) / kotlin.math.ln(2f) + 3f) / 6f).coerceIn(0f, 1f)

    fun factor(v: Float): String {
        val rounded = (v * 100).roundToInt() / 100f
        return if (abs(rounded - rounded.roundToInt()) < 1e-4f) "${rounded.roundToInt()}×" else "$rounded×"
    }
}

/** Graustufenbild als deckendes Vorschaubild (weiß = Farbe bzw. volle Körnung), lange Kante höchstens [maxSide]. */
fun app.atelier.engine.BrushImage.toImageBitmap(maxSide: Int): ImageBitmap {
    val pixels = IntArray(width * height) { i ->
        val g = gray[i].toInt() and 0xFF
        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }
    val full = android.graphics.Bitmap.createBitmap(pixels, width, height, android.graphics.Bitmap.Config.ARGB_8888)
    val scale = maxSide.toFloat() / maxOf(width, height)
    if (scale >= 1f) return full.asImageBitmap()
    val small = android.graphics.Bitmap.createScaledBitmap(
        full, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), true,
    )
    full.recycle()
    return small.asImageBitmap()
}
