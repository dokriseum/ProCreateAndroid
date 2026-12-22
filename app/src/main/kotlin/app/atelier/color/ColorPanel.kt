package app.atelier.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.TextButton
import app.atelier.canvas.ColorDrag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.atelier.R
import app.atelier.core.io.palette.PaletteLibrary
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Ansichten des Farbpanels (Spec 05 §1). */
enum class ColorTab { Disc, Classic, Harmony, Values, Palettes }

/** Breite des Farbtonrings als Anteil des Radius; Abstand der Innenscheibe in Ringbreiten. */
private const val RING_RATIO = 0.16f
private const val DISC_GAP = 1.4f

/**
 * Ein Finger auf Scheibe oder Quadrat: Aufsetzen wählt sofort, Ziehen ändert weiter, Loslassen beendet den Zug.
 * Zweites Aufsetzen kurz nach dem ersten an fast derselben Stelle = Doppeltipp (rastet ein, statt zu wählen).
 */
internal suspend fun PointerInputScope.colorGestures(
    onPress: (Offset) -> Unit,
    onMove: (Offset) -> Unit,
    onRelease: () -> Unit,
    onDoubleTap: (() -> Unit)? = null,
) {
    var lastUp = 0L
    var lastUpAt = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val double = onDoubleTap != null && down.uptimeMillis - lastUp < viewConfiguration.doubleTapTimeoutMillis &&
            (down.position - lastUpAt).getDistance() < viewConfiguration.touchSlop * 2
        if (!double) onPress(down.position)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                lastUp = change.uptimeMillis
                lastUpAt = change.position
                break
            }
            if (change.positionChanged()) {
                change.consume()
                if (!double) onMove(change.position)
            }
        }
        if (double) onDoubleTap?.invoke()
        onRelease()
    }
}

/** So weit muss der Griff gezogen werden, damit das Panel zum Farb-Begleiter wird. */
private val DETACH_DISTANCE = 64.dp

/** Pixelgröße des Scheibenbilds (wird pro Farbton neu gerechnet). */
private const val DISC_PIXELS = 192

/**
 * Farbpanel (Spec 05 §1, R03 §1.1): oben Primär- und Sekundärfarbe (Tipp auf die sekundäre tauscht) und der Verlauf
 * der zuletzt benutzten Farben, darunter die Ansichten Scheibe, Klassisch, Harmonie, Werte und Paletten (nur mit
 * [palettes]); unter den ersten vier steht die Standardpalette kompakt. Jede Änderung geht als neuer [ColorState] an
 * [onChange]; ein Zug auf Scheibe oder Slider zählt als eine Änderung der vorigen Farbe.
 *
 * Farb-Begleiter (R03 §1.1): mit [onDetach] trägt das Panel oben einen grauen Griff; weit genug weggezogen meldet es
 * die Root-Lage seiner oberen linken Ecke. [floating] ist die verkleinerte, frei schwebende Fassung: Titelleiste
 * ziehen verschiebt ([onMoveBy]), „×" schließt ([onClose]). Mit [onSwatchDrag] lassen sich Palettenfelder auf die
 * Leinwand ziehen (SwatchDrop).
 */
