package app.atelier.transform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Interpolation
import kotlin.math.roundToInt

/**
 * Untere Leiste beim Transformieren (Spec 06 §2.2): Modi Freiform, Gleichmäßig, Verzerren, Verkrümmen; darunter
 * Einrasten (mit Magnetik und Abstand), Horizontal/Vertikal spiegeln, 45° drehen, An Bildschirm anpassen,
 * Interpolation und Zurücksetzen.
 */
@Composable
fun TransformBar(
    tool: TransformTool,
    interpolation: Interpolation,
    onInterpolation: (Interpolation) -> Unit,
    onFit: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var snapOpen by remember { mutableStateOf(false) }
    var interpolationOpen by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.testTag("transform-bar"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((mode, label) in listOf(
                    TransformMode.Freeform to R.string.transform_freeform,
                    TransformMode.Uniform to R.string.transform_uniform,
                    TransformMode.Distort to R.string.transform_distort,
                    TransformMode.Warp to R.string.transform_warp,
                )) {
                    FilterChip(
                        selected = tool.mode == mode,
                        onClick = { tool.selectMode(mode) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag("transform-mode-${mode.name}"),
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    FilterChip(
                        selected = tool.snapping,
                        onClick = { snapOpen = true },
                        label = { Text(stringResource(R.string.transform_snapping)) },
                        modifier = Modifier.testTag("transform-snapping"),
                    )
                    DropdownMenu(expanded = snapOpen, onDismissRequest = { snapOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.transform_snapping)) },
                            trailingIcon = { Text(if (tool.snapping) "✓" else "") },
                            onClick = { tool.snapping = !tool.snapping },
                            modifier = Modifier.testTag("transform-snapping-toggle"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.transform_magnetic)) },
                            trailingIcon = { Text(if (tool.magnetic) "✓" else "") },
                            onClick = { tool.magnetic = !tool.magnetic },
                            modifier = Modifier.testTag("transform-magnetic-toggle"),
                        )
                        Text(
                            stringResource(R.string.transform_snap_distance, tool.snapDistance.roundToInt()),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Slider(
                            value = tool.snapDistance,
                            onValueChange = { tool.snapDistance = it },
                            valueRange = 1f..50f,
                            modifier = Modifier.width(220.dp).padding(horizontal = 12.dp),
                        )
                    }
                }
                TextButton(onClick = { tool.apply { it.flippedHorizontally() } }, modifier = Modifier.testTag("transform-flip-h")) {
                    Text(stringResource(R.string.transform_flip_horizontal))
                }
                TextButton(onClick = { tool.apply { it.flippedVertically() } }, modifier = Modifier.testTag("transform-flip-v")) {
                    Text(stringResource(R.string.transform_flip_vertical))
                }
                TextButton(onClick = { tool.apply { it.rotated(TransformModel.QUARTER_TURN) } }, modifier = Modifier.testTag("transform-rotate-45")) {
                    Text(stringResource(R.string.transform_rotate_45))
                }
                TextButton(onClick = onFit, modifier = Modifier.testTag("transform-fit")) {
                    Text(stringResource(R.string.transform_fit))
                }
                Box {
                    TextButton(onClick = { interpolationOpen = true }, modifier = Modifier.testTag("transform-interpolation")) {
                        Text(stringResource(R.string.transform_interpolation, stringResource(interpolationLabel(interpolation))))
                    }
                    DropdownMenu(expanded = interpolationOpen, onDismissRequest = { interpolationOpen = false }) {
                        for (option in Interpolation.entries) {
                            DropdownMenuItem(
                                text = { Text(stringResource(interpolationLabel(option))) },
                                trailingIcon = { Text(if (option == interpolation) "✓" else "") },
                                onClick = {
                                    interpolationOpen = false
                                    onInterpolation(option)
                                },
                                modifier = Modifier.testTag("transform-interpolation-${option.name}"),
                            )
                        }
                    }
                }
                TextButton(onClick = onReset, modifier = Modifier.testTag("transform-reset")) {
                    Text(stringResource(R.string.transform_reset))
                }
            }
        }
    }
}

private fun interpolationLabel(option: Interpolation) = when (option) {
    Interpolation.Nearest -> R.string.transform_interpolation_nearest
    Interpolation.Bilinear -> R.string.transform_interpolation_bilinear
    Interpolation.Bicubic -> R.string.transform_interpolation_bicubic
}

/** Rahmen mit Griffen (blau), Drehgriff (grün), beim Verkrümmen das Netz, dazu die Einrast-Linien (gelb). */
@Composable
fun TransformOverlay(tool: TransformTool, mapping: CanvasMapping, canvasWidth: Int, canvasHeight: Int, modifier: Modifier = Modifier) {
    val model = tool.model ?: return
    val blue = Color(0xFF2F80ED)
    val green = Color(0xFF27AE60)
    val yellow = Color(0xFFF2C94C)
    Canvas(modifier = modifier.fillMaxSize().testTag("transform-overlay")) {
        for (guide in tool.guides) {
            val (a, b) = if (guide.vertical) {
                Offset(guide.position, 0f) to Offset(guide.position, canvasHeight.toFloat())
            } else {
                Offset(0f, guide.position) to Offset(canvasWidth.toFloat(), guide.position)
            }
            drawLine(yellow, mapping.toScreen(a), mapping.toScreen(b), strokeWidth = 2f)
        }
        val handleSize = Size(18f, 18f)
        fun handle(p: Offset, color: Color) {
            val s = mapping.toScreen(p)
            drawRect(Color.White, s - Offset(11f, 11f), Size(22f, 22f))
            drawRect(color, s - Offset(9f, 9f), handleSize)
        }
        val warp = model.warp
        if (tool.mode == TransformMode.Warp && warp != null) {
            // Netz: Linien entlang der Bézier-Fläche, Kontrollpunkte als Griffe.
            val steps = 24
            for (k in 0..3) {
                for (horizontal in listOf(true, false)) {
                    val path = Path()
                    for (s in 0..steps) {
                        val t = s / steps.toFloat()
                        val p = mapping.toScreen(
                            if (horizontal) TransformModel.bezier(warp, t, k / 3f) else TransformModel.bezier(warp, k / 3f, t),
                        )
                        if (s == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    drawPath(path, blue, style = Stroke(width = 2f))
                }
            }
            for (p in warp) handle(p, blue)
            return@Canvas
        }
        val corners = model.corners.map(mapping::toScreen)
        val frame = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            for (c in corners.drop(1)) lineTo(c.x, c.y)
            close()
        }
        drawPath(frame, Color.White, style = Stroke(width = 4f))
        drawPath(frame, blue, style = Stroke(width = 2f))
        tool.rotateHandle(mapping)?.let { r ->
            drawLine(green, mapping.toScreen(model.edgeMids[0]), r, strokeWidth = 2f)
            drawCircle(Color.White, radius = 13f, center = r)
            drawCircle(green, radius = 10f, center = r)
        }
        for (p in model.corners) handle(p, blue)
        for (p in model.edgeMids) handle(p, blue)
    }
}
