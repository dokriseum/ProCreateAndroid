package app.atelier.text

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import kotlin.math.roundToInt

/** Griff für die Umbruchbreite (blauer Seitenknoten) auf dem Bildschirm. */
val TEXT_HANDLE_RADIUS = 10.dp
val TEXT_HANDLE_GRAB = 28.dp

/**
 * Text bearbeiten (Spec 08 §4): Eingabe (beim Öffnen ganz markiert, Tippen ersetzt), Schrift samt Import, Größe,
 * Ausrichtung, Fett/Kursiv/Unterstrichen/Kontur/Großbuchstaben, Laufweite, Zeilenabstand und Farbe.
 */
@Composable
fun TextEditorPanel(
    content: TextContent,
    fonts: List<FontLibrary.Font>,
    typefaceOf: (String) -> android.graphics.Typeface,
    onChange: (TextContent) -> Unit,
    onImportFont: () -> Unit,
    onUseColor: () -> Unit,
    colorArgb: Int,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var field by remember { mutableStateOf(TextFieldValue(content.text, TextRange(0, content.text.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(
        modifier = modifier.width(760.dp).testTag("text-editor"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("text-cancel")) { Text(stringResource(R.string.text_cancel)) }
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.text_edit_title), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDone, modifier = Modifier.testTag("text-done")) { Text(stringResource(R.string.text_done)) }
            }
            OutlinedTextField(
                value = field,
                onValueChange = {
                    field = it
                    if (it.text != content.text) onChange(content.copy(text = it.text))
                },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp).focusRequester(focus).testTag("text-input"),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FontPicker(content.font, fonts, typefaceOf, onPick = { onChange(content.copy(font = it)) }, onImport = onImportFont)
                Text(stringResource(R.string.text_size, content.sizePt.roundToInt()), style = MaterialTheme.typography.bodyMedium)
                // Größe logarithmisch: kleine Größen fein, große grob.
                val min = kotlin.math.ln(TextContent.MIN_SIZE_PT)
                val max = kotlin.math.ln(TextContent.MAX_SIZE_PT)
                Slider(
                    value = ((kotlin.math.ln(content.sizePt) - min) / (max - min)).coerceIn(0f, 1f),
                    onValueChange = { onChange(content.copy(sizePt = kotlin.math.exp(min + it * (max - min)))) },
                    modifier = Modifier.weight(1f).testTag("text-size"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAlign.entries.forEach { a ->
                    FilterChip(
                        selected = content.align == a,
                        onClick = { onChange(content.copy(align = a)) },
                        label = { Text(stringResource(alignLabel(a)), maxLines = 1, softWrap = false) },
                        modifier = Modifier.testTag("text-align-${a.name}"),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Toggle(R.string.text_bold, content.bold, "text-bold") { onChange(content.copy(bold = it)) }
                Toggle(R.string.text_italic, content.italic, "text-italic") { onChange(content.copy(italic = it)) }
                Toggle(R.string.text_underline, content.underline, "text-underline") { onChange(content.copy(underline = it)) }
                Toggle(R.string.text_outline, content.outline, "text-outline") { onChange(content.copy(outline = it)) }
                Toggle(R.string.text_uppercase, content.uppercase, "text-uppercase") { onChange(content.copy(uppercase = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.text_tracking), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = ((content.tracking + 0.2f) / 1.2f).coerceIn(0f, 1f),
                    onValueChange = { onChange(content.copy(tracking = it * 1.2f - 0.2f)) },
                    modifier = Modifier.weight(1f).testTag("text-tracking"),
                )
                Text(stringResource(R.string.text_line_spacing), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = ((content.lineSpacing - 0.5f) / 2.5f).coerceIn(0f, 1f),
                    onValueChange = { onChange(content.copy(lineSpacing = 0.5f + it * 2.5f)) },
                    modifier = Modifier.weight(1f).testTag("text-line-spacing"),
                )
                OutlinedButton(onClick = onUseColor, modifier = Modifier.testTag("text-color")) {
                    Box(Modifier.size(16.dp).padding(end = 0.dp)) {
                        Canvas(Modifier.fillMaxSize()) { drawCircle(Color(colorArgb)) }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.text_use_color))
                }
            }
        }
    }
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
    typefaceOf: (String) -> android.graphics.Typeface,
    onPick: (String) -> Unit,
    onImport: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag("text-font")) {
            val label = fonts.firstOrNull { it.id == current }?.label ?: current.removePrefix(TextContent.FILE_PREFIX)
            Text(label, fontFamily = FontFamily(typefaceOf(current)), maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fonts.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.label, fontFamily = FontFamily(typefaceOf(f.id))) },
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

/** Rahmen des Texts (gestrichelt) mit dem Griff für die Umbruchbreite rechts in der Mitte. */
@Composable
fun TextBoxOverlay(corners: List<Offset>) {
    Canvas(modifier = Modifier.fillMaxSize().testTag("text-box")) {
        if (corners.size != 4) return@Canvas
        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            drawLine(Color.Black.copy(alpha = 0.5f), a, b, strokeWidth = 4f)
            drawLine(Color(0xFF2F80ED), a, b, strokeWidth = 2f, pathEffect = dash)
        }
        val handle = (corners[1] + corners[2]) / 2f
        val r = TEXT_HANDLE_RADIUS.toPx()
        drawCircle(Color.White, radius = r + 2f, center = handle)
        drawCircle(Color(0xFF2F80ED), radius = r, center = handle)
        drawCircle(Color.White, radius = r, center = handle, style = Stroke(width = 2f))
    }
}

/**
 * Berührungen im Text-Editor (Leinwandpixel): Rahmen ziehen verschiebt den Text, der Seitengriff ändert die
 * Umbruchbreite (Textgröße bleibt), Tippen daneben beendet das Bearbeiten.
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
            Mode.Wrap -> Result.Change(content.copy(wrapWidth = (canvas.x - content.x).coerceAtLeast(MIN_WRAP)))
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

