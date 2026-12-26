package app.atelier.canvas

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fingergesten in der laufenden App (Spec 02 §2–3): echte Mehrfinger-Events über UiAutomation eingespeist.
 * Bildschirmfotos landen zur Sichtprüfung in den App-Dateien (Ordner gestures).
 */
@RunWith(AndroidJUnit4::class)
class CanvasGesturesTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun inject(down: Long, time: Long, action: Int, points: List<Pair<Float, Float>>) {
        val props = points.indices.map { i ->
            MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }.toTypedArray()
        val coords = points.map { (x, y) ->
            MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.05f; touchMajor = 20f }
        }.toTypedArray()
        val event = MotionEvent.obtain(down, time, action, points.size, props, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0)
        automation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun pointer(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    /** Zwei Finger von start nach end in steps Schritten, mit Pause pro Schritt (echte Zeit für die Gestenlogik). */
    private fun twoFingers(start: List<Pair<Float, Float>>, end: List<Pair<Float, Float>>, steps: Int, stepMs: Long) {
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, start.take(1))
        inject(down, down + 10, pointer(MotionEvent.ACTION_POINTER_DOWN, 1), start)
        var current = start
        for (s in 1..steps) {
            SystemClock.sleep(stepMs)
            val t = s.toFloat() / steps
            current = start.zip(end) { (sx, sy), (ex, ey) -> (sx + (ex - sx) * t) to (sy + (ey - sy) * t) }
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, current)
        }
        val up = SystemClock.uptimeMillis()
        inject(down, up, pointer(MotionEvent.ACTION_POINTER_UP, 1), current)
        inject(down, up + 5, MotionEvent.ACTION_UP, current.take(1))
    }

    private fun tap(fingers: Int, x: Float, y: Float) {
        val points = (0 until fingers).map { (x + it * 80f) to y }
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, points.take(1))
        for (i in 1 until fingers) inject(down, down + i * 5L, pointer(MotionEvent.ACTION_POINTER_DOWN, i), points.take(i + 1))
        val up = down + 60
        for (i in fingers - 1 downTo 1) inject(down, up + (fingers - i) * 5L, pointer(MotionEvent.ACTION_POINTER_UP, i), points.take(i + 1))
        inject(down, up + 40, MotionEvent.ACTION_UP, points.take(1))
    }

    private fun drawFingerStroke(x0: Float, y: Float, x1: Float) {
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, listOf(x0 to y))
        for (s in 1..10) {
            SystemClock.sleep(16)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf((x0 + (x1 - x0) * s / 10) to y))
        }
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(x1 to y))
    }

    /** Nach einem Strich kommen die zurückgetretenen Leisten erst nach einer Pause wieder (Spec 13 §8.1). */
    private fun awaitBars() {
        SystemClock.sleep(300)
        compose.waitUntil(3000) { compose.onAllNodesWithTag("topbar").fetchSemanticsNodes().any { it.layoutInfo.isPlaced } }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(300)
        val dir = File(compose.activity.getExternalFilesDir(null), "gestures").apply { mkdirs() }
        automation.takeScreenshot()?.let { bitmap ->
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun zoomDrehenEinpassenRueckgaengigUndVollbild() {
        compose.waitForIdle()
        SystemClock.sleep(1500)  // Oberfläche und Gerät bereit
        val cx = 1280f
        val cy = 800f
        drawFingerStroke(cx - 300f, cy, cx + 300f)
        SystemClock.sleep(200)
        screenshot("1_strich")

        // Auseinanderziehen und dabei drehen: Zoom und Winkel werden eingeblendet.
        twoFingers(listOf((cx - 100f) to cy, (cx + 100f) to cy), listOf((cx - 250f) to (cy - 120f), (cx + 250f) to (cy + 120f)), 12, 30)
        compose.onNode(hasText("°", substring = true) and hasAnyAncestor(hasTestTag("viewport-hud"))).assertExists()
        screenshot("2_zoom_gedreht")

        // Schnelles Zusammenziehen passt wieder ein.
        twoFingers(listOf((cx - 400f) to cy, (cx + 400f) to cy), listOf((cx - 60f) to cy, (cx + 60f) to cy), 4, 20)
        screenshot("3_eingepasst")

        // Zwei-Finger-Tipp nimmt den Strich zurück, Banner erscheint.
        tap(2, cx, cy + 300f)
        compose.onNode(hasText("Undo", substring = true) and hasAnyAncestor(hasTestTag("history-banner"))).assertExists()
        screenshot("4_rueckgaengig")

        // Vier-Finger-Tipp: Vollbild, Ausgang oben links.
        tap(4, cx - 200f, cy + 300f)
        compose.onNodeWithTag("fullscreen-exit").performClick()
        compose.onNodeWithTag("topbar").assertExists()
    }

    /** Ein Finger von (x0, y0) nach (x1, y1). */
    private fun drag(x0: Float, y0: Float, x1: Float, y1: Float) {
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, listOf(x0 to y0))
        for (s in 1..10) {
            SystemClock.sleep(16)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf((x0 + (x1 - x0) * s / 10) to (y0 + (y1 - y0) * s / 10)))
        }
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(x1 to y1))
    }

    @Test
    fun auswahlRechteckAufziehenUndAufheben() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        compose.onNodeWithTag("topbar-selection").performClick()
        compose.onNodeWithTag("selection-mode-Rectangle").performClick()
        compose.onNodeWithTag("selection-feather").assertIsNotEnabled()  // noch keine Auswahl
        drag(900f, 500f, 1500f, 900f)
        compose.waitForIdle()
        compose.onNodeWithTag("selection-feather").assertIsEnabled()
        SystemClock.sleep(300)
        screenshot("5_auswahl")
        compose.onNodeWithTag("selection-clear").performClick()
        compose.onNodeWithTag("selection-feather").assertIsNotEnabled()
        // Zurück zum Malen: die Leiste verschwindet.
        compose.onNodeWithTag("tool-paint").performClick()
        compose.onNodeWithTag("selection-bar").assertDoesNotExist()
    }

    @Test
    fun transformierenVerschiebtUndUebernimmt() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        drawFingerStroke(900f, 600f, 1300f)
        awaitBars()
        compose.onNodeWithTag("topbar-transform").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("transform-bar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("transform-overlay").assertExists()
        drag(1100f, 600f, 1100f, 900f)  // im Rahmen: verschieben
        compose.waitForIdle()
        SystemClock.sleep(300)
        screenshot("6_transformieren")
        compose.onNodeWithTag("transform-mode-Warp").performClick()
        compose.onNodeWithTag("topbar-transform").performClick()  // übernehmen
        compose.onNodeWithTag("transform-bar").assertDoesNotExist()
    }

    @Test
    fun zuschneidenOeffnenAbbrechenUndAnwenden() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        compose.onNodeWithTag("topbar-actions").performClick()
        compose.onNodeWithTag("actions-tab-Canvas").performClick()
        compose.onNodeWithTag("actions-crop").performClick()
        compose.onNodeWithTag("crop-panel").assertExists()
        compose.onNodeWithTag("crop-apply").assertIsNotEnabled()  // unverändert
        compose.onNodeWithTag("crop-cancel").performClick()
        compose.onNodeWithTag("crop-panel").assertDoesNotExist()
        // Kleinere Breite eingeben und anwenden: die Leinwand öffnet neu mit der neuen Größe.
        compose.onNodeWithTag("topbar-actions").performClick()
        compose.onNodeWithTag("actions-tab-Canvas").performClick()
        compose.onNodeWithTag("actions-crop").performClick()
        // Eine andere Breite als die jetzige (die Leinwand kann aus einem früheren Lauf schon zugeschnitten sein).
        val current = compose.onNodeWithTag("crop-width").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.toInt()
        compose.onNodeWithTag("crop-width").performTextReplacement((if (current > 600) current - 100 else current + 100).toString())
        compose.onNodeWithTag("crop-apply").assertIsEnabled().performClick()
        compose.waitUntil(10000) { compose.activityRule.scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
    }

    @Test
    fun anpassungWaehlenWischenUndAnwenden() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        drawFingerStroke(900f, 600f, 1500f)
        awaitBars()
        compose.onNodeWithTag("topbar-adjust").performClick()
        compose.onNodeWithTag("adjust-GaussianBlur").performClick()
        compose.onNodeWithTag("adjust-panel").assertExists()
        drag(800f, 900f, 1300f, 900f)  // waagerecht: Stärke erhöhen
        compose.waitForIdle()
        compose.onNode(hasText("%", substring = true) and hasTestTag("adjust-percent")).assertExists()
        SystemClock.sleep(500)
        screenshot("7_anpassung")
        compose.onNodeWithTag("adjust-apply").performClick()
        compose.onNodeWithTag("adjust-panel").assertDoesNotExist()
    }

    @Test
    fun verfluessigenSchiebtUndWirdAngewendet() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        drawFingerStroke(900f, 600f, 1500f)
        awaitBars()
        compose.onNodeWithTag("topbar-adjust").performClick()
        compose.onNodeWithTag("adjust-Liquify").performScrollTo().performClick()
        compose.onNodeWithTag("adjust-panel").assertExists()
        compose.onNodeWithTag("adjust-panel-mode-Pen").assertDoesNotExist()  // immer Ebene
        compose.onNodeWithTag("adjust-liquify-TwirlLeft").performClick()
        compose.onNodeWithTag("adjust-liquify-Push").performClick()
        drag(1200f, 560f, 1200f, 760f)  // quer über den Strich schieben
        compose.waitForIdle()
        SystemClock.sleep(500)
        screenshot("8_verfluessigen")
        compose.onNodeWithTag("adjust-apply").performClick()
        compose.onNodeWithTag("adjust-panel").assertDoesNotExist()
    }

    private fun hover(action: Int, x: Float, y: Float, buttons: Int = 0) {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, 1, props, coords, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
        automation.injectInputEvent(event, true)
        event.recycle()
    }

    /** Drei Finger, dann nimmt das System die Berührung an sich: einmal erklären, wo man das abschaltet (Spec 13 §2.1). */
    @Test
    fun abgebrochenerDreiFingerGriffZeigtDenHinweisEinmal() {
        File(compose.activity.filesDir, "einstellungen.json").delete()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        SystemClock.sleep(1500)
        fun grab() {
            val points = listOf(1000f to 800f, 1100f to 800f, 1200f to 800f)
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, points.take(1))
            inject(down, down + 5, pointer(MotionEvent.ACTION_POINTER_DOWN, 1), points.take(2))
            inject(down, down + 10, pointer(MotionEvent.ACTION_POINTER_DOWN, 2), points)
            inject(down, down + 40, MotionEvent.ACTION_CANCEL, points)
            compose.waitForIdle()
        }
        grab()
        compose.onNodeWithTag("screenshot-hint-close").performClick()
        grab()
        compose.onNodeWithTag("screenshot-hint-close").assertDoesNotExist()
        // Danach malt der Finger normal weiter.
        drawFingerStroke(1000f, 700f, 1400f)
        SystemClock.sleep(300)
        tap(2, 1280f, 1100f)
        compose.onNode(hasText("Undo", substring = true) and hasAnyAncestor(hasTestTag("history-banner"))).assertExists()
    }

    /** Stift schwebt, zwei Finger spreizen: die Größe ändert sich, die Ansicht nicht. */
    @Test
    fun spreizenNebenDemSchwebendenStiftAendertDieGroesse() {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        hover(MotionEvent.ACTION_HOVER_ENTER, 1500f, 500f)
        hover(MotionEvent.ACTION_HOVER_MOVE, 1505f, 500f)
        twoFingers(listOf(1000f to 900f, 1100f to 900f), listOf(950f to 900f, 1300f to 900f), 8, 20)
        val size = compose.activity.getString(app.atelier.R.string.hover_values, 0, 0).substringBefore(' ')
        compose.onNode(hasText(size, substring = true) and hasAnyAncestor(hasTestTag("history-banner"))).assertExists()
        compose.onNodeWithTag("viewport-hud").assertDoesNotExist()
        screenshot("schweben_groesse")
        hover(MotionEvent.ACTION_HOVER_EXIT, 1505f, 500f)
    }
}
