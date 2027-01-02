package app.atelier.text

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import app.atelier.core.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextStyle
import kotlin.math.roundToInt

/** Griff für die Umbruchlänge (blauer Knoten) auf dem Bildschirm. */
val TEXT_HANDLE_RADIUS = 10.dp
val TEXT_HANDLE_GRAB = 28.dp

/**
 * Text bearbeiten (Spec 08 §4, 13 §7.4): Eingabe, Schrift samt Import, Schnitt, Größe, Farbe und Auszeichnung für die
 * Markierung bzw. das nächste Zeichen; Ausrichtung, Zeilenabstand, Schreibrichtung und vertikal für den ganzen Text.
 */
@Composable
fun TextEditorPanel(
    state: TextEditorState,
    content: TextContent,
    fonts: List<FontLibrary.Font>,
    typefaceOf: (TextStyle) -> android.graphics.Typeface,
    onEdit: (TextEdit) -> Unit,
    onImportFont: () -> Unit,
    /** Farbe für „Farbe übernehmen". */
    color: Int,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Nicht vorhandene Schriften des Texts. */
    missing: Set<String> = emptySet(),
) {
    val style = state.shownStyle(content)
    fun restyle(change: (TextStyle) -> TextStyle) {
        state.restyle(content, change)?.let(onEdit)
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Zwei Seiten: So bleibt der Text auf der Leinwand auch mit Bildschirmtastatur zu sehen.
    var spacing by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.text_edit_title)
    Surface(
        modifier = modifier.width(760.dp).semantics { paneTitle = title }.testTag("text-editor"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("text-cancel")) { Text(stringResource(R.string.text_cancel)) }
                Spacer(Modifier.weight(1f))
                Toggle(R.string.text_page_style, !spacing, "text-page-style") { spacing = false }
                Spacer(Modifier.width(6.dp))
                Toggle(R.string.text_page_spacing, spacing, "text-page-spacing") { spacing = true }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = state::selectAll, modifier = Modifier.testTag("text-select-all")) { Text(stringResource(R.string.text_select_all)) }
                TextButton(onClick = onDone, modifier = Modifier.testTag("text-done")) { Text(stringResource(R.string.text_done)) }
            }
            OutlinedTextField(
                value = state.field,
                onValueChange = { state.input(it)?.let(onEdit) },
                maxLines = 3,
                // Zeigt Schnitt und Auszeichnung der Bereiche auch im Feld; Farbe und Größe nur auf der Leinwand.
                visualTransformation = remember(content) { RunPreview(content, typefaceOf) },
                modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp).focusRequester(focus).testTag("text-input"),
            )
            if (missing.isNotEmpty()) {
                Text(
                    stringResource(R.string.text_font_missing, missing.joinToString { it.removePrefix(TextContent.FILE_PREFIX) }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("text-font-missing"),
                )
            }
            if (!spacing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FontPicker(style.font, fonts, typefaceOf, onPick = { id -> restyle { it.copy(font = id) } }, onImport = onImportFont)
                    WeightPicker(style, typefaceOf) { weight -> restyle { it.copy(weight = weight) } }
                    Text(stringResource(R.string.text_size, style.sizePt.roundToInt()), style = MaterialTheme.typography.bodyMedium)
                    // Größe logarithmisch: kleine Größen fein, große grob.
                    val min = kotlin.math.ln(TextContent.MIN_SIZE_PT)
                    val max = kotlin.math.ln(TextContent.MAX_SIZE_PT)
                    Slider(
                        value = ((kotlin.math.ln(style.sizePt) - min) / (max - min)).coerceIn(0f, 1f),
                        onValueChange = { v -> restyle { it.copy(sizePt = kotlin.math.exp(min + v * (max - min))) } },
                        modifier = Modifier.weight(1f).testTag("text-size"),
                    )
                    OutlinedButton(onClick = { restyle { it.copy(color = color) } }, modifier = Modifier.testTag("text-color")) {
                        Box(Modifier.size(16.dp)) {
                            Canvas(Modifier.fillMaxSize()) { drawCircle(Color(style.color)) }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.text_use_color), maxLines = 1, softWrap = false)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextAlign.entries.forEach { a ->
                        FilterChip(
                            selected = content.align == a,
                            onClick = { onEdit { it.copy(align = a) } },
                            label = { Text(stringResource(alignLabel(a)), maxLines = 1, softWrap = false) },
                            modifier = Modifier.testTag("text-align-${a.name}"),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Toggle(R.string.text_bold, style.bold, "text-bold") { on ->
                        restyle { it.copy(weight = if (on) TextContent.BOLD else TextContent.NORMAL) }
                    }
                    Toggle(R.string.text_italic, style.italic, "text-italic") { on -> restyle { it.copy(italic = on) } }
                    Toggle(R.string.text_underline, style.underline, "text-underline") { on -> restyle { it.copy(underline = on) } }
                    Toggle(R.string.text_outline, style.outline, "text-outline") { on -> restyle { it.copy(outline = on) } }
                    Toggle(R.string.text_uppercase, style.uppercase, "text-uppercase") { on -> restyle { it.copy(uppercase = on) } }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LabeledSlider(R.string.text_tracking, style.tracking, -0.2f..1f, "text-tracking") { v -> restyle { it.copy(tracking = v) } }
                    LabeledSlider(R.string.text_line_spacing, content.lineSpacing, 0.5f..3f, "text-line-spacing") { v ->
                        onEdit { it.copy(lineSpacing = v) }
                    }
                    DirectionPicker(content.direction) { direction -> onEdit { it.turned(direction) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Kerning braucht die Schreibmarke zwischen zwei Zeichen.
                    val pair = state.kerningPair(content)
                    val kerning = pair?.let { content.styleAt(it.first).kerning } ?: 0f
                    LabeledSlider(R.string.text_kerning, kerning, -0.5f..0.5f, "text-kerning", enabled = pair != null, centered = true) { v ->
                        if (pair != null) onEdit(state.kern(pair, v))
                    }
                    // Grundlinie im Verhältnis zur Schriftgröße, gespeichert in Punkt.
                    LabeledSlider(R.string.text_baseline, style.baseline / style.sizePt, -1f..1f, "text-baseline", centered = true) { v ->
                        restyle { it.copy(baseline = v * it.sizePt) }
                    }
                    Toggle(R.string.text_vertical, content.vertical, "text-vertical") { on -> onEdit { it.copy(vertical = on, wrapWidth = 0f) } }
                }
            }
        }
    }
}

/** Feste Richtung: „Links" und „Rechts" sind dann wörtlich gemeint, der Zeilenanfang wechselt daher mit. */
internal fun TextContent.turned(to: TextDirection): TextContent {
    val rtl = to == TextDirection.RightToLeft
    val was = direction == TextDirection.RightToLeft
    return copy(
        direction = to,
        align = when {
            rtl == was -> align
            align == TextAlign.Left -> TextAlign.Right
            align == TextAlign.Right -> TextAlign.Left
            else -> align
        },
    )
}

/** Schnitt, Kursiv und Unterstrichen der Bereiche im Eingabefeld; die Zeichen selbst bleiben, wie sie eingegeben sind. */
private class RunPreview(private val content: TextContent, private val typefaceOf: (TextStyle) -> android.graphics.Typeface) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = buildAnnotatedString {
            append(text)
            var at = 0
            while (at < text.length && at < content.text.length) {
                val style = content.styleAt(at)
                val end = (content.runs.firstOrNull { at in it.start until it.end }?.end ?: content.runs.firstOrNull { it.start > at }?.start ?: text.length)
                    .coerceAtMost(text.length)
                addStyle(
                    SpanStyle(
                        fontFamily = FontFamily(typefaceOf(style)),
                        textDecoration = if (style.underline) TextDecoration.Underline else null,
                    ),
                    at, end,
                )
                at = end
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

/** Regler mit Beschriftung; [centered] rastet um die Null ein. */
@Composable
private fun RowScope.LabeledSlider(
    label: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    enabled: Boolean = true,
    centered: Boolean = false,
    onChange: (Float) -> Unit,
) {
    val name = stringResource(label)
    Text(name, style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = value.coerceIn(range),
        onValueChange = { v ->
            val snap = (range.endInclusive - range.start) * 0.015f
            onChange(if (centered && kotlin.math.abs(v) < snap) 0f else v)
        },
        valueRange = range,
        enabled = enabled,
        modifier = Modifier.weight(1f).semantics { contentDescription = name }.testTag(tag),
    )
}

private val WEIGHTS = listOf(
    100 to R.string.text_weight_100, 200 to R.string.text_weight_200, 300 to R.string.text_weight_300, 400 to R.string.text_weight_400,
    500 to R.string.text_weight_500, 600 to R.string.text_weight_600, 700 to R.string.text_weight_700, 800 to R.string.text_weight_800,
    900 to R.string.text_weight_900,
)

/** Schnitte von dünn bis schwarz, jeder in sich selbst gesetzt; fehlt einer in der Schrift, nimmt Android den nächsten. */
@Composable
private fun WeightPicker(style: TextStyle, typefaceOf: (TextStyle) -> android.graphics.Typeface, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag("text-weight")) {
            Text(stringResource(WEIGHTS.minBy { kotlin.math.abs(it.first - style.weight) }.second), maxLines = 1, softWrap = false)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WEIGHTS.forEach { (weight, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label), fontFamily = FontFamily(typefaceOf(style.copy(weight = weight)))) },
                    onClick = {
                        open = false
                        onPick(weight)
                    },
                    modifier = Modifier.testTag("text-weight-$weight"),
                )
            }
        }
    }
}

