package app.atelier.gallery

import app.atelier.share.MediaSaver
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import app.atelier.core.ui.AlertDialog
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.ColorProfile
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.atelier.core.io.PreviousState
import app.atelier.core.io.GalleryCheck
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import android.text.format.DateUtils
import android.graphics.BitmapFactory
import android.content.res.Resources
import app.atelier.core.io.gallery.GalleryItem
import app.atelier.core.io.gallery.GalleryLayout
import app.atelier.core.io.gallery.GallerySort
import app.atelier.share.ExportFormat
import app.atelier.share.ExportOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** Was die Galerie mit den Leinwänden tun kann. Schlüssel sind Leinwand-Ids oder Stack-Ids ([GalleryLayout]). */
interface GalleryActions {
    fun open(id: DocumentId)
    fun create(width: Int, height: Int, dpi: Int)
    /** Eigene Leinwand mit Farbprofil und Farbtiefe (Spec 01 §2). */
    fun create(width: Int, height: Int, dpi: Int, profile: ColorProfile, deepColor: Boolean) = create(width, height, dpi)
    fun rename(id: DocumentId, name: String)
    fun duplicate(id: DocumentId)
    fun delete(id: DocumentId)
    /** Bild aus einer Datei (SAF) bzw. aus der Fotoauswahl als neue Leinwand (Spec 01 §5). */
    fun importFile() {}
    fun importPhoto() {}
    /** Umsortieren (Spec 01 §3): [key] vor [beforeKey]. */
    fun move(key: String, beforeKey: String) {}
    /** Stapeln (Spec 01 §4): [keys] in den Stack bzw. mit der Leinwand [target]; ohne Ziel ein neuer Stack. */
    fun stack(keys: List<String>, target: String?) {}
    /** Leinwände aus ihrem Stack nehmen. */
    fun unstack(ids: List<String>) {}
    fun renameStack(id: String, name: String) {}
    fun sort(sort: GallerySort) {}
    /** Mehrere Kacheln (Stacks stehen für ihren Inhalt) duplizieren, löschen bzw. teilen. */
    fun duplicateAll(keys: List<String>) = keys.forEach { duplicate(DocumentId(it)) }
    fun deleteAll(keys: List<String>) = keys.forEach { delete(DocumentId(it)) }
    fun share(keys: List<String>, options: ExportOptions) {}

    /** „In Galerie sichern" des Geräts, nur für PNG und JPEG (Spec 13 §1.5). */
    fun saveToGallery(keys: List<String>, options: ExportOptions) {}

    /** Früherer Stand (Spec 13 §1.2): ansehen und mit dem aktuellen tauschen. */
    suspend fun previousState(id: DocumentId): PreviousState? = null
    fun restorePrevious(id: DocumentId) {}
    /** Leinwände mit fehlendem oder unlesbarem Manifest suchen und herstellen. */
    fun checkGallery() {}
}

private val SwipeThreshold = 48.dp

/** So lange über einer Kachel halten, bis daraus ein Stack wird (Spec 01 §3). */
private const val STACK_HOLD_MS = 700L

/** Ziel „‹ Galerie" im Stack: dort halten nimmt die Leinwände heraus. */
private const val BACK_KEY = "__back__"

/** Ziehen einer Kachel: Zeiger in Wurzelkoordinaten, Griffpunkt in der Kachel und mitgenommene Kacheln. */
private data class TileDrag(val key: String, val pointer: Offset, val grab: Offset, val carried: Set<String> = emptySet())

