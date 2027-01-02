package app.atelier.layers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.atelier.core.ui.AlertDialog
import androidx.compose.material3.Checkbox
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.atelier.R
import app.atelier.adjust.adjustmentLabel
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.BlendMode
import app.atelier.core.document.FilterContent
import app.atelier.core.document.filterWorks
import app.atelier.core.document.Document
import app.atelier.core.document.isViewHidden
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerTag
import app.atelier.core.document.Placement
import kotlin.math.abs
import kotlin.math.roundToInt

/** Aktionen des Ebenen-Panels; umgesetzt vom CanvasController. */
interface LayerActions {
    fun addLayer()
    fun select(id: LayerId)
    fun selectMask(id: LayerId)
    fun setVisible(id: LayerId, visible: Boolean)
    fun setOpacity(id: LayerId, opacity: Float)

    /** Mehrfachauswahl (Spec 13 §5.1): eine Deckkraft für alle. */
    fun setOpacityAll(ids: Collection<LayerId>, opacity: Float) = ids.forEach { setOpacity(it, opacity) }

    /** Farbmarkierung setzen oder entfernen (null). */
    fun setTag(ids: Collection<LayerId>, tag: LayerTag?) {}
    fun setBlendMode(id: LayerId, mode: BlendMode)
    fun setPassThrough(id: LayerId)
    fun setLocked(id: LayerId, locked: Boolean)
    fun rename(id: LayerId, name: String)
    fun setBackgroundVisible(visible: Boolean)
    fun move(id: LayerId, anchor: LayerId, placement: Placement)
    fun canDelete(id: LayerId): Boolean
    fun delete(id: LayerId): Boolean
    fun duplicate(id: LayerId)

    /** Sammelmenü (Spec 04 Ergänzungen): Kopie direkt über jedem Original. */
    fun duplicateAll(ids: Collection<LayerId>) = ids.forEach(::duplicate)

    /** Sammelmenü: alle löschbaren der Ebenen löschen. */
    fun deleteAll(ids: Collection<LayerId>): Boolean = ids.filter(::canDelete).map(::delete).any { it }

    /** Solo-Sichtbarkeit an der Ebene ein- bzw. ausschalten (Häkchen halten). */
    fun toggleSolo(id: LayerId) {}

    /** Private Ebene (fehlt im Vorschaubild und im Zeitraffer). */
    fun setPrivate(id: LayerId, on: Boolean) {}

    /** Sammelmenü „Teilen": die Ebenen als Bilder teilen (ohne Oberfläche wirkungslos). */
    fun shareLayers(ids: List<LayerId>) {}

    /** Ebenen zwischen Leinwänden (Spec 04 Ergänzungen): zum Ablegen anderswo mitnehmen (ohne Oberfläche wirkungslos). */
    fun carryLayers(ids: List<LayerId>) {}
    fun clear(id: LayerId): Boolean
    fun canMergeDown(id: LayerId): Boolean
    fun mergeDown(id: LayerId): Boolean
    fun merge(ids: Collection<LayerId>): Boolean
    fun combineDown(id: LayerId): Boolean
    fun group(ids: Collection<LayerId>): Boolean
    fun flatten(id: LayerId): Boolean
    fun setCollapsed(id: LayerId, collapsed: Boolean)
    fun setAlphaLock(id: LayerId, on: Boolean)
    fun setClipping(id: LayerId, on: Boolean)

    /** Assistiertes Zeichnen (Spec 08 §1: Ebenenoption „Zeichenhilfe"). */
    fun setAssisted(id: LayerId, on: Boolean)

    /** Neue Filterebene der Art [kind] (Spec 13 §5.2), gleich mit offenem Bedienfeld (ohne Oberfläche wirkungslos). */
    fun addFilter(kind: AdjustmentKind) {}

    /** Werte einer Filterebene ändern (öffnet das Bedienfeld der Anpassung; ohne Oberfläche wirkungslos). */
    fun editFilter(id: LayerId) {}

    /** Text- oder Filterebene in eine Rasterebene wandeln (Spec 08 §4, 13 §5.2). */
    fun rasterize(id: LayerId)

    /** Textebene bearbeiten (öffnet den Text-Editor; ohne Oberfläche wirkungslos). */
    fun editText(id: LayerId) {}
    fun setReference(id: LayerId, on: Boolean)
    fun addMask(id: LayerId)
    fun deleteMask(id: LayerId)
    fun setMaskVisible(id: LayerId, visible: Boolean)
    fun applyMask(id: LayerId): Boolean
    fun invert(id: LayerId): Boolean
    fun fill(id: LayerId, argb: Int): Boolean
    /** Deckung der Ebene als Auswahl (Spec 04 §3: Auswählen; 2-Finger-Halten). */
    fun selectLayerContent(id: LayerId)
}

/** Höhe einer Ebenenzeile; fest, damit Ziehen und Pinch die Zeile unter dem Finger berechnen können. */
private val RowHeight = 64.dp

/** Einrückung je Gruppentiefe. */
private val IndentStep = 14.dp

