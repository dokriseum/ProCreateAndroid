package app.atelier.selection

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import kotlin.math.roundToInt

/** Optionen der Auswahl-Leiste; umgesetzt in MainActivity mit dem CanvasController. */
interface SelectionBarActions {
    fun invert()
    fun copyPaste()

    /** Weiche Kante 0..1 beim Ziehen; [done] am Ende des Ziehens. */
    fun feather(amount: Float, done: Boolean)
    fun save()
    fun load(index: Int)
    fun clear()
}

/**
 * Untere Leiste der Auswahl (Spec 06 §1): Modi (Automatisch, Freihand, Rechteck, Ellipse) und darunter die Optionen
 * Hinzufügen/Entfernen, Umkehren, Kopieren & Einfügen, Weiche Kante, Speichern & Laden, Farbfüllung und Löschen.
 */
@Composable
fun SelectionBar(
    tool: SelectionTool,
    actions: SelectionBarActions,
    savedCount: Int,
    colorFill: Boolean,
    onColorFill: (Boolean) -> Unit,
    hasSelection: Boolean,
    modifier: Modifier = Modifier,
) {
    var featherOpen by remember { mutableStateOf(false) }
    var feather by remember { mutableStateOf(0f) }
    var savedOpen by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.testTag("selection-bar"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((mode, label) in listOf(
                    SelectionMode.Automatic to R.string.selection_mode_automatic,
                    SelectionMode.Freehand to R.string.selection_mode_freehand,
                    SelectionMode.Rectangle to R.string.selection_mode_rectangle,
                    SelectionMode.Ellipse to R.string.selection_mode_ellipse,
                )) {
                    FilterChip(
                        selected = tool.mode == mode,
                        onClick = { tool.selectMode(mode) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag("selection-mode-${mode.name}"),
                    )
                }
                if (tool.mode == SelectionMode.Automatic) {
                    Text(
                        stringResource(R.string.selection_threshold, (tool.threshold * 100).roundToInt()),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp).testTag("selection-threshold"),
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = !tool.subtract,
                    onClick = { tool.subtract = false },
                    label = { Text(stringResource(R.string.selection_add)) },
                    modifier = Modifier.testTag("selection-add"),
                )
                FilterChip(
                    selected = tool.subtract,
                    onClick = { tool.subtract = true },
                    label = { Text(stringResource(R.string.selection_remove)) },
                    modifier = Modifier.padding(end = 4.dp).testTag("selection-remove"),
                )
                TextButton(onClick = actions::invert, modifier = Modifier.testTag("selection-invert")) {
                    Text(stringResource(R.string.selection_invert))
                }
                TextButton(onClick = actions::copyPaste, modifier = Modifier.testTag("selection-copy-paste")) {
                    Text(stringResource(R.string.selection_copy_paste))
                }
                Box {
                    TextButton(
                        onClick = {
                            feather = 0f
                            featherOpen = true
                        },
                        enabled = hasSelection,
                        modifier = Modifier.testTag("selection-feather"),
                    ) { Text(stringResource(R.string.selection_feather)) }
                    DropdownMenu(expanded = featherOpen, onDismissRequest = { featherOpen = false }) {
                        Text(
                            stringResource(R.string.selection_feather_value, (feather * 100).roundToInt()),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Slider(
                            value = feather,
                            onValueChange = {
                                feather = it
                                actions.feather(it, done = false)
                            },
                            onValueChangeFinished = { actions.feather(feather, done = true) },
                            modifier = Modifier.width(240.dp).padding(horizontal = 12.dp).testTag("selection-feather-slider"),
                        )
                    }
                }
                Box {
                    TextButton(onClick = { savedOpen = true }, modifier = Modifier.testTag("selection-save-load")) {
                        Text(stringResource(R.string.selection_save_load))
                    }
                    DropdownMenu(expanded = savedOpen, onDismissRequest = { savedOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.selection_save)) },
                            enabled = hasSelection,
                            onClick = {
                                savedOpen = false
                                actions.save()
                            },
                            modifier = Modifier.testTag("selection-save"),
                        )
                        HorizontalDivider()
                        if (savedCount == 0) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.selection_saved_none)) },
                                enabled = false,
                                onClick = {},
                            )
                        }
                        for (i in 0 until savedCount) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.selection_saved_item, i + 1)) },
                                onClick = {
                                    savedOpen = false
                                    actions.load(i)
                                },
                                modifier = Modifier.testTag("selection-saved-$i"),
                            )
                        }
                    }
                }
                FilterChip(
                    selected = colorFill,
                    onClick = { onColorFill(!colorFill) },
                    label = { Text(stringResource(R.string.selection_color_fill)) },
                    modifier = Modifier.padding(horizontal = 4.dp).testTag("selection-color-fill"),
                )
                TextButton(onClick = actions::clear, enabled = hasSelection, modifier = Modifier.testTag("selection-clear")) {
                    Text(stringResource(R.string.selection_clear))
                }
            }
        }
    }
}

/** Vorschau der entstehenden Auswahl: gestrichelte Kontur über der Leinwand (Oberflächenkoordinaten). */
@Composable
fun SelectionPreview(tool: SelectionTool, modifier: Modifier = Modifier) {
    val points = tool.preview
    if (points.size < 2) return
    val closed = tool.previewClosed
    Canvas(modifier = modifier.fillMaxSize().testTag("selection-preview")) {
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (p in points.drop(1)) lineTo(p.x, p.y)
            if (closed) close()
        }
        drawPath(path, Color.White, style = Stroke(width = 3f))
        drawPath(path, Color.Black, style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        if (!closed) {
            // Getippte Polygonpunkte und der Startpunkt zum Schließen.
            drawCircle(Color.White, radius = 9f, center = points[0])
            drawCircle(Color.Black, radius = 9f, center = points[0], style = Stroke(width = 2f))
        }
    }
}