/**
 * Galerie (Spec 01): Raster aus Leinwänden und Stacks mit Vorschaubild, Name und Pixelmaßen.
 *
 * - Vorschaubild antippen öffnet (Stack: zeigt seinen Inhalt), Name antippen benennt um.
 * - Wischen nach links zeigt Teilen · Duplizieren · Löschen.
 * - Lange drücken und ziehen sortiert um; über einer Kachel halten stapelt, im Stack über „‹ Galerie" halten nimmt
 *   heraus. Während des Ziehens weitere Kacheln antippen nimmt sie mit.
 * - „Auswählen": Kacheln antippen oder seitlich darüberwischen; dann Stapeln, Teilen, Duplizieren, Löschen.
 * - „+" zeigt die Vorlagen und „Eigene Leinwand".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryScreen(
    canvases: List<CanvasInfo>,
    thumbnail: (CanvasInfo) -> ImageBitmap?,
    templates: List<CanvasTemplate>,
    actions: GalleryActions,
    modifier: Modifier = Modifier,
    layout: GalleryLayout = GalleryLayout(),
    /** Hover-Vorschau (Spec 01 Ergänzungen): Animation, Drehteller oder Zeitraffer; null = nur das Vorschaubild. */
    hoverMedia: suspend (CanvasInfo) -> HoverMedia? = { null },
) {
    var menuOpen by remember { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<CanvasInfo?>(null) }
    var renamingStack by remember { mutableStateOf<GalleryItem.Stack?>(null) }
    var deleting by remember { mutableStateOf<List<String>?>(null) }
    var sharing by remember { mutableStateOf<List<String>?>(null) }
    var restoring by remember { mutableStateOf<CanvasInfo?>(null) }
    var revealed by remember { mutableStateOf<String?>(null) }
    var openStack by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var drag by remember { mutableStateOf<TileDrag?>(null) }
    var hover by remember { mutableStateOf<String?>(null) }
    var stackTarget by remember { mutableStateOf<String?>(null) }
    val bounds = remember { HashMap<String, Rect>() }
    val untitled = stringResource(R.string.gallery_untitled)
    val stackDefault = stringResource(R.string.gallery_stack)

    val topItems = layout.arrange(canvases)
    val stack = openStack?.let { key -> topItems.firstOrNull { it.key == key } as? GalleryItem.Stack }
    if (openStack != null && stack == null) openStack = null
    val items: List<GalleryItem> = stack?.canvases?.map { GalleryItem.Canvas(it) } ?: topItems
    val keys = items.map { it.key }.toSet()
    if (!selected.all { it in keys }) selected = selected.filter { it in keys }.toSet()

    fun endSelection() {
        selecting = false
        selected = emptySet()
    }

    // Halten über einem Ziel macht nach kurzer Zeit daraus ein Stapel-Ziel.
    LaunchedEffect(hover, drag?.key) {
        stackTarget = null
        val target = hover ?: return@LaunchedEffect
        if (drag == null) return@LaunchedEffect
        val allowed = if (stack != null) target == BACK_KEY else target != BACK_KEY
        if (!allowed) return@LaunchedEffect
        delay(STACK_HOLD_MS)
        stackTarget = target
    }

    val dragCallbacks = object : TileGestures {
        override fun start(key: String, pointer: Offset) {
            revealed = null
            drag = TileDrag(key, pointer, pointer - (bounds[key]?.topLeft ?: pointer))
        }

        override fun move(pointer: Offset) {
            val d = drag ?: return
            drag = d.copy(pointer = pointer)
            hover = bounds.entries.firstOrNull { (k, r) -> k != d.key && k !in d.carried && r.contains(pointer) }?.key
        }

        override fun end() {
            val d = drag ?: return
            val target = stackTarget
            val over = hover
            val moving = listOf(d.key) + d.carried
            when {
                target == BACK_KEY -> {
                    actions.unstack(moving)
                    openStack = null
                }
                target != null -> actions.stack(moving, target)
                over != null && over != BACK_KEY -> moving.forEach { actions.move(it, over) }
            }
            drag = null
            hover = null
            stackTarget = null
        }

        override fun cancel() {
            drag = null
            hover = null
            stackTarget = null
        }

        override fun sweep(pointer: Offset, select: Boolean) {
            val key = bounds.entries.firstOrNull { (k, r) -> k != BACK_KEY && r.contains(pointer) }?.key ?: return
            selected = if (select) selected + key else selected - key
        }
    }

    var screenOrigin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier = modifier.fillMaxSize().onGloballyPositioned { screenOrigin = it.positionInRoot() }) {
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("gallery")) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                Text(
                    stringResource(R.string.gallery_selected, selected.size),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).testTag("gallery-selected-count"),
                )
                val chosen = selected.toList()
                val enabled = chosen.isNotEmpty()
                if (stack != null) {
                    TextButton(onClick = { actions.unstack(chosen); endSelection() }, enabled = enabled,
                        modifier = Modifier.testTag("gallery-sel-unstack")) { Text(stringResource(R.string.gallery_unstack)) }
                } else {
                    TextButton(onClick = { actions.stack(chosen, null); endSelection() }, enabled = enabled,
                        modifier = Modifier.testTag("gallery-sel-stack")) { Text(stringResource(R.string.gallery_stack_action)) }
                }
                TextButton(onClick = { sharing = chosen }, enabled = enabled, modifier = Modifier.testTag("gallery-sel-share")) {
                    Text(stringResource(R.string.gallery_share))
                }
                TextButton(onClick = { actions.duplicateAll(chosen); endSelection() }, enabled = enabled,
                    modifier = Modifier.testTag("gallery-sel-duplicate")) { Text(stringResource(R.string.gallery_duplicate)) }
                TextButton(onClick = { deleting = chosen }, enabled = enabled, modifier = Modifier.testTag("gallery-sel-delete")) {
                    Text(stringResource(R.string.gallery_delete), color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
                }
                TextButton(onClick = ::endSelection, modifier = Modifier.testTag("gallery-sel-done")) {
                    Text(stringResource(R.string.gallery_done))
                }
            } else {
                if (stack != null) {
                    val backActive = stackTarget == BACK_KEY
                    TextButton(
                        onClick = { openStack = null },
                        modifier = Modifier
                            .onGloballyPositioned { bounds[BACK_KEY] = it.boundsInRoot() }
                            .then(if (backActive) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(8.dp)) else Modifier)
                            .testTag("gallery-back"),
                    ) { Text("‹ " + stringResource(R.string.gallery_title)) }
                    Text(
                        stack.name.ifBlank { stackDefault },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { renamingStack = stack }.testTag("gallery-stack-title"),
                    )
                } else {
                    bounds.remove(BACK_KEY)
                    Text(stringResource(R.string.gallery_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                TextButton(onClick = { selecting = true; revealed = null }, modifier = Modifier.testTag("gallery-select")) {
                    Text(stringResource(R.string.gallery_select))
                }
                Box {
                    TextButton(onClick = { sortOpen = true }, modifier = Modifier.testTag("gallery-sort")) {
                        Text(stringResource(R.string.gallery_sort))
                    }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        GallerySort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text((if (layout.sort == s) "✓ " else "    ") + stringResource(sortLabel(s))) },
                                onClick = {
                                    sortOpen = false
                                    actions.sort(s)
                                },
                                modifier = Modifier.testTag("gallery-sort-${s.name}"),
                            )
                        }
                        // Auch hier, nicht nur in der Hilfe: ohne lesbare Leinwand käme man dort nicht hin.
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("    " + stringResource(R.string.help_check_gallery)) },
                            onClick = {
                                sortOpen = false
                                actions.checkGallery()
                            },
                            modifier = Modifier.testTag("gallery-check-all"),
                        )
                    }
                }
                TextButton(onClick = actions::importFile, modifier = Modifier.testTag("gallery-import")) {
                    Text(stringResource(R.string.gallery_import))
                }
                TextButton(onClick = actions::importPhoto, modifier = Modifier.testTag("gallery-photo")) {
                    Text(stringResource(R.string.gallery_photo))
                }
                Box {
                    TextButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("gallery-new")) {
                        Text("+", style = MaterialTheme.typography.headlineSmall)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        Text(
                            stringResource(R.string.gallery_new_canvas),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        for (template in templates) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(templateName(template.kind))
                                        Text(
                                            stringResource(R.string.gallery_size, template.width, template.height) +
                                                " · " + stringResource(R.string.gallery_dpi, template.dpi),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                },
                                onClick = {
                                    menuOpen = false
                                    actions.create(template.width, template.height, template.dpi)
                                },
                                modifier = Modifier.testTag("gallery-template-${template.kind.name}"),
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.gallery_custom)) },
                            onClick = {
                                menuOpen = false
                                customOpen = true
                            },
                            modifier = Modifier.testTag("gallery-custom"),
                        )
                    }
                }
            }
        }
        if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.gallery_empty), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(220.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.testTag("gallery-grid"),
            ) {
                items(items, key = { it.key }) { item ->
                    val key = item.key
                    val d = drag
                    val state = TileState(
                        selecting = selecting,
                        selected = key in selected,
                        revealed = revealed == key,
                        dragging = d?.key == key,
                        carried = d != null && key in d.carried,
                        hovered = hover == key && d != null,
                        stackTarget = stackTarget == key,
                    )
                    val onTap = {
                        when {
                            d != null && key != d.key -> drag = d.copy(carried = d.carried + key)
                            selecting -> selected = if (key in selected) selected - key else selected + key
                            revealed != null -> revealed = null
                            item is GalleryItem.Stack -> openStack = key
                            item is GalleryItem.Canvas -> actions.open(item.info.id)
                        }
                    }
                    Box(modifier = Modifier.onGloballyPositioned { bounds[key] = it.boundsInRoot() }) {
                        when (item) {
                            is GalleryItem.Canvas -> CanvasTile(
                                info = item.info,
                                name = item.info.name.ifBlank { untitled },
                                thumbnail = thumbnail(item.info),
                                hoverMedia = hoverMedia,
                                state = state,
                                gestures = dragCallbacks,
                                onTap = onTap,
                                onReveal = { revealed = if (it) key else null },
                                onRename = { if (!selecting) renaming = item.info },
                                onShare = { revealed = null; sharing = listOf(key) },
                                onDuplicate = { revealed = null; actions.duplicate(item.info.id) },
                                onDelete = { revealed = null; deleting = listOf(key) },
                                onRestore = if (item.info.hasPrevious) ({ revealed = null; restoring = item.info }) else null,
                            )
                            is GalleryItem.Stack -> StackTile(
                                stack = item,
                                name = item.name.ifBlank { stackDefault },
                                thumbnail = thumbnail,
                                state = state,
                                gestures = dragCallbacks,
                                onTap = onTap,
                                onReveal = { revealed = if (it) key else null },
                                onRename = { if (!selecting) renamingStack = item },
                                onShare = { revealed = null; sharing = listOf(key) },
                                onDuplicate = { revealed = null; actions.duplicateAll(listOf(key)) },
                                onDelete = { revealed = null; deleting = listOf(key) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Die gezogene Kachel schwebt unter dem Finger; ihr Platz im Raster bleibt blass stehen.
    val d = drag
    val ghost = d?.let { g -> items.firstOrNull { it.key == g.key } }
    val ghostBounds = d?.let { bounds[it.key] }
    if (d != null && ghost != null && ghostBounds != null) {
        val density = LocalDensity.current
        val topLeft = d.pointer - d.grab - screenOrigin
        Box(
            modifier = Modifier
                .offset { IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()) }
                .size(with(density) { ghostBounds.width.toDp() }, with(density) { ghostBounds.height.toDp() })
                .graphicsLayer { scaleX = 1.05f; scaleY = 1.05f; alpha = 0.9f; shadowElevation = 12f }
                .padding(4.dp)
                .testTag("gallery-drag-ghost"),
        ) {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(1.2f)) {
                when (ghost) {
                    is GalleryItem.Canvas -> Preview(ghost.info, thumbnail(ghost.info))
                    is GalleryItem.Stack -> ghost.canvases.firstOrNull()?.let { Preview(it, thumbnail(it)) }
                }
            }
            if (d.carried.isNotEmpty()) {
                Box(
                    modifier = Modifier.align(Alignment.TopEnd).size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) { Text("${d.carried.size + 1}", color = MaterialTheme.colorScheme.onPrimary) }
            }
        }
    }
    }

    renaming?.let { info ->
        NameDialog(
            initial = info.name.ifBlank { untitled },
            onConfirm = {
                actions.rename(info.id, it)
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
    renamingStack?.let { s ->
        NameDialog(
            initial = s.name.ifBlank { stackDefault },
            onConfirm = {
                actions.renameStack(s.key, it)
                renamingStack = null
            },
            onDismiss = { renamingStack = null },
        )
    }
    deleting?.let { chosen ->
        val count = layout.canvasIds(chosen).size
        val single = items.firstOrNull { it.key == chosen.singleOrNull() } as? GalleryItem.Canvas
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.gallery_delete_title)) },
            text = {
                Text(
                    if (single != null) stringResource(R.string.gallery_delete_text, single.info.name.ifBlank { untitled })
                    else pluralStringResource(R.plurals.gallery_delete_many, count, count),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (single != null) actions.delete(single.info.id) else actions.deleteAll(chosen)
                        deleting = null
                        endSelection()
                    },
                    modifier = Modifier.testTag("gallery-delete-confirm"),
                ) { Text(stringResource(R.string.gallery_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.gallery_cancel)) } },
        )
    }
    restoring?.let { info ->
        RestoreDialog(
            info = info,
            load = { actions.previousState(info.id) },
            onConfirm = {
                actions.restorePrevious(info.id)
                restoring = null
            },
            onDismiss = { restoring = null },
        )
    }
    sharing?.let { chosen ->
        ShareDialog(
            count = layout.canvasIds(chosen).size,
            onShare = { options ->
                actions.share(chosen, options)
                sharing = null
                endSelection()
            },
            onGallery = { options ->
                actions.saveToGallery(chosen, options)
                sharing = null
                endSelection()
            },
            onDismiss = { sharing = null },
        )
    }
    if (customOpen) {
        CustomCanvasDialog(
            onCreate = { w, h, dpi, profile, deep ->
                customOpen = false
                if (profile == ColorProfile.Srgb && !deep) actions.create(w, h, dpi) else actions.create(w, h, dpi, profile, deep)
            },
            onDismiss = { customOpen = false },
        )
    }
}

