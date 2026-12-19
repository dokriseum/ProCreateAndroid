package app.atelier.canvas

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.io.settings.GestureSettings
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.prefs.AdvancedSettingsPanel
import app.atelier.quickmenu.QuickMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Barrierefreiheit (R01 §3), QuickMenu-Profile (§7) und Erweiterte Einstellungen (§8.3). */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val down = SystemClock.uptimeMillis()

    private fun event(action: Int, vararg points: Pair<Int, Offset>): MotionEvent {
        val props = points.map { (id, _) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = points.map { (_, p) -> MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 1f } }
        return MotionEvent.obtain(down, down + 10, action, points.size, props.toTypedArray(), coords.toTypedArray(), 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    private fun pointerAction(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    @Test
    fun tippAssistenzLaesstNurDenErstenZeigerDurch() {
        val assist = TapAssist()
        val a = Offset(10f, 10f)
        val b = Offset(300f, 300f)
        val d = event(MotionEvent.ACTION_DOWN, 0 to a)
        assertSame(d, assist.filter(d))
        assertNull("zweiter Finger zählt nicht", assist.filter(event(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), 0 to a, 1 to b)))
        val move = assist.filter(event(MotionEvent.ACTION_MOVE, 0 to Offset(20f, 25f), 1 to b))
        assertNotNull(move)
        assertEquals(1, move!!.pointerCount)
        assertEquals(20f, move.x, 1e-3f)
        assertEquals(25f, move.y, 1e-3f)
        // Der erste hebt ab: die Berührung endet, auch wenn der zweite liegen bleibt.
        val up = assist.filter(event(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), 0 to Offset(20f, 25f), 1 to b))
        assertEquals(MotionEvent.ACTION_UP, up!!.actionMasked)
        assertNull(assist.filter(event(MotionEvent.ACTION_MOVE, 1 to b)))
        assertNull(assist.filter(event(MotionEvent.ACTION_UP, 1 to b)))
        // Neue Berührung beginnt von vorn.
        val again = event(MotionEvent.ACTION_DOWN, 3 to a)
        assertSame(again, assist.filter(again))
    }

    @Test
    fun begleiterSchaltetModiUndVerschiebt() {
        var mode by mutableStateOf(SingleTouchMode.None)
        var undone = 0
        var fitted = 0
        var moved = Offset.Zero
        var released = false
        compose.setContent {
            SingleTouchCompanion(
                mode = mode, canUndo = true, canRedo = false,
                onUndo = { undone++ }, onRedo = {}, onMode = { mode = it }, onFit = { fitted++ },
                onMoveBy = { moved += it }, onMoved = { released = true },
            )
        }
        compose.onNodeWithTag("companion-zoom").performClick()
        assertEquals(SingleTouchMode.Zoom, mode)
        compose.onNodeWithTag("companion-zoom").assertIsSelected()
        compose.onNodeWithTag("companion-rotate").performClick()
        assertEquals(SingleTouchMode.Rotate, mode)
        compose.onNodeWithTag("companion-rotate").performClick()
        assertEquals("erneut tippen schaltet aus", SingleTouchMode.None, mode)
        compose.onNodeWithTag("companion-undo").performClick()
        compose.onNodeWithTag("companion-redo").performClick()
        compose.onNodeWithTag("companion-fit").performClick()
        assertEquals(1, undone)
        assertEquals(1, fitted)
        compose.onNodeWithTag("companion-grip").performTouchInput { swipe(center, center + Offset(120f, -60f), 300) }
        assertTrue(moved.x > 60f && moved.y < -20f)
        assertTrue(released)
    }

    @Test
    fun profilUmbenennenUndLoeschen() {
        var settings by mutableStateOf(GestureSettings().addQuickMenu("Zwei"))
        compose.setContent {
            Box(Modifier.size(900.dp, 700.dp)) {
                val s = settings
                QuickMenu(
                    set = s.quickMenu, setNames = s.quickMenus.map { it.name }, center = Offset(400f, 400f),
                    width = 1200f, height = 1000f, highlighted = null,
                    onAction = {}, onAssign = { _, _ -> }, onSwitchSet = { settings = s.copy(activeQuickMenu = it) },
                    onNewSet = {}, onDismiss = {},
                    activeSet = s.activeQuickMenu,
                    onRenameSet = { i, name -> settings = s.renameQuickMenu(i, name) },
                    onDeleteSet = { settings = s.deleteQuickMenu(it) },
                )
            }
        }
        compose.onNodeWithTag("quickmenu-title").performTouchInput { doubleClick() }
        compose.onNodeWithTag("quickmenu-rename-field").performTextReplacement("Skizzen")
        compose.onNodeWithTag("quickmenu-rename-ok").performClick()
        assertEquals("Skizzen", settings.quickMenu.name)
        compose.onNodeWithTag("quickmenu-title").performClick()
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_WAIT_MS)
        compose.onNodeWithTag("quickmenu-delete-set").performClick()
        assertEquals(1, settings.quickMenus.size)
        assertEquals("QuickMenu", settings.quickMenu.name)
    }

    @Test
    fun erweiterteEinstellungenSchalten() {
        var prefs by mutableStateOf(InterfaceSettings())
        compose.setContent { AdvancedSettingsPanel(settings = prefs, onChange = { prefs = it }, onClose = {}) }
        compose.onNodeWithTag("advanced-simplified-undo").assertIsOn().performClick()
        assertFalse(prefs.simplifiedUndo)
        compose.onNodeWithTag("advanced-fit-inside").assertIsOff().performClick()
        compose.onNodeWithTag("advanced-remember-view").performClick()
        compose.onNodeWithTag("advanced-timelapse-off").performClick()
        assertTrue("einpassen", prefs.fitWithinInterface)
        assertTrue("merken", prefs.rememberCanvasView)
        assertTrue("zeitraffer", prefs.timelapseDisabled)
        compose.onNodeWithTag("advanced-speed-distance").performSemanticsAction(SemanticsActions.SetProgress) { it(4020f) }
        assertEquals("auf 50 gerundet", 4000, prefs.speedDistancePx)
    }

    private companion object {
        /** Ein Tipp auf den Titel zählt erst nach der Doppeltipp-Wartezeit (Doppeltippen benennt um). */
        const val DOUBLE_TAP_WAIT_MS = 400L
    }
}
