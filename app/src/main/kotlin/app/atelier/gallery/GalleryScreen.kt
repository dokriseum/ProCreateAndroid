package app.atelier.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo

/** Was die Galerie mit den Leinwänden tun kann. */
interface GalleryActions {
    fun open(id: DocumentId)
    fun create(width: Int, height: Int, dpi: Int)
    fun rename(id: DocumentId, name: String)
    fun duplicate(id: DocumentId)
    fun delete(id: DocumentId)
    /** Bild aus einer Datei (SAF) bzw. aus der Fotoauswahl als neue Leinwand (Spec 01 §5). */
    fun importFile() {}
    fun importPhoto() {}
}

private val SwipeThreshold = 48.dp

/**
 * Galerie (Spec 01): Raster der Leinwände mit Vorschaubild, Name und Pixelmaßen, zuletzt geänderte zuerst.
 *
 * - Vorschaubild antippen öffnet, Name antippen benennt um.
 * - Wischen nach links zeigt Duplizieren · Löschen (mit Rückfrage).
 * - „+" zeigt die Vorlagen und „Eigene Leinwand".
 *
 * Stacks, Auswahlmodus, Umsortieren, Import, Teilen und die Vollbild-Vorschau folgen mit späteren Paketen.
 */
@Composable
fun GalleryScreen(
    canvases: List<CanvasInfo>,
    thumbnail: (CanvasInfo) -> ImageBitmap?,
    templates: List<CanvasTemplate>,
    actions: GalleryActions,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<CanvasInfo?>(null) }
    var deleting by remember { mutableStateOf<CanvasInfo?>(null) }
    var revealed by remember { mutableStateOf<DocumentId?>(null) }
    val untitled = stringResource(R.string.gallery_untitled)

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("gallery")) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.gallery_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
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
        if (canvases.isEmpty()) {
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
                items(canvases, key = { it.id.value }) { info ->
                    CanvasTile(
                        info = info,
                        name = info.name.ifBlank { untitled },
                        thumbnail = thumbnail(info),
                        revealed = revealed == info.id,
                        onReveal = { revealed = if (it) info.id else null },
                        onOpen = {
                            revealed = null
                            actions.open(info.id)
                        },
                        onRename = { renaming = info },
                        onDuplicate = {
                            revealed = null
                            actions.duplicate(info.id)
                        },
                        onDelete = {
                            revealed = null
                            deleting = info
                        },
                    )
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
    deleting?.let { info ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.gallery_delete_title)) },
            text = { Text(stringResource(R.string.gallery_delete_text, info.name.ifBlank { untitled })) },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.delete(info.id)
                        deleting = null
                    },
                    modifier = Modifier.testTag("gallery-delete-confirm"),
                ) { Text(stringResource(R.string.gallery_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.gallery_cancel)) } },
        )
    }
    if (customOpen) {
        CustomCanvasDialog(
            onCreate = { w, h, dpi ->
                customOpen = false
                actions.create(w, h, dpi)
            },
            onDismiss = { customOpen = false },
        )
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
    },
)

@Composable
private fun CanvasTile(
    info: CanvasInfo,
    name: String,
    thumbnail: ImageBitmap?,
    revealed: Boolean,
    onReveal: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val swipePx = with(LocalDensity.current) { SwipeThreshold.toPx() }
    var swipe by remember { mutableFloatStateOf(0f) }
    Column(modifier = Modifier.testTag("gallery-tile-${info.id.value}")) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.2f)
                .graphicsLayer { translationX = swipe }
                .pointerInput(info.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (swipe < -swipePx) onReveal(true) else if (swipe > swipePx) onReveal(false)
                            swipe = 0f
                        },
                        onDragCancel = { swipe = 0f },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            swipe = (swipe + amount).coerceIn(-swipePx * 2, swipePx * 2)
                        },
                    )
                }
                .clickable(role = Role.Button, onClick = onOpen)
                .testTag("gallery-open-${info.id.value}"),
            contentAlignment = Alignment.Center,
        ) {
            val ratio = if (info.width > 0 && info.height > 0) info.width.toFloat() / info.height else 1f
            Surface(
                modifier = Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1.2f),
                shape = RoundedCornerShape(4.dp),
                shadowElevation = 4.dp,
            ) {
                Checkerboard()
                if (thumbnail != null) {
                    Image(thumbnail, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
            }
            if (revealed) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                ) {
                    TextButton(onClick = onDuplicate, modifier = Modifier.testTag("gallery-duplicate-${info.id.value}")) {
                        Text(stringResource(R.string.gallery_duplicate))
                    }
                    TextButton(onClick = onDelete, modifier = Modifier.testTag("gallery-delete-${info.id.value}")) {
                        Text(stringResource(R.string.gallery_delete), color = MaterialTheme.colorScheme.error)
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
            modifier = Modifier.fillMaxWidth().clickable(onClick = onRename).testTag("gallery-name-${info.id.value}"),
        )
        Text(
            stringResource(R.string.gallery_size, info.width, info.height),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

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

/** „Eigene Leinwand" (Spec 01 §2): Breite, Höhe, Einheit und DPI, Pixelmaße live. */
@Composable
private fun CustomCanvasDialog(onCreate: (Int, Int, Int) -> Unit, onDismiss: () -> Unit) {
    var unit by remember { mutableStateOf(SizeUnit.Px) }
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                onClick = { onCreate(width!!, height!!, dpi!!) },
                enabled = valid,
                modifier = Modifier.testTag("gallery-custom-create"),
            ) { Text(stringResource(R.string.gallery_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gallery_cancel)) } },
    )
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