private fun sortLabel(s: GallerySort): Int = when (s) {
    GallerySort.Manual -> R.string.gallery_sort_manual
    GallerySort.Name -> R.string.gallery_sort_name
    GallerySort.Modified -> R.string.gallery_sort_modified
    GallerySort.Created -> R.string.gallery_sort_created
}

/** Teilen aus der Galerie (Spec 01 §3): Format wählen, jede Leinwand wird eine Datei. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareDialog(count: Int, onShare: (ExportOptions) -> Unit, onGallery: (ExportOptions) -> Unit, onDismiss: () -> Unit) {
    var format by remember { mutableStateOf(ExportFormat.Png) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.gallery_share_title, count, count)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { f ->
                    FilterChip(
                        selected = format == f,
                        onClick = { format = f },
                        label = { Text(f.name.uppercase()) },
                        modifier = Modifier.testTag("gallery-share-format-${f.name}"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onShare(ExportOptions(format)) }, modifier = Modifier.testTag("gallery-share-confirm")) {
                Text(stringResource(R.string.gallery_share))
            }
        },
        dismissButton = {
            Row {
                if (MediaSaver.supports(format.mimeType)) {
                    TextButton(onClick = { onGallery(ExportOptions(format)) }, modifier = Modifier.testTag("gallery-share-save")) {
                        Text(stringResource(R.string.actions_save_gallery))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.gallery_cancel)) }
            }
        },
    )
}

/** Wie eine Kachel gerade aussieht. */
private data class TileState(
    val selecting: Boolean,
    val selected: Boolean,
    val revealed: Boolean,
    /** Wird gerade gezogen (schwebt als Kopie unter dem Finger). */
    val dragging: Boolean,
    val carried: Boolean,
    val hovered: Boolean,
    val stackTarget: Boolean,
)