@Composable
private fun DirectionPicker(current: TextDirection, onPick: (TextDirection) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag("text-direction")) {
            Text(stringResource(directionLabel(current)), maxLines = 1, softWrap = false)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            TextDirection.entries.forEach { direction ->
                DropdownMenuItem(
                    text = { Text(stringResource(directionLabel(direction))) },
                    onClick = {
                        open = false
                        onPick(direction)
                    },
                    modifier = Modifier.testTag("text-direction-${direction.name}"),
                )
            }
        }
    }
}

private fun directionLabel(direction: TextDirection): Int = when (direction) {
    TextDirection.Auto -> R.string.text_direction_auto
    TextDirection.LeftToRight -> R.string.text_direction_ltr
    TextDirection.RightToLeft -> R.string.text_direction_rtl
}

@Composable
private fun Toggle(label: Int, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = checked,
        onClick = { onChange(!checked) },
        label = { Text(stringResource(label), maxLines = 1, softWrap = false) },
        modifier = Modifier.testTag(tag),
    )
}

/** Schriftliste: jeder Name in seiner eigenen Schrift; am Ende „Schrift importieren". */
@Composable
private fun FontPicker(
    current: String,
    fonts: List<FontLibrary.Font>,
    typefaceOf: (TextStyle) -> android.graphics.Typeface,
    onPick: (String) -> Unit,
    onImport: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag("text-font")) {
            val label = fonts.firstOrNull { it.id == current }?.label ?: current.removePrefix(TextContent.FILE_PREFIX)
            Text(label, fontFamily = FontFamily(typefaceOf(TextStyle(font = current))), maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fonts.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.label, fontFamily = FontFamily(typefaceOf(TextStyle(font = f.id)))) },
                    onClick = {
                        open = false
                        onPick(f.id)
                    },
                    modifier = Modifier.testTag("text-font-${f.label}"),
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.text_import_font)) },
                onClick = {
                    open = false
                    onImport()
                },
                modifier = Modifier.testTag("text-font-import"),
            )
        }
    }
}

