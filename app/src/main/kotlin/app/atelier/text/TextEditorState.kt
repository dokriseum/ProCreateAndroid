package app.atelier.text

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextStyle
import java.text.BreakIterator

/** Änderung am jeweils neuesten Inhalt; so geht auch bei schnellem Tippen nichts verloren. */
typealias TextEdit = (TextContent) -> TextContent

/**
 * Eingabefeld des Text-Editors (Spec 13 §7.4): Text, Markierung und der Stil, den das nächste Zeichen bekommt. Eine Wahl
 * im Bedienfeld gilt für die Markierung, ohne Markierung für das nächste Zeichen.
 */
class TextEditorState(content: TextContent) {
    /** Beim Öffnen ganz markiert: Tippen ersetzt, eine Wahl gilt für alles. */
    var field by mutableStateOf(TextFieldValue(content.text, TextRange(0, content.text.length)))
        private set

    /** Ohne Markierung gewählter Stil, bis geschrieben oder die Schreibmarke versetzt wird. */
    private var typing by mutableStateOf<TextStyle?>(null)

    private fun selection(content: TextContent) =
        field.selection.min.coerceIn(0, content.text.length)..field.selection.max.coerceIn(0, content.text.length)

    /** Was das Bedienfeld anzeigt: das erste markierte bzw. das nächste Zeichen. */
    fun shownStyle(content: TextContent): TextStyle {
        val s = selection(content)
        return if (s.first < s.last) content.styleAt(s.first) else typing ?: content.typingStyle(s.first)
    }

    /** Eingabe; null, wenn sich nur die Markierung geändert hat. */
    fun input(next: TextFieldValue): TextEdit? {
        val before = field
        field = next
        if (next.text == before.text) {
            if (next.selection != before.selection) typing = null
            return null
        }
        val typed = typing
        // Nach dem Schreiben trägt das Zeichen davor den Stil; beim Löschen bleibt die Wahl stehen.
        if (next.text.length > before.text.length) typing = null
        return { it.edited(next.text, next.selection.max, typed) }
    }

    fun restyle(content: TextContent, change: (TextStyle) -> TextStyle): TextEdit? {
        val s = selection(content)
        if (s.first < s.last) return { it.restyled(s.first, s.last, change) }
        if (content.text.isEmpty()) return { it.withStyle(change(it.style)) }
        typing = change(shownStyle(content))
        return null
    }

    fun selectAll() {
        typing = null
        field = field.copy(selection = TextRange(0, field.text.length))
    }

    /** Zeichen vor der Schreibmarke, dessen Abstand zum nächsten das Kerning ändert; null = keine zwei Zeichen daneben. */
    fun kerningPair(content: TextContent): IntRange? {
        val s = selection(content)
        val at = s.first
        val text = content.text
        if (s.first != s.last || at == 0 || at >= text.length || text[at] == '\n' || text[at - 1] == '\n') return null
        val clusters = BreakIterator.getCharacterInstance().apply { setText(text) }
        if (!clusters.isBoundary(at)) return null
        return clusters.preceding(at) until at
    }

    fun kern(pair: IntRange, value: Float): TextEdit = { it.restyled(pair.first, pair.last + 1) { s -> s.copy(kerning = value) } }
}
