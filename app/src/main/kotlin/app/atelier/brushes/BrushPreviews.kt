package app.atelier.brushes

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.engineStyle
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushPreviewRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Strichvorschauen der Pinselbibliothek (Spec 03 §1), im Hintergrund auf einem eigenen Thread mit eigenem
 * GPU-Kontext gerechnet und im Speicher gehalten. Pinsel mit gleichen Parametern teilen sich ein Bild (Kopien,
 * umbenannte Pinsel). [get] liefert null, solange das Bild noch entsteht; Compose zeichnet neu, sobald es da ist.
 */
class BrushPreviews(
    private val scope: CoroutineScope,
    private val images: suspend () -> Map<Int, BrushImage>,
) : AutoCloseable {

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "Pinselvorschau") }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val cache = mutableStateMapOf<List<Any?>, ImageBitmap>()
    private val pending = mutableSetOf<List<Any?>>()

    // Nur auf dem Vorschau-Thread.
    private var renderer: BrushPreviewRenderer? = null
    private var unavailable = false
    private val defined = mutableSetOf<Int>()

    /** Vorschau in [argb] (Strichfarbe auf transparentem Grund). */
    fun get(brush: Brush, argb: Int): ImageBitmap? {
        val key = key(brush, argb)
        cache[key]?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                val all = images()
                val bitmap = withContext(dispatcher) { render(brush, argb, all) }
                if (bitmap != null) cache[key] = bitmap
            }
        }
        return null
    }

    /** Vorschau sofort: aus dem Zwischenspeicher oder jetzt gerechnet (z. B. für Pinseldateien). */
    suspend fun render(brush: Brush, argb: Int): ImageBitmap? {
        val key = key(brush, argb)
        cache[key]?.let { return it }
        val all = images()
        return withContext(dispatcher) { render(brush, argb, all) }?.also { cache[key] = it }
    }

    private fun render(brush: Brush, argb: Int, all: Map<Int, BrushImage>): ImageBitmap? {
        val renderer = renderer ?: if (unavailable) {
            return null
        } else {
            BrushPreviewRenderer.create()?.also { created -> renderer = created } ?: run {
                unavailable = true
                return null
            }
        }
        // Auch Bilder, die nach dem Start dazukamen (importierte Pinsel).
        for ((id, image) in all) {
            if (defined.add(id)) renderer.defineImage(id, image)
        }
        val diameter = HEIGHT * STROKE_RATIO * brush.previewScale
        val rgba = renderer.render(brush.engineStyle(), diameter, argb, WIDTH, HEIGHT) ?: return null
        val bitmap = createBitmap(WIDTH, HEIGHT)  // ARGB_8888, intern RGBA premultiplied wie das Ergebnis
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        return bitmap.asImageBitmap()
    }

    override fun close() {
        executor.execute {
            renderer?.close()
            renderer = null
        }
        executor.shutdown()
    }

    companion object {
        /** Pixelgröße der Vorschau; angezeigt wird sie verkleinert (scharf auf dichten Bildschirmen). */
        const val WIDTH = 480
        const val HEIGHT = 120

        /** Durchmesser bei vollem Druck als Anteil der Höhe. */
        const val STROKE_RATIO = 0.32f

        /** Alles, was das Bild bestimmt; Name und Id gehören nicht dazu. */
        internal fun key(brush: Brush, argb: Int): List<Any?> =
            listOf(brush.style, brush.shape, brush.grain, brush.previewScale, argb)
    }
}
