package app.atelier.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import app.atelier.canvas.ColorDrag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.atelier.R
import app.atelier.core.io.palette.Palette
import app.atelier.core.io.palette.PaletteColor
import app.atelier.core.io.palette.PaletteFormat
import app.atelier.core.io.palette.PaletteLibrary
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Was das Paletten-Tab außerhalb des Panels braucht (Dateiauswahl, Fotos, Kamera, Teilen). */
interface PaletteActions {
    fun importFile()
    fun fromPhoto()
    fun fromCamera()
    fun share(palette: Palette, format: PaletteFormat)
}

// --- Harmonie (Spec 05 §1.3) ---

private const val HARMONY_PIXELS = 192

/** Farbton (Winkel) × Sättigung (Abstand) bei einer Helligkeit, außen durchsichtig. */
private fun harmonyImage(brightness: Float): ImageBitmap {
    val pixels = IntArray(HARMONY_PIXELS * HARMONY_PIXELS)
    val half = HARMONY_PIXELS / 2f
    for (py in 0 until HARMONY_PIXELS) {
        for (px in 0 until HARMONY_PIXELS) {
            val x = (px + 0.5f - half) / half
            val y = (py + 0.5f - half) / half
            val r = hypot(x, y)
            val edge = ((1f - r) * half + 0.5f).coerceIn(0f, 1f)
            if (edge <= 0f) continue
            val hue = Math.toDegrees(kotlin.math.atan2(y, x).toDouble()).toFloat()
            val alpha = (edge * 255f).roundToInt()
            pixels[py * HARMONY_PIXELS + px] = (hsbToArgb(hue, r.coerceAtMost(1f), brightness) and 0xFFFFFF) or (alpha shl 24)
        }
    }
    val bitmap = createBitmap(HARMONY_PIXELS, HARMONY_PIXELS)
    bitmap.setPixels(pixels, 0, HARMONY_PIXELS, 0, 0, HARMONY_PIXELS, HARMONY_PIXELS)
    return bitmap.asImageBitmap()
}

private fun harmonyLabel(mode: HarmonyMode) = when (mode) {
    HarmonyMode.Complementary -> R.string.color_harmony_complementary
    HarmonyMode.SplitComplementary -> R.string.color_harmony_split
    HarmonyMode.Analogous -> R.string.color_harmony_analogous
    HarmonyMode.Triadic -> R.string.color_harmony_triadic
    HarmonyMode.Tetradic -> R.string.color_harmony_tetradic
}

/**
 * Harmonie: Modus wählen, auf der Scheibe die Grundfarbe ziehen (Farbton = Winkel, Sättigung = Abstand), die
 * Harmoniepunkte folgen; Tippen auf einen Harmoniepunkt übernimmt ihn als aktuelle Farbe. Darunter die Helligkeit.
 */
