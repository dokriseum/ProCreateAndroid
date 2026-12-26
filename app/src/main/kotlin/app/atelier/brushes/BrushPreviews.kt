package app.atelier.brushes

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushImageIds
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushPreviewRenderer
import app.atelier.engine.BrushStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Strichvorschauen der Pinselbibliothek (Spec 03 §1), im Hintergrund auf einem eigenen Thread mit eigenem
 * GPU-Kontext gerechnet und im Speicher gehalten. Pinsel mit gleichen Parametern teilen sich ein Bild (Kopien,
 * umbenannte Pinsel). [get] liefert null, solange das Bild noch entsteht; Compose zeichnet neu, sobald es da ist.
 */
class BrushPreviews(
    scope: CoroutineScope,
    private val image: suspend (String) -> BrushImage?,
) : AutoCloseable {

    /** Alles, was das Bild bestimmt; Name und Id gehören nicht dazu. */
    internal data class Key(val style: BrushStyle, val shape: String?, val grain: String?, val scale: Float, val argb: Int) {
        constructor(brush: Brush, argb: Int) : this(brush.style, brush.shape, brush.grain, brush.previewScale, argb)
    }

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "Pinselvorschau") }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val images = LazyImages<Key>(scope, KEEP) { make(it) }

    // Nur auf dem Vorschau-Thread.
    private var renderer: BrushPreviewRenderer? = null
    private var unavailable = false
    private val defined = LinkedHashSet<Int>()

    /** Vorschau in [argb] (Strichfarbe auf transparentem Grund). */
    fun get(brush: Brush, argb: Int): ImageBitmap? = images.get(Key(brush, argb))

    /** Vorschau sofort gerechnet (z. B. für Pinseldateien). */
    suspend fun render(brush: Brush, argb: Int): ImageBitmap? = make(Key(brush, argb))

    private suspend fun make(key: Key): ImageBitmap? {
        val needed = listOfNotNull(key.shape, key.grain).mapNotNull { name -> image(name)?.let { BrushImageIds.idOf(name) to it } }.toMap()
        return withContext(dispatcher) { render(key, needed) }
    }

    private fun render(key: Key, needed: Map<Int, BrushImage>): ImageBitmap? {
        val renderer = renderer ?: if (unavailable) {
            return null
        } else {
            BrushPreviewRenderer.create()?.also { created -> renderer = created } ?: run {
                unavailable = true
                return null
            }
        }
        for ((id, image) in needed) {
            if (!defined.remove(id)) renderer.defineImage(id, image)
            defined.add(id)  // zuletzt gebraucht steht hinten
        }
        while (defined.size > MAX_IMAGES) defined.first().let { defined.remove(it); renderer.defineImage(it, null) }
        val diameter = HEIGHT * STROKE_RATIO * key.scale
        val style = key.style.copy(shape = BrushImageIds.idOf(key.shape), grain = BrushImageIds.idOf(key.grain))
        val rgba = renderer.render(style, diameter, key.argb, WIDTH, HEIGHT) ?: return null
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

        /** So viele Vorschauen (je 230 KB) und Bilder in der GPU bleiben im Speicher. */
        private const val KEEP = 150
        private const val MAX_IMAGES = 48
    }
}