/** Rückmeldungen der Kachel-Gesten an die Galerie, Zeiger in Wurzelkoordinaten. */
private interface TileGestures {
    fun start(key: String, pointer: Offset)
    fun move(pointer: Offset)
    fun end()
    fun cancel()
    /** Auswahlmodus: Kachel unter dem Zeiger aus- bzw. abwählen. */
    fun sweep(pointer: Offset, select: Boolean)
}

/**
 * Gesten einer Kachel: Tippen, seitlich Wischen (Aktionen bzw. im Auswahlmodus Darüberwischen), lange Drücken und
 * Ziehen. Senkrechtes Ziehen bleibt dem Raster zum Blättern.
 */
private fun Modifier.tileGestures(
    key: String,
    selecting: Boolean,
    selected: Boolean,
    gestures: TileGestures,
    onTap: () -> Unit,
    onSwipe: (Float) -> Unit,
    onSwipeEnd: () -> Unit,
): Modifier = composed {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val currentTap by rememberUpdatedState(onTap)
    val currentSelected by rememberUpdatedState(selected)
    this
        .onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(key, selecting) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val slop = viewConfiguration.touchSlop
                var result = 0  // 0 = lange gedrückt, 1 = getippt, 2 = seitlich, 3 = senkrecht/abgebrochen
                var last = down.position
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            result = if (change != null && !change.isConsumed) 1 else 3
                            return@withTimeoutOrNull
                        }
                        val delta = change.position - down.position
                        if (delta.getDistance() > slop) {
                            last = change.position
                            result = if (abs(delta.x) > abs(delta.y) && !change.isConsumed) 2 else 3
                            return@withTimeoutOrNull
                        }
                    }
                }
                when (result) {
                    1 -> currentTap()
                    2 -> if (selecting) {
                        val select = !currentSelected
                        gestures.sweep(origin + down.position, select)
                        gestures.sweep(origin + last, select)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            gestures.sweep(origin + change.position, select)
                        }
                    } else {
                        onSwipe(last.x - down.position.x)
                        var previous = last
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            onSwipe(change.position.x - previous.x)
                            previous = change.position
                        }
                        onSwipeEnd()
                    }
                    0 -> if (!selecting) {
                        val start = origin
                        gestures.start(key, start + down.position)
                        var ended = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) break
                            if (!change.pressed) {
                                ended = true
                                break
                            }
                            change.consume()
                            gestures.move(start + change.position)
                        }
                        if (ended) gestures.end() else gestures.cancel()
                    }
                    else -> Unit
                }
            }
        }
}