@Composable
internal fun HarmonyPicker(color: Hsb, adjust: (Hsb) -> Unit, endAdjust: () -> Unit, pick: (Hsb) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(HarmonyMode.Complementary) }
    var menu by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(color)
    val currentMode by rememberUpdatedState(mode)
    val image = remember((color.b * 100).roundToInt()) { harmonyImage(color.b) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            TextButton(onClick = { menu = true }, modifier = Modifier.testTag("color-harmony-mode")) {
                Text(stringResource(harmonyLabel(mode)) + "  ▾")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                for (m in HarmonyMode.entries) {
                    DropdownMenuItem(
                        text = { Text(stringResource(harmonyLabel(m))) },
                        onClick = {
                            mode = m
                            menu = false
                        },
                        modifier = Modifier.testTag("color-harmony-${m.name}"),
                    )
                }
            }
        }
        val description = stringResource(R.string.color_harmony_disc)
        Canvas(
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .align(Alignment.CenterHorizontally)
                .aspectRatio(1f)
                .semantics { contentDescription = description }
                .testTag("color-harmony-disc")
                .pointerInput(Unit) {
                    var picked = false
                    fun local(p: Offset): Pair<Float, Float> {
                        val r = size.width / 2f
                        return (p.x - r) / r to (p.y - r) / r
                    }
                    fun harmonyAt(p: Offset): Hsb? {
                        val (x, y) = local(p)
                        val grab = 22.dp.toPx() / (size.width / 2f)
                        return currentMode.colors(latest).firstOrNull {
                            val (hx, hy) = HarmonyMapping.position(it)
                            hypot(hx - x, hy - y) < grab
                        }
                    }
                    colorGestures(
                        onPress = { p ->
                            val hit = harmonyAt(p)
                            picked = hit != null
                            if (hit != null) {
                                pick(hit)
                            } else {
                                val (x, y) = local(p)
                                adjust(HarmonyMapping.color(x, y, latest))
                            }
                        },
                        onMove = { p ->
                            if (!picked) {
                                val (x, y) = local(p)
                                adjust(HarmonyMapping.color(x, y, latest))
                            }
                        },
                        onRelease = endAdjust,
                    )
                },
        ) {
            val r = size.width / 2f
            drawImage(image, dstOffset = IntOffset(0, 0), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            fun at(c: Hsb): Offset {
                val (x, y) = HarmonyMapping.position(c)
                return Offset(r + x * r, r + y * r)
            }
            val base = at(color)
            for (h in mode.colors(color)) {
                val p = at(h)
                drawLine(Color.White.copy(alpha = 0.7f), base, p, strokeWidth = 2.dp.toPx())
                reticle(p, 10.dp.toPx(), Color(h.argb))
            }
            reticle(base, 14.dp.toPx(), Color(color.argb))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.color_brightness), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(22.dp))
            Slider(
                value = color.b,
                onValueChange = { adjust(latest.withBrightness(it)) },
                onValueChangeFinished = endAdjust,
                modifier = Modifier.weight(1f).testTag("color-harmony-b"),
            )
        }
    }
}

// --- Paletten (Spec 05 §1.5) ---

/**
 * Automatischer Farbname: Grundton plus Zusatz (dunkel, hell, gedeckt), für die Kartenansicht der Paletten und die
 * Farbbeschreibung (R01 §3). Liefert die Texte als Ressourcen: Grundton und Zusatz (null ohne).
 */
object ColorNaming {
    fun of(argb: Int): Pair<Int, Int?> {
        val c = Hsb.of(argb)
        val gray = c.s < 0.12f || c.b < 0.08f
        val base = when {
            c.b < 0.08f -> R.string.color_name_black
            gray && c.b > 0.94f -> R.string.color_name_white
            gray -> R.string.color_name_gray
            (c.h < 45f || c.h >= 345f) && c.h >= 15f && c.b < 0.65f -> R.string.color_name_brown
            c.h < 15f || c.h >= 345f -> R.string.color_name_red
            c.h < 40f -> R.string.color_name_orange
            c.h < 65f -> R.string.color_name_yellow
            c.h < 90f -> R.string.color_name_lime
            c.h < 150f -> R.string.color_name_green
            c.h < 180f -> R.string.color_name_turquoise
            c.h < 200f -> R.string.color_name_cyan
            c.h < 250f -> R.string.color_name_blue
            c.h < 290f -> R.string.color_name_violet
            c.h < 330f -> R.string.color_name_magenta
            else -> R.string.color_name_pink
        }
        val modifier = when {
            c.b < 0.08f || (gray && c.b > 0.94f) -> null
            c.b < 0.4f -> R.string.color_name_dark
            c.b > 0.75f && c.s < 0.45f -> R.string.color_name_light
            !gray && c.s < 0.4f -> R.string.color_name_muted
            else -> null
        }
        return base to modifier
    }

    /** Fertiger Name, z. B. „Blau, dunkel"; [text] liest Ressourcen, [format] setzt „%1$s, %2$s" zusammen. */
    fun describe(argb: Int, text: (Int) -> String, format: (String, String) -> String): String {
        val (base, modifier) = of(argb)
        return if (modifier == null) text(base) else format(text(base), text(modifier))
    }
}

@Composable
internal fun colorName(argb: Int): String {
    val (base, modifier) = ColorNaming.of(argb)
    val name = stringResource(base)
    return if (modifier == null) name else stringResource(R.string.color_name_format, name, stringResource(modifier))
}

