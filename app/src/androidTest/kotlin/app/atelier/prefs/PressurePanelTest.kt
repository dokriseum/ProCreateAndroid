package app.atelier.prefs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.canvas.ActionsPanel
import app.atelier.canvas.CanvasActions
import app.atelier.core.input.PressureCurve
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.share.ExportOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Druck und Glättung (Spec 02 §4.2) und Aktionen › Einstellungen (§4). */
@RunWith(AndroidJUnit4::class)
class PressurePanelTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun griffSetzenZiehenLoeschenUndAllesZuruecksetzen() {
        var settings by mutableStateOf(InterfaceSettings())
        compose.setContent {
            Box(Modifier.size(900.dp, 800.dp)) {
                PressurePanel(settings = settings, onChange = { settings = it }, onCalibrate = {}, onClose = {})
            }
        }
        // Tippen auf freie Fläche in der Mitte setzt einen Griff auf die Kurve.
        compose.onNodeWithTag("pressure-curve").performTouchInput { click(Offset(width * 0.5f, height * 0.9f)) }
        compose.waitForIdle()
        assertEquals(3, PressureCurve.of(settings.pressureCurve).size)
        // Griff nach oben ziehen: Druck 0,5 ergibt nun mehr.
        compose.onNodeWithTag("pressure-curve").performTouchInput {
            swipe(Offset(width * 0.5f, height * 0.5f), Offset(width * 0.5f, height * 0.2f), durationMillis = 300)
        }
        compose.waitForIdle()
        assertTrue(PressureCurve.of(settings.pressureCurve).map(0.5f) > 0.7f)
        // Tippen auf den Griff: Löschen.
        compose.onNodeWithTag("pressure-curve").performTouchInput { click(Offset(width * 0.5f, height * 0.2f)) }
        compose.onNodeWithTag("pressure-handle-delete").performClick()
        compose.waitForIdle()
        assertEquals(InterfaceSettings.IDENTITY_CURVE, settings.pressureCurve)

        compose.onNodeWithTag("pressure-tip-binding").assertIsOn().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pressure-tip-binding").assertIsOff()
        compose.onNodeWithTag("pressure-reset").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pressure-tip-binding").assertIsOn()
    }

    @Test
    fun einstellungenTabSchaltetOberflaecheUndOeffnetDruck() {
        var prefs by mutableStateOf(InterfaceSettings())
        var pressureOpened = false
        val store: (InterfaceSettings) -> Unit = { prefs = it }
        val actions = object : CanvasActions {
            override fun insertFile() {}
            override fun insertPhoto() {}
            override fun share(options: ExportOptions) {}
            override fun saveAs(options: ExportOptions) {}
            override fun pressureSettings() {
                pressureOpened = true
            }
            override fun updatePrefs(prefs: InterfaceSettings) = store(prefs)
        }
        compose.setContent {
            Box(Modifier.size(900.dp, 1000.dp)) {
                ActionsPanel(actions = actions, busy = false, prefs = prefs)
            }
        }
        compose.onNodeWithTag("actions-tab-Prefs").performClick()
        compose.onNodeWithTag("prefs-light").assertIsOff().performClick()
        compose.onNodeWithTag("prefs-right-handed").performClick()
        compose.waitForIdle()
        assertTrue(prefs.lightInterface)
        assertTrue(prefs.rightHandedInterface)
        compose.onNodeWithTag("prefs-light").assertIsOn()
        compose.onNodeWithTag("actions-pressure").performClick()
        assertTrue(pressureOpened)
    }

    @Test
    fun fingerdruckUndVersatzJeStift() {
        var settings by mutableStateOf(InterfaceSettings())
        var stylus by mutableStateOf<String?>(null)
        compose.setContent {
            Box(Modifier.size(900.dp, 800.dp)) {
                PressurePanel(settings = settings, onChange = { settings = it }, onCalibrate = {}, onClose = {}, stylus = stylus)
            }
        }
        compose.onNodeWithTag("pressure-finger-influence").assertDoesNotExist()
        compose.onNodeWithTag("pressure-finger").performScrollTo().performClick()
        compose.onNodeWithTag("pressure-finger-influence").assertExists()
        assertTrue(settings.fingerPressure)
        compose.onNodeWithTag("pressure-offset-x").assertDoesNotExist()
        stylus = "stift"
        compose.onNodeWithTag("pressure-offset-x").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1.2f) }
        compose.waitForIdle()
        assertEquals(1.2f, settings.stylusOffsets.getValue("stift").x, 1e-4f)
    }
}
