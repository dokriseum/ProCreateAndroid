package app.atelier.brushes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushNames
import app.atelier.engine.BrushTool

/** Kennung der Ansicht „Zuletzt verwendet" in der Set-Spalte. */
const val RECENT_SET = "zuletzt"

private val SwipeThreshold = 48.dp
private val RowHeight = 72.dp

/**
 * Pinselbibliothek (Spec 03 §1, R02 §2): links die Sets mit „Zuletzt verwendet" obenauf, rechts die Pinsel des
 * gewählten Sets mit Strichvorschau.
 *
 * - Pinsel antippen wählt ihn für das aktive Werkzeug; den gewählten erneut antippen öffnet das Pinselstudio
 *   ([onOpenStudio]), ebenso „+ Neuer Pinsel" unter den Pinseln eines Sets ([onNewBrush] mit der Set-Id).
 * - Wischen nach links: Duplizieren · Löschen; in „Zuletzt verwendet" Finden · Anheften/Lösen · Entfernen.
 * - Lange drücken: Umbenennen, Duplizieren, Verschieben nach …, Kombinieren mit … bzw. Trennen (Dual Brush, §3.14),
 *   Löschen. Set lange drücken: Umbenennen, Löschen.
 *
 * Alle Änderungen gehen als neue Bibliothek an [onChange]; die Auswahl an [onSelect].
 */
