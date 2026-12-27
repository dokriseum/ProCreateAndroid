package app.atelier.share

import app.atelier.core.io.WorkStep
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.Surface
import androidx.core.graphics.createBitmap
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import app.atelier.core.document.Mesh3D
import app.atelier.core.document.frameForOutput
import app.atelier.core.document.frameRuns
import app.atelier.core.brushes.BrushImageIds
import app.atelier.core.brushes.BrushTextures
import app.atelier.engine.BrushImage
import app.atelier.engine.CanvasImage
import app.atelier.paper.showPaper
import app.atelier.engine.Scene3DState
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

    /** Stellt jede neue Engine ein, bevor sie Inhalt bekommt (Speicherbudget, gesetzt beim Start der App). */
    @Volatile
    var prepareEngine: (EngineFacade) -> Unit = {}

    /** Bild zum Namen einer Papiertextur; die App ergänzt die eigenen Bilder. */
    @Volatile
    var paperImage: (String) -> BrushImage? = BrushTextures::generate

    private suspend fun <T> withEngine(document: Document, block: (EngineFacade) -> T): T? = withContext(dispatcher) {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(SURFACE_SIDE, SURFACE_SIDE) }
        val surface = Surface(texture)
        val engine = runCatching { EngineFacade(document.width, document.height, document.deepColor) }.getOrNull()
        try {
            if (engine == null || !engine.attachSurface(surface)) return@withContext null
            engine.resize(SURFACE_SIDE, SURFACE_SIDE)
            prepareEngine(engine)
            engine.setDocument(document)
            document.paper?.let { paper ->
                paperImage(paper.texture)?.let { engine.defineBrushImage(BrushImageIds.register(paper.texture), it) }
                engine.showPaper(paper)
            }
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
        step: WorkStep = WorkStep.None,
    ): ByteArray? = withEngine(document) { engine ->
        engine.importTiles(tiles)
        CanvasExporter.build(engine, document, options, dpi, backgroundName, step)
    }

    /** Neue Leinwand aus Pixeln je Ebene (Import): Tiles und Vorschaubild zum Speichern. */
    suspend fun compose(document: Document, pixels: List<Pair<LayerId, ByteArray>>, thumbnailSide: Int, step: WorkStep = WorkStep.None): SaveExport? =
        withEngine(document) { engine ->
            for ((i, layer) in pixels.withIndex()) {
                step.at(i.toFloat() / pixels.size)
                engine.placeImage(layer.first, layer.second)
            }
            engine.exportForSave(document.pixelLayerIds, thumbnailSide)
        }

    /** Wie [compose], die Pixel aber erst je Ebene erzeugt (Index in [layers]): nie alle zugleich im Speicher. */
    suspend fun composeEach(document: Document, layers: List<LayerId>, thumbnailSide: Int, pixels: (Int) -> ByteArray): SaveExport? =
        withEngine(document) { engine ->
            layers.forEachIndexed { index, id -> engine.placeImage(id, pixels(index)) }
            engine.exportForSave(document.pixelLayerIds, thumbnailSide)
        }

    /**
     * Bilder der Animation für die Hover-Vorschau (Spec 01 Ergänzungen): je Frame der Bildfolge einmal (gehaltene
     * Frames nicht neu), höchstens [maxFrames], lange Kante [side]. Dauer je Bild aus Haltedauer und Takt.
     */
    suspend fun animationFrames(document: Document, tiles: List<TileBlob>, side: Int, maxFrames: Int): List<HoverFrame>? =
        withEngine(document) { engine ->
            engine.importTiles(tiles)
            val frameMs = 1000 / document.animation.fps.coerceAtLeast(1)
            document.frameRuns().take(maxFrames).mapNotNull { run ->
                engine.setDocument(document.frameForOutput(run.frame))
                engine.readImage()?.let { HoverFrame(scaled(it, side), run.count * frameMs) }
            }.takeIf { it.isNotEmpty() }
        }

    /** Drehteller einer 3D-Leinwand für die Hover-Vorschau: [frames] Bilder einer Umdrehung, [side] × [side]. */
    suspend fun turntableFrames(
        document: Document,
        tiles: List<TileBlob>,
        mesh: Mesh3D,
        side: Int,
        frames: Int,
    ): List<HoverFrame>? {
        val scene = document.scene3D ?: return null
        return withEngine(document) { engine ->
            engine.importTiles(tiles)
            if (!engine.setModel(mesh)) return@withEngine null
            val state = Scene3DState(active = true, settings = scene)
            (0 until frames).mapNotNull { i ->
                val yaw = state.camera.yaw + (2 * Math.PI * i / frames).toFloat()
                engine.readView3D(state.copy(camera = state.camera.copy(yaw = yaw)), side, side)
                    ?.let { HoverFrame(scaled(it, side), 1000 / TURNTABLE_FPS) }
            }.takeIf { it.isNotEmpty() }
        }
    }

    /** RGBA8 premultiplied → Bitmap mit langer Kante höchstens [side]. */
    private fun scaled(image: CanvasImage, side: Int): Bitmap {
        val full = createBitmap(image.width, image.height)
        full.copyPixelsFromBuffer(ByteBuffer.wrap(image.rgba))
        val scale = side.toFloat() / maxOf(image.width, image.height)
        if (scale >= 1f) return full
        val w = (image.width * scale).toInt().coerceAtLeast(1)
        val h = (image.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(full, w, h, true).also { if (it !== full) full.recycle() }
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
    private const val TURNTABLE_FPS = 12
}

/** Ein Bild der Hover-Vorschau und wie lange es steht. */
class HoverFrame(val bitmap: Bitmap, val durationMs: Int)