/** Mindestweg für Wischen in Pixeln (bezogen auf die Dichte, siehe [LayerPanel]). */
private val SwipeThreshold = 48.dp

/** Pinch löst aus, wenn der Fingerabstand auf diesen Anteil schrumpft. */
private const val PINCH_RATIO = 0.5f

/** So lange über einer Ebene halten, damit Loslassen eine Gruppe bildet (bzw. in die Gruppe legt). */
private const val GROUP_HOVER_MILLIS = 500L

/** Zwei Finger so lange ruhig auf einer Ebene: ihr Inhalt wird ausgewählt. */
private const val TWO_FINGER_HOLD_MILLIS = 600L

/** Ziehen scrollt die Liste, sobald die Zeile dem Rand näher kommt als das (Anteil der Zeilenhöhe) … */
private const val SCROLL_EDGE = 0.5f

/** … und so schnell (Zeilen pro Sekunde). */
private const val SCROLL_ROWS_PER_SECOND = 7f

/** Schlüssel des Farbmenüs, wenn es aus dem Sammelmenü kommt. */
private const val BULK_KEY = "bulk"

/**
 * Ebenen-Panel (Spec 04 §1): Liste von oben (vorderste Ebene) nach unten, Hintergrundfarbe als unterste Zeile.
 * Gruppen sind einklappbar und rücken ihren Inhalt ein; eine Maske steht unter ihrer Ebene.
 *
 * - Tippen aktiviert, Tippen auf die aktive Ebene (bzw. Maske) öffnet das Optionsmenü.
 * - Wischen nach links zeigt Sperren · Duplizieren · Löschen, Wischen nach rechts wählt zusätzlich aus.
 * - Wischen nach rechts mit zwei Fingern schaltet die Alpha-Sperre um.
 * - Lange drücken und ziehen sortiert um, eine Lücke zeigt das Ziel und die Liste scrollt am Rand mit; über einer Ebene kurz halten und loslassen bildet eine Gruppe (über einer
 *   Gruppe: hinein). Pinch über mehrere Zeilen führt sie samt allem dazwischen zusammen.
 * - Tippen auf das Füllmethoden-Kürzel öffnet Deckkraft und Füllmethode.
 * - Häkchen halten schaltet die Solo-Sichtbarkeit (Spec 04 Ergänzungen); der Titel „Ebenen" öffnet das Sammelmenü
 *   für die ausgewählten Ebenen (aktive und sekundäre).
 *
 * [fillColor] ist die Farbe für „Ebene füllen" (ARGB).
 */
