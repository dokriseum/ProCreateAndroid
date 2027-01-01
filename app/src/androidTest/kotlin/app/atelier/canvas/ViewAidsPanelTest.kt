package app.atelier.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.io.settings.InterfaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Panel „Ansicht" (Spec 13 §2.2). */
@RunWith(AndroidJUnit4::class)
class ViewAidsPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(ViewAidsState())
    private var settings by mutableStateOf(InterfaceSettings())
    private var canTrace by mutableStateOf(true)
    private var flat by mutableStateOf(true)
    private var upright = 0

    private fun show() = compose.setContent {
        ViewAidsPanel(state, settings, canTrace, flat, { state = it }, { settings = it }, { upright++ }, {})
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private fun slide(tag: String, value: Float) =
        compose.onNodeWithTag("studio-$tag").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    @Test
    fun hilfenSchaltenUndEinstellen() {
        show()
        compose.onNodeWithTag("studio-view-contrast").assertDoesNotExist()
        tap("view-values")
        slide("view-contrast", 1.5f)
        tap("view-trace")
        slide("view-trace-strength", 0.5f)
        tap("view-mirror")
        tap("view-lock-rotation")
        tap("view-flick")
        tap("view-smooth")
        tap("view-upright")
        compose.runOnIdle {
            assertEquals(ViewAidsState(values = true, trace = true, mirrored = true), state)
            assertEquals(1.5f, settings.valueContrast, 1e-4f)
            assertEquals(0.5f, settings.traceStrength, 1e-4f)
            assertTrue(settings.lockRotation && settings.smoothZoom && !settings.flickToFit)
            assertEquals(1, upright)
        }
    }

    @Test
    fun nichtVerfuegbaresIstGesperrt() {
        show()
        compose.runOnIdle { canTrace = false }
        compose.onNodeWithTag("view-trace").assertIsNotEnabled()
        compose.runOnIdle { flat = false }
        compose.onNodeWithTag("view-values").assertIsNotEnabled()
        compose.onNodeWithTag("view-mirror").assertIsNotEnabled()
    }
}