@Composable
fun BrushLibraryPanel(
    library: BrushLibrary,
    tool: BrushTool,
    preview: (Brush) -> ImageBitmap?,
    onSelect: (String) -> Unit,
    onChange: (BrushLibrary) -> Unit,
    modifier: Modifier = Modifier,
    onOpenStudio: (String) -> Unit = {},
    onNewBrush: (String) -> Unit = {},
    onShareBrush: (String) -> Unit = {},
    onShareSet: (String) -> Unit = {},
    onImport: () -> Unit = {},
) {
    val active = library.selectedBrush(tool).id
    var chosenSet by remember { mutableStateOf(library.findSet(active)?.id ?: library.sets.first().id) }
    // Gelöschtes Set oder geleertes „Zuletzt verwendet": auf das erste Set ausweichen.
    val openSet = when {
        chosenSet == RECENT_SET && library.recentEntries.isNotEmpty() -> RECENT_SET
        chosenSet != RECENT_SET && library.set(chosenSet) != null -> chosenSet
        else -> library.sets.first().id
    }
    var revealed by remember { mutableStateOf<String?>(null) }
    var brushMenu by remember { mutableStateOf<String?>(null) }
    var setMenu by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var deleting by remember { mutableStateOf<Deleting?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    var combining by remember { mutableStateOf<String?>(null) }

    Surface(
        modifier = modifier.width(620.dp).heightIn(max = 560.dp).testTag("brush-library"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Row(modifier = Modifier.padding(8.dp)) {
            // Sets
            Column(modifier = Modifier.width(190.dp).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.brushes_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 8.dp).weight(1f),
                    )
                    // Pinseldateien .atbrush / .atbrushset (Spec 09 §4).
                    TextButton(onClick = onImport, modifier = Modifier.testTag("brush-import")) {
                        Text(stringResource(R.string.brushes_import))
                    }
                }
                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (library.recentEntries.isNotEmpty()) {
                        SetRow(
                            name = stringResource(R.string.brushes_recent),
                            open = openSet == RECENT_SET,
                            tag = "brush-set-$RECENT_SET",
                            onClick = { chosenSet = RECENT_SET; revealed = null },
                            onLongClick = {},
                        )
                    }
                    for (set in library.sets) {
                        Box {
                            SetRow(
                                name = set.name,
                                open = openSet == set.id,
                                tag = "brush-set-${set.id}",
                                onClick = { chosenSet = set.id; revealed = null },
                                onLongClick = { setMenu = set.id },
                            )
                            DropdownMenu(expanded = setMenu == set.id, onDismissRequest = { setMenu = null }) {
                                MenuItem(R.string.brushes_rename, "brush-set-menu-rename") {
                                    setMenu = null
                                    naming = Naming.RenameSet(set.id, set.name)
                                }
                                MenuItem(R.string.brushes_share, "brush-set-menu-share", set.brushIds.isNotEmpty()) {
                                    setMenu = null
                                    onShareSet(set.id)
                                }
                                MenuItem(R.string.brushes_delete, "brush-set-menu-delete", library.canDeleteSet(set.id)) {
                                    setMenu = null
                                    deleting = Deleting.Set(set.id, set.name)
                                }
                            }
                        }
                    }
                }
                TextButton(
                    onClick = { naming = Naming.NewSet },
                    modifier = Modifier.testTag("brush-set-add"),
                ) { Text(stringResource(R.string.brushes_new_set)) }
            }
            VerticalDivider(modifier = Modifier.padding(horizontal = 6.dp))
            // Pinsel
            val recent = openSet == RECENT_SET
            val ids = if (recent) library.recentEntries else library.set(openSet)?.brushIds.orEmpty()
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).testTag("brush-rows")) {
                if (ids.isEmpty()) {
                    Text(
                        stringResource(R.string.brushes_empty_set),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                for (id in ids) {
                    val brush = library.brush(id) ?: continue
                    Box {
                        BrushRow(
                            brush = brush,
                            preview = preview(brush),
                            active = id == active,
                            pinned = recent && library.isPinned(id),
                            revealed = revealed == id,
                            onSwipeLeft = { revealed = id },
                            onTap = {
                                revealed = null
                                if (id == active) onOpenStudio(id) else onSelect(id)
                            },
                            onLongClick = {
                                revealed = null
                                brushMenu = id
                            },
                        ) {
                            if (recent) {
                                ActionButton(R.string.brushes_find, "brush-action-find-$id") {
                                    library.findSet(id)?.let { chosenSet = it.id }
                                    revealed = null
                                }
                                val pinned = library.isPinned(id)
                                ActionButton(
                                    if (pinned) R.string.brushes_unpin else R.string.brushes_pin,
                                    "brush-action-pin-$id",
                                ) {
                                    onChange(if (pinned) library.unpin(id) else library.pin(id))
                                    revealed = null
                                }
                                ActionButton(R.string.brushes_remove, "brush-action-remove-$id") {
                                    onChange(library.removeRecent(id))
                                    revealed = null
                                }
                            } else {
                                ActionButton(R.string.brushes_duplicate, "brush-action-duplicate-$id") {
                                    onChange(library.duplicate(id))
                                    revealed = null
                                }
                                ActionButton(R.string.brushes_delete, "brush-action-delete-$id", library.canDelete(id)) {
                                    deleting = Deleting.Brush(id, brush.name)
                                    revealed = null
                                }
                            }
                        }
                        DropdownMenu(expanded = brushMenu == id, onDismissRequest = { brushMenu = null }) {
                            MenuItem(R.string.brushes_edit, "brush-menu-edit") {
                                brushMenu = null
                                onOpenStudio(id)
                            }
                            MenuItem(R.string.brushes_rename, "brush-menu-rename") {
                                brushMenu = null
                                naming = Naming.RenameBrush(id, brush.name)
                            }
                            MenuItem(R.string.brushes_duplicate, "brush-menu-duplicate") {
                                brushMenu = null
                                onChange(library.duplicate(id))
                            }
                            MenuItem(R.string.brushes_share, "brush-menu-share") {
                                brushMenu = null
                                onShareBrush(id)
                            }
                            MenuItem(R.string.brushes_move, "brush-menu-move", library.sets.size > 1) {
                                brushMenu = null
                                moving = id
                            }
                            if (brush.isDual) {
                                MenuItem(R.string.brushes_split, "brush-menu-split") {
                                    brushMenu = null
                                    library.split(id)?.let { (next, _) -> onChange(next) }
                                }
                            } else {
                                val partners = library.findSet(id)?.brushIds.orEmpty().filter { library.canCombine(id, it) }
                                MenuItem(R.string.brushes_combine, "brush-menu-combine", partners.isNotEmpty()) {
                                    brushMenu = null
                                    combining = id
                                }
                            }
                            MenuItem(R.string.brushes_delete, "brush-menu-delete", library.canDelete(id)) {
                                brushMenu = null
                                deleting = Deleting.Brush(id, brush.name)
                            }
                        }
                        // Dual Brush: zweiter Teil aus demselben Set; der neue Pinsel heißt wie dieser (R02 §5).
                        DropdownMenu(expanded = combining == id, onDismissRequest = { combining = null }) {
                            for (partner in library.findSet(id)?.brushIds.orEmpty().filter { library.canCombine(id, it) }) {
                                DropdownMenuItem(
                                    text = { Text(library.brush(partner)?.name.orEmpty()) },
                                    onClick = {
                                        combining = null
                                        library.combine(id, partner)?.let { (next, _) -> onChange(next) }
                                    },
                                    modifier = Modifier.testTag("brush-combine-target-$partner"),
                                )
                            }
                        }
                        DropdownMenu(expanded = moving == id, onDismissRequest = { moving = null }) {
                            val from = library.findSet(id)?.id
                            for (target in library.sets.filter { it.id != from }) {
                                DropdownMenuItem(
                                    text = { Text(target.name) },
                                    onClick = {
                                        moving = null
                                        onChange(library.move(id, target.id))
                                    },
                                    modifier = Modifier.testTag("brush-move-target-${target.id}"),
                                )
                            }
                        }
                    }
                }
                if (!recent) {
                    TextButton(
                        onClick = { onNewBrush(openSet) },
                        modifier = Modifier.testTag("brush-add"),
                    ) { Text(stringResource(R.string.brushes_new_brush)) }
                }
            }
        }
    }

    naming?.let { current ->
        NameDialog(
            title = stringResource(if (current is Naming.NewSet) R.string.brushes_new_set_title else R.string.brushes_rename),
            initial = when (current) {
                Naming.NewSet -> stringResource(R.string.brushes_set_default_name)
                is Naming.RenameSet -> current.name
                is Naming.RenameBrush -> current.name
            },
            onConfirm = { name ->
                val next = when (current) {
                    Naming.NewSet -> library.addSet(name).also { lib -> if (lib !== library) chosenSet = lib.sets.first().id }
                    is Naming.RenameSet -> library.renameSet(current.id, name)
                    is Naming.RenameBrush -> library.rename(current.id, name)
                }
                if (next !== library) onChange(next)
                naming = null
            },
            onDismiss = { naming = null },
        )
    }
    deleting?.let { current ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(stringResource(if (current is Deleting.Set) R.string.brushes_delete_set_title else R.string.brushes_delete_brush_title))
            },
            text = {
                Text(
                    stringResource(
                        if (current is Deleting.Set) R.string.brushes_delete_set_text else R.string.brushes_delete_brush_text,
                        current.name,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onChange(
                            when (current) {
                                is Deleting.Brush -> library.delete(current.id)
                                is Deleting.Set -> library.deleteSet(current.id)
                            },
                        )
                        deleting = null
                    },
                    modifier = Modifier.testTag("brush-delete-confirm"),
                ) { Text(stringResource(R.string.brushes_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.brushes_cancel)) } },
        )
    }
}

