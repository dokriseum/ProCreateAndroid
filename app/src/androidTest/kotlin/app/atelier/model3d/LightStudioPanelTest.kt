package app.atelier.model3d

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
import app.atelier.core.document.Environment3D
import app.atelier.core.document.Scene3DSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Lichtstudio (Spec 08 §8): Lichter, Umgebung und Belichtung. */
@RunWith(AndroidJUnit4::class)
class LightStudioPanelTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lichterHinzufuegenDuplizierenUndLoeschen() {
        var scene by mutableStateOf(Scene3DSettings())
        compose.setContent { LightStudioPanel(scene, onChange = { scene = it }, onDone = {}) }
        assertEquals(2, scene.lights.size)
        compose.onNodeWithTag("light-add").performClick()
        compose.onNodeWithTag("light-duplicate").performClick()
        assertEquals(Scene3DSettings.MAX_LIGHTS, scene.lights.size)
        compose.onNodeWithTag("light-add").assertIsNotEnabled()
        compose.onNodeWithTag("light-3").assertExists()
        compose.onNodeWithTag("light-delete").performClick()
        assertEquals(3, scene.lights.size)
    }

    @Test
    fun intensitaetUmgebungUndBelichtung() {
        var scene by mutableStateOf(Scene3DSettings())
        var done = false
        compose.setContent { LightStudioPanel(scene, onChange = { scene = it }, onDone = { done = true }) }
        compose.onNodeWithTag("light-intensity").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        assertEquals(2f, scene.lights[0].intensity, 1e-3f)
        compose.onNodeWithTag("environment-Sunset").performScrollTo().performClick()
        assertEquals(Environment3D.Sunset, scene.environment)
        compose.onNodeWithTag("light-show-environment").performScrollTo().performClick()
        assertTrue(scene.showEnvironment)
        compose.onNodeWithTag("light-exposure").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        assertEquals(3f, scene.exposure, 1e-3f)
        compose.onNodeWithTag("light-reset").performScrollTo().performClick()
        assertEquals(1f, scene.exposure)
        assertEquals(Environment3D.Studio, scene.environment)
        assertFalse(done)
        compose.onNodeWithTag("light-studio-done").performScrollTo().performClick()
        assertTrue(done)
    }
}
