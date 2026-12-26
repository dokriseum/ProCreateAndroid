package app.atelier.canvas

import android.app.UiAutomation
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.MainActivity
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.settings.InterfaceStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Malfläche frei halten (Spec 13 §8.1): Ränder, zurücktretende Leisten, offene Panels und die Zurück-Geste. */
@RunWith(AndroidJUnit4::class)
class CanvasSpaceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val settings = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, MainActivity.SETTINGS_FILE)
    private var before: ByteArray? = null
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun merken() {
        before = settings.takeIf { it.exists() }?.readBytes()
    }

    @After
    fun aufraeumen() {
        if (::scenario.isInitialized) scenario.close()
        shell("cmd overlay disable $CUTOUT")
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        before?.let(settings::writeBytes) ?: settings.delete()
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun open(prefs: InterfaceSettings) {
        InterfaceStore(settings).save(prefs)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        SystemClock.sleep(1500)  // Oberfläche und Gerät bereit
    }

    private fun shown(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }

    private fun stroke(x0: Float, y0: Float, x1: Float, y1: Float, whileDown: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            automation.injectInputEvent(event, true)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, x0, y0)
        for (s in 1..10) {
            SystemClock.sleep(16)
            send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * s / 10, y0 + (y1 - y0) * s / 10)
        }
        whileDown()
        send(MotionEvent.ACTION_UP, x1, y1)
    }

    private fun back() {
        automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        SystemClock.sleep(400)
        compose.waitForIdle()
    }

    /** Alles Bedienbare liegt in der Fläche, die Ausschnitt und Systemleisten frei lassen. */
    private fun assertControlsInSafeArea(where: String) {
        lateinit var free: androidx.compose.ui.geometry.Rect
        var cutout = false
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            val insets = WindowInsetsCompat.toWindowInsetsCompat(view.rootWindowInsets)
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val c = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            cutout = c.left + c.top + c.right + c.bottom > 0
            free = androidx.compose.ui.geometry.Rect(
                i.left.toFloat(), i.top.toFloat(), view.width - i.right.toFloat(), view.height - i.bottom.toFloat(),
            )
        }
        assertTrue("$where: kein Kameraausschnitt simuliert", cutout)
        val controls = compose.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) or SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) or
                hasTestTag("topbar") or hasTestTag("sidebar"),
        ).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced && !it.boundsInWindow.isEmpty }
        assertTrue("$where: ${controls.size} Bedienelemente", controls.size > 8)
        for (node in controls) {
            val b = node.boundsInWindow
            assertTrue(
                "$where: ${node.config} bei $b, frei ist $free",
                b.left >= free.left - 1 && b.top >= free.top - 1 && b.right <= free.right + 1 && b.bottom <= free.bottom + 1,
            )
        }
    }

    @Test
    fun keinBedienelementUnterAusschnittOderSystemleisten() {
        shell("cmd overlay enable $CUTOUT")
        SystemClock.sleep(1500)
        for (edges in listOf(true, false)) {
            open(InterfaceSettings(keepEdgesFree = edges, calibrated = true))
            for (turn in listOf(UiAutomation.ROTATION_FREEZE_0, UiAutomation.ROTATION_FREEZE_90, UiAutomation.ROTATION_FREEZE_270)) {
                automation.setRotation(turn)
                SystemClock.sleep(1500)
                compose.waitForIdle()
                var portrait = false
                scenario.onActivity { portrait = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
                val where = "${if (portrait) "hoch" else "quer"} $turn, Rand frei: $edges"
                assertControlsInSafeArea(where)
                for (tag in listOf("topbar-actions", "topbar-layers", "topbar-color")) {
                    compose.onNodeWithTag(tag).performClick()
                    assertControlsInSafeArea("$where, $tag")
                    compose.onNodeWithTag(tag).performClick()
                }
            }
            scenario.close()
        }
    }

    @Test
    fun leistenTretenBeimStrichZurueckUndKommenWieder() {
        open(InterfaceSettings(calibrated = true))
        assertTrue(shown("topbar"))
        stroke(1000f, 700f, 1500f, 900f) {
            SystemClock.sleep(300)
            compose.waitForIdle()
            assertTrue("obere Leiste über der Leinwand", !shown("topbar"))
            assertTrue("Seitenleiste neben der Leinwand", shown("sidebar"))
        }
        compose.waitUntil(3000) { shown("topbar") }
        // Von Hand ausgeblendet bleibt ausgeblendet.
        compose.onNodeWithTag("topbar-actions").performClick()
        compose.onNodeWithTag("actions-tab-Canvas").performClick()
        compose.onNodeWithTag("actions-fullscreen").performScrollTo().performClick()
        stroke(1000f, 900f, 1500f, 1100f)
        SystemClock.sleep(1200)
        compose.onNodeWithTag("topbar").assertDoesNotExist()
    }

    @Test
    fun panelBleibtBeimMalenOffenOderSchliesst() {
        open(InterfaceSettings(calibrated = true, keepPanelsOpen = true, autoHideBars = false))
        compose.onNodeWithTag("topbar-layers").performClick()
        stroke(900f, 800f, 1300f, 900f)
        SystemClock.sleep(300)
        compose.onNodeWithTag("layer-panel").assertExists()
        compose.onNodeWithTag("history-undo").performClick()  // der Strich ist da
        compose.onNodeWithTag("history-banner").assertExists()
        scenario.close()

        open(InterfaceSettings(calibrated = true, autoHideBars = false))
        compose.onNodeWithTag("topbar-layers").performClick()
        stroke(900f, 800f, 1300f, 900f)
        compose.waitForIdle()
        compose.onNodeWithTag("layer-panel").assertDoesNotExist()
    }

    @Test
    fun zurueckSchliesstDasInnersteZuerst() {
        open(InterfaceSettings(calibrated = true))
        compose.onNodeWithTag("topbar-selection").performClick()
        compose.onNodeWithTag("tool-paint").performClick()
        compose.onNodeWithTag("tool-paint").performClick()
        compose.onNodeWithTag("brush-shelf-title").performClick()
        compose.onNodeWithTag("brush-search").assertDoesNotExist()
        back()  // Ansicht „Bibliotheken“
        compose.onNodeWithTag("brush-search").assertExists()
        back()  // Bibliothek
        compose.onNodeWithTag("brush-library").assertDoesNotExist()
        compose.onNodeWithTag("topbar-selection").performClick()
        compose.onNodeWithTag("topbar-layers").performClick()
        back()  // Ebenen
        compose.onNodeWithTag("layer-panel").assertDoesNotExist()
        compose.onNodeWithTag("selection-bar").assertExists()
        back()  // Auswahl
        compose.onNodeWithTag("selection-bar").assertDoesNotExist()
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        back()  // Leinwand
        val end = SystemClock.uptimeMillis() + 10_000
        while (scenario.state != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < end) SystemClock.sleep(100)
        assertEquals(Lifecycle.State.DESTROYED, scenario.state)
    }

    private companion object {
        const val CUTOUT = "com.android.internal.display.cutout.emulation.tall"
    }
}
