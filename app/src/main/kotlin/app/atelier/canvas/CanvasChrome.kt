package app.atelier.canvas

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import app.atelier.R
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/** Wie lange die Vorschau-Blase nach dem Loslassen stehen bleibt (zum Speichern einer Marke). */
private const val BUBBLE_LINGER_MS = 1500L

private val BarHeight = 52.dp
private val SliderWidth = 36.dp

/** Ziehen der Farbe vom Farbknopf (ColorDrop, Spec 05 §3); Punkte in Root-Koordinaten. */
sealed interface ColorDrag {
    data class Start(val position: Offset) : ColorDrag
    data class Move(val position: Offset) : ColorDrag
    data object End : ColorDrag
    data object Cancel : ColorDrag
}

/** Symbole der Leisten, als einfache Vektorzeichnungen (keine fremden Symbolsätze). */
enum class ChromeIcon { Actions, Adjustments, Selection, Transform, Paint, Smudge, Erase, Layers }

// --- Obere Leiste (Spec 02 §1.1, §1.2) -----------------------------------------

/**
 * Obere Leiste: links die fortgeschrittenen Funktionen, rechts die Malwerkzeuge (Malen, Wischen, Radieren), Ebenen
 * und Farbe. Was erst mit späteren Paketen kommt (Galerie, Aktionen, Anpassungen, Auswahl, Transformieren,
 * Farbpanel), ist sichtbar, aber deaktiviert. Tippen auf das aktive Werkzeug öffnet die Pinselbibliothek (das macht
 * der Aufrufer in [onSelectTool]); Halten auf Wischen oder Radieren übernimmt den Malpinsel ([onHoldTool]).
 */
@Composable
fun CanvasTopBar(
    tools: ToolState,
    layersOpen: Boolean,
    onSelectTool: (Tool) -> Unit,
    onToggleLayers: () -> Unit,
    modifier: Modifier = Modifier,
    libraryOpen: Boolean = false,
    onHoldTool: (Tool) -> Unit = {},
    colorOpen: Boolean = false,
    onColorTap: () -> Unit = {},
    onColorHold: () -> Unit = {},
    onColorDrag: (ColorDrag) -> Unit = {},
    onGallery: () -> Unit = {},
    actionsOpen: Boolean = false,
    onActions: () -> Unit = {},
    selectionActive: Boolean = false,
    onSelection: () -> Unit = {},
    transformActive: Boolean = false,
    onTransform: () -> Unit = {},
    adjustActive: Boolean = false,
    onAdjust: () -> Unit = {},
    adjustMenu: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BarHeight)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .padding(horizontal = 12.dp)
            .testTag("topbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Schmale Fenster (geteilter Bildschirm, DeX, M3-UI-05): Werkzeuge, Ebenen und Farbe rechts bleiben immer
        // sichtbar; die linke Gruppe nimmt den Rest und lässt sich bei Platzmangel seitlich schieben.
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()).testTag("topbar-left"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
        BarTextButton(stringResource(R.string.toolbar_gallery), enabled = true, onClick = onGallery, tag = "topbar-gallery")
        BarIconButton(
            ChromeIcon.Actions, stringResource(R.string.toolbar_actions),
            selected = actionsOpen, onClick = onActions,
            modifier = Modifier.testTag("topbar-actions"),
        )
        Box {
            BarIconButton(
                ChromeIcon.Adjustments, stringResource(R.string.toolbar_adjustments),
                selected = adjustActive, onClick = onAdjust,
                modifier = Modifier.testTag("topbar-adjust"),
            )
            adjustMenu()
        }
        BarIconButton(
            ChromeIcon.Selection, stringResource(R.string.toolbar_selection),
            selected = selectionActive, onClick = onSelection,
            modifier = Modifier.testTag("topbar-selection"),
        )
        BarIconButton(
            ChromeIcon.Transform, stringResource(R.string.toolbar_transform),
            selected = transformActive, onClick = onTransform,
            modifier = Modifier.testTag("topbar-transform"),
        )
        }
        BarIconButton(
            ChromeIcon.Paint, stringResource(R.string.tool_paint),
            selected = tools.tool == Tool.Paint, onClick = { onSelectTool(Tool.Paint) },
            modifier = Modifier.testTag("tool-paint"),
            expanded = libraryOpen && tools.tool == Tool.Paint,
        )
        BarIconButton(
            ChromeIcon.Smudge, stringResource(R.string.tool_smudge),
            selected = tools.tool == Tool.Smudge, onClick = { onSelectTool(Tool.Smudge) },
            onLongClick = { onHoldTool(Tool.Smudge) },
            modifier = Modifier.testTag("tool-smudge"),
            expanded = libraryOpen && tools.tool == Tool.Smudge,
        )
        BarIconButton(
            ChromeIcon.Erase, stringResource(R.string.tool_erase),
            selected = tools.tool == Tool.Erase, onClick = { onSelectTool(Tool.Erase) },
            onLongClick = { onHoldTool(Tool.Erase) },
            modifier = Modifier.testTag("tool-erase"),
            expanded = libraryOpen && tools.tool == Tool.Erase,
        )
        BarIconButton(
            ChromeIcon.Layers, stringResource(R.string.layers_toggle),
            selected = layersOpen, onClick = onToggleLayers,
            modifier = Modifier.testTag("topbar-layers"),
        )
        ColorButton(tools.colorArgb, colorOpen, onColorTap, onColorHold, onColorDrag)
    }
}

