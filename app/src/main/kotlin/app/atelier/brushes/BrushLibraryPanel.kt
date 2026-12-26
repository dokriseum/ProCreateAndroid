package app.atelier.brushes

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import app.atelier.core.ui.AlertDialog
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushIcons
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushNames
import app.atelier.core.brushes.BrushSet
import app.atelier.engine.BrushTool

/** Kennung der Ansicht „Zuletzt verwendet" in der Set-Spalte. */
const val RECENT_SET = "zuletzt"

private val SwipeThreshold = 48.dp
private val RowHeight = 72.dp
/** So weit muss eine Liste über ihren Anfang hinaus nach unten gezogen werden, bis die Suche aufgeht. */
private val PullToSearchDistance = 64.dp

/** Was das Panel gerade zeigt. */
private enum class PanelView { Brushes, Shelves, Search }

/**
 * Pinselbibliothek (Spec 03 §1, R02 §2): oben der Name der geöffneten Bibliothek, links ihre Sets mit „Zuletzt
 * verwendet" obenauf, rechts die Pinsel des gewählten Sets mit Strichvorschau.
 *
 * - Pinsel antippen wählt ihn für das aktive Werkzeug; den gewählten erneut antippen öffnet das Pinselstudio
 *   ([onOpenStudio]), ebenso „+ Neuer Pinsel" unter den Pinseln eines Sets ([onNewBrush] mit der Set-Id).
 * - Wischen nach links: Duplizieren · Löschen; in „Zuletzt verwendet" Finden · Anheften/Lösen · Entfernen.
 * - Lange drücken: Umbenennen, Duplizieren, Teilen, Verschieben nach …, Kopieren nach …, Kombinieren mit … bzw.
 *   Trennen (Dual Brush, §3.14), Löschen. Set lange drücken: Umbenennen, Symbol, Teilen, Löschen.
 * - Bibliotheksname antippen: alle Bibliotheken (öffnen, anlegen, umbenennen, duplizieren, löschen).
 * - Eine der Listen über den Anfang nach unten ziehen oder „Suchen": Pinselsuche über alle Bibliotheken.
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
    val shelfSets = library.setsOf()
    var chosenSet by remember {
        mutableStateOf(
            library.findSet(active)?.takeIf { it.library == library.currentShelf }?.id ?: shelfSets.firstOrNull()?.id ?: RECENT_SET,
        )
    }
    // Gelöschtes Set, andere Bibliothek oder geleertes „Zuletzt verwendet": auf das erste Set ausweichen.
    val openSet: String? = when {
        chosenSet == RECENT_SET && library.recentEntries.isNotEmpty() -> RECENT_SET
        chosenSet != RECENT_SET && library.set(chosenSet)?.library == library.currentShelf -> chosenSet
        else -> shelfSets.firstOrNull()?.id ?: RECENT_SET.takeIf { library.recentEntries.isNotEmpty() }
    }
    var view by remember { mutableStateOf(PanelView.Brushes) }
    var query by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf<String?>(null) }
    var brushMenu by remember { mutableStateOf<String?>(null) }
    var setMenu by remember { mutableStateOf<String?>(null) }
    var shelfMenu by remember { mutableStateOf<String?>(null) }
    var searchMenu by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var deleting by remember { mutableStateOf<Deleting?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    var copying by remember { mutableStateOf<String?>(null) }
    var combining by remember { mutableStateOf<String?>(null) }
    var iconFor by remember { mutableStateOf<BrushSet?>(null) }

    val setDefault = stringResource(R.string.brushes_set_default_name)
    val pullPx = with(LocalDensity.current) { PullToSearchDistance.toPx() }
    val pullToSearch = remember(pullPx) { PullToSearch(pullPx) { view = PanelView.Search } }

    // Zurück schließt das Innerste zuerst (Spec 13 §8.1): aufgezogene Zeile, dann Suche oder Regal, dann das Panel.
    BackHandler(enabled = view != PanelView.Brushes) {
        query = ""
        view = PanelView.Brushes
    }
    BackHandler(enabled = revealed != null) { revealed = null }

    /** Öffnet ein Set, auch in einer anderen Bibliothek. */
    fun goTo(setId: String) {
        val set = library.set(setId) ?: return
        if (set.library != library.currentShelf) onChange(library.openShelf(set.library))
        chosenSet = setId
        revealed = null
        view = PanelView.Brushes
    }

    /** Kopiert einen Pinsel in die geöffnete Bibliothek: ins offene Set, sonst ins erste, sonst in ein neues. */
    fun copyHere(brushId: String) {
        var lib = library
        val target = openSet?.takeIf { it != RECENT_SET } ?: lib.setsOf().firstOrNull()?.id
            ?: lib.addSet(setDefault).also { lib = it }.setsOf().first().id
        lib.copyTo(brushId, target)?.let { (next, _) -> onChange(next) }
    }

    /** Beschriftung eines Ziel-Sets: in anderen Bibliotheken mit deren Namen davor. */
    fun targetLabel(set: BrushSet): String =
        if (set.library == library.currentShelf) set.name else "${library.shelf(set.library)?.name.orEmpty()} · ${set.name}"

    /** Ziel-Sets für Verschieben/Kopieren: erst die der geöffneten Bibliothek, dann die anderen. */
    fun targets(except: String?): List<BrushSet> =
        (library.setsOf() + library.shelves.filter { it.id != library.currentShelf }.flatMap { library.setsOf(it.id) })
            .filter { it.id != except }

    Surface(
        modifier = modifier.width(620.dp).heightIn(max = 560.dp).testTag("brush-library"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            when (view) {
                PanelView.Brushes -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { view = PanelView.Shelves }, modifier = Modifier.testTag("brush-shelf-title")) {
                            Text(
                                "${library.shelf(library.currentShelf)?.name.orEmpty()}  ›",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(onClick = { view = PanelView.Search }, modifier = Modifier.testTag("brush-search")) {
                            Text(stringResource(R.string.brushes_search))
                        }
                        // Pinseldateien .atbrush / .atbrushset (Spec 09 §4).
                        TextButton(onClick = onImport, modifier = Modifier.testTag("brush-import")) {
                            Text(stringResource(R.string.brushes_import))
                        }
                    }
                    Row(modifier = Modifier.weight(1f, fill = false)) {
                        // Sets
                        Column(modifier = Modifier.width(190.dp).fillMaxHeight()) {
                            Column(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .nestedScroll(pullToSearch)
                                    .verticalScroll(rememberScrollState())
                                    .testTag("brush-sets"),
                            ) {
                                if (library.recentEntries.isNotEmpty()) {
                                    SetRow(
                                        name = stringResource(R.string.brushes_recent),
                                        open = openSet == RECENT_SET,
                                        tag = "brush-set-$RECENT_SET",
                                        onClick = { chosenSet = RECENT_SET; revealed = null },
                                        onLongClick = {},
                                    )
                                }
                                for (set in shelfSets) {
                                    Box {
                                        SetRow(
                                            name = set.name,
                                            icon = set.displayIcon,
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
                                            MenuItem(R.string.brushes_icon, "brush-set-menu-icon") {
                                                setMenu = null
                                                iconFor = set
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
                        val ids = when (openSet) {
                            null -> emptyList()
                            RECENT_SET -> library.recentEntries
                            else -> library.set(openSet)?.brushIds.orEmpty()
                        }
                        // Nur die sichtbaren Zeilen entstehen, mit ihnen die Vorschauen (Spec 13 §1.5: 3000 Pinsel).
                        val rows = rememberSaveable(openSet, saver = LazyListState.Saver) { LazyListState() }
                        LazyColumn(
                            state = rows,
                            modifier = Modifier
                                .weight(1f)
                                .nestedScroll(pullToSearch)
                                .testTag("brush-rows"),
                        ) {
                            if (ids.isEmpty()) item {
                                Text(
                                    stringResource(R.string.brushes_empty_set),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                            items(ids, key = { it }) { id ->
                                val brush = library.brush(id) ?: return@items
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
                                                library.findSet(id)?.let { goTo(it.id) }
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
                                        MenuItem(R.string.brushes_copy_to, "brush-menu-copy", library.sets.size > 1) {
                                            brushMenu = null
                                            copying = id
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
                                        val partners = library.findSet(id)?.brushIds.orEmpty().filter { library.canCombine(id, it) }
                                        MenuList(partners) { partner ->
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
                                    // Verschieben bewegt den Pinsel, Kopieren lässt das Original stehen (R02 §2.2).
                                    DropdownMenu(expanded = moving == id, onDismissRequest = { moving = null }) {
                                        for (target in targets(library.findSet(id)?.id)) {
                                            DropdownMenuItem(
                                                text = { Text(targetLabel(target)) },
                                                onClick = {
                                                    moving = null
                                                    onChange(library.move(id, target.id))
                                                },
                                                modifier = Modifier.testTag("brush-move-target-${target.id}"),
                                            )
                                        }
                                    }
                                    DropdownMenu(expanded = copying == id, onDismissRequest = { copying = null }) {
                                        for (target in targets(library.findSet(id)?.id)) {
                                            DropdownMenuItem(
                                                text = { Text(targetLabel(target)) },
                                                onClick = {
                                                    copying = null
                                                    library.copyTo(id, target.id)?.let { (next, _) -> onChange(next) }
                                                },
                                                modifier = Modifier.testTag("brush-copy-target-${target.id}"),
                                            )
                                        }
                                    }
                                }
                            }
                            if (!recent && openSet != null) item {
                                TextButton(
                                    onClick = { onNewBrush(openSet) },
                                    modifier = Modifier.testTag("brush-add"),
                                ) { Text(stringResource(R.string.brushes_new_brush)) }
                            }
                        }
                    }
                }

                // Alle Bibliotheken (R02 §2.1).
                PanelView.Shelves -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.brushes_libraries),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 8.dp).weight(1f),
                        )
                        TextButton(onClick = { view = PanelView.Brushes }, modifier = Modifier.testTag("brush-shelves-done")) {
                            Text(stringResource(R.string.brushes_back_to_brushes))
                        }
                    }
                    Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        for (shelf in library.shelves) {
                            val count = library.setsOf(shelf.id).size
                            Box {
                                SetRow(
                                    name = shelf.name,
                                    subtitle = pluralStringResource(R.plurals.brushes_library_sets, count, count),
                                    open = shelf.id == library.currentShelf,
                                    tag = "brush-shelf-${shelf.id}",
                                    onClick = {
                                        if (shelf.id != library.currentShelf) {
                                            onChange(library.openShelf(shelf.id))
                                            chosenSet = library.setsOf(shelf.id).firstOrNull()?.id ?: RECENT_SET
                                        }
                                        view = PanelView.Brushes
                                    },
                                    onLongClick = { shelfMenu = shelf.id },
                                )
                                DropdownMenu(expanded = shelfMenu == shelf.id, onDismissRequest = { shelfMenu = null }) {
                                    MenuItem(R.string.brushes_rename, "brush-shelf-menu-rename") {
                                        shelfMenu = null
                                        naming = Naming.RenameShelf(shelf.id, shelf.name)
                                    }
                                    MenuItem(R.string.brushes_duplicate, "brush-shelf-menu-duplicate") {
                                        shelfMenu = null
                                        library.duplicateShelf(shelf.id)?.let { (next, _) -> onChange(next) }
                                    }
                                    MenuItem(R.string.brushes_delete, "brush-shelf-menu-delete", library.canDeleteShelf(shelf.id)) {
                                        shelfMenu = null
                                        deleting = Deleting.Shelf(shelf.id, shelf.name)
                                    }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { naming = Naming.NewShelf }, modifier = Modifier.testTag("brush-shelf-add")) {
                        Text(stringResource(R.string.brushes_new_library))
                    }
                }

                // Pinselsuche (R02 §2.2): geöffnete Bibliothek, andere Bibliotheken, passende Sets.
                PanelView.Search -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.brushes_search_hint)) },
                            modifier = Modifier.weight(1f).focusRequester(focus).testTag("brush-search-field"),
                        )
                        TextButton(
                            onClick = { query = ""; view = PanelView.Brushes },
                            modifier = Modifier.testTag("brush-search-cancel"),
                        ) { Text(stringResource(R.string.brushes_cancel)) }
                    }
                    val result = remember(library, query) { library.search(query) }
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(top = 8.dp)
                            .testTag("brush-search-results"),
                    ) {
                        if (query.isNotBlank() && result.isEmpty) item {
                            Text(
                                stringResource(R.string.brushes_search_none),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        val hit: @Composable (String, Boolean) -> Unit = { id, here ->
                            library.brush(id)?.let { brush ->
                                Box {
                                    BrushRow(
                                        brush = brush,
                                        preview = preview(brush),
                                        active = id == active,
                                        pinned = false,
                                        revealed = false,
                                        onSwipeLeft = {},
                                        onTap = { onSelect(id) },
                                        onLongClick = { searchMenu = id },
                                    ) {}
                                    DropdownMenu(expanded = searchMenu == id, onDismissRequest = { searchMenu = null }) {
                                        if (!here) {
                                            MenuItem(R.string.brushes_copy_here, "brush-search-copy") {
                                                searchMenu = null
                                                copyHere(id)
                                            }
                                        }
                                        MenuItem(R.string.brushes_go_to_set, "brush-search-goto") {
                                            searchMenu = null
                                            query = ""
                                            library.findSet(id)?.let { goTo(it.id) }
                                        }
                                        MenuItem(R.string.brushes_share, "brush-search-share") {
                                            searchMenu = null
                                            onShareBrush(id)
                                        }
                                    }
                                }
                            }
                        }
                        if (result.here.isNotEmpty()) {
                            item { SectionTitle(stringResource(R.string.brushes_search_here)) }
                            items(result.here) { hit(it, true) }
                        }
                        for ((shelf, hits) in result.elsewhere) {
                            item { SectionTitle(shelf.name) }
                            items(hits) { hit(it, false) }
                        }
                        if (result.sets.isNotEmpty()) {
                            item { SectionTitle(stringResource(R.string.brushes_search_sets)) }
                            items(result.sets) { setId ->
                                val set = library.set(setId) ?: return@items
                                SetRow(
                                    name = targetLabel(set),
                                    icon = set.displayIcon,
                                    open = false,
                                    tag = "brush-search-set-$setId",
                                    onClick = { query = ""; goTo(setId) },
                                    onLongClick = {},
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    naming?.let { current ->
        NameDialog(
            title = stringResource(
                when (current) {
                    Naming.NewSet -> R.string.brushes_new_set_title
                    Naming.NewShelf -> R.string.brushes_new_library_title
                    else -> R.string.brushes_rename
                },
            ),
            initial = when (current) {
                Naming.NewSet -> setDefault
                Naming.NewShelf -> stringResource(R.string.brushes_library_default_name)
                is Naming.RenameSet -> current.name
                is Naming.RenameBrush -> current.name
                is Naming.RenameShelf -> current.name
            },
            onConfirm = { name ->
                val next = when (current) {
                    Naming.NewSet -> library.addSet(name).also { lib -> if (lib !== library) chosenSet = lib.setsOf().first().id }
                    Naming.NewShelf -> library.addShelf(name, setDefault)?.let { (lib, id) ->
                        chosenSet = lib.setsOf(id).first().id
                        view = PanelView.Brushes
                        lib
                    } ?: library
                    is Naming.RenameSet -> library.renameSet(current.id, name)
                    is Naming.RenameBrush -> library.rename(current.id, name)
                    is Naming.RenameShelf -> library.renameShelf(current.id, name)
                }
                if (next !== library) onChange(next)
                naming = null
            },
            onDismiss = { naming = null },
        )
    }
    iconFor?.let { set ->
        IconDialog(
            initial = set.icon.orEmpty(),
            onConfirm = { icon ->
                val next = library.setIcon(set.id, icon)
                if (next !== library) onChange(next)
                iconFor = null
            },
            onDismiss = { iconFor = null },
        )
    }
    deleting?.let { current ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(
                    stringResource(
                        when (current) {
                            is Deleting.Set -> R.string.brushes_delete_set_title
                            is Deleting.Brush -> R.string.brushes_delete_brush_title
                            is Deleting.Shelf -> R.string.brushes_delete_library_title
                        },
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        when (current) {
                            is Deleting.Set -> R.string.brushes_delete_set_text
                            is Deleting.Brush -> R.string.brushes_delete_brush_text
                            is Deleting.Shelf -> R.string.brushes_delete_library_text
                        },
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
                                is Deleting.Shelf -> library.deleteShelf(current.id)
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

/**
 * Öffnet die Suche, wenn eine Liste an ihrem Anfang weiter nach unten gezogen wird (R02 §2.2: „nach unten ziehen").
 * Zählt nur, was die Liste selbst nicht mehr scrollen konnte.
 */
private class PullToSearch(private val threshold: Float, private val onPull: () -> Unit) : NestedScrollConnection {
    private var pulled = 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f) {
            pulled += available.y
            if (pulled >= threshold) {
                pulled = 0f
                onPull()
            }
        } else if (consumed.y != 0f || available.y < 0f) {
            pulled = 0f
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        pulled = 0f
        return Velocity.Zero
    }
}

private sealed interface Naming {
    data object NewSet : Naming
    data object NewShelf : Naming
    data class RenameSet(val id: String, val name: String) : Naming
    data class RenameBrush(val id: String, val name: String) : Naming
    data class RenameShelf(val id: String, val name: String) : Naming
}

private sealed interface Deleting {
    val id: String
    val name: String

    data class Brush(override val id: String, override val name: String) : Deleting
    data class Set(override val id: String, override val name: String) : Deleting
    data class Shelf(override val id: String, override val name: String) : Deleting
}

/** Einträge eines Menüs; viele in einer Liste fester Größe, damit nur die sichtbaren entstehen. */
@Composable
private fun MenuList(ids: List<String>, item: @Composable (String) -> Unit) {
    if (ids.size <= MENU_LIMIT) {
        for (id in ids) item(id)
    } else {
        LazyColumn(modifier = Modifier.size(width = 280.dp, height = 400.dp)) { items(ids) { item(it) } }
    }
}

private const val MENU_LIMIT = 40

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SetRow(
    name: String,
    open: Boolean,
    tag: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    icon: String? = null,
    subtitle: String? = null,
) {
    val background = if (open) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (subtitle != null) 56.dp else 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .semantics { selected = open }
            .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Text(icon, maxLines = 1)
        Column {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Set-Symbol (R02 §2.2): ein Emoji oder kurzes Zeichen; leer = wieder das erste Emoji im Namen. */
@Composable
private fun IconDialog(initial: String, onConfirm: (String?) -> Unit, onDismiss: () -> Unit) {
    var icon by remember { mutableStateOf(initial) }
    val valid = icon.isBlank() || BrushIcons.clean(icon) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.brushes_icon_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = icon,
                    onValueChange = { icon = it },
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.testTag("brush-icon-field"),
                )
                Text(
                    stringResource(R.string.brushes_icon_hint),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(icon.takeIf { it.isNotBlank() }) },
                enabled = valid,
                modifier = Modifier.testTag("brush-icon-confirm"),
            ) { Text(stringResource(R.string.brushes_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.brushes_cancel)) } },
    )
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