@Composable
fun LayerPanel(
    document: Document,
    thumbnails: Map<LayerId, ImageBitmap>,
    actions: LayerActions,
    modifier: Modifier = Modifier,
    fillColor: Int = 0xFF000000.toInt(),
) {
    val density = LocalDensity.current
    val rowPx = with(density) { RowHeight.toPx() }
    val swipePx = with(density) { SwipeThreshold.toPx() }
    val modeNames = stringArrayResource(R.array.blend_mode_names)
    val modeShort = stringArrayResource(R.array.blend_mode_short)
    val passThroughShort = stringResource(R.string.layers_pass_through_short)

    var selection by remember { mutableStateOf(emptySet<LayerId>()) }
    var revealed by remember { mutableStateOf<LayerId?>(null) }
    var drag by remember { mutableStateOf<RowDrag?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var hoverTarget by remember { mutableStateOf<LayerId?>(null) }
    var hoverSince by remember { mutableLongStateOf(0L) }
    var groupTarget by remember { mutableStateOf<LayerId?>(null) }
    var optionsFor by remember { mutableStateOf<String?>(null) }
    var blendFor by remember { mutableStateOf<LayerId?>(null) }
    var renaming by remember { mutableStateOf<LayerId?>(null) }
    var bulkOpen by remember { mutableStateOf(false) }
    var tagFor by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()

    // Ziehen am Rand scrollt mit; die gezogene Zeile bleibt dabei unter dem Finger.
    val scrollDirection by remember(rowPx) {
        derivedStateOf {
            val start = drag?.start ?: return@derivedStateOf 0
            val top = start * rowPx + dragOffset - scroll.value
            when {
                top < rowPx * SCROLL_EDGE && scroll.value > 0 -> -1
                top + rowPx > scroll.viewportSize - rowPx * SCROLL_EDGE && scroll.value < scroll.maxValue -> 1
                else -> 0
            }
        }
    }
    LaunchedEffect(scrollDirection) {
        if (scrollDirection == 0) return@LaunchedEffect
        hoverTarget = null
        groupTarget = null
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            dragOffset += scroll.dispatchRawDelta(scrollDirection * rowPx * SCROLL_ROWS_PER_SECOND * (now - last) / 1e9f)
            last = now
        }
    }

    // Zurück schließt das Innerste zuerst (Spec 13 §8.1): aufgezogene Zeile, dann die Mehrfachauswahl, dann das Panel.
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    BackHandler(enabled = revealed != null) { revealed = null }

    val rows = rowsOf(document)
    // Ausgewählt (Sammelmenü): aktive und sekundäre Ebenen, von unten nach oben; Gelöschtes fällt heraus.
    val chosen = document.layers.map { it.id }.filter { it in selection || it == document.activeLayerId }
    // Beim Ziehen: Platz, an dem die Ebene beim Loslassen landet. Steht stattdessen eine Gruppe an, bleibt keine Lücke.
    val slot = drag?.takeIf { groupTarget == null }?.slot(dragOffset / rowPx)
    val gapColor = MaterialTheme.colorScheme.primary

    Surface(
        modifier = modifier.width(340.dp).testTag("layer-panel"),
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
                Box {
                    TextButton(onClick = { bulkOpen = true }, modifier = Modifier.testTag("layer-title")) {
                        Text(stringResource(R.string.layers_title) + " ▾", style = MaterialTheme.typography.titleMedium)
                    }
                    BulkMenu(
                        expanded = bulkOpen,
                        count = chosen.size,
                        canDelete = chosen.any(actions::canDelete),
                        opacity = document.activeLayer.opacity,
                        onOpacity = { actions.setOpacityAll(chosen, it) },
                        onTag = { tagFor = BULK_KEY },
                        onDismiss = { bulkOpen = false },
                        onSelectAll = { selection = document.layers.map { it.id }.toSet() - document.activeLayerId },
                        onDeselectAll = { selection = emptySet() },
                        onGroup = { if (actions.group(chosen)) selection = emptySet() },
                        onMerge = { if (actions.merge(chosen)) selection = emptySet() },
                        onShare = { actions.shareLayers(chosen) },
                        onDuplicate = {
                            actions.duplicateAll(chosen)
                            selection = emptySet()
                        },
                        onCarry = { actions.carryLayers(chosen) },
                        onDelete = {
                            actions.deleteAll(chosen)
                            selection = emptySet()
                        },
                    )
                    TagMenu(
                        expanded = tagFor == BULK_KEY,
                        current = chosen.map { document.layer(it)?.tag }.distinct().singleOrNull(),
                        onDismiss = { tagFor = null },
                        onPick = { actions.setTag(chosen, it) },
                    )
                }
                Row {
                    Box {
                        var filterOpen by remember { mutableStateOf(false) }
                        val hint = stringResource(R.string.layers_add_filter_hint)
                        TextButton(
                            onClick = { filterOpen = true },
                            modifier = Modifier.testTag("layer-add-filter").semantics { contentDescription = hint },
                        ) {
                            Text(stringResource(R.string.layers_add_filter), maxLines = 1)
                        }
                        DropdownMenu(expanded = filterOpen, onDismissRequest = { filterOpen = false }) {
                            for (kind in FilterContent.KINDS) {
                                MenuEntry(adjustmentLabel(kind), "layer-add-filter-${kind.name}", onDismiss = { filterOpen = false }) {
                                    actions.addFilter(kind)
                                }
                            }
                        }
                    }
                    TextButton(onClick = actions::addLayer, modifier = Modifier.testTag("layer-add")) {
                        Text(stringResource(R.string.layers_add), maxLines = 1)
                    }
                }
            }
            document.soloLayer?.let { solo ->
                // Banner „Solo-Sichtbarkeit an"; Antippen schaltet sie aus.
                Text(
                    stringResource(R.string.layers_solo_on, solo.name),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { actions.toggleSolo(solo.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("layer-solo-banner"),
                )
            }
            if (selection.isNotEmpty()) {
                SelectionBar(
                    count = selection.size,
                    onMerge = {
                        if (actions.merge(selection + document.activeLayerId)) selection = emptySet()
                    },
                    onGroup = {
                        if (actions.group(selection + document.activeLayerId)) selection = emptySet()
                    },
                    onDelete = {
                        actions.deleteAll(selection)
                        selection = emptySet()
                    },
                    onCancel = { selection = emptySet() },
                )
            }

            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(scroll, enabled = drag == null)
                    .testTag("layer-rows")
                    .drawBehind {
                        // Lücke am Ziel, eingerückt wie die Ebene dort stünde.
                        val moving = drag ?: return@drawBehind
                        val depth = slot?.let { moving.target(it)?.depth ?: rows[moving.start].depth } ?: return@drawBehind
                        val inset = 4.dp.toPx()
                        val left = IndentStep.toPx() * depth + inset
                        val at = Offset(left, slot * rowPx + inset)
                        val area = Size(size.width - left - inset, moving.size * rowPx - 2 * inset)
                        val corner = CornerRadius(8.dp.toPx())
                        drawRoundRect(gapColor.copy(alpha = 0.18f), at, area, corner)
                        drawRoundRect(gapColor, at, area, corner, style = Stroke(1.5.dp.toPx()))
                    }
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
                                        if (last > first) {
                                            actions.merge((first..last).map { rows[it].layer.id }.distinct())
                                        }
                                        event.changes.forEach { it.consume() }
                                        done = true
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    // Fester Schlüssel je Zeile: kommt eine Maske dazu, behält jede Zeile ihren eigenen Zustand.
                    key(row.key) {
                        val layer = row.layer
                        // Der gezogene Block folgt dem Finger, die übrigen Zeilen machen Platz.
                        val moving = drag
                        val dragged = moving != null && rowIndex in moving
                        val place = Modifier
                            .zIndex(if (dragged) 1f else 0f)
                            .graphicsLayer {
                                translationY = when {
                                    moving == null -> 0f
                                    dragged -> dragOffset
                                    slot == null -> 0f
                                    else -> moving.shift(rowIndex, slot) * rowPx
                                }
                            }
                            .then(
                                if (dragged) Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                                else Modifier,
                            )
                        if (row.mask) {
                            val mask = layer.mask!!
                            val active = document.maskSelected && document.activeLayerId == layer.id
                            MaskRow(
                                owner = layer,
                                depth = row.depth,
                                active = active,
                                thumbnail = thumbnails[mask.id],
                                modifier = place,
                                onTap = {
                                    revealed = null
                                    if (active) optionsFor = row.key else actions.selectMask(layer.id)
                                },
                                onVisibleChange = { actions.setMaskVisible(layer.id, it) },
                            ) {
                                MaskOptionsMenu(
                                    expanded = optionsFor == row.key,
                                    onDismiss = { optionsFor = null },
                                    onInvert = { actions.invert(mask.id) },
                                    canApply = layer.hasPixels,
                                    onApply = { actions.applyMask(layer.id) },
                                    onFill = { actions.fill(mask.id, fillColor) },
                                    onClear = { actions.clear(mask.id) },
                                    onDelete = { actions.deleteMask(layer.id) },
                                )
                            }
                        } else {
                            val activeLayer = layer.id == document.activeLayerId && !document.maskSelected
                            // Deckkraft an einer der ausgewählten Ebenen gilt für alle.
                            val together = if (layer.id in chosen && chosen.size > 1) chosen else listOf(layer.id)
                            LayerRow(
                                layer = layer,
                                depth = row.depth,
                                active = activeLayer,
                                selected = layer.id in selection,
                                revealed = revealed == layer.id,
                                dropTarget = groupTarget == layer.id,
                                thumbnail = if (layer.isGroup) groupImage(document, layer, thumbnails) else thumbnails[layer.id],
                                modeShort = if (layer.isGroup && layer.passThrough) passThroughShort else modeShort[layer.blendMode.code],
                                canDelete = actions.canDelete(layer.id),
                                solo = document.soloLayer?.id == layer.id,
                                soloHidden = document.isViewHidden(layer.id),
                                modifier = place
                                    .pointerInput(layer.id, document) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                drag = RowDrag(document, rows, rowIndex)
                                                dragOffset = 0f
                                                revealed = null
                                                hoverTarget = null
                                                groupTarget = null
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragOffset += amount.y
                                                // Über einer anderen Ebene halten: Loslassen bildet dann eine Gruppe.
                                                val onto = if (scrollDirection == 0) drag?.onto(dragOffset / rowPx) else null
                                                if (onto != hoverTarget) {
                                                    hoverTarget = onto
                                                    hoverSince = change.uptimeMillis
                                                    groupTarget = null
                                                } else if (onto != null && change.uptimeMillis - hoverSince >= GROUP_HOVER_MILLIS) {
                                                    groupTarget = onto
                                                }
                                            },
                                            onDragEnd = {
                                                val target = groupTarget
                                                if (target != null) {
                                                    if (document.layer(target)?.isGroup == true) {
                                                        actions.move(layer.id, target, Placement.Into)
                                                    } else {
                                                        actions.group(listOf(target, layer.id))
                                                    }
                                                } else {
                                                    drag?.let { it.target(it.slot(dragOffset / rowPx)) }
                                                        ?.let { actions.move(layer.id, it.anchor, it.placement) }
                                                }
                                                drag = null
                                                dragOffset = 0f
                                                hoverTarget = null
                                                groupTarget = null
                                            },
                                            onDragCancel = {
                                                drag = null
                                                dragOffset = 0f
                                                hoverTarget = null
                                                groupTarget = null
                                            },
                                        )
                                    },
                                swipePx = swipePx,
                                onSwipeLeft = { revealed = layer.id },
                                onSwipeRight = {
                                    revealed = null
                                    selection = if (layer.id in selection) selection - layer.id else selection + layer.id
                                },
                                onTwoFingerSwipeRight = {
                                    if (layer.hasPixels) actions.setAlphaLock(layer.id, !layer.alphaLock)
                                },
                                onTwoFingerHold = { actions.selectLayerContent(layer.id) },
                                onTap = {
                                    revealed = null
                                    if (activeLayer) optionsFor = row.key else actions.select(layer.id)
                                },
                                onEditFilter = {
                                    revealed = null
                                    actions.editFilter(layer.id)
                                },
                                onToggleCollapsed = { actions.setCollapsed(layer.id, !layer.collapsed) },
                                onModeTap = { blendFor = layer.id },
                                onVisibleChange = { actions.setVisible(layer.id, it) },
                                onVisibleHold = { actions.toggleSolo(layer.id) },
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
                                    expanded = optionsFor == row.key,
                                    layer = layer,
                                    canDelete = actions.canDelete(layer.id),
                                    canMergeDown = actions.canMergeDown(layer.id),
                                    onDismiss = { optionsFor = null },
                                    actions = actions,
                                    fillColor = fillColor,
                                    onRename = { renaming = layer.id },
                                    onTag = { tagFor = row.key },
                                )
                                TagMenu(
                                    expanded = tagFor == row.key,
                                    current = layer.tag,
                                    onDismiss = { tagFor = null },
                                    onPick = { actions.setTag(listOf(layer.id), it) },
                                )
                                BlendMenu(
                                    expanded = blendFor == layer.id,
                                    layer = layer,
                                    count = together.size,
                                    modeNames = modeNames,
                                    onDismiss = { blendFor = null },
                                    onOpacity = { if (together.size > 1) actions.setOpacityAll(together, it) else actions.setOpacity(layer.id, it) },
                                    onMode = { actions.setBlendMode(layer.id, it) },
                                    onPassThrough = { actions.setPassThrough(layer.id) },
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.layers_background), modifier = Modifier.weight(1f))
                val backgroundLabel = stringResource(R.string.layers_visibility_of, stringResource(R.string.layers_background))
                Checkbox(
                    checked = document.background.visible,
                    onCheckedChange = actions::setBackgroundVisible,
                    modifier = Modifier.semantics { contentDescription = backgroundLabel }.testTag("layer-background-visible"),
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

/** Bild einer eingeklappten Gruppe aus den Vorschaubildern ihres Inhalts (Spec 13 §5.1); aufgeklappt keins. */
@Composable
private fun groupImage(document: Document, group: Layer, thumbnails: Map<LayerId, ImageBitmap>): ImageBitmap? {
    if (!group.collapsed) return null
    // Neu gerechnet wird nur, wenn sich am Inhalt etwas geändert hat.
    val content = document.layers.filter { document.isInside(it.id, group.id) }
        .map { Triple(it, thumbnails[it.id], it.mask?.let { m -> thumbnails[m.id] }) }
    return remember(content) { GroupPreview.compose(document, group.id) { thumbnails[it]?.asAndroidBitmap() }?.asImageBitmap() }
}

@Composable
private fun SelectionBar(count: Int, onMerge: () -> Unit, onGroup: () -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pluralStringResource(R.plurals.layers_selection_count, count, count),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onGroup, modifier = Modifier.testTag("layer-selection-group")) {
            Text(stringResource(R.string.layers_group))
        }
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
    layer: Layer,
    depth: Int,
    active: Boolean,
    selected: Boolean,
    revealed: Boolean,
    dropTarget: Boolean,
    thumbnail: ImageBitmap?,
    modeShort: String,
    canDelete: Boolean,
    solo: Boolean,
    soloHidden: Boolean,
    modifier: Modifier,
    swipePx: Float,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    onTwoFingerSwipeRight: () -> Unit,
    onTwoFingerHold: () -> Unit,
    onTap: () -> Unit,
    onEditFilter: () -> Unit,
    onToggleCollapsed: () -> Unit,
    onModeTap: () -> Unit,
    onVisibleChange: (Boolean) -> Unit,
    onVisibleHold: () -> Unit,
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
                .graphicsLayer {
                    translationX = swipe
                    // Von Solo ausgeblendet: blass, damit klar ist, dass das Häkchen gerade nicht wirkt.
                    alpha = if (soloHidden) 0.5f else 1f
                }
                .clip(RoundedCornerShape(8.dp))
                .background(background)
                .then(
                    if (dropTarget) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    else Modifier,
                )
                .pointerInput(layer.id) {
                    // Zwei Finger nach rechts: Alpha-Sperre (Spec 04 §1). Beobachtet vor dem Wischen mit einem Finger.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // Zwei Finger ruhig halten: Ebeneninhalt auswählen (Spec 04 §1).
                        var start: Offset? = null
                        var since = 0L
                        var done = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (!done && pressed.size >= 2) {
                                val center = (pressed[0].position + pressed[1].position) / 2f
                                val first = start
                                val time = pressed[0].uptimeMillis
                                if (first == null) {
                                    start = center
                                    since = time
                                } else if (center.x - first.x > swipePx) {
                                    onTwoFingerSwipeRight()
                                    event.changes.forEach { it.consume() }
                                    done = true
                                } else if ((center - first).getDistance() < swipePx / 3f && time - since >= TWO_FINGER_HOLD_MILLIS) {
                                    onTwoFingerHold()
                                    event.changes.forEach { it.consume() }
                                    done = true
                                }
                            } else if (pressed.size < 2) {
                                start = null
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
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
                .padding(start = 8.dp + IndentStep * depth, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (layer.isGroup) {
                val description = stringResource(if (layer.collapsed) R.string.layers_expand else R.string.layers_collapse)
                Text(
                    if (layer.collapsed) "▸" else "▾",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(role = Role.Button, onClick = onToggleCollapsed)
                        .semantics { contentDescription = description }
                        .testTag("layer-collapse-${layer.id}")
                        .padding(top = 2.dp, start = 6.dp),
                )
                if (thumbnail != null) {
                    Box {
                        Thumbnail(thumbnail)
                        GroupIcon(Modifier.align(Alignment.BottomEnd).testTag("layer-group-image-${layer.id}"), small = true)
                    }
                } else {
                    GroupIcon()
                    Spacer(Modifier.width(4.dp))
                }
            } else {
                if (layer.clipping) {
                    Text("↳", modifier = Modifier.padding(end = 4.dp).testTag("layer-clipping-${layer.id}"))
                }
                if (layer.isFilter) {
                    FilterIcon(layer, onEditFilter)
                } else Box {
                    Thumbnail(thumbnail)
                    if (layer.isText) {
                        // Textebenen tragen ein „A" auf der Miniatur (Spec 08 §4).
                        Text(
                            "A",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.align(Alignment.BottomEnd)
                                .background(Color(0xCC2F80ED), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp)
                                .testTag("layer-text-${layer.id}"),
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    layer.tag?.let { TagDot(it, Modifier.testTag("layer-tag-of-${layer.id}")) }
                    Text(
                        layer.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = if (layer.tag != null) 6.dp else 0.dp),
                    )
                }
                val labels = buildList {
                    layer.filter?.let { add(stringResource(if (it.kind == null) R.string.layers_filter_unknown else R.string.layers_filter)) }
                    if (layer.locked) add(stringResource(R.string.layers_locked))
                    if (layer.alphaLock) add(stringResource(R.string.layers_alpha_lock))
                    if (layer.reference) add(stringResource(R.string.layers_reference))
                    if (layer.assisted) add(stringResource(R.string.layers_assisted))
                    if (layer.isPrivate) add(stringResource(R.string.layers_private))
                    if (solo) add(stringResource(R.string.layers_solo))
                }
                if (labels.isNotEmpty()) {
                    Text(
                        labels.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        modifier = Modifier.testTag("layer-labels-${layer.id}"),
                    )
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
                VisibilityBox(layer.visible, solo, layer.name, "layer-visible-${layer.id}", onVisibleChange, onVisibleHold)
            }
        }
        menus()
    }
}

/** Zeichen statt Miniatur: eine Filterebene hat kein eigenes Bild. Antippen öffnet ihre Werte. */
@Composable
private fun FilterIcon(layer: Layer, onEdit: () -> Unit) {
    val hint = stringResource(R.string.layers_edit_filter)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = layer.filter?.kind != null && !layer.locked, role = Role.Button, onClick = onEdit)
            .semantics { contentDescription = hint }
            .testTag("layer-filter-${layer.id}"),
    ) {
        Text("ƒ", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MaskRow(
    owner: Layer,
    depth: Int,
    active: Boolean,
    thumbnail: ImageBitmap?,
    modifier: Modifier,
    onTap: () -> Unit,
    onVisibleChange: (Boolean) -> Unit,
    menus: @Composable () -> Unit,
) {
    val background = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else Color.Transparent
    Box(modifier = modifier.fillMaxWidth().height(RowHeight).testTag("mask-row-${owner.id}")) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp))
                .background(background)
                .clickable(role = Role.Button, onClick = onTap)
                .padding(start = 8.dp + IndentStep * depth, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(thumbnail, maskStyle = true)
            Text(
                stringResource(R.string.layers_mask_name),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            Checkbox(
                checked = owner.mask?.visible == true,
                onCheckedChange = onVisibleChange,
                modifier = Modifier.testTag("mask-visible-${owner.id}"),
            )
        }
        menus()
    }
}

/** Sichtbarkeits-Häkchen: Tippen schaltet die Sichtbarkeit, Halten die Solo-Sichtbarkeit. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VisibilityBox(visible: Boolean, solo: Boolean, name: String, tag: String, onChange: (Boolean) -> Unit, onHold: () -> Unit) {
    val soloLabel = stringResource(R.string.layers_solo_hold)
    val label = stringResource(R.string.layers_visibility_of, name)
    val soloState = if (solo) stringResource(R.string.layers_solo) else null
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (solo) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent)
            .combinedClickable(
                role = Role.Checkbox,
                onLongClickLabel = soloLabel,
                onLongClick = onHold,
                onClick = { onChange(!visible) },
            )
            .semantics {
                contentDescription = label
                soloState?.let { stateDescription = it }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Checkbox(checked = visible, onCheckedChange = null)
    }
}

/** Sammelmenü über den Titel „Ebenen" (Spec 04 Ergänzungen), für die ausgewählten Ebenen. */
@Composable
private fun BulkMenu(
    expanded: Boolean,
    count: Int,
    canDelete: Boolean,
    opacity: Float,
    onOpacity: (Float) -> Unit,
    onTag: () -> Unit,
    onDismiss: () -> Unit,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onGroup: () -> Unit,
    onMerge: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onCarry: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.testTag("layer-bulk-menu")) {
        Text(
            pluralStringResource(R.plurals.layers_selection_count, count, count),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        MenuEntry(R.string.layers_select_all, "layer-bulk-select-all", onDismiss = onDismiss, action = onSelectAll)
        MenuEntry(R.string.layers_deselect_all, "layer-bulk-deselect-all", count > 1, onDismiss = onDismiss, action = onDeselectAll)
        HorizontalDivider()
        if (count > 1) OpacitySlider(pluralStringResource(R.plurals.layers_opacity_all, count, count, (opacity * 100).roundToInt()), opacity, onOpacity)
        MenuEntry(R.string.layers_tag_menu, "layer-bulk-tag", onDismiss = onDismiss, action = onTag)
        MenuEntry(R.string.layers_group, "layer-bulk-group", onDismiss = onDismiss, action = onGroup)
        MenuEntry(R.string.layers_merge_selected, "layer-bulk-merge", count > 1, onDismiss = onDismiss, action = onMerge)
        MenuEntry(R.string.layers_share, "layer-bulk-share", onDismiss = onDismiss, action = onShare)
        MenuEntry(R.string.layers_duplicate, "layer-bulk-duplicate", onDismiss = onDismiss, action = onDuplicate)
        MenuEntry(R.string.layers_carry, "layer-bulk-carry", onDismiss = onDismiss, action = onCarry)
        MenuEntry(R.string.layers_delete, "layer-bulk-delete", canDelete, onDismiss = onDismiss, action = onDelete)
    }
}

/** Ordner-Symbol für Gruppen; [small] als Zeichen auf dem Bild ihres Inhalts. */
@Composable
private fun GroupIcon(modifier: Modifier = Modifier, small: Boolean = false) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val ground = MaterialTheme.colorScheme.surface
    Canvas(modifier = modifier.size(width = if (small) 18.dp else 36.dp, height = if (small) 14.dp else 28.dp)) {
        val w = size.width
        val h = size.height
        if (small) drawRect(ground, Offset(-2.dp.toPx(), -2.dp.toPx()), Size(w + 2.dp.toPx(), h + 2.dp.toPx()))
        drawRect(color, Offset(0f, h * 0.12f), Size(w * 0.42f, h * 0.2f))
        drawRect(color, Offset(0f, h * 0.25f), Size(w, h * 0.75f))
    }
}

/** Vorschau auf Schachbrett, damit Transparenz erkennbar ist; Masken auf Weiß (unbemalt = sichtbar). */
@Composable
private fun Thumbnail(image: ImageBitmap?, maskStyle: Boolean = false) {
    Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(4.dp))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = size.width / 6f
            drawRect(Color.White)
            if (!maskStyle) {
                for (y in 0 until 6) {
                    for (x in 0 until 6) {
                        if ((x + y) % 2 == 1) drawRect(Color(0xFFD9D9D9), Offset(x * cell, y * cell), Size(cell, cell))
                    }
                }
            }
        }
        if (image != null) {
            Image(bitmap = image, contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun MenuEntry(label: Int, tag: String, enabled: Boolean = true, checked: Boolean? = null, onDismiss: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        enabled = enabled,
        trailingIcon = checked?.let { { Text(if (it) "✓" else "") } },
        onClick = {
            onDismiss()
            action()
        },
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun LayerOptionsMenu(
    expanded: Boolean,
    layer: Layer,
    canDelete: Boolean,
    canMergeDown: Boolean,
    onDismiss: () -> Unit,
    actions: LayerActions,
    fillColor: Int,
    onRename: () -> Unit,
    onTag: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val id = layer.id
        MenuEntry(R.string.layers_rename, "layer-option-rename", onDismiss = onDismiss, action = onRename)
        if (layer.hasPixels) {
            MenuEntry(R.string.layers_select, "layer-option-select", onDismiss = onDismiss) { actions.selectLayerContent(id) }
        }
        if (layer.isGroup) {
            MenuEntry(R.string.layers_flatten, "layer-option-flatten", !layer.locked, onDismiss = onDismiss) {
                actions.flatten(id)
            }
        } else {
            if (layer.isFilter) {
                MenuEntry(R.string.layers_edit_filter, "layer-option-edit-filter", !layer.locked && layer.filter?.kind != null, onDismiss = onDismiss) {
                    actions.editFilter(id)
                }
                MenuEntry(R.string.layers_rasterize, "layer-option-rasterize", !layer.locked && layer.filterWorks, onDismiss = onDismiss) {
                    actions.rasterize(id)
                }
            } else if (layer.isText) {
                // Vektortext erlaubt nur Verschieben, Deckkraft, Maske, Clipping und Gruppieren; der Rest nach Rasterisieren.
                MenuEntry(R.string.layers_edit_text, "layer-option-edit-text", !layer.locked, onDismiss = onDismiss) {
                    actions.editText(id)
                }
                MenuEntry(R.string.layers_rasterize, "layer-option-rasterize", !layer.locked, onDismiss = onDismiss) {
                    actions.rasterize(id)
                }
            } else {
                MenuEntry(R.string.layers_fill, "layer-option-fill", !layer.locked, onDismiss = onDismiss) {
                    actions.fill(id, fillColor)
                }
                MenuEntry(R.string.layers_clear, "layer-option-clear", !layer.locked, onDismiss = onDismiss) { actions.clear(id) }
                MenuEntry(R.string.layers_alpha_lock, "layer-option-alpha-lock", checked = layer.alphaLock, onDismiss = onDismiss) {
                    actions.setAlphaLock(id, !layer.alphaLock)
                }
            }
            MenuEntry(R.string.layers_mask, "layer-option-mask", layer.mask == null, onDismiss = onDismiss) { actions.addMask(id) }
            MenuEntry(R.string.layers_clipping, "layer-option-clipping", checked = layer.clipping, onDismiss = onDismiss) {
                actions.setClipping(id, !layer.clipping)
            }
            if (!layer.isFilter) {
                MenuEntry(R.string.layers_invert, "layer-option-invert", !layer.locked && !layer.isText, onDismiss = onDismiss) {
                    actions.invert(id)
                }
            }
            MenuEntry(R.string.layers_drawing_guide, "layer-option-assisted", checked = layer.assisted, onDismiss = onDismiss) {
                actions.setAssisted(id, !layer.assisted)
            }
            if (!layer.isFilter) {
                MenuEntry(R.string.layers_reference, "layer-option-reference", checked = layer.reference, onDismiss = onDismiss) {
                    actions.setReference(id, !layer.reference)
                }
            }
            MenuEntry(R.string.layers_private, "layer-option-private", checked = layer.isPrivate, onDismiss = onDismiss) {
                actions.setPrivate(id, !layer.isPrivate)
            }
        }
        MenuEntry(R.string.layers_tag_menu, "layer-option-tag", onDismiss = onDismiss, action = onTag)
        MenuEntry(R.string.layers_merge_down, "layer-option-merge-down", canMergeDown, onDismiss = onDismiss) {
            actions.mergeDown(id)
        }
        MenuEntry(R.string.layers_combine_down, "layer-option-combine-down", canMergeDown, onDismiss = onDismiss) {
            actions.combineDown(id)
        }
        MenuEntry(R.string.layers_duplicate, "layer-option-duplicate", onDismiss = onDismiss) { actions.duplicate(id) }
        MenuEntry(
            if (layer.locked) R.string.layers_unlock else R.string.layers_lock,
            "layer-option-lock",
            onDismiss = onDismiss,
        ) { actions.setLocked(id, !layer.locked) }
        MenuEntry(R.string.layers_delete, "layer-option-delete", canDelete, onDismiss = onDismiss) { actions.delete(id) }
    }
}

@Composable
private fun MaskOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onInvert: () -> Unit,
    canApply: Boolean,
    onApply: () -> Unit,
    onFill: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuEntry(R.string.layers_invert, "mask-option-invert", onDismiss = onDismiss, action = onInvert)
        MenuEntry(R.string.layers_mask_apply, "mask-option-apply", canApply, onDismiss = onDismiss, action = onApply)
        MenuEntry(R.string.layers_fill, "mask-option-fill", onDismiss = onDismiss, action = onFill)
        MenuEntry(R.string.layers_clear, "mask-option-clear", onDismiss = onDismiss, action = onClear)
        MenuEntry(R.string.layers_mask_delete, "mask-option-delete", onDismiss = onDismiss, action = onDelete)
    }
}

@Composable
private fun BlendMenu(
    expanded: Boolean,
    layer: Layer,
    count: Int,
    modeNames: Array<String>,
    onDismiss: () -> Unit,
    onOpacity: (Float) -> Unit,
    onMode: (BlendMode) -> Unit,
    onPassThrough: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.width(260.dp)) {
        val percent = (layer.opacity * 100).roundToInt()
        OpacitySlider(
            if (count > 1) pluralStringResource(R.plurals.layers_opacity_all, count, count, percent)
            else stringResource(R.string.layers_opacity, layer.name, percent),
            layer.opacity,
            onOpacity,
        )
        HorizontalDivider()
        if (count > 1) {
            // Die Füllmethode gilt weiterhin nur für diese Ebene.
            Text(
                stringResource(R.string.layers_blend_of, layer.name),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }
        val highlight = MaterialTheme.colorScheme.primary
        if (layer.isGroup) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(R.string.layers_pass_through),
                        color = if (layer.passThrough) highlight else Color.Unspecified,
                    )
                },
                onClick = onPassThrough,
                modifier = Modifier.testTag("layer-blend-PassThrough"),
            )
        }
        for (mode in BlendMode.entries) {
            val current = mode == layer.blendMode && !(layer.isGroup && layer.passThrough)
            DropdownMenuItem(
                text = {
                    Text(
                        modeNames[mode.code],
                        color = if (current) highlight else Color.Unspecified,
                    )
                },
                onClick = { onMode(mode) },
                modifier = Modifier.testTag("layer-blend-${mode.name}"),
            )
        }
    }
}

@Composable
private fun OpacitySlider(label: String, opacity: Float, onOpacity: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    Slider(
        value = opacity,
        onValueChange = onOpacity,
        modifier = Modifier.width(260.dp).padding(horizontal = 12.dp).semantics { contentDescription = label }.testTag("layer-opacity"),
    )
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