/** Rahmen, Verschiebung und Blinken (Stapel-Ziel, Spec 01 R01: zweimal blau) einer Kachel. */
@Composable
private fun Modifier.tileLook(state: TileState): Modifier {
    val blink = remember { Animatable(0f) }
    LaunchedEffect(state.stackTarget) {
        if (state.stackTarget) {
            repeat(2) {
                blink.animateTo(1f, tween(120))
                blink.animateTo(0.3f, tween(120))
            }
            blink.animateTo(1f, tween(120))
        } else {
            blink.snapTo(0f)
        }
    }
    val primary = MaterialTheme.colorScheme.primary
    val ring = when {
        state.stackTarget -> primary.copy(alpha = blink.value)
        state.selected || state.carried -> primary
        state.hovered -> primary.copy(alpha = 0.4f)
        else -> Color.Transparent
    }
    return this
        .graphicsLayer { if (state.dragging || state.carried) alpha = 0.35f }
        .border(3.dp, ring, RoundedCornerShape(8.dp))
}

@Composable
private fun CanvasTile(
    info: CanvasInfo,
    name: String,
    thumbnail: ImageBitmap?,
    hoverMedia: suspend (CanvasInfo) -> HoverMedia?,
    state: TileState,
    gestures: TileGestures,
    onTap: () -> Unit,
    onReveal: (Boolean) -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onRestore: (() -> Unit)?,
) {
    // Hover-Vorschau: nach kurzem Verweilen laden und abspielen; nicht beim Auswählen oder Ziehen.
    var hovering by remember { mutableStateOf(false) }
    var media by remember { mutableStateOf<HoverMedia?>(null) }
    val active = hovering && !state.selecting && !state.dragging && !state.revealed
    val currentMedia by rememberUpdatedState(hoverMedia)
    LaunchedEffect(active, info.id, info.modified) {
        media = null
        if (!active) return@LaunchedEffect
        delay(HOVER_DELAY_MS)
        media = currentMedia(info)
    }
    TileFrame(
        key = info.id.value,
        name = name,
        subtitle = stringResource(R.string.gallery_size, info.width, info.height),
        state = state,
        gestures = gestures,
        onTap = onTap,
        onReveal = onReveal,
        onRename = onRename,
        onShare = onShare,
        onDuplicate = onDuplicate,
        onDelete = onDelete,
        onRestore = onRestore,
        modifier = Modifier.hoverTracking { hovering = it },
    ) {
        Preview(info, thumbnail) {
            media?.let { HoverPlayer(it, Modifier.testTag("gallery-hover-${info.id.value}")) }
        }
    }
}