@Composable
private fun BarTextButton(text: String, enabled: Boolean, onClick: () -> Unit, tag: String = "") {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
            }
            .clickable(enabled = enabled, onClick = onClick)
            .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, color = color, style = MaterialTheme.typography.titleSmall)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarIconButton(
    icon: ChromeIcon,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    /** Öffnet ein Panel, das gerade offen ist (Pinselbibliothek). */
    expanded: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        selected -> scheme.primary
        else -> scheme.onSurface
    }
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
                this.selected = selected
                if (!enabled) disabled()
            }
            .background(if (expanded) scheme.primary.copy(alpha = 0.2f) else Color.Transparent)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) { drawChromeIcon(icon, tint) }
    }
}

/**
 * Aktive Farbe (R03 §1.1): Tippen öffnet das Farbpanel, Halten wechselt zur vorigen Farbe, Ziehen auf die Leinwand
 * füllt (ColorDrop, Spec 05 §3).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColorButton(argb: Int, open: Boolean, onTap: () -> Unit, onHold: () -> Unit, onDrag: (ColorDrag) -> Unit) {
    val description = stringResource(R.string.tool_color)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val drag by rememberUpdatedState(onDrag)
    Box(
        modifier = Modifier
            .size(44.dp)
            .onGloballyPositioned { coordinates = it }
            .pointerInput(Unit) {
                fun root(p: Offset) = coordinates?.localToRoot(p) ?: p
                detectDragGestures(
                    onDragStart = { drag(ColorDrag.Start(root(it))) },
                    onDragEnd = { drag(ColorDrag.End) },
                    onDragCancel = { drag(ColorDrag.Cancel) },
                    onDrag = { change, _ ->
                        change.consume()
                        drag(ColorDrag.Move(root(change.position)))
                    },
                )
            }
            .clip(CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
                selected = open
            }
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .testTag("topbar-color"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(Color(argb))
                .border(2.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), CircleShape),
        )
    }
}

internal fun DrawScope.drawChromeIcon(icon: ChromeIcon, tint: Color) {
    val w = size.width
    val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
    val line = { a: Offset, b: Offset -> drawLine(tint, a, b, strokeWidth = stroke.width, cap = StrokeCap.Round) }
    when (icon) {
        ChromeIcon.Actions -> {  // Schraubenschlüssel
            line(Offset(w * 0.2f, w * 0.8f), Offset(w * 0.58f, w * 0.42f))
            drawCircle(tint, w * 0.2f, Offset(w * 0.68f, w * 0.32f), style = stroke)
        }
        ChromeIcon.Adjustments -> {  // Zauberstab mit Funkeln
            line(Offset(w * 0.15f, w * 0.85f), Offset(w * 0.6f, w * 0.4f))
            val c = Offset(w * 0.75f, w * 0.25f)
            line(Offset(c.x, c.y - w * 0.15f), Offset(c.x, c.y + w * 0.15f))
            line(Offset(c.x - w * 0.15f, c.y), Offset(c.x + w * 0.15f, c.y))
        }
        ChromeIcon.Selection -> {  // gestricheltes S-Band
            val path = Path().apply {
                moveTo(w * 0.75f, w * 0.2f)
                cubicTo(w * 0.1f, w * 0.05f, w * 0.1f, w * 0.5f, w * 0.5f, w * 0.5f)
                cubicTo(w * 0.9f, w * 0.5f, w * 0.9f, w * 0.95f, w * 0.25f, w * 0.8f)
            }
            drawPath(path, tint, style = Stroke(stroke.width, cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 0.12f, w * 0.1f))))
        }
        ChromeIcon.Transform -> {  // Pfeil
            line(Offset(w * 0.2f, w * 0.8f), Offset(w * 0.78f, w * 0.22f))
            line(Offset(w * 0.78f, w * 0.22f), Offset(w * 0.42f, w * 0.22f))
            line(Offset(w * 0.78f, w * 0.22f), Offset(w * 0.78f, w * 0.58f))
        }
        ChromeIcon.Paint -> {  // Pinsel: Stiel und Spitze
            line(Offset(w * 0.85f, w * 0.15f), Offset(w * 0.45f, w * 0.55f))
            drawCircle(tint, w * 0.16f, Offset(w * 0.3f, w * 0.7f))
        }
        ChromeIcon.Smudge -> {  // Finger
            rotate(-40f) {
                drawRoundRect(tint, Offset(w * 0.36f, w * 0.1f), Size(w * 0.28f, w * 0.8f),
                    CornerRadius(w * 0.14f), style = stroke)
            }
        }
        ChromeIcon.Erase -> {  // Radiergummi mit Trennlinie
            rotate(-40f) {
                drawRoundRect(tint, Offset(w * 0.3f, w * 0.12f), Size(w * 0.4f, w * 0.76f),
                    CornerRadius(w * 0.06f), style = stroke)
                drawLine(tint, Offset(w * 0.3f, w * 0.6f), Offset(w * 0.7f, w * 0.6f), strokeWidth = stroke.width)
            }
        }
        ChromeIcon.Layers -> {  // zwei versetzte Ebenen
            drawRoundRect(tint, Offset(w * 0.3f, w * 0.12f), Size(w * 0.58f, w * 0.5f), CornerRadius(w * 0.06f),
                style = stroke)
            drawRoundRect(tint, Offset(w * 0.12f, w * 0.38f), Size(w * 0.58f, w * 0.5f), CornerRadius(w * 0.06f))
        }
    }
}

// --- Seitenleiste (Spec 02 §1.3) ------------------------------------------------

/**
 * Seitenleiste mit Größen- und Deckkraft-Slider, Modify-Button und Rückgängig/Wiederholen. Am Griff vertikal
 * verschiebbar; [onRight] spiegelt sie für Linkshänder („Rechtshändige Oberfläche", Spec 02 §4). [repeatDelayMs] ist die
 * Verzögerung, bis Halten der Pfeile schnell wiederholt.
 */