@Composable
fun ColorPanel(
    colors: ColorState,
    onChange: (ColorState) -> Unit,
    modifier: Modifier = Modifier,
    palettes: PaletteLibrary? = null,
    onPalettesChange: (PaletteLibrary) -> Unit = {},
    paletteActions: PaletteActions? = null,
    onSwatchDrag: ((Int, ColorDrag) -> Unit)? = null,
    floating: Boolean = false,
    onDetach: ((Offset) -> Unit)? = null,
    onMoveBy: (Offset) -> Unit = {},
    onClose: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(ColorTab.Disc) }
    val current by rememberUpdatedState(colors)
    // Farbe zu Beginn eines Zugs: wird am Ende die „vorige".
    var dragStart by remember { mutableStateOf<Hsb?>(null) }
    val adjust: (Hsb) -> Unit = { color ->
        val start = dragStart ?: current.primary.also { dragStart = it }
        onChange(current.adjust(color, start))
    }
    val endAdjust: () -> Unit = { dragStart = null }
    val pick: (Hsb) -> Unit = { onChange(current.pick(it)) }

    // Griff gezogen: das Panel folgt, bis es losgelassen wird.
    var pull by remember { mutableStateOf(Offset.Zero) }
    var panelCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val detachPx = with(LocalDensity.current) { DETACH_DISTANCE.toPx() }
    val latestDetach by rememberUpdatedState(onDetach)
    val latestMove by rememberUpdatedState(onMoveBy)
    Surface(
        modifier = modifier
            .width(if (floating) 320.dp else 380.dp)
            .graphicsLayer {
                translationX = pull.x
                translationY = pull.y
            }
            .onGloballyPositioned { panelCoordinates = it }
            .testTag(if (floating) "color-companion" else "color-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = if (floating) 8.dp else 4.dp,
    ) {
        // Fällt das Panel höher aus als der Platz (kleine Bildschirme), lässt es sich rollen.
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(if (floating) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (floating) 6.dp else 10.dp),
        ) {
            if (onDetach != null && !floating) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = {
                                    val origin = panelCoordinates?.positionInRoot()
                                    if (origin != null && pull.getDistance() >= detachPx) latestDetach?.invoke(origin)
                                    pull = Offset.Zero
                                },
                                onDragCancel = { pull = Offset.Zero },
                                onDrag = { change, amount ->
                                    change.consume()
                                    pull += amount
                                },
                            )
                        }
                        .testTag("color-grip"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(44.dp, 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.color_title),
                    style = if (floating) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (floating) {
                                Modifier
                                    .pointerInput(Unit) {
                                        detectDragGestures { change, amount ->
                                            change.consume()
                                            latestMove(amount)
                                        }
                                    }
                                    .testTag("color-companion-title")
                            } else {
                                Modifier
                            },
                        ),
                )
                Swatch(colors.primary.argb, stringResource(R.string.color_primary), Modifier.size(48.dp, 30.dp).testTag("color-primary"))
                Spacer(Modifier.width(6.dp))
                Swatch(
                    colors.secondary.argb, stringResource(R.string.color_secondary),
                    Modifier.size(48.dp, 30.dp).testTag("color-secondary"),
                    onClick = { onChange(current.swapSecondary()) },
                )
                if (floating) {
                    TextButton(onClick = onClose, modifier = Modifier.testTag("color-companion-close")) {
                        Text("×", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            History(colors.history, onPick = { pick(Hsb.of(it, current.primary.h)) })
            val tabs = ColorTab.entries.filter { it != ColorTab.Palettes || palettes != null }
            val shown = if (tab in tabs) tab else ColorTab.Disc
            ScrollableTabRow(selectedTabIndex = tabs.indexOf(shown), edgePadding = 0.dp) {
                tabs.forEach { t ->
                    Tab(
                        selected = shown == t,
                        onClick = { tab = t },
                        text = {
                            Text(
                                stringResource(
                                    when (t) {
                                        ColorTab.Disc -> R.string.color_tab_disc
                                        ColorTab.Classic -> R.string.color_tab_classic
                                        ColorTab.Harmony -> R.string.color_tab_harmony
                                        ColorTab.Values -> R.string.color_tab_values
                                        ColorTab.Palettes -> R.string.color_tab_palettes
                                    },
                                ),
                            )
                        },
                        modifier = Modifier.testTag("color-tab-${t.name.lowercase()}"),
                    )
                }
            }
            val pickArgb: (Int) -> Unit = { pick(Hsb.of(it, current.primary.h)) }
            when (shown) {
                ColorTab.Disc -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ColorDisc(colors.primary, adjust, endAdjust, pick)
                }
                ColorTab.Classic -> ClassicPicker(colors.primary, adjust, endAdjust)
                ColorTab.Harmony -> HarmonyPicker(colors.primary, adjust, endAdjust, pick)
                ColorTab.Values -> ValuePicker(colors.primary, adjust, endAdjust, pick)
                ColorTab.Palettes -> if (palettes != null) {
                    PalettesTab(palettes, onPalettesChange, colors.primary, pickArgb, paletteActions, onSwatchDrag)
                }
            }
            // Standardpalette kompakt unter den Farbansichten.
            val default = palettes?.default
            if (shown != ColorTab.Palettes && palettes != null && default != null) {
                // Drei Zeilen sichtbar, weitere durch Rollen.
                Box(Modifier.heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                    PaletteGrid(default, cards = false, current = colors.primary, onPick = pickArgb, onChange = { onPalettesChange(palettes.update(it)) }, tag = "palette-default", onSwatchDrag = onSwatchDrag)
                }
            }
        }
    }
}