@Composable
private fun StackTile(
    stack: GalleryItem.Stack,
    name: String,
    thumbnail: (CanvasInfo) -> ImageBitmap?,
    state: TileState,
    gestures: TileGestures,
    onTap: () -> Unit,
    onReveal: (Boolean) -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    TileFrame(
        key = stack.key,
        name = name,
        subtitle = pluralStringResource(R.plurals.gallery_stack_count, stack.canvases.size, stack.canvases.size),
        state = state,
        gestures = gestures,
        onTap = onTap,
        onReveal = onReveal,
        onRename = onRename,
        onShare = onShare,
        onDuplicate = onDuplicate,
        onDelete = onDelete,
    ) {
        // Bis zu drei Vorschaubilder versetzt übereinander (Spec 01 §4), das erste vorne.
        val shown = stack.canvases.take(3)
        Box(modifier = Modifier.fillMaxSize().padding(10.dp).testTag("gallery-stack-${stack.key}"), contentAlignment = Alignment.Center) {
            shown.indices.reversed().forEach { i ->
                Box(
                    modifier = Modifier
                        .fillMaxSize(0.82f)
                        .graphicsLayer {
                            translationX = (i * 8).dp.toPx()
                            translationY = (-i * 8).dp.toPx()
                            rotationZ = i * 3f
                        },
                    contentAlignment = Alignment.Center,
                ) { Preview(shown[i], thumbnail(shown[i])) }
            }
        }
    }
}

@Composable
private fun Preview(info: CanvasInfo, thumbnail: ImageBitmap?, overlay: @Composable () -> Unit = {}) {
    val ratio = if (info.width > 0 && info.height > 0) info.width.toFloat() / info.height else 1f
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1.2f),
            shape = RoundedCornerShape(4.dp),
            shadowElevation = 4.dp,
        ) {
            Checkerboard()
            if (thumbnail != null) {
                Image(thumbnail, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            overlay()
        }
    }
}

