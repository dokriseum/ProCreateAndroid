package app.atelier.crop

import app.atelier.spokenAs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.gallery.CanvasTemplates
import app.atelier.gallery.SizeUnit
import app.atelier.transform.CanvasMapping
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Gesten beim Zuschneiden: Ecken und Seiten des Rahmens ziehen, im Rahmen ziehen verschiebt ihn. Punkte in
 * Bildschirmkoordinaten; [snapping] lässt Kanten an den Leinwandrändern einrasten.
 */
class CropTool(initial: CropModel, private val handleRadius: Float = 36f, private val snapDistance: Float = 12f) {
    var model by mutableStateOf(initial)
    var snapping by mutableStateOf(true)
    var grid by mutableStateOf(true)

    /** Auflösung (DPI) der Leinwand, für die Einheiten-Umrechnung und das Manifest. */
    var dpi by mutableIntStateOf(CanvasTemplates.SCREEN_DPI)

    private var start: CropModel? = null
    private var grab = -1  // 0–7 Griff, 8 verschieben, -1 nichts
    private var down = Offset.Zero

    fun onDown(screen: Offset, mapping: CanvasMapping) {
        val m = model
        start = m
        down = screen
        val handles = m.corners + List(4) { (m.corners[it] + m.corners[(it + 1) % 4]) / 2f }
        val index = handles.indices.minByOrNull { (mapping.toScreen(handles[it]) - screen).getDistance() }
        grab = when {
            m.resample -> -1
            index != null && (mapping.toScreen(handles[index]) - screen).getDistance() <= handleRadius -> index
            m.contains(mapping.toCanvas(screen)) -> 8
            else -> -1
        }
    }

    fun onMove(screen: Offset, mapping: CanvasMapping) {
        val s = start ?: return
        when (grab) {
            in 0..7 -> model = s.withHandle(grab, mapping.toCanvas(screen), if (snapping) snapDistance / mapping.scale else 0f)
            8 -> {
                val d = mapping.toCanvas(screen) - mapping.toCanvas(down)
                model = s.moved(d.x, d.y)
            }
        }
    }

    fun onUp() {
        start = null
        grab = -1
    }
}

/**
 * Bedienfeld „Zuschneiden & Größe ändern" (Spec 06 §4): Breite und Höhe in px/mm/cm/in mit DPI, „Leinwand neu
 * berechnen", Drehung, Raster, Einrasten, verfügbare Ebenen bei der neuen Größe; Zurücksetzen, Abbrechen, Fertig.
 */