/**
 * Felder einer Palette: kompakt [Palette.ROW] je Zeile oder als Karten (3 je Zeile, mit Namen). Tippen auf ein Feld
 * wählt die Farbe, Tippen auf ein leeres Feld speichert die aktuelle Farbe dort, Halten öffnet Ersetzen/Löschen.
 * Mit [onSwatchDrag] lässt sich ein Feld seitlich herausziehen (SwatchDrop, R03 §1.6): Farbe und Zug in Root-Punkten.
 */
@Composable
internal fun PaletteGrid(
    palette: Palette,
    cards: Boolean,
    current: Hsb,
    onPick: (Int) -> Unit,
    onChange: (Palette) -> Unit,
    tag: String,
    onSwatchDrag: ((Int, ColorDrag) -> Unit)? = null,
) {
    val latestDrag by rememberUpdatedState(onSwatchDrag)
    val latestPalette by rememberUpdatedState(palette)
    val latestColor by rememberUpdatedState(current)
    var menuIndex by remember { mutableIntStateOf(-1) }
    val slots = palette.slots
    val columns = if (cards) 3 else Palette.ROW
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.testTag(tag)) {
        for (row in slots.indices step columns) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (i in row until row + columns) {
                    val slot = slots.getOrNull(i)
                    Box(modifier = Modifier.weight(1f)) {
                        var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
                        val cell = Modifier
                            .fillMaxWidth()
                            .then(if (cards) Modifier.height(30.dp) else Modifier.aspectRatio(1f))
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (slot != null) Color(slot.argb) else Color.Transparent)
                            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = if (slot != null) 0.25f else 0.15f), RoundedCornerShape(4.dp))
                            .onGloballyPositioned { coordinates = it }
                            .pointerInput(i, onSwatchDrag != null) {
                                swatchGestures(
                                    draggable = { latestPalette.slots.getOrNull(i) != null },
                                    onTap = {
                                        val color = latestPalette.slots.getOrNull(i)
                                        if (color != null) {
                                            onPick(color.argb)
                                        } else {
                                            onChange(latestPalette.withSlot(i, PaletteColor.of(latestColor.argb)))
                                        }
                                    },
                                    onHold = { if (latestPalette.slots.getOrNull(i) != null) menuIndex = i },
                                    onDrag = if (onSwatchDrag == null) {
                                        null
                                    } else {
                                        { event ->
                                            val argb = latestPalette.slots.getOrNull(i)?.argb
                                            if (argb != null || event !is ColorDrag.Start) latestDrag?.invoke(argb ?: 0, event)
                                        }
                                    },
                                    toRoot = { p -> coordinates?.localToRoot(p) ?: p },
                                )
                            }
                            .testTag("$tag-cell-$i")
                        if (i < slots.size) {
                            Column {
                                Box(cell)
                                if (cards) {
                                    Text(
                                        slot?.let { it.name ?: colorName(it.argb) } ?: "",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        DropdownMenu(expanded = menuIndex == i, onDismissRequest = { menuIndex = -1 }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.palette_replace)) },
                                onClick = {
                                    menuIndex = -1
                                    onChange(latestPalette.withSlot(i, PaletteColor.of(latestColor.argb)))
                                },
                                modifier = Modifier.testTag("palette-replace"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.palette_delete_swatch)) },
                                onClick = {
                                    menuIndex = -1
                                    onChange(latestPalette.withSlot(i, null))
                                },
                                modifier = Modifier.testTag("palette-delete-swatch"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Paletten-Tab: Ansicht kompakt/Karten, neue Palette (leer, aus Datei, aus Foto, aus Kamera) und die Liste aller
 * Paletten mit Menü (Standard, Umbenennen, Duplizieren, Teilen in jedem Format, Löschen).
 */
@Composable
internal fun PalettesTab(
    library: PaletteLibrary,
    onChange: (PaletteLibrary) -> Unit,
    current: Hsb,
    onPick: (Int) -> Unit,
    actions: PaletteActions?,
    onSwatchDrag: ((Int, ColorDrag) -> Unit)? = null,
) {
    var cards by rememberSaveable { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Palette?>(null) }
    val latest by rememberUpdatedState(library)
    val newName = stringResource(R.string.palette_new_name)
    val copySuffix = stringResource(R.string.palette_copy_suffix)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !cards, onClick = { cards = false }, label = { Text(stringResource(R.string.palette_compact)) }, modifier = Modifier.testTag("palette-view-compact"))
            FilterChip(selected = cards, onClick = { cards = true }, label = { Text(stringResource(R.string.palette_cards)) }, modifier = Modifier.testTag("palette-view-cards"))
            Spacer(Modifier.weight(1f))
            Box {
                TextButton(onClick = { addMenu = true }, modifier = Modifier.testTag("palette-add")) { Text("+") }
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.palette_new_empty)) },
                        onClick = {
                            addMenu = false
                            onChange(latest.add(Palette.create(newName)))
                        },
                        modifier = Modifier.testTag("palette-new-empty"),
                    )
                    if (actions != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.palette_new_file)) }, onClick = {
                            addMenu = false
                            actions.importFile()
                        }, modifier = Modifier.testTag("palette-new-file"))
                        DropdownMenuItem(text = { Text(stringResource(R.string.palette_new_photo)) }, onClick = {
                            addMenu = false
                            actions.fromPhoto()
                        }, modifier = Modifier.testTag("palette-new-photo"))
                        DropdownMenuItem(text = { Text(stringResource(R.string.palette_new_camera)) }, onClick = {
                            addMenu = false
                            actions.fromCamera()
                        }, modifier = Modifier.testTag("palette-new-camera"))
                    }
                }
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()).testTag("palette-list"),
        ) {
            library.palettes.forEachIndexed { index, palette ->
                if (index > 0) HorizontalDivider()
                PaletteHeader(
                    palette = palette,
                    isDefault = palette.id == library.default?.id,
                    index = index,
                    actions = actions,
                    onDefault = { onChange(latest.setDefault(palette.id)) },
                    onRename = { renaming = palette },
                    onDuplicate = { onChange(latest.duplicate(palette.id, palette.name + copySuffix)) },
                    onDelete = { onChange(latest.remove(palette.id)) },
                )
                PaletteGrid(palette, cards, current, onPick, { onChange(latest.update(it)) }, "palette-$index", onSwatchDrag)
            }
        }
    }
    renaming?.let { palette ->
        var text by remember(palette.id) { mutableStateOf(palette.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.palette_rename)) },
            text = {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.testTag("palette-rename-field"))
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = null
                    if (text.isNotBlank()) onChange(latest.update(palette.copy(name = text.trim())))
                }, modifier = Modifier.testTag("palette-rename-ok")) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun PaletteHeader(
    palette: Palette,
    isDefault: Boolean,
    index: Int,
    actions: PaletteActions?,
    onDefault: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            palette.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (isDefault) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (isDefault) {
            Text(
                stringResource(R.string.palette_default),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp).testTag("palette-$index-default"),
            )
        }
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(onClick = { menu = true }, modifier = Modifier.testTag("palette-$index-menu")) { Text("…") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (!isDefault) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.palette_set_default)) }, onClick = {
                        menu = false
                        onDefault()
                    }, modifier = Modifier.testTag("palette-set-default"))
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.palette_rename)) }, onClick = {
                    menu = false
                    onRename()
                }, modifier = Modifier.testTag("palette-rename"))
                DropdownMenuItem(text = { Text(stringResource(R.string.palette_duplicate)) }, onClick = {
                    menu = false
                    onDuplicate()
                }, modifier = Modifier.testTag("palette-duplicate"))
                if (actions != null) {
                    for (format in PaletteFormat.entries) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.palette_share, format.extension)) },
                            onClick = {
                                menu = false
                                actions.share(palette, format)
                            },
                            modifier = Modifier.testTag("palette-share-${format.extension}"),
                        )
                    }
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.palette_delete)) }, onClick = {
                    menu = false
                    onDelete()
                }, modifier = Modifier.testTag("palette-delete"))
            }
        }
    }
}