@Composable
fun CanvasSidebar(
    tools: ToolState,
    onSize: (Float) -> Unit,
    onOpacity: (Float) -> Unit,
    onToggleSizeMark: (Float) -> Unit,
    onToggleOpacityMark: (Float) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    offsetY: Float,
    onMove: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onRight: Boolean = false,
    eyedropperArmed: Boolean = false,
    onModifyTap: () -> Unit = {},
    onModifyHold: (Boolean) -> Unit = {},
    repeatDelayMs: Long = REPEAT_DELAY_MS,
    sliderLength: Dp = SidebarLayout.SLIDER_LENGTH,
) {
    val values = tools.current
    Box(
        modifier = modifier
            .offset { IntOffset(0, offsetY.roundToInt()) }
            .testTag("sidebar"),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                horizontalAlignment = if (onRight) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SidebarHandle(onMove)
                SidebarSlider(
                    value = values.size,
                    marks = values.sizeMarks,
                    description = stringResource(R.string.sidebar_size),
                    onValueChange = onSize,
                    onToggleMark = onToggleSizeMark,
                    preview = { v, color -> drawCircle(color, radius = min(size.minDimension / 2f,
                        size.minDimension / 2f * (ToolState.brushDiameter(v) / 120f).coerceIn(0.06f, 1f))) },
                    onRight = onRight,
                    length = sliderLength,
                    modifier = Modifier.testTag("sidebar-size"),
                )
                ModifyButton(eyedropperArmed, onModifyTap, onModifyHold)
                SidebarSlider(
                    value = values.opacity,
                    marks = values.opacityMarks,
                    description = stringResource(R.string.sidebar_opacity),
                    onValueChange = onOpacity,
                    onToggleMark = onToggleOpacityMark,
                    preview = { v, color -> drawCircle(color.copy(alpha = v)) },
                    onRight = onRight,
                    length = sliderLength,
                    modifier = Modifier.testTag("sidebar-opacity"),
                )
                RepeatingButton("↶", stringResource(R.string.history_undo), canUndo, onUndo,
                    Modifier.testTag("history-undo"), repeatDelayMs)
                RepeatingButton("↷", stringResource(R.string.history_redo), canRedo, onRedo,
                    Modifier.testTag("history-redo"), repeatDelayMs)
            }
        }
    }
}