private sealed interface Naming {
    data object NewSet : Naming
    data class RenameSet(val id: String, val name: String) : Naming
    data class RenameBrush(val id: String, val name: String) : Naming
}

private sealed interface Deleting {
    val id: String
    val name: String

    data class Brush(override val id: String, override val name: String) : Deleting
    data class Set(override val id: String, override val name: String) : Deleting
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SetRow(name: String, open: Boolean, tag: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    val background = if (open) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color.Transparent
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .semantics { selected = open }
            .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp)
            .testTag(tag),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrushRow(
    brush: Brush,
    preview: ImageBitmap?,
    active: Boolean,
    pinned: Boolean,
    revealed: Boolean,
    onSwipeLeft: () -> Unit,
    onTap: () -> Unit,
    onLongClick: () -> Unit,
    actions: @Composable () -> Unit,
) {
    val swipePx = with(LocalDensity.current) { SwipeThreshold.toPx() }
    var swipe by remember { mutableFloatStateOf(0f) }
    val background = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .graphicsLayer { translationX = swipe }
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .pointerInput(brush.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (swipe < -swipePx) onSwipeLeft()
                        swipe = 0f
                    },
                    onDragCancel = { swipe = 0f },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        swipe = (swipe + amount).coerceIn(-swipePx * 2, 0f)
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                selected = active
            }
            .combinedClickable(onClick = onTap, onLongClick = onLongClick)
            .padding(horizontal = 8.dp)
            .testTag("brush-row-${brush.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.width(120.dp)) {
            Text(brush.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (pinned) {
                Text(stringResource(R.string.brushes_pinned), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (revealed) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) { actions() }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp)) {
                if (preview != null) {
                    Image(
                        bitmap = preview,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionButton(label: Int, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) { Text(stringResource(label)) }
}

@Composable
private fun MenuItem(label: Int, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val valid = BrushNames.clean(name) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.testTag("brush-name-field"),
                )
                if (!valid) {
                    Text(
                        stringResource(R.string.brushes_invalid_name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = valid, modifier = Modifier.testTag("brush-name-confirm")) {
                Text(stringResource(R.string.brushes_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.brushes_cancel)) } },
    )
}
