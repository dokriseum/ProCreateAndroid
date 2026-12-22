package app.atelier

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasStore
import app.atelier.share.ImageCodec
import app.atelier.share.OffscreenCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

/**
 * Messleinwand für die Benchmarks (Spec 10 §2: „Leinwand öffnen (4K, 20 Ebenen)"): legt sie beim ersten Aufruf an,
 * 3840 × 2160 mit 20 bemalten Ebenen, und meldet dann „${READY}".
 */
class BenchmarkFixtureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this).apply { text = "…" }
        setContentView(status)
        lifecycleScope.launch {
            withContext(Dispatchers.Default) { ensureCanvas() }
            status.text = READY
        }
    }

    private suspend fun ensureCanvas() {
        val store = CanvasStore(File(filesDir, MainActivity.CANVAS_DIR), BuildConfigInfo.versionName(this))
        if (store.list().any { it.id == ID }) return
        var document = Document.create(ID, WIDTH, HEIGHT, getString(R.string.layer_default_name, 1))
        for (n in 2..LAYERS) document = document.addLayer(getString(R.string.layer_default_name, n))
        val random = Random(LAYERS)
        val layers = document.pixelLayerIds
        val saved = OffscreenCanvas.composeEach(document, layers, MainActivity.THUMBNAIL_SIDE) { index ->
            val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 24f; style = Paint.Style.STROKE }
            repeat(40) {
                paint.color = Color.argb(200, random.nextInt(256), random.nextInt(256), random.nextInt(256))
                canvas.drawLine(random.nextFloat() * WIDTH, random.nextFloat() * HEIGHT,
                    random.nextFloat() * WIDTH, random.nextFloat() * HEIGHT, paint)
            }
            if (index == 0) canvas.drawColor(Color.WHITE, android.graphics.PorterDuff.Mode.DST_OVER)
            ImageCodec.canvasPixels(bitmap, WIDTH, HEIGHT).also { bitmap.recycle() }
        } ?: error("Engine nicht verfügbar")
        val thumbnail = saved.thumbnail?.let { OffscreenCanvas.encodeThumbnail(it, MainActivity.THUMBNAIL_QUALITY) }
        store.save(document, NAME, colors = null, tiles = saved.tiles, now = System.currentTimeMillis(), thumbnail = thumbnail)
    }

    companion object {
        val ID = DocumentId("00000000-0000-4000-8000-0000000004c2")
        const val NAME = "Benchmark 4K"
        const val READY = "bereit"
        const val WIDTH = 3840
        const val HEIGHT = 2160
        const val LAYERS = 20
    }
}
