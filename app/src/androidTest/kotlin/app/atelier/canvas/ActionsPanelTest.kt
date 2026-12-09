package app.atelier.canvas

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.share.ExportOptions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Aktionen-Menü (Spec 02 §4): Einfügen und Teilen. */
@RunWith(AndroidJUnit4::class)
class ActionsPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = object : CanvasActions {
        override fun insertFile() { calls += "file" }
        override fun insertPhoto() { calls += "photo" }
        override fun share(options: ExportOptions) { calls += "share:${options.format}:${options.quality}" }
        override fun saveAs(options: ExportOptions) { calls += "save:${options.format}:${options.quality}" }
    }

    @Test
    fun einfuegenUndTeilenMitFormatUndQualitaet() {
        compose.setContent { ActionsPanel(actions, busy = false) }
        compose.onNodeWithTag("actions-insert-file").performClick()
        compose.onNodeWithTag("actions-insert-photo").performClick()
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-quality").assertDoesNotExist()
        compose.onNodeWithTag("actions-share").performClick()
        compose.onNodeWithTag("actions-format-Jpeg").performClick()
        compose.onNodeWithTag("actions-quality").performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
        compose.onNodeWithTag("actions-save").performClick()
        assertEquals(listOf("file", "photo", "share:Png:90", "save:Jpeg:70"), calls)
    }

    @Test
    fun waehrendDesErstellensGesperrt() {
        compose.setContent { ActionsPanel(actions, busy = true) }
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-share").assertIsNotEnabled()
        compose.onNodeWithTag("actions-save").assertIsNotEnabled()
    }
}