@Composable
private fun SidebarHandle(onMove: (Float) -> Unit) {
    val move by rememberUpdatedState(onMove)
    val description = stringResource(R.string.sidebar_handle)
    Box(
        modifier = Modifier
            .width(SliderWidth)
            .height(20.dp)
            .semantics { contentDescription = description }
            .pointerInput(Unit) { detectVerticalDragGestures { change, dy -> change.consume(); move(dy) } }
            .testTag("sidebar-handle"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(20.dp).height(4.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)))
    }
}

/**
 * Modify-Button (Spec 02 §1.3, R03 §1.10): Tippen macht die nächste Berührung der Leinwand zur Pipette, Halten macht
 * jede Berührung währenddessen dazu ([onHold] meldet Drücken und Loslassen).
 */
@Composable
private fun ModifyButton(armed: Boolean, onTap: () -> Unit, onHold: (Boolean) -> Unit) {
    val description = stringResource(R.string.sidebar_modify)
    val scheme = MaterialTheme.colorScheme
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    Box(
        modifier = Modifier
            .size(SliderWidth)
            .clip(RoundedCornerShape(8.dp))
            .background(if (armed) scheme.primary.copy(alpha = 0.45f) else Color.Transparent)
            .border(2.dp, scheme.onSurface.copy(alpha = if (armed) 0.8f else 0.3f), RoundedCornerShape(8.dp))
            .semantics {
                contentDescription = description
                role = Role.Button
                selected = armed
                onClick { tap(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    val start = System.currentTimeMillis()
                    hold(true)
                    do {
                        val event = awaitPointerEvent()
                    } while (event.changes.any { it.pressed })
                    hold(false)
                    if (System.currentTimeMillis() - start < viewConfiguration.longPressTimeoutMillis) tap()
                }
            }
            .testTag("sidebar-modify"),
    )
}

/**
 * Vertikaler Slider der Seitenleiste: Tippen springt zum Wert, Ziehen ändert ihn relativ, seitliches Wegziehen
 * verfeinert ([SliderMath.fineFactor]). Beim Ziehen und kurz danach zeigt eine Blase Vorschau und Prozent; dort
 * lässt sich der Wert als Marke speichern bzw. die Marke entfernen. Marken rasten beim Ziehen ein.
 */
@Composable
fun SidebarSlider(
    value: Float,
    marks: List<Float>,
    description: String,
    onValueChange: (Float) -> Unit,
    onToggleMark: (Float) -> Unit,
    preview: DrawScope.(Float, Color) -> Unit,
    modifier: Modifier = Modifier,
    onRight: Boolean = false,
    length: Dp = SidebarLayout.SLIDER_LENGTH,
) {
    val change by rememberUpdatedState(onValueChange)
    val currentMarks by rememberUpdatedState(marks)
    var dragging by remember { mutableStateOf(false) }
    var bubbleToken by remember { mutableIntStateOf(0) }
    var lingering by remember { mutableStateOf(false) }
    LaunchedEffect(bubbleToken) {
        if (bubbleToken == 0) return@LaunchedEffect
        lingering = true
        delay(BUBBLE_LINGER_MS)
        lingering = false
    }
    val percent = (value * 100).roundToInt()
    val percentText = stringResource(R.string.sidebar_percent, percent)
    val scheme = MaterialTheme.colorScheme

    Row(verticalAlignment = Alignment.CenterVertically) {
        val bubble: @Composable () -> Unit = {
            if (dragging || lingering) {
                SliderBubble(value, percentText, marks.any { kotlin.math.abs(it - value) <= ToolState.MARK_RADIUS },
                    preview, onToggleMark = { onToggleMark(value); bubbleToken++ })
            }
        }
        if (onRight) bubble()
        Canvas(
            modifier = modifier
                .width(SliderWidth)
                .height(length)
                .semantics {
                    contentDescription = description
                    stateDescription = percentText
                    progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                    setProgress { target -> change(target.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val length = size.height.toFloat()
                        var raw = SliderMath.valueAt(down.position.y, length)
                        change(SliderMath.snap(raw, currentMarks))
                        dragging = true
                        var last = down.position
                        while (true) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!pointer.pressed) break
                            val x = pointer.position.x
                            val side = when {
                                x < 0f -> x
                                x > size.width -> x - size.width
                                else -> 0f
                            }
                            raw = SliderMath.drag(raw, pointer.position.y - last.y, length, side)
                            last = pointer.position
                            change(SliderMath.snap(raw, currentMarks))
                            pointer.consume()
                        }
                        dragging = false
                        bubbleToken++
                    }
                },
        ) {
            val trackWidth = size.width * 0.34f
            val left = (size.width - trackWidth) / 2f
            drawRoundRect(scheme.onSurface.copy(alpha = 0.18f), Offset(left, 0f), Size(trackWidth, size.height),
                CornerRadius(trackWidth / 2f))
            val thumbY = SliderMath.positionOf(value, size.height)
            drawRoundRect(scheme.primary.copy(alpha = 0.55f), Offset(left, thumbY), Size(trackWidth, size.height - thumbY),
                CornerRadius(trackWidth / 2f))
            for (mark in marks) {
                val y = SliderMath.positionOf(mark, size.height)
                drawLine(scheme.onSurface, Offset(0f, y), Offset(size.width * 0.2f, y), strokeWidth = 2.dp.toPx())
            }
            drawRoundRect(scheme.onSurface, Offset(0f, thumbY - 3.dp.toPx()), Size(size.width, 6.dp.toPx()),
                CornerRadius(3.dp.toPx()))
        }
        if (!onRight) bubble()
    }
}

