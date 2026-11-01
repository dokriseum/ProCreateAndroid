package app.atelier.layers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.atelier.R
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import app.atelier.core.document.RasterLayer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Aktionen des Ebenen-Panels; umgesetzt vom CanvasController. */
interface LayerActions {
    fun addLayer()
    fun select(id: LayerId)
    fun setVisible(id: LayerId, visible: Boolean)
    fun setOpacity(id: LayerId, opacity: Float)
    fun setBlendMode(id: LayerId, mode: BlendMode)
    fun setLocked(id: LayerId, locked: Boolean)
    fun rename(id: LayerId, name: String)
    fun setBackgroundVisible(visible: Boolean)
    fun move(id: LayerId, toIndex: Int)
    fun canDelete(id: LayerId): Boolean
    fun delete(id: LayerId): Boolean
    fun duplicate(id: LayerId)
    fun clear(id: LayerId): Boolean
    fun canMergeDown(id: LayerId): Boolean
    fun mergeDown(id: LayerId): Boolean
    fun merge(ids: Collection<LayerId>): Boolean
}

/** Höhe einer Ebenenzeile; fest, damit Ziehen und Pinch die Zeile unter dem Finger berechnen können. */
private val RowHeight = 64.dp

/** Mindestweg für Wischen in Pixeln (bezogen auf die Dichte, siehe [LayerPanel]). */
private val SwipeThreshold = 48.dp

/** Pinch löst aus, wenn der Fingerabstand auf diesen Anteil schrumpft. */
private const val PINCH_RATIO = 0.5f

/**
 * Ebenen-Panel (Spec 04 §1): Liste von oben (vorderste Ebene) nach unten, Hintergrundfarbe als unterste Zeile.
 *
 * - Tippen aktiviert, Tippen auf die aktive Ebene öffnet das Optionsmenü.
 * - Wischen nach links zeigt Sperren · Duplizieren · Löschen, Wischen nach rechts wählt zusätzlich aus.
 * - Lange drücken und ziehen sortiert um; Pinch über mehrere Zeilen führt sie samt allem dazwischen zusammen.
 * - Tippen auf das Füllmethoden-Kürzel öffnet Deckkraft und Füllmethode.
 *
 * Gruppen, Alpha-Sperre und Masken folgen mit M2-LY-04, die 2-Finger-Gesten mit den Leinwand-Gesten (M1-IN-02).
 */