@Composable
private fun Swatch(argb: Int, description: String, modifier: Modifier, onClick: (() -> Unit)? = null) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(argb))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .semantics { contentDescription = description }
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
    )
}

/** Verlauf: bis zu zehn Felder, neueste links; leere Felder als Umriss. */
@Composable
private fun History(history: List<Int>, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("color-history")) {
        for (i in 0 until ColorState.HISTORY_SIZE) {
            val argb = history.getOrNull(i)
            val description = argb?.let { stringResource(R.string.color_history_item, i + 1, "#%06X".format(java.util.Locale.ROOT, it and 0xFFFFFF)) }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (argb != null) Color(argb) else Color.Transparent)
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), CircleShape)
                    .then(
                        if (argb != null) {
                            Modifier.semantics { contentDescription = description.orEmpty() }
                                .clickable(role = Role.Button) { onPick(argb) }
                                .testTag("color-history-$i")
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

/** Sättigung × Helligkeit für einen Farbton als Bild der Innenscheibe (elliptische Abbildung, außen durchsichtig). */
private fun discImage(hue: Float): ImageBitmap {
    val pixels = IntArray(DISC_PIXELS * DISC_PIXELS)
    val half = DISC_PIXELS / 2f
    for (py in 0 until DISC_PIXELS) {
        for (px in 0 until DISC_PIXELS) {
            val x = (px + 0.5f - half) / half
            val y = (half - py - 0.5f) / half
            // Rand weich ausblenden (ein Pixel), sonst ist die Scheibe treppig.
            val edge = ((1f - hypot(x, y)) * half + 0.5f).coerceIn(0f, 1f)
            if (edge <= 0f) continue
            val (s, b) = DiscMapping.saturationBrightness(x, y)
            val alpha = (edge * 255f).roundToInt()
            pixels[py * DISC_PIXELS + px] = (hsbToArgb(hue, s, b) and 0xFFFFFF) or (alpha shl 24)
        }
    }
    val bitmap = createBitmap(DISC_PIXELS, DISC_PIXELS)
    bitmap.setPixels(pixels, 0, DISC_PIXELS, 0, 0, DISC_PIXELS, DISC_PIXELS)
    return bitmap.asImageBitmap()
}

private val HueColors = (0..12).map { Color(hsbToArgb(it * 30f, 1f, 1f)) }

/**
 * Scheibe (Spec 05 §1.1): außen der Farbtonring, innen Sättigung (links → rechts) und Helligkeit (unten → oben).
 * Tippen und Ziehen wählen, Doppeltipp rastet auf den nächsten Hauptwert (Farbton auf 30°, Sättigung und
 * Helligkeit auf 0, ½, 1). Pinch-Zoom in die Scheibe folgt.
 */
@Composable
private fun ColorDisc(color: Hsb, adjust: (Hsb) -> Unit, endAdjust: () -> Unit, pick: (Hsb) -> Unit) {
    val image = remember(color.h) { discImage(color.h) }
    val latest by rememberUpdatedState(color)
    val description = stringResource(R.string.color_disc)
    Box(
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .aspectRatio(1f)
            .semantics {
                contentDescription = description
                stateDescription = latest.hex
            }
            .testTag("color-disc"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .pointerInput(Unit) {
                    var onRing = false
                    fun apply(p: Offset, start: Boolean): Hsb {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val outer = size.width / 2f
                        val ringWidth = outer * RING_RATIO
                        val discRadius = outer - ringWidth * DISC_GAP
                        val dx = p.x - c.x
                        val dy = p.y - c.y
                        if (start) onRing = hypot(dx, dy) >= (outer - ringWidth + discRadius) / 2f
                        return if (onRing) {
                            latest.withHue(Math.toDegrees(atan2(dy, dx).toDouble()).toFloat())
                        } else {
                            val (s, b) = DiscMapping.saturationBrightness(dx / discRadius, -dy / discRadius)
                            latest.copy(s = s, b = b)
                        }
                    }
                    colorGestures(
                        onPress = { adjust(apply(it, true)) },
                        onMove = { adjust(apply(it, false)) },
                        onRelease = endAdjust,
                        onDoubleTap = { pick(if (onRing) snapHue(latest) else snapSaturationBrightness(latest)) },
                    )
                },
        ) {
            val c = center
            val outer = size.width / 2f
            val ringWidth = outer * RING_RATIO
            val ringRadius = outer - ringWidth / 2f
            drawCircle(Brush.sweepGradient(HueColors, c), ringRadius, c, style = Stroke(ringWidth))
            val discRadius = outer - ringWidth * DISC_GAP
            drawImage(
                image,
                dstOffset = androidx.compose.ui.unit.IntOffset((c.x - discRadius).roundToInt(), (c.y - discRadius).roundToInt()),
                dstSize = androidx.compose.ui.unit.IntSize((discRadius * 2).roundToInt(), (discRadius * 2).roundToInt()),
            )
            // Fadenkreuze: Farbton auf dem Ring, Sättigung/Helligkeit in der Scheibe.
            val angle = Math.toRadians(color.h.toDouble())
            val ringPoint = Offset(c.x + ringRadius * kotlin.math.cos(angle).toFloat(), c.y + ringRadius * kotlin.math.sin(angle).toFloat())
            reticle(ringPoint, ringWidth * 0.42f, Color(hsbToArgb(color.h, 1f, 1f)))
            val (x, y) = DiscMapping.position(color.s, color.b)
            reticle(Offset(c.x + x * discRadius, c.y - y * discRadius), ringWidth * 0.42f, Color(color.argb))
        }
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.reticle(at: Offset, radius: Float, fill: Color) {
    drawCircle(fill, radius, at)
    drawCircle(Color.White, radius, at, style = Stroke(radius * 0.22f))
    drawCircle(Color.Black.copy(alpha = 0.5f), radius * 1.12f, at, style = Stroke(radius * 0.08f))
}

/** Klassisch (Spec 05 §1.2): Quadrat Sättigung × Helligkeit, darunter Farbton, Sättigung, Helligkeit. */
@Composable
private fun ClassicPicker(color: Hsb, adjust: (Hsb) -> Unit, endAdjust: () -> Unit) {
    val latest by rememberUpdatedState(color)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(6.dp))
                .testTag("color-classic-square")
                .pointerInput(Unit) {
                    fun at(p: Offset) = latest.copy(
                        s = (p.x / size.width).coerceIn(0f, 1f),
                        b = (1f - p.y / size.height).coerceIn(0f, 1f),
                    )
                    colorGestures(onPress = { adjust(at(it)) }, onMove = { adjust(at(it)) }, onRelease = endAdjust)
                },
        ) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color(hsbToArgb(color.h, 1f, 1f)))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            reticle(Offset(color.s * size.width, (1f - color.b) * size.height), 11.dp.toPx(), Color(color.argb))
        }
        LabeledSlider(R.string.color_hue, color.h, 0f..359.9f, "color-classic-h", { adjust(latest.withHue(it)) }, endAdjust)
        LabeledSlider(R.string.color_saturation, color.s, 0f..1f, "color-classic-s", { adjust(latest.withSaturation(it)) }, endAdjust)
        LabeledSlider(R.string.color_brightness, color.b, 0f..1f, "color-classic-b", { adjust(latest.withBrightness(it)) }, endAdjust)
    }
}

