package app.atelier.text

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextEditorStateTest {
    private var content = TextContent(text = "Text")
    private val state = TextEditorState(content)
    private val bold: (TextStyle) -> TextStyle = { it.copy(weight = 700) }

    private fun type(text: String, caret: Int = text.length, end: Int = caret) {
        state.input(TextFieldValue(text, TextRange(caret, end)))?.let { content = it(content) }
    }

    private fun restyle(change: (TextStyle) -> TextStyle) {
        state.restyle(content, change)?.let { content = it(content) }
    }

    private fun bolds() = content.text.indices.filter { content.styleAt(it).bold }

    @Test
    fun `beim Oeffnen gilt die Wahl fuer alles`() {
        restyle(bold)
        assertTrue(content.style.bold && content.runs.isEmpty())
        type("Neu")
        assertEquals(listOf(0, 1, 2), bolds())
    }

    @Test
    fun `mit Markierung nur fuer sie, sonst fuer das naechste Zeichen`() {
        type("Hallo Welt")
        type("Hallo Welt", 0, 5)
        restyle(bold)
        assertEquals((0..4).toList(), bolds())
        assertTrue(state.shownStyle(content).bold)

        type("Hallo Welt")
        assertFalse(state.shownStyle(content).bold)
        restyle(bold)
        assertTrue(state.shownStyle(content).bold, "angezeigt, bevor etwas geschrieben ist")
        assertEquals((0..4).toList(), bolds())
        type("Hallo Welt!")
        type("Hallo Welt!!")
        assertEquals((0..4) + listOf(10, 11), bolds())
    }

    @Test
    fun `Versetzen der Schreibmarke verwirft die Wahl, Loeschen nicht`() {
        type("abc")
        restyle(bold)
        type("abc", 1)
        type("aXbc", 2)
        assertEquals(emptyList<Int>(), bolds())
        restyle(bold)
        type("abc", 1)
        type("aYbc", 2)
        assertEquals(listOf(1), bolds())
    }

    @Test
    fun `Kerning zwischen zwei Zeichen`() {
        type("AV\nx")
        assertNull(state.kerningPair(content), "am Ende")
        type("AV\nx", 2)
        assertNull(state.kerningPair(content), "am Zeilenende")
        type("AV\nx", 0, 2)
        assertNull(state.kerningPair(content), "mit Markierung")
        type("AV\nx", 1)
        val pair = state.kerningPair(content)!!
        assertEquals(0..0, pair)
        content = state.kern(pair, -0.2f)(content)
        assertEquals(listOf(-0.2f, 0f, 0f, 0f), content.text.indices.map { content.styleAt(it).kerning })
    }

    @Test
    fun `Richtung wechselt den Zeilenanfang`() {
        val rtl = content.turned(TextDirection.RightToLeft)
        assertEquals(TextAlign.Right, rtl.align)
        assertEquals(content, rtl.turned(TextDirection.Auto))
        assertEquals(TextAlign.Center, content.copy(align = TextAlign.Center).turned(TextDirection.RightToLeft).align)
    }
}