@Composable
fun CropPanel(
    tool: CropTool,
    maxLayersFor: (Int, Int) -> Int,
    busy: Boolean,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = tool.model
    var unit by remember { mutableStateOf(SizeUnit.Px) }
    // Eingabe als Text, damit Zwischenstände (leer, „1,") möglich sind; übernommen wird bei gültigem Wert.
    var widthText by remember(model.newWidth, unit, tool.dpi) { mutableStateOf(format(model.newWidth, unit, tool.dpi)) }
    var heightText by remember(model.newHeight, unit, tool.dpi) { mutableStateOf(format(model.newHeight, unit, tool.dpi)) }
    var dpiText by remember(tool.dpi) { mutableStateOf(tool.dpi.toString()) }
    var degrees by remember { mutableFloatStateOf((model.angle * 180f / PI.toFloat())) }
    Surface(
        modifier = modifier.testTag("crop-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { text ->
                        widthText = text
                        parse(text, unit, tool.dpi)?.let { tool.model = tool.model.withSize(it, tool.model.newHeight) }
                    },
                    label = { Text(stringResource(R.string.crop_width)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(130.dp).testTag("crop-width"),
                )
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { text ->
                        heightText = text
                        parse(text, unit, tool.dpi)?.let { tool.model = tool.model.withSize(tool.model.newWidth, it) }
                    },
                    label = { Text(stringResource(R.string.crop_height)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(130.dp).testTag("crop-height"),
                )
                for (u in SizeUnit.entries) {
                    FilterChip(
                        selected = unit == u,
                        onClick = { unit = u },
                        label = { Text(u.name.lowercase()) },
                        modifier = Modifier.testTag("crop-unit-${u.name}"),
                    )
                }
                OutlinedTextField(
                    value = dpiText,
                    onValueChange = { text ->
                        dpiText = text
                        text.toIntOrNull()?.takeIf { it in 1..2400 }?.let { tool.dpi = it }
                    },
                    label = { Text(stringResource(R.string.crop_dpi)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(96.dp).testTag("crop-dpi"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.crop_resample))
                Switch(
                    checked = model.resample,
                    onCheckedChange = {
                        tool.model = tool.model.withResample(it)
                        degrees = 0f
                    },
                    modifier = Modifier.spokenAs(stringResource(R.string.crop_resample)).testTag("crop-resample"),
                )
                Text(stringResource(R.string.crop_grid))
                Switch(checked = tool.grid, onCheckedChange = { tool.grid = it }, modifier = Modifier.spokenAs(stringResource(R.string.crop_grid)).testTag("crop-grid"))
                Text(stringResource(R.string.crop_snapping))
                Switch(checked = tool.snapping, onCheckedChange = { tool.snapping = it }, modifier = Modifier.spokenAs(stringResource(R.string.crop_snapping)).testTag("crop-snapping"))
            }
            Text(
                stringResource(R.string.crop_max_layers, model.newWidth, model.newHeight, maxLayersFor(model.newWidth, model.newHeight)) +
                    " · " + stringResource(R.string.crop_no_undo),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("crop-max-layers"),
            )
            // Drehung und Schaltflächen in einer Zeile: das Feld bleibt niedrig.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.crop_rotation, degrees.roundToInt()), modifier = Modifier.width(120.dp))
                Slider(
                    value = degrees,
                    onValueChange = {
                        degrees = it
                        tool.model = tool.model.rotated(it * PI.toFloat() / 180f)
                    },
                    valueRange = -45f..45f,
                    enabled = !model.resample,
                    modifier = Modifier.width(260.dp).testTag("crop-rotation"),
                )
                TextButton(
                    onClick = {
                        tool.model = CropModel(model.canvasWidth, model.canvasHeight)
                        degrees = 0f
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("crop-reset"),
                ) { Text(stringResource(R.string.crop_reset)) }
                OutlinedButton(onClick = onCancel, enabled = !busy, modifier = Modifier.testTag("crop-cancel")) {
                    Text(stringResource(R.string.crop_cancel))
                }
                Button(onClick = onApply, enabled = !busy && !model.isIdentity, modifier = Modifier.testTag("crop-apply")) {
                    Text(stringResource(if (busy) R.string.crop_busy else R.string.crop_apply))
                }
            }
        }
    }
}

private fun format(px: Int, unit: SizeUnit, dpi: Int): String = if (unit == SizeUnit.Px) {
    px.toString()
} else {
    "%.2f".format(java.util.Locale.ROOT, CanvasTemplates.fromPixels(px, unit, dpi))
}

private fun parse(text: String, unit: SizeUnit, dpi: Int): Int? {
    val value = text.replace(',', '.').toFloatOrNull() ?: return null
    val px = if (unit == SizeUnit.Px) value.roundToInt() else CanvasTemplates.toPixels(value, unit, dpi)
    return px.takeIf { it in 1..CropModel.MAX_SIDE }
}

/** Abgedunkelt außerhalb des Ausschnitts, Rahmen mit Griffen und (wahlweise) Drittel-Raster. */
@Composable
fun CropOverlay(tool: CropTool, mapping: CanvasMapping, modifier: Modifier = Modifier) {
    val m = tool.model
    val blue = Color(0xFF2F80ED)
    Canvas(modifier = modifier.fillMaxSize().testTag("crop-overlay")) {
        val quad = m.corners.map(mapping::toScreen)
        val frame = Path().apply {
            moveTo(quad[0].x, quad[0].y)
            for (p in quad.drop(1)) lineTo(p.x, p.y)
            close()
        }
        val outside = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
            addPath(frame)
        }
        drawPath(outside, Color.Black.copy(alpha = 0.45f))
        if (tool.grid) {
            for (k in 1..2) {
                val t = k / 3f
                drawLine(Color.White.copy(alpha = 0.7f), lerp(quad[0], quad[1], t), lerp(quad[3], quad[2], t), strokeWidth = 1.5f)
                drawLine(Color.White.copy(alpha = 0.7f), lerp(quad[0], quad[3], t), lerp(quad[1], quad[2], t), strokeWidth = 1.5f)
            }
        }
        drawPath(frame, Color.White, style = Stroke(width = 4f))
        drawPath(frame, blue, style = Stroke(width = 2f))
        if (!m.resample) {
            val handles = quad + List(4) { (quad[it] + quad[(it + 1) % 4]) / 2f }
            for (h in handles) {
                drawRect(Color.White, h - Offset(11f, 11f), Size(22f, 22f))
                drawRect(blue, h - Offset(9f, 9f), Size(18f, 18f))
            }
        }
    }
}

private fun lerp(a: Offset, b: Offset, t: Float) = a + (b - a) * t