@Composable
fun LayerPanel(
    document: Document,
    thumbnails: Map<LayerId, ImageBitmap>,
    actions: LayerActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val rowPx = with(density) { RowHeight.toPx() }
    val swipePx = with(density) { SwipeThreshold.toPx() }
    val modeNames = stringArrayResource(R.array.blend_mode_names)
    val modeShort = stringArrayResource(R.array.blend_mode_short)

    var selection by remember { mutableStateOf(emptySet<LayerId>()) }
    var revealed by remember { mutableStateOf<LayerId?>(null) }
    var dragging by remember { mutableStateOf<LayerId?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var optionsFor by remember { mutableStateOf<LayerId?>(null) }
    var blendFor by remember { mutableStateOf<LayerId?>(null) }
    var renaming by remember { mutableStateOf<LayerId?>(null) }

    // Oberste Ebene zuerst, wie im Referenzprodukt.
    val rows = document.layers.asReversed()
    val docIndexOfRow = { row: Int -> document.layers.lastIndex - row }

    Surface(
        modifier = modifier.width(320.dp).testTag("layer-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.layers_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
                TextButton(onClick = actions::addLayer, modifier = Modifier.testTag("layer-add")) {
                    Text(stringResource(R.string.layers_add))
                }
            }
            if (selection.isNotEmpty()) {
                SelectionBar(
                    count = selection.size,
                    onMerge = {
                        if (actions.merge(selection + document.activeLayerId)) selection = emptySet()
                    },
                    onDelete = {
                        selection.filter(actions::canDelete).forEach { actions.delete(it) }
                        selection = emptySet()
                    },
                    onCancel = { selection = emptySet() },
                )
            }

            Column(
                modifier = Modifier
                    .testTag("layer-rows")
                    .pointerInput(document) {
                        // Pinch über mehrere Zeilen: beobachten, ohne einzelnen Fingern die Gesten wegzunehmen.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var startDistance = 0f
                            var startTop = 0f
                            var startBottom = 0f
                            var done = false
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = event.changes.filter { it.pressed }
                                if (!done && pressed.size >= 2) {
                                    val a = pressed[0].position.y
                                    val b = pressed[1].position.y
                                    if (startDistance == 0f) {
                                        startDistance = abs(a - b)
                                        startTop = minOf(a, b)
                                        startBottom = maxOf(a, b)
                                    } else if (startDistance > rowPx * 0.8f && abs(a - b) < startDistance * PINCH_RATIO) {
                                        val first = (startTop / rowPx).toInt().coerceIn(0, rows.lastIndex)
                                        val last = (startBottom / rowPx).toInt().coerceIn(0, rows.lastIndex)
                                        if (last > first) actions.merge((first..last).map { rows[it].id })
                                        event.changes.forEach { it.consume() }
                                        done = true
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                rows.forEachIndexed { rowIndex, layer ->
                    val isDragged = dragging == layer.id
                    LayerRow(
                        layer = layer,
                        active = layer.id == document.activeLayerId,
                        selected = layer.id in selection,
                        revealed = revealed == layer.id,
                        thumbnail = thumbnails[layer.id],
                        modeShort = modeShort[layer.blendMode.code],
                        canDelete = actions.canDelete(layer.id),
                        modifier = Modifier
                            .zIndex(if (isDragged) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragged) dragOffset else 0f }
                            .pointerInput(layer.id, document) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragging = layer.id
                                        dragOffset = 0f
                                        revealed = null
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                    },
                                    onDragEnd = {
                                        val targetRow = (rowIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, rows.lastIndex)
                                        if (targetRow != rowIndex) actions.move(layer.id, docIndexOfRow(targetRow))
                                        dragging = null
                                        dragOffset = 0f
                                    },
                                    onDragCancel = {
                                        dragging = null
                                        dragOffset = 0f
                                    },
                                )
                            },
                        swipePx = swipePx,
                        onSwipeLeft = { revealed = layer.id },
                        onSwipeRight = {
                            revealed = null
                            selection = if (layer.id in selection) selection - layer.id else selection + layer.id
                        },
                        onTap = {
                            revealed = null
                            if (layer.id == document.activeLayerId) optionsFor = layer.id else actions.select(layer.id)
                        },
                        onModeTap = { blendFor = layer.id },
                        onVisibleChange = { actions.setVisible(layer.id, it) },
                        onLock = {
                            actions.setLocked(layer.id, !layer.locked)
                            revealed = null
                        },
                        onDuplicate = {
                            actions.duplicate(layer.id)
                            revealed = null
                        },
                        onDelete = {
                            actions.delete(layer.id)
                            revealed = null
                        },
                    ) {
                        LayerOptionsMenu(
                            expanded = optionsFor == layer.id,
                            layer = layer,
                            canDelete = actions.canDelete(layer.id),
                            canMergeDown = actions.canMergeDown(layer.id),
                            onDismiss = { optionsFor = null },
                            onRename = { renaming = layer.id },
                            onClear = { actions.clear(layer.id) },
                            onMergeDown = { actions.mergeDown(layer.id) },
                            onDuplicate = { actions.duplicate(layer.id) },
                            onLock = { actions.setLocked(layer.id, !layer.locked) },
                            onDelete = { actions.delete(layer.id) },
                        )
                        BlendMenu(
                            expanded = blendFor == layer.id,
                            layer = layer,
                            modeNames = modeNames,
                            onDismiss = { blendFor = null },
                            onOpacity = { actions.setOpacity(layer.id, it) },
                            onMode = { actions.setBlendMode(layer.id, it) },
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.layers_background), modifier = Modifier.weight(1f))
                Checkbox(
                    checked = document.background.visible,
                    onCheckedChange = actions::setBackgroundVisible,
                    modifier = Modifier.testTag("layer-background-visible"),
                )
            }
        }
    }

    renaming?.let { id ->
        val layer = document.layer(id)
        if (layer == null) {
            renaming = null
        } else {
            RenameDialog(
                initial = layer.name,
                onConfirm = {
                    actions.rename(id, it)
                    renaming = null
                },
                onDismiss = { renaming = null },
            )
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onMerge: () -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pluralStringResource(R.plurals.layers_selection_count, count, count),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onMerge, modifier = Modifier.testTag("layer-selection-merge")) {
            Text(stringResource(R.string.layers_merge_selected))
        }
        TextButton(onClick = onDelete, modifier = Modifier.testTag("layer-selection-delete")) {
            Text(stringResource(R.string.layers_delete))
        }
        TextButton(onClick = onCancel) { Text("×") }
    }
}