@Composable
private fun SliderBubble(
    value: Float,
    percentText: String,
    atMark: Boolean,
    preview: DrawScope.(Float, Color) -> Unit,
    onToggleMark: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val toggleDescription = stringResource(if (atMark) R.string.sidebar_mark_remove else R.string.sidebar_mark_add)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = scheme.inverseSurface.copy(alpha = 0.94f),
        modifier = Modifier.padding(horizontal = 8.dp).testTag("sidebar-bubble"),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(Modifier.size(48.dp)) { preview(value, scheme.inverseOnSurface) }
            Text(percentText, color = scheme.inverseOnSurface, style = MaterialTheme.typography.labelLarge)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(scheme.inverseOnSurface.copy(alpha = 0.15f))
                    .semantics {
                        contentDescription = toggleDescription
                        role = Role.Button
                        onClick { onToggleMark(); true }
                    }
                    .clickable(onClick = onToggleMark)
                    .testTag("sidebar-mark-toggle"),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (atMark) "−" else "+", color = scheme.inverseOnSurface, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

// --- Vollbild und Ansichtsanzeige (Spec 02 §1.4, §2) ----------------------------

/** Kleiner Knopf oben links, um das Vollbild zu verlassen (Spec 02, Ergänzungen: Vollbild-Indikator). */
@Composable
fun FullscreenExitButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.fullscreen_exit)
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .clickable(onClick = onClick)
            .testTag("fullscreen-exit"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val w = size.width
            val stroke = w * 0.14f
            // vier Ecken nach innen: Vollbild verlassen
            for ((cx, cy) in listOf(0f to 0f, w to 0f, 0f to w, w to w)) {
                val ix = if (cx == 0f) w * 0.35f else w * 0.65f
                val iy = if (cy == 0f) w * 0.35f else w * 0.65f
                drawLine(Color.White, Offset(ix, cy), Offset(ix, iy), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(cx, iy), Offset(ix, iy), strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

/** Zoom und Winkel während und kurz nach einer Zwei-Finger-Geste. */
@Composable
fun ViewportHud(viewport: CanvasViewport, modifier: Modifier = Modifier) {
    CanvasHud(
        stringResource(
            if (viewport.mirrored) R.string.viewport_hud_mirrored else R.string.viewport_hud, viewport.zoomPercent, viewport.degrees,
        ),
        modifier.testTag("viewport-hud"),
    )
}

/** Kurze Angabe über der Leinwand, auf jedem Untergrund lesbar. */
@Composable
fun CanvasHud(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
    ) {
        Text(
            text,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/** Höhe der Seitenleiste: die Regler geben nach, Tasten und Abstände bleiben. */
object SidebarLayout {
    val SLIDER_LENGTH = 180.dp
    private val MIN_SLIDER = 48.dp

    /** Griff, □, zwei Tasten und Abstände. */
    private val FIXED = 220.dp
    private val MARGIN = 8.dp

    /** Reglerlänge, mit der die Leiste in [free] passt. */
    fun sliderLength(free: Dp): Dp = ((free - FIXED - MARGIN * 2) / 2).coerceIn(MIN_SLIDER, SLIDER_LENGTH)

    fun height(sliderLength: Dp): Dp = FIXED + sliderLength * 2
}
