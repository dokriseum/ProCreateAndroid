package app.atelier.benchmark

import android.content.Intent
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/**
 * Budgets aus Spec 10 §2, gemessen am Build-Typ benchmark (wie release). Grenzen in budgets.json, Prüfung mit
 * `./gradlew :benchmark:perfGate`. Die Leinwand-Messungen nutzen die Messleinwand (4K, 20 Ebenen).
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class AtelierBenchmarks {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun kaltstartBisGalerie() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        startActivityAndWait()
    }

    @Test
    fun leinwandOeffnen4k20Ebenen() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
        setupBlock = {
            prepareCanvas()
            killProcess()
        },
    ) {
        startActivityAndWait(canvasIntent())
    }

    @Test
    fun malen() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(frameMetric()),
        iterations = ITERATIONS,
        setupBlock = { openCanvas() },
    ) {
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(STROKES) { i ->
            val y = h * (0.3f + 0.4f * i / STROKES)
            device.swipe((w * 0.25f).toInt(), y.toInt(), (w * 0.75f).toInt(), (y + h * 0.05f).toInt(), 60)
        }
        device.waitForIdle()
    }

    @Test
    fun verschiebenUndZoomen() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(frameMetric()),
        iterations = ITERATIONS,
        setupBlock = { openCanvas() },
    ) {
        val canvas = device.findObject(By.desc(CANVAS))
        repeat(3) {
            canvas.pinchClose(0.5f, 1500)
            canvas.pinchOpen(0.5f, 1500)
        }
        canvas.swipe(Direction.LEFT, 0.3f, 1500)
        device.waitForIdle()
    }

    @Test
    fun rueckgaengig() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(TraceSectionMetric(TRACE_UNDO, TraceSectionMetric.Mode.Max)),
        iterations = ITERATIONS,
        setupBlock = {
            openCanvas()
            val w = device.displayWidth
            val h = device.displayHeight
            repeat(UNDO_STEPS) { i ->
                device.swipe((w * 0.2f).toInt(), (h * (0.3f + 0.05f * i)).toInt(), (w * 0.8f).toInt(), (h * 0.6f).toInt(), 40)
            }
            device.waitForIdle()
        },
    ) {
        val undo = device.findObject(By.desc(UNDO))
        repeat(UNDO_STEPS) {
            undo.click()
            device.waitForIdle()
        }
    }

    /**
     * Jeder Startpinsel bei 100, 500 und 1000 px (Spec 13 §1.3): langsamstes Bild und Zeit nach dem Absetzen. Die App
     * misst selbst; hier wird das Ergebnis nur abgeholt, `perfGate` prüft es und schreibt den Bericht.
     */
    @Test
    fun startpinsel() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val file = "/sdcard/Android/data/$PACKAGE/files/$STROKE_FILE"
        device.executeShellCommand("rm -f $file")
        device.executeShellCommand("am start -W -S -n $PACKAGE/.StrokeProbeActivity")
        check(device.wait(Until.hasObject(By.text("bereit")), STROKES_TIMEOUT_MS)) { "Strichmessung wurde nicht fertig" }
        val result = device.executeShellCommand("cat $file")
        check(result.startsWith("{")) { "Kein Messergebnis: ${result.take(200)}" }
        val directory = requireNotNull(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")) {
            "Ausgabeordner fehlt (über Gradle starten)"
        }
        File(directory).apply { mkdirs() }.resolve(STROKE_FILE).writeText(result)
        device.pressHome()
    }

    private fun frameMetric() = TraceSectionMetric(TRACE_FRAME, TraceSectionMetric.Mode.Average)

    private fun canvasIntent() = Intent().setClassName(PACKAGE, "$PACKAGE.MainActivity").putExtra(EXTRA_CANVAS_ID, CANVAS_ID)

    /** Messleinwand anlegen, falls es sie noch nicht gibt (die App erzeugt sie selbst, siehe BenchmarkFixtureActivity). */
    private fun MacrobenchmarkScope.prepareCanvas() {
        // Eigene, frische Aufgabe: sonst holt der Start nur die alte mit der Leinwand obenauf nach vorn.
        startActivityAndWait(
            Intent().setClassName(PACKAGE, "$PACKAGE.BenchmarkFixtureActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        check(device.wait(Until.hasObject(By.text("bereit")), FIXTURE_TIMEOUT_MS)) { "Messleinwand wurde nicht fertig" }
    }

    private fun MacrobenchmarkScope.openCanvas() {
        prepareCanvas()
        startActivityAndWait(canvasIntent())
        check(device.wait(Until.hasObject(By.desc(CANVAS)), UI_TIMEOUT_MS)) { "Leinwand nicht sichtbar" }
        device.waitForIdle()
    }

    private companion object {
        const val PACKAGE = "app.atelier"
        const val EXTRA_CANVAS_ID = "app.atelier.CANVAS_ID"
        const val CANVAS_ID = "00000000-0000-4000-8000-0000000004c2"
        const val TRACE_FRAME = "atelier.frame"
        const val TRACE_UNDO = "atelier.undo"
        const val ITERATIONS = 5
        const val STROKES = 8
        const val UNDO_STEPS = 5
        const val FIXTURE_TIMEOUT_MS = 180_000L
        const val UI_TIMEOUT_MS = 10_000L
        const val STROKE_FILE = "startpinsel.json"
        const val STROKES_TIMEOUT_MS = 1_800_000L
        val CANVAS: Pattern = Pattern.compile("Canvas|Leinwand")
        val UNDO: Pattern = Pattern.compile("Undo|Rückgängig")
    }
}