@Composable
private fun LayerRow(
    layer: RasterLayer,
    active: Boolean,
    selected: Boolean,
    revealed: Boolean,
    thumbnail: ImageBitmap?,
    modeShort: String,
    canDelete: Boolean,
    modifier: Modifier,
    swipePx: Float,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    onTap: () -> Unit,
    onModeTap: () -> Unit,
    onVisibleChange: (Boolean) -> Unit,
    onLock: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    menus: @Composable () -> Unit,
) {
    var swipe by remember { mutableFloatStateOf(0f) }
    val background = when {
        active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
        else -> Color.Transparent
    }
    Box(modifier = modifier.fillMaxWidth().height(RowHeight).testTag("layer-row-${layer.id}")) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = swipe }
                .clip(RoundedCornerShape(8.dp))
                .background(background)
                .pointerInput(layer.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            when {
                                swipe < -swipePx -> onSwipeLeft()
                                swipe > swipePx -> onSwipeRight()
                            }
                            swipe = 0f
                        },
                        onDragCancel = { swipe = 0f },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            swipe = (swipe + amount).coerceIn(-swipePx * 2, swipePx * 2)
                        },
                    )
                }
                .clickable(role = Role.Button, onClick = onTap)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(thumbnail)
            Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                Text(layer.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (layer.locked) {
                    Text(stringResource(R.string.layers_locked), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (revealed) {
                TextButton(onClick = onLock, modifier = Modifier.testTag("layer-action-lock-${layer.id}")) {
                    Text(stringResource(if (layer.locked) R.string.layers_unlock else R.string.layers_lock))
                }
                TextButton(onClick = onDuplicate, modifier = Modifier.testTag("layer-action-duplicate-${layer.id}")) {
                    Text(stringResource(R.string.layers_duplicate))
                }
                TextButton(
                    onClick = onDelete,
                    enabled = canDelete,
                    modifier = Modifier.testTag("layer-action-delete-${layer.id}"),
                ) {
                    Text(stringResource(R.string.layers_delete))
                }
            } else {
                TextButton(onClick = onModeTap, modifier = Modifier.testTag("layer-mode-${layer.id}")) {
                    Text(
                        if (layer.opacity < 1f) "$modeShort ${(layer.opacity * 100).roundToInt()} %" else modeShort,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Checkbox(
                    checked = layer.visible,
                    onCheckedChange = onVisibleChange,
                    modifier = Modifier.testTag("layer-visible-${layer.id}"),
                )
            }
        }
        menus()
    }
}

/** Vorschau auf Schachbrett, damit Transparenz erkennbar ist. */
@Composable
private fun Thumbnail(image: ImageBitmap?) {
    Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(4.dp))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = size.width / 6f
            drawRect(Color.White)
            for (y in 0 until 6) {
                for (x in 0 until 6) {
                    if ((x + y) % 2 == 1) drawRect(Color(0xFFD9D9D9), Offset(x * cell, y * cell), Size(cell, cell))
                }
            }
        }
        if (image != null) {
            Image(bitmap = image, contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun LayerOptionsMenu(
    expanded: Boolean,
    layer: RasterLayer,
    canDelete: Boolean,
    canMergeDown: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onClear: () -> Unit,
    onMergeDown: () -> Unit,
    onDuplicate: () -> Unit,
    onLock: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val item = @Composable { label: Int, tag: String, enabled: Boolean, action: () -> Unit ->
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                enabled = enabled,
                onClick = {
                    onDismiss()
                    action()
                },
                modifier = Modifier.testTag(tag),
            )
        }
        item(R.string.layers_rename, "layer-option-rename", true, onRename)
        item(R.string.layers_clear, "layer-option-clear", !layer.locked, onClear)
        item(R.string.layers_merge_down, "layer-option-merge-down", canMergeDown, onMergeDown)
        item(R.string.layers_duplicate, "layer-option-duplicate", true, onDuplicate)
        item(if (layer.locked) R.string.layers_unlock else R.string.layers_lock, "layer-option-lock", true, onLock)
        item(R.string.layers_delete, "layer-option-delete", canDelete, onDelete)
    }
}

@Composable
private fun BlendMenu(
    expanded: Boolean,
    layer: RasterLayer,
    modeNames: Array<String>,
    onDismiss: () -> Unit,
    onOpacity: (Float) -> Unit,
    onMode: (BlendMode) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.width(260.dp)) {
        Text(
            stringResource(R.string.layers_opacity, layer.name, (layer.opacity * 100).roundToInt()),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Slider(
            value = layer.opacity,
            onValueChange = onOpacity,
            modifier = Modifier.padding(horizontal = 12.dp).testTag("layer-opacity"),
        )
        HorizontalDivider()
        for (mode in BlendMode.entries) {
            val current = mode == layer.blendMode
            DropdownMenuItem(
                text = {
                    Text(
                        modeNames[mode.code],
                        color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified,
                    )
                },
                onClick = { onMode(mode) },
                modifier = Modifier.testTag("layer-blend-${mode.name}"),
            )
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.layers_rename)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.testTag("layer-rename-field"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, modifier = Modifier.testTag("layer-rename-confirm")) {
                Text(stringResource(R.string.layers_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.layers_cancel)) } },
    )
}
