package app.atelier

import android.os.Bundle
import android.os.SystemClock
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.atelier.canvas.EngineMemory
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushImageIds
import app.atelier.core.brushes.BrushTextures
import app.atelier.core.brushes.StarterBrushes
import app.atelier.core.brushes.engineDual
import app.atelier.core.brushes.engineStyle
import app.atelier.core.document.LayerId
import app.atelier.core.input.InputPhase
import app.atelier.core.input.InputSampleBatch
import app.atelier.core.input.ToolType
import app.atelier.engine.BrushTool
import app.atelier.engine.EngineFacade
import app.atelier.engine.EngineSurfaceCallback
import app.atelier.engine.StrokeStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * Strichmessung je Startpinsel (Spec 13 §1.3): malt mit jedem bei 100, 500 und 1000 px denselben Strich in Echtzeit und
 * notiert das langsamste Bild und die Zeit vom Absetzen bis zum fertigen Strich. Dauert einige Minuten; danach steht
 * [READY] im Bild und das Ergebnis in [FILE] im externen App-Ordner.
 */
class StrokeProbeActivity : ComponentActivity() {

    private lateinit var engine: EngineFacade
    private var time = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = EngineFacade(CANVAS, CANVAS)
        EngineMemory.get(this).applyTo(engine)
        val surface = SurfaceView(this).apply { holder.addCallback(EngineSurfaceCallback(engine)) }
        val status = TextView(this).apply { text = "…" }
        setContentView(FrameLayout(this).apply { addView(surface); addView(status) })
        lifecycleScope.launch {
            val images = withContext(Dispatchers.Default) {
                BrushImageIds.all().mapValues { (_, name) -> requireNotNull(BrushTextures.generate(name)) }
            }
            images.forEach { (id, image) -> engine.defineBrushImage(id, image) }
            while (!engine.hasSurface || surface.width == 0) delay(20)
            val brushes = StarterBrushes.library().brushes.values.toList()
            // Zum Warmlaufen: Atlas anlegen, Pipelines übersetzen, Arbeitslimit einpendeln.
            for (diameter in DIAMETERS) measure(brushes.first(), diameter, surface.width, surface.height)
            val results = JSONArray()
            brushes.forEachIndexed { i, brush ->
                for (diameter in DIAMETERS) {
                    val s = measure(brush, diameter, surface.width, surface.height)
                    results.put(
                        JSONObject().put("id", brush.id).put("name", brush.name).put("diameter", diameter)
                            .put("frames", s.frames).put("slowestFrameMs", s.slowestFrameMs).put("settleMs", s.settleMs)
                            .put("timedOut", s.pending),
                    )
                }
                status.text = "${i + 1}/${brushes.size}"
            }
            val report = JSONObject().put("gpu", engine.takeDiagnostics().gpu)
                .put("backend", engine.latencyStats().backend.toString()).put("strokes", results)
            withContext(Dispatchers.IO) { File(getExternalFilesDir(null), FILE).writeText(report.toString()) }
            status.text = READY
        }
    }

    /** Ein Strich: Sinuswelle über die Leinwand, Stift mit 240 Punkten je Sekunde. */
    private suspend fun measure(brush: Brush, diameter: Int, width: Int, height: Int): StrokeStats {
        engine.setBrush(
            diameter.toFloat(), 1f, COLOR, style = brush.engineStyle(), tool = BrushTool.Paint, dual = brush.engineDual(),
        )
        settle()
        engine.takeStrokeStats()
        val batch = InputSampleBatch(SAMPLES + 1)
        val start = SystemClock.uptimeMillis()
        var sent = 0
        while (sent <= SAMPLES) {
            val due = ((SystemClock.uptimeMillis() - start) * SAMPLES / STROKE_MS).toInt().coerceIn(sent, SAMPLES)
            batch.clear()
            while (sent <= due) {
                val t = sent.toFloat() / SAMPLES
                time += STROKE_MS * 1_000_000L / SAMPLES
                batch.add(
                    timestampNanos = time,
                    x = width * (0.2f + 0.6f * t),
                    y = height * (0.5f + 0.15f * sin(2 * PI * t).toFloat()),
                    pressure = 0.8f, tilt = 0.3f, orientation = 0f, pointerId = 0, tool = ToolType.Stylus,
                    phase = when (sent) { 0 -> InputPhase.Down; SAMPLES -> InputPhase.Up; else -> InputPhase.Move },
                    flags = 0,
                )
                sent++
            }
            engine.pushInput(batch)
            delay(8)
        }
        val stats = settle()
        // Leere Ebene für den nächsten Pinsel, ohne Verlauf.
        engine.drainStrokeEvents { _, _ -> }
        engine.clearLayerPixels(LAYER, CLEAR_RECORD)
        engine.retainHistory(setOf(LAYER), emptySet())
        return stats
    }

    /** Wartet, bis nichts mehr offen ist; Messwerte seit dem letzten Abruf. */
    private suspend fun settle(): StrokeStats {
        var frames = 0L
        var slowest = 0.0
        var settled = 0.0
        val end = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (true) {
            val s = engine.takeStrokeStats()
            frames += s.frames
            slowest = maxOf(slowest, s.slowestFrameMs)
            settled = maxOf(settled, s.settleMs)
            if (!s.pending || SystemClock.uptimeMillis() > end) return StrokeStats(frames, slowest, settled, s.pending)
            delay(4)
        }
    }

    override fun onDestroy() {
        engine.close()
        super.onDestroy()
    }

    companion object {
        const val READY = "bereit"
        const val FILE = "startpinsel.json"
        private const val CANVAS = 2048
        private val LAYER = LayerId(1)
        private const val CLEAR_RECORD = 1L shl 40
        private const val COLOR = 0xFFB03A2E.toInt()
        private val DIAMETERS = listOf(100, 500, 1000)
        private const val SAMPLES = 72
        private const val STROKE_MS = 300
        private const val TIMEOUT_MS = 10_000L
    }
}