fun alignLabel(a: TextAlign): Int = when (a) {
    TextAlign.Left -> R.string.text_align_left
    TextAlign.Center -> R.string.text_align_center
    TextAlign.Right -> R.string.text_align_right
    TextAlign.Justify -> R.string.text_align_justify
}

/** Rahmen des Texts (gestrichelt) mit dem Griff für die Umbruchlänge an seiner Stelle auf dem Bildschirm. */
@Composable
fun TextBoxOverlay(corners: List<Offset>, handle: Offset) {
    Canvas(modifier = Modifier.fillMaxSize().testTag("text-box")) {
        if (corners.size != 4) return@Canvas
        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            drawLine(Color.Black.copy(alpha = 0.5f), a, b, strokeWidth = 4f)
            drawLine(Color(0xFF2F80ED), a, b, strokeWidth = 2f, pathEffect = dash)
        }
        val r = TEXT_HANDLE_RADIUS.toPx()
        drawCircle(Color.White, radius = r + 2f, center = handle)
        drawCircle(Color(0xFF2F80ED), radius = r, center = handle)
        drawCircle(Color.White, radius = r, center = handle, style = Stroke(width = 2f))
    }
}

/**
 * Berührungen im Text-Editor (Leinwandpixel): Rahmen ziehen verschiebt den Text, der Griff ändert die
 * Umbruchlänge (Textgröße bleibt), Tippen daneben beendet das Bearbeiten.
 */
class TextBoxTouch(private val grabPx: Float) {
    sealed interface Result {
        data class Change(val content: TextContent) : Result
        data object Finish : Result
    }

    private enum class Mode { None, Move, Wrap }

    private var mode = Mode.None
    private var last = Offset.Zero

    /** [box] = Rahmen in Leinwandpixeln (links, oben, rechts, unten); [handleScreen] = Griff auf dem Bildschirm. */
    fun down(screen: Offset, canvas: Offset, box: Rect, handleScreen: Offset): Result? {
        last = canvas
        mode = when {
            (screen - handleScreen).getDistance() <= grabPx -> Mode.Wrap
            box.contains(canvas) -> Mode.Move
            else -> Mode.None
        }
        return if (mode == Mode.None) Result.Finish else null
    }

    fun move(canvas: Offset, content: TextContent): Result? {
        val d = canvas - last
        last = canvas
        return when (mode) {
            Mode.Move -> Result.Change(content.copy(x = content.x + d.x, y = content.y + d.y))
            Mode.Wrap -> Result.Change(
                content.copy(wrapWidth = (if (content.vertical) canvas.y - content.y else canvas.x - content.x).coerceAtLeast(MIN_WRAP)),
            )
            Mode.None -> null
        }
    }

    fun up() {
        mode = Mode.None
    }

    private companion object {
        const val MIN_WRAP = 8f
    }
}