@Composable
private fun TileFrame(
    key: String,
    name: String,
    subtitle: String,
    state: TileState,
    gestures: TileGestures,
    onTap: () -> Unit,
    onReveal: (Boolean) -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onRestore: (() -> Unit)? = null,
    preview: @Composable () -> Unit,
) {
    val swipePx = with(LocalDensity.current) { SwipeThreshold.toPx() }
    var swipe by remember { mutableFloatStateOf(0f) }
    Column(modifier = Modifier.tileLook(state).padding(4.dp).testTag("gallery-tile-$key")) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.2f)
                .tileGestures(
                    key = key,
                    selecting = state.selecting,
                    selected = state.selected,
                    gestures = gestures,
                    onTap = onTap,
                    onSwipe = { swipe = (swipe + it).coerceIn(-swipePx * 2, swipePx * 2) },
                    onSwipeEnd = {
                        if (swipe < -swipePx) onReveal(true) else if (swipe > swipePx) onReveal(false)
                        swipe = 0f
                    },
                )
                .then(modifier)
                .semantics { role = Role.Button; contentDescription = "$name, $subtitle"; onClick { onTap(); true } }
                .testTag("gallery-open-$key"),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.fillMaxSize().graphicsLayer { translationX = swipe }) { preview() }
            if (state.selecting) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(if (state.selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.8f))
                        .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .testTag("gallery-check-$key"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.selected) Text("✓", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (state.revealed) {
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                ) {
                    Row {
                        TextButton(onClick = onShare, modifier = Modifier.testTag("gallery-share-$key")) {
                            Text(stringResource(R.string.gallery_share))
                        }
                        TextButton(onClick = onDuplicate, modifier = Modifier.testTag("gallery-duplicate-$key")) {
                            Text(stringResource(R.string.gallery_duplicate))
                        }
                        TextButton(onClick = onDelete, modifier = Modifier.testTag("gallery-delete-$key")) {
                            Text(stringResource(R.string.gallery_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (onRestore != null) {
                        TextButton(onClick = onRestore, modifier = Modifier.testTag("gallery-restore-$key")) {
                            Text(stringResource(R.string.gallery_restore))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onRename).testTag("gallery-name-$key"),
        )
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun templateName(kind: TemplateKind) = stringResource(
    when (kind) {
        TemplateKind.Screen -> R.string.template_screen
        TemplateKind.Square -> R.string.template_square
        TemplateKind.FourK -> R.string.template_4k
        TemplateKind.A4 -> R.string.template_a4
        TemplateKind.Photo4x6 -> R.string.template_photo
        TemplateKind.UsLetter -> R.string.template_letter
        TemplateKind.FacePaint -> R.string.template_face_paint
    },
)

/** Schachbrett unter dem Vorschaubild: ausgeblendeter Hintergrund bleibt erkennbar. */
@Composable
private fun Checkerboard() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cell = 12.dp.toPx()
        drawRect(Color.White)
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = if (row % 2 == 0) 0f else cell
            while (x < size.width) {
                drawRect(Color(0xFFDDDDDD), Offset(x, y), Size(cell, cell))
                x += cell * 2
            }
            y += cell
            row++
        }
    }
}

@Composable
private fun NameDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_rename)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.testTag("gallery-name-field"),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("gallery-name-confirm"),
            ) { Text(stringResource(R.string.gallery_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gallery_cancel)) } },
    )
}

