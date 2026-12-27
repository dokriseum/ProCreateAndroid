package app.atelier.paper

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.Background
import app.atelier.core.document.Paper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Papier der Leinwand (Spec 13 §3.2): Auswahl, Regler und Farbe. */
@RunWith(AndroidJUnit4::class)
class PaperPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private var paper by mutableStateOf<Paper?>(null)
    private var background by mutableStateOf(Background())
    private var photos = 0

    private fun open() = compose.setContent {
        PaperPanel(
            paper = paper,
            background = background,
            currentArgb = 0xFF336699.toInt(),
            thumbnail = { null },
            onPaper = { paper = it },
            onColor = { background = background.copy(color = it) },
            onPhoto = { photos++ },
            onClose = {},
            custom = listOf("form-0123456789abcdef", "korn-0123456789abcdef"),
        )
    }

    private fun slide(tag: String, value: Float) =
        compose.onNodeWithTag("studio-$tag").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    @Test
    fun texturReglerUndAbschalten() {
        open()
        compose.onNodeWithTag("studio-paper-strength").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("studio-paper-leinwand").performScrollTo().performClick()
        compose.onNodeWithTag("studio-paper-strength").performScrollTo().assertIsEnabled()
        slide("paper-scale", 0.75f)
        slide("paper-strength", 0.9f)
        slide("paper-tooth", 0.1f)
        slide("paper-visibility", 0f)
        compose.waitForIdle()
        assertEquals(Paper("leinwand", 2f, 0.9f, 0.1f, 0f), paper)
        // Eine andere Textur behält die Einstellungen; Formen stehen nicht zur Wahl.
        compose.onNodeWithTag("studio-paper-form-0123456789abcdef").assertDoesNotExist()
        compose.onNodeWithTag("studio-paper-korn-0123456789abcdef").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(Paper("korn-0123456789abcdef", 2f, 0.9f, 0.1f, 0f), paper)
        compose.onNodeWithTag("studio-paper-none").performScrollTo().performClick()
        compose.waitForIdle()
        assertNull(paper)
    }

    @Test
    fun farbeUndFoto() {
        open()
        compose.onNodeWithTag("paper-photo").performScrollTo().performClick()
        assertEquals(1, photos)
        compose.onNodeWithTag("paper-color-0").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("paper-color-3").performClick()
        compose.onNodeWithTag("paper-color-3").assertIsSelected()
        compose.onNodeWithTag("paper-color-current").performClick()
        compose.waitForIdle()
        assertEquals(0xFF336699.toInt(), background.color)
    }

    @Test
    fun helligkeitEinesFotos() {
        val bitmap = Bitmap.createBitmap(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0, 0xFFFF0000.toInt()), 2, 2, Bitmap.Config.ARGB_8888)
        assertEquals(listOf(0, 255, 255, 76), bitmap.luminance().map { it.toInt() and 0xFF })
    }
}