@Composable
private fun LabeledSlider(
    label: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(22.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).testTag(tag),
        )
        trailing()
    }
}

/** Werte (Spec 05 §1.4): HSB und RGB als Slider mit Zahlenfeld, dazu Hex. */
@Composable
private fun ValuePicker(color: Hsb, adjust: (Hsb) -> Unit, endAdjust: () -> Unit, pick: (Hsb) -> Unit) {
    val latest by rememberUpdatedState(color)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ValueRow(R.string.color_hue, color.h.roundToInt(), 0..359, "h", endAdjust) { adjust(latest.withHue(it.toFloat())) }
        ValueRow(R.string.color_saturation, (color.s * 100).roundToInt(), 0..100, "s", endAdjust) {
            adjust(latest.withSaturation(it / 100f))
        }
        ValueRow(R.string.color_brightness, (color.b * 100).roundToInt(), 0..100, "b", endAdjust) {
            adjust(latest.withBrightness(it / 100f))
        }
        ValueRow(R.string.color_red, color.red, 0..255, "r", endAdjust) { adjust(Hsb.ofRgb(it, latest.green, latest.blue, latest.h)) }
        ValueRow(R.string.color_green, color.green, 0..255, "g", endAdjust) { adjust(Hsb.ofRgb(latest.red, it, latest.blue, latest.h)) }
        ValueRow(R.string.color_blue, color.blue, 0..255, "bl", endAdjust) { adjust(Hsb.ofRgb(latest.red, latest.green, it, latest.h)) }
        var hex by remember(color.hex) { mutableStateOf(color.hex) }
        OutlinedTextField(
            value = hex,
            onValueChange = { text ->
                hex = text
                Hsb.parseHex(text, latest.h)?.let(pick)
            },
            label = { Text(stringResource(R.string.color_hex)) },
            singleLine = true,
            isError = Hsb.parseHex(hex) == null,
            modifier = Modifier.fillMaxWidth().testTag("color-value-hex"),
        )
    }
}