/** „Eigene Leinwand" (Spec 01 §2): Breite, Höhe, Einheit und DPI, Pixelmaße live; Farbprofil und Farbtiefe. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCanvasDialog(onCreate: (Int, Int, Int, ColorProfile, Boolean) -> Unit, onDismiss: () -> Unit) {
    var unit by remember { mutableStateOf(SizeUnit.Px) }
    var profile by remember { mutableStateOf(ColorProfile.Srgb) }
    var deep by remember { mutableStateOf(false) }
    var widthText by remember { mutableStateOf("2048") }
    var heightText by remember { mutableStateOf("2048") }
    var dpiText by remember { mutableStateOf(CanvasTemplates.SCREEN_DPI.toString()) }
    val dpi = dpiText.toIntOrNull()?.takeIf { it in 1..1200 }
    val width = widthText.replace(',', '.').toFloatOrNull()?.let { CanvasTemplates.toPixels(it, unit, dpi ?: 1) }
    val height = heightText.replace(',', '.').toFloatOrNull()?.let { CanvasTemplates.toPixels(it, unit, dpi ?: 1) }
    val valid = dpi != null && width != null && height != null && CanvasTemplates.valid(width, height)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_custom)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (u in SizeUnit.entries) {
                        val selected = u == unit
                        TextButton(
                            onClick = {
                                // Umrechnen statt die Zahl stehen zu lassen.
                                if (dpi != null && width != null && height != null) {
                                    widthText = format(CanvasTemplates.fromPixels(width, u, dpi))
                                    heightText = format(CanvasTemplates.fromPixels(height, u, dpi))
                                }
                                unit = u
                            },
                            modifier = Modifier.testTag("gallery-unit-${u.name}"),
                        ) {
                            Text(
                                u.name.lowercase(),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(R.string.gallery_width, widthText, { widthText = it }, "gallery-width", Modifier.weight(1f))
                    NumberField(R.string.gallery_height, heightText, { heightText = it }, "gallery-height", Modifier.weight(1f))
                }
                NumberField(R.string.gallery_dpi_label, dpiText, { dpiText = it }, "gallery-dpi", Modifier.width(140.dp))
                Text(stringResource(R.string.gallery_profile), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in ColorProfile.entries) {
                        FilterChip(
                            selected = profile == p,
                            onClick = { profile = p },
                            label = { Text(stringResource(profileLabel(p))) },
                            modifier = Modifier.testTag("gallery-profile-${p.code}"),
                        )
                    }
                }
                Text(stringResource(R.string.gallery_bit_depth), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (bits in listOf(false, true)) {
                        FilterChip(
                            selected = deep == bits,
                            onClick = { deep = bits },
                            label = { Text(stringResource(if (bits) R.string.actions_tiff_16 else R.string.actions_tiff_8)) },
                            modifier = Modifier.testTag("gallery-bits-${if (bits) 16 else 8}"),
                        )
                    }
                }
                Text(
                    if (valid) {
                        stringResource(R.string.gallery_size, width!!, height!!)
                    } else {
                        stringResource(R.string.gallery_size_invalid, CanvasTemplates.MAX_SIDE)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("gallery-custom-pixels"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(width!!, height!!, dpi!!, profile, deep) },
                enabled = valid,
                modifier = Modifier.testTag("gallery-custom-create"),
            ) { Text(stringResource(R.string.gallery_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gallery_cancel)) } },
    )
}

/** Name eines Farbprofils in Auswahl und Leinwandinformationen. */
fun profileLabel(profile: ColorProfile): Int = when (profile) {
    ColorProfile.Srgb -> R.string.profile_srgb
    ColorProfile.CmykCoated -> R.string.profile_cmyk_coated
    ColorProfile.CmykUncoated -> R.string.profile_cmyk_uncoated
}

private fun format(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.', ',')

@Composable
private fun NumberField(label: Int, value: String, onChange: (String) -> Unit, tag: String, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(8)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.testTag(tag),
    )
}

/** Rückfrage mit Vorschau und Zeitpunkt des früheren Stands. */
@Composable
private fun RestoreDialog(info: CanvasInfo, load: suspend () -> PreviousState?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var state by remember(info.id) { mutableStateOf<PreviousState?>(null) }
    var image by remember(info.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(info.id) {
        val found = load() ?: return@LaunchedEffect
        state = found
        image = found.thumbnail?.let { file ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
        }
    }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_restore)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                image?.let {
                    Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(180.dp))
                }
                state?.let {
                    val time = DateUtils.formatDateTime(
                        context, it.modified, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
                    )
                    Text(stringResource(R.string.gallery_restore_state, time, it.width, it.height))
                }
                Text(stringResource(R.string.gallery_restore_text))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = state != null, modifier = Modifier.testTag("gallery-restore-confirm")) {
                Text(stringResource(R.string.gallery_restore_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gallery_cancel)) } },
    )
}

/** Ergebnis von „Galerie prüfen" in einem Satz; null = das Prüfen selbst scheiterte. */
fun galleryCheckText(resources: Resources, result: GalleryCheck?): String = when {
    result == null -> resources.getString(R.string.gallery_check_failed)
    result.repaired == 0 && result.unreadable == 0 -> resources.getString(R.string.gallery_check_ok)
    else -> resources.getString(R.string.gallery_check_result, result.repaired, result.unreadable)
}
