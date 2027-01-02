package app.atelier.quickmenu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.io.settings.GestureFunction
import app.atelier.core.io.settings.GestureSettings
import app.atelier.core.io.settings.GestureTrigger
import app.atelier.core.io.settings.QuickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** QuickMenu (Spec 02 §5), Kopieren-&-Einfügen-Menü (§6) und Gestensteuerung (§3.1). */
@RunWith(AndroidJUnit4::class)
class QuickMenuTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun feldAusfuehrenNeuBelegenUndSetWechseln() {
        var settings by mutableStateOf(GestureSettings())
        val run = mutableListOf<QuickAction>()
        var dismissed = false
        compose.setContent {
            Box(Modifier.size(900.dp, 700.dp)) {
                val s = settings
                QuickMenu(
                    set = s.quickMenu,
                    setNames = s.quickMenus.map { it.name },
                    center = Offset(400f, 400f),
                    width = 1200f,
                    height = 1000f,
                    highlighted = null,
                    onAction = { run += it },
                    onAssign = { slot, a -> settings = s.withQuickMenu(s.activeQuickMenu, s.quickMenu.withSlot(slot, a)) },
                    onSwitchSet = { settings = s.copy(activeQuickMenu = it) },
                    onNewSet = { settings = s.addQuickMenu("Zwei") },
                    onDismiss = { dismissed = true },
                )
            }
        }
        compose.onNodeWithTag("quickmenu-slot-0").performClick()
        assertEquals(listOf(QuickAction.NewLayer), run)
        // Langes Drücken belegt neu.
        compose.onNodeWithTag("quickmenu-slot-2").performTouchInput { longClick() }
        compose.onNodeWithTag("quickmenu-assign-Transform").performScrollTo().performClick()
        assertEquals(QuickAction.Transform, settings.quickMenu.slots[2])
        // Titel: neues Set anlegen, zurückwechseln.
        compose.onNodeWithTag("quickmenu-title").performClick()
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_WAIT_MS)
        compose.onNodeWithTag("quickmenu-new-set").performClick()
        assertEquals(2, settings.quickMenus.size)
        assertEquals("Zwei", settings.quickMenu.name)
        compose.onNodeWithTag("quickmenu-title").performClick()
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_WAIT_MS)
        compose.onNodeWithTag("quickmenu-set-0").performClick()
        assertEquals(0, settings.activeQuickMenu)
        assertFalse(dismissed)
        compose.onNodeWithTag("quickmenu").performTouchInput { click(Offset(20f, 20f)) }
        assertTrue("Tipp daneben schließt", dismissed)
    }

    @Test
    fun kopierenMenueMitNummernUndGesperrtemEinfuegen() {
        val picked = mutableListOf<CopyPasteAction>()
        compose.setContent { CopyPasteMenu(canPaste = false, onAction = { picked += it }) }
        compose.onNodeWithTag("copy-menu-Copy").performClick()
        compose.onNodeWithTag("copy-menu-CutPaste").performClick()
        compose.onNodeWithTag("copy-menu-Paste").assertIsNotEnabled()
        assertEquals(listOf(CopyPasteAction.Copy, CopyPasteAction.CutPaste), picked)
    }

    @Test
    fun gestensteuerungZeigtKonflikteUndAllgemeines() {
        var settings by mutableStateOf(GestureSettings())
        var closed = false
        compose.setContent {
            GestureSettingsPanel(settings = settings, onChange = { settings = it }, onClose = { closed = true })
        }
        compose.onNodeWithTag("gesture-category-QuickMenu").performClick()
        compose.onNodeWithTag("gesture-QuickMenu-TouchHold").assertIsOff().performClick()
        assertTrue(settings.isBound(GestureFunction.Eyedropper, GestureTrigger.TouchHold))
        compose.onNodeWithTag("gesture-QuickMenu-TouchHold-conflict").assertIsDisplayed()
        compose.onNodeWithTag("gesture-category-QuickMenu-conflict", useUnmergedTree = true).assertIsDisplayed()
        // Pipette gibt den Auslöser ab: Konflikt weg, QuickMenu übernimmt.
        compose.onNodeWithTag("gesture-category-Eyedropper").performClick()
        compose.onNodeWithTag("gesture-Eyedropper-TouchHold").assertIsOn().performClick()
        assertTrue(settings.conflicts.isEmpty())
        assertTrue(settings.isBound(GestureFunction.QuickMenu, GestureTrigger.TouchHold))
        compose.onNodeWithTag("gesture-Eyedropper-delay").assertIsDisplayed()
        compose.onNodeWithTag("gesture-Eyedropper-layer-only").assertIsOff().performClick()
        assertTrue(settings.eyedropperLayerOnly)
        compose.onNodeWithTag("gesture-category-General").performScrollTo().performClick()
        compose.onNodeWithTag("gesture-finger-painting").assertIsOn().performClick()
        assertFalse(settings.fingerPainting)
        compose.onNodeWithTag("gesture-palm-Fine").performClick()
        assertEquals(app.atelier.core.io.settings.PalmRejection.Fine, settings.palmRejection)
        compose.onNodeWithTag("gesture-settings-done").performClick()
        assertTrue(closed)
    }

    private companion object {
        /** Ein Tipp auf den Titel zählt erst nach der Doppeltipp-Wartezeit (Doppeltippen benennt um). */
        const val DOUBLE_TAP_WAIT_MS = 400L
    }
}
