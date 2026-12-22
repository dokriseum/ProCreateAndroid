package app.atelier.share

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.Surface
import androidx.core.graphics.createBitmap
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import app.atelier.engine.EngineFacade
import app.atelier.engine.SaveExport
import app.atelier.engine.Thumbnail
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Leinwand ohne Bildschirm (Spec 01 §3, §5): eine Engine auf eigenem Thread mit kleiner Ersatz-Oberfläche, damit die
 * Galerie Leinwände teilen und mehrere Dateien auf einmal importieren kann, ohne sie zu öffnen. Immer nur eine
 * Engine zur Zeit.
 */
object OffscreenCanvas {

    /** Die Engine ist an ihren Thread gebunden; alles läuft auf diesem einen. */
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "atelier-offscreen") }.asCoroutineDispatcher()

    private suspend fun <T> withEngine(document: Document, block: (EngineFacade) -> T): T? = withContext(dispatcher) {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(SURFACE_SIDE, SURFACE_SIDE) }
        val surface = Surface(texture)
        val engine = runCatching { EngineFacade(document.width, document.height, document.deepColor) }.getOrNull()
        try {
            if (engine == null || !engine.attachSurface(surface)) return@withContext null
            engine.resize(SURFACE_SIDE, SURFACE_SIDE)
            engine.setDocument(document)
            block(engine)
        } finally {
            engine?.close()
            surface.release()
            texture.release()
        }
    }

    /** Datei einer gespeicherten Leinwand in [options]; null, wenn der Kern nicht antwortet. */
    suspend fun export(
        document: Document,
        tiles: List<TileBlob>,
        options: ExportOptions,
        dpi: Int,
        backgroundName: String,
    ): ByteArray? = withEngine(document) { engine ->
        engine.importTiles(tiles)
        CanvasExporter.build(engine, document, options, dpi, backgroundName)
    }

    /** Neue Leinwand aus Pixeln je Ebene (Import): Tiles und Vorschaubild zum Speichern. */
    suspend fun compose(document: Document, pixels: List<Pair<LayerId, ByteArray>>, thumbnailSide: Int): SaveExport? =
        withEngine(document) { engine ->
            for ((id, rgba) in pixels) engine.placeImage(id, rgba)
            engine.exportForSave(document.pixelLayerIds, thumbnailSide)
        }

    /** Wie [compose], die Pixel aber erst je Ebene erzeugt (Index in [layers]): nie alle zugleich im Speicher. */
    suspend fun composeEach(document: Document, layers: List<LayerId>, thumbnailSide: Int, pixels: (Int) -> ByteArray): SaveExport? =
        withEngine(document) { engine ->
            layers.forEachIndexed { index, id -> engine.placeImage(id, pixels(index)) }
            engine.exportForSave(document.pixelLayerIds, thumbnailSide)
        }

    /** Vorschaubild als WebP (Galerie-Kachel). */
    fun encodeThumbnail(thumbnail: Thumbnail, quality: Int): ByteArray? = runCatching {
        val bitmap = createBitmap(thumbnail.width, thumbnail.height)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(thumbnail.rgba))
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bitmap.compress(format, quality, out)
        bitmap.recycle()
        out.toByteArray()
    }.getOrNull()

    private const val SURFACE_SIDE = 64
}