/** Zeile mit Slider und Zahlenfeld; ein Zug endet mit dem Loslassen des Sliders, eine Eingabe sofort. */
@Composable
private fun ValueRow(label: Int, value: Int, range: IntRange, key: String, onFinished: () -> Unit, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(22.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { onValue(it.roundToInt().coerceIn(range)) },
            onValueChangeFinished = onFinished,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.weight(1f).testTag("color-value-$key"),
        )
        OutlinedTextField(
            value = text,
            onValueChange = { t ->
                text = t.filter(Char::isDigit).take(3)
                text.toIntOrNull()?.takeIf { it in range }?.let {
                    onValue(it)
                    onFinished()
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(68.dp).testTag("color-value-$key-field"),
        )
    }
}

/** Lupe der Pipette (Spec 05 §2): Ring, oben die Farbe unter dem Finger, unten die bisherige. */
@Composable
fun EyedropperLoupe(sampled: Int?, current: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.color_eyedropper)
    Canvas(modifier = modifier.size(110.dp).semantics { contentDescription = description }.testTag("eyedropper-loupe")) {
        val ring = size.width * 0.16f
        val radius = size.width / 2f - ring / 2f
        val top = Color(sampled ?: current)
        drawArc(top, 180f, 180f, false, topLeft = Offset(ring / 2f, ring / 2f), size = Size(radius * 2, radius * 2), style = Stroke(ring))
        drawArc(Color(current), 0f, 180f, false, topLeft = Offset(ring / 2f, ring / 2f), size = Size(radius * 2, radius * 2), style = Stroke(ring))
        drawCircle(Color.White, size.width / 2f, style = Stroke(2.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = 0.4f), radius - ring / 2f, style = Stroke(1.dp.toPx()))
    }
}
