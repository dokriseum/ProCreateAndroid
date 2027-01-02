package app.atelier.text

import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.centerRight
import androidx.compose.ui.text.TextRange
import app.atelier.core.document.TextContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Bedienfeld „Text bearbeiten": eine Wahl gilt für die Markierung (Spec 13 §7.4). */
@OptIn(ExperimentalTestApi::class)
class TextEditorPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private var content by mutableStateOf(TextContent(text = "Text"))
    private val state = TextEditorState(content)

    private fun show(missing: Set<String> = emptySet()) = compose.setContent {
        TextEditorPanel(
            state, content, listOf(FontLibrary.Font("serif", "serif")), { Typeface.DEFAULT }, onEdit = { content = it(content) },
            onImportFont = {}, color = 0xFF00FF00.toInt(), onCancel = {}, onDone = {}, missing = missing,
        )
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()
    private fun select(start: Int, end: Int = start) = compose.onNodeWithTag("text-input").performTextInputSelection(TextRange(start, end))

    @Test
    fun wahlGiltFuerMarkierungUndNaechstesZeichen() {
        show()
        compose.onNodeWithTag("text-input").performTextInput("Hallo Welt")
        select(0, 5)
        tap("text-color")
        tap("text-weight")
        compose.onNodeWithTag("text-weight-900").performScrollTo().performClick()
        tap("text-font")
        tap("text-font-serif")
        val run = content.runs.single()
        assertEquals(0 to 5, run.start to run.end)
        assertEquals(listOf("serif", 900, 0xFF00FF00.toInt()), listOf(run.style.font, run.style.weight, run.style.color))
        compose.onNodeWithTag("text-bold").assertIsSelected()

        select(10)
        tap("text-underline")
        compose.onNodeWithTag("text-input").performTextInput("!")
        assertEquals("Hallo Welt!", content.text)
        assertEquals(listOf(10), content.text.indices.filter { content.styleAt(it).underline })

        tap("text-select-all")
        tap("text-italic")
        assertTrue(content.styles.all { it.italic })
        assertEquals("der Rest bleibt je Bereich", 3, content.styles.size)
    }

    @Test
    fun kerningNurZwischenZweiZeichen() {
        show()
        tap("text-page-spacing")
        compose.onNodeWithTag("text-kerning").assertIsNotEnabled()
        select(1)
        compose.onNodeWithTag("text-kerning").assertIsEnabled().performTouchInput { down(center); moveTo(centerRight); up() }
        assertEquals(listOf(true, false, false, false), content.text.indices.map { content.styleAt(it).kerning > 0.2f })
    }

    @Test
    fun vertikalRichtungUndFehlendeSchrift() {
        show(missing = setOf("file:Weg.ttf"))
        compose.onNodeWithTag("text-font-missing").assertIsDisplayed()
        tap("text-page-spacing")
        tap("text-vertical")
        tap("text-direction")
        tap("text-direction-RightToLeft")
        assertTrue(content.vertical)
        assertEquals(app.atelier.core.document.TextDirection.RightToLeft, content.direction)
        tap("text-page-style")
        compose.onNodeWithTag("text-align-Right").assertIsSelected()
    }
}
