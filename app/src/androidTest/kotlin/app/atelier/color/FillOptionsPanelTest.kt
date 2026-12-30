package app.atelier.color

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.FillBoundary
import app.atelier.core.io.settings.InterfaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Panel „Füllen" und Hinweis auf eine rechnende Füllung (Spec 13 §4.1). */
@RunWith(AndroidJUnit4::class)
class FillOptionsPanelTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun grenzeLueckeUndSymmetrieAendern() {
        var settings by mutableStateOf(InterfaceSettings())
        var closed = false
        compose.setContent {
            FillOptionsPanel(settings, hasReference = false, onChange = { settings = it }, onClose = { closed = true })
        }
        compose.onNodeWithTag("fill-boundary-Reference").assertIsSelected()
        compose.onNodeWithTag("fill-boundary-Visible").performClick().assertIsSelected()
        compose.onNodeWithTag("studio-fill-gap").performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
        compose.onNodeWithTag("fill-mirror").performClick()
        compose.runOnIdle {
            assertEquals(FillBoundary.Visible, settings.fillBoundary)
            assertEquals(8, settings.fillGapPx)
            assertTrue(settings.fillMirror)
        }
        compose.onNodeWithTag("fill-close").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun rechnendeFuellungLaesstSichAbbrechen() {
        var cancelled = 0
        compose.setContent { FillBusyBanner(onCancel = { cancelled++ }) }
        compose.onNodeWithTag("fill-cancel").performClick()
        compose.runOnIdle { assertEquals(1, cancelled) }
    }
}
