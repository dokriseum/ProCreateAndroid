package app.atelier

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import app.atelier.canvas.CanvasController
import app.atelier.canvas.CanvasViewport
import app.atelier.canvas.FullscreenExitButton
import app.atelier.canvas.ViewportHud
import app.atelier.canvas.repeatAccelerating
import app.atelier.core.input.GestureListener
import app.atelier.canvas.CanvasSidebar
import app.atelier.canvas.CanvasTopBar
import app.atelier.canvas.HistoryBanner
import app.atelier.canvas.Tool
import app.atelier.canvas.ToolState
import app.atelier.canvas.historyBannerText
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.HistoryStep
import app.atelier.core.document.LayerId
import app.atelier.core.ui.theme.AtelierTheme
import app.atelier.debug.LatencyOverlay
import app.atelier.engine.EngineFacade
import app.atelier.engine.EngineInputListener
import app.atelier.engine.EngineSurfaceCallback
import app.atelier.layers.LayerPanel
import app.atelier.brushes.BrushLibraryPanel
import app.atelier.brushes.BrushPreviews
import app.atelier.brushes.adoptPaintBrush
import app.atelier.brushes.rememberAll
import app.atelier.brushes.syncedWith
import app.atelier.core.brushes.BrushImageIds
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushLibraryStore
import app.atelier.core.brushes.BrushTextures
import app.atelier.core.brushes.engineStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var engine: EngineFacade

    private lateinit var controller: CanvasController

    // Bis Galerie und Dateiformat (M1-IO-01/02) gibt es genau eine Leinwand, die nur im Speicher lebt.
    private var document by mutableStateOf<Document?>(null)

    /** Zählt Änderungen der Historie, damit Compose die Pfeile neu bewertet. */
    private var historyVersion by mutableIntStateOf(0)

    /** Zuletzt zurückgenommener bzw. wiederholter Schritt für den Banner. */
    private var bannerStep by mutableStateOf<Pair<HistoryStep, Boolean>?>(null)
    private var bannerToken by mutableIntStateOf(0)

    /** Werkzeug, Größe, Deckkraft und Farbe aus oberer Leiste und Seitenleiste. */
    private var tools by mutableStateOf(ToolState())
    private var layersOpen by mutableStateOf(false)

    /** Pinselbibliothek (Spec 03 §1); null, bis sie geladen ist. */
    private var library by mutableStateOf<BrushLibrary?>(null)
    private var libraryOpen by mutableStateOf(false)
    private lateinit var libraryStore: BrushLibraryStore
    private var librarySave: Job? = null
    private var libraryDirty = false
    private lateinit var previews: BrushPreviews
    private var sidebarOffset by mutableFloatStateOf(0f)

    /** Ansicht der Leinwand aus den Gesten; null = eingepasst (der Kern rechnet selbst). */
    private var viewport by mutableStateOf<CanvasViewport?>(null)
    private var viewportHudToken by mutableIntStateOf(0)
    private var viewportHudVisible by mutableStateOf(false)
    private var fullscreen by mutableStateOf(false)
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var holdJob: Job? = null

    /** Fingergesten (Spec 02 §2–3): Ansicht ändern, Rückgängig/Wiederholen, Vollbild. */
    private val gestures = object : GestureListener {
        override fun onTransform(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float) {
            val base = viewport ?: fittedViewport() ?: return
            showView(base.transformed(focusX, focusY, panX, panY, scale, rotation))
        }

        override fun onTransformEnd(fit: Boolean) {
            if (fit) {
                viewport = null
                if (!engine.isClosed) engine.fitView()
            } else {
                viewport?.let { showView(it.snapped(surfaceWidth / 2f, surfaceHeight / 2f)) }
            }
            viewportHudToken++
        }

        override fun onTap(fingers: Int) {
            when (fingers) {
                2 -> undo()
                3 -> redo()
                4 -> fullscreen = !fullscreen
            }
        }

        override fun onHoldStart(fingers: Int) {
            val action: () -> Unit = when (fingers) {
                2 -> ::undo
                3 -> ::redo
                else -> return
            }
            action()
            holdJob?.cancel()
            holdJob = lifecycleScope.launch { repeatAccelerating(action) }
        }

        override fun onHoldEnd() {
            holdJob?.cancel()
            holdJob = null
        }
    }

    private fun fittedViewport(): CanvasViewport? {
        val doc = document ?: return null
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return null
        return CanvasViewport.fit(surfaceWidth, surfaceHeight, doc.width, doc.height)
    }

    private fun showView(next: CanvasViewport) {
        viewport = next
        viewportHudVisible = true
        if (!engine.isClosed) engine.setView(next.scale, next.rotation, next.originX, next.originY)
    }

    /** Neue Bibliothek übernehmen: Seitenleiste angleichen und verzögert speichern. */
    private fun updateLibrary(next: BrushLibrary) {
        if (next === library) return
        library = next
        tools = tools.syncedWith(next)
        libraryDirty = true
        librarySave?.cancel()
        librarySave = lifecycleScope.launch {
            delay(LIBRARY_SAVE_DELAY_MS)
            val saved = withContext(Dispatchers.IO) { writeLibrary(next) }
            if (saved && next === library) libraryDirty = false
        }
    }

    /** false, wenn das Schreiben scheiterte; dann folgt der nächste Versuch mit der nächsten Änderung oder beim Verlassen. */
    private fun writeLibrary(snapshot: BrushLibrary): Boolean = try {
        libraryStore.save(snapshot)
        true
    } catch (e: IOException) {
        false
    }

    /** Werkzeug antippen: wählt es; ist es schon aktiv, öffnet oder schließt es die Pinselbibliothek. */
    private fun onToolTap(tool: Tool) {
        if (tool == tools.tool) {
            libraryOpen = !libraryOpen
            if (libraryOpen) layersOpen = false
        } else {
            tools = tools.select(tool)
        }
    }

    /** Halten auf Wischen oder Radieren: übernimmt den Malpinsel und wählt das Werkzeug. */
    private fun onToolHold(tool: Tool) {
        library?.let { updateLibrary(it.adoptPaintBrush(tool)) }
        tools = tools.select(tool)
    }

    private fun undo() {
        controller.undo()?.let { showBanner(it, undone = true) }
    }

    private fun redo() {
        controller.redo()?.let { showBanner(it, undone = false) }
    }

    private val thumbnails = mutableStateMapOf<LayerId, ImageBitmap>()
    private val thumbnailVersions = mutableMapOf<LayerId, Long>()

    /** Holt neuere Vorschaubilder aus dem Native-Kern (der sie nach Änderungen auf dem Render-Thread rechnet). */
    private fun refreshThumbnails() {
        val doc = document ?: return
        if (engine.isClosed) return
        val ids = doc.layers.map { it.id }.toSet()
        thumbnails.keys.retainAll(ids)
        thumbnailVersions.keys.retainAll(ids)
        for (id in ids) {
            val info = engine.thumbnail(id, thumbnailVersions[id] ?: 0L) ?: continue
            val bitmap = createBitmap(info.width, info.height)  // ARGB_8888
            engine.thumbnailBuffer.position(0).limit(info.width * info.height * 4)
            bitmap.copyPixelsFromBuffer(engine.thumbnailBuffer)  // RGBA8 premultiplied, wie Bitmap intern
            thumbnails[id] = bitmap.asImageBitmap()
            thumbnailVersions[id] = info.version
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine = EngineFacade()
        controller = CanvasController(
            Document.create(DocumentId.random(), 2048, 2048, getString(R.string.layer_default_name, 1)),
            engine,
            layerName = { getString(R.string.layer_default_name, it) },
            onChange = { document = it },
            onHistoryChange = { historyVersion++ },
        )
        document = controller.document

        // Pinselbilder einmal errechnen; Engine und Vorschau bekommen dieselben Ids.
        val brushImages = lifecycleScope.async(Dispatchers.Default) {
            BrushImageIds.all().mapValues { (_, name) -> requireNotNull(BrushTextures.generate(name)) }
        }
        lifecycleScope.launch {
            for ((id, image) in brushImages.await()) {
                if (!engine.isClosed) engine.defineBrushImage(id, image)
            }
        }
        previews = BrushPreviews(lifecycleScope) { brushImages.await() }
        libraryStore = BrushLibraryStore(File(filesDir, LIBRARY_FILE))
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { libraryStore.load() }
            library = loaded
            tools = tools.syncedWith(loaded)
        }
        val engineVersion = EngineFacade.engineVersion()
        // Diagnose-Overlay nur in debugfähigen Builds (Spec 10 §2, M0-QA-01).
        val showLatency = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        setContent {
            AtelierTheme {
                Scaffold { padding ->
                    BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
                        val canvasDescription = stringResource(R.string.canvas_description)
                        // Leinwand-Oberfläche des Native-Kerns: zeichnet und nimmt Stift-/Touch-Eingabe an.
                        AndroidView(
                            modifier = Modifier.fillMaxSize().semantics { contentDescription = canvasDescription },
                            factory = { context ->
                                SurfaceView(context).apply {
                                    holder.addCallback(EngineSurfaceCallback(engine))
                                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                        surfaceWidth = v.width
                                        surfaceHeight = v.height
                                    }
                                    val input = EngineInputListener(engine, gestures)
                                    setOnTouchListener(CanvasTouchListener(input))
                                    setOnHoverListener(input)
                                }
                            },
                        )
                        LaunchedEffect(Unit) {
                            while (true) {
                                refreshThumbnails()
                                delay(THUMBNAIL_POLL_MS)
                            }
                        }
                        // Übernommene Striche werden zu Rückgängig-Schritten; zeitnah abholen, damit ein Rückgängig
                        // direkt nach dem Absetzen den richtigen Schritt trifft.
                        LaunchedEffect(Unit) {
                            var tick = 0
                            while (true) {
                                if (!engine.isClosed) {
                                    engine.drainStrokeEvents(controller::onStrokeCommitted)
                                    if (++tick % BUDGET_CHECK_TICKS == 0) {
                                        controller.enforceBudget(engine.historyBytes(), HISTORY_BUDGET_BYTES)
                                    }
                                }
                                delay(STROKE_POLL_MS)
                            }
                        }
                        LaunchedEffect(viewportHudToken) {
                            if (viewportHudToken == 0) return@LaunchedEffect
                            delay(VIEWPORT_HUD_MS)
                            viewportHudVisible = false
                        }
                        LaunchedEffect(bannerToken) {
                            if (bannerStep != null) {
                                delay(BANNER_MS)
                                bannerStep = null
                            }
                        }
                        // Werkzeug, Pinsel, Größe, Deckkraft und Farbe gelten ab dem nächsten Strich. Beim Wischen ist die
                        // Deckkraft die Wischstärke, beim Radieren der Anteil, der entfernt wird. Die Slider-Werte
                        // merkt sich die Bibliothek beim Pinsel.
                        LaunchedEffect(tools, library) {
                            val lib = library ?: return@LaunchedEffect
                            updateLibrary(lib.rememberAll(tools))
                            if (!engine.isClosed) {
                                val brush = lib.selectedBrush(tools.tool.brushTool)
                                engine.setBrush(
                                    tools.brushDiameter, tools.current.opacity, tools.colorArgb,
                                    style = brush.engineStyle(),
                                    tool = tools.tool.brushTool,
                                )
                            }
                        }

                        historyVersion  // liest den Zähler: Pfeile nach jeder Änderung neu bewerten
                        if (!fullscreen) {
                            val sidebarRange = ((maxHeight - SIDEBAR_HEIGHT) / 2).coerceAtLeast(0.dp)
                            val sidebarLimit = with(LocalDensity.current) { sidebarRange.toPx() }
                            CanvasSidebar(
                                tools = tools,
                                onSize = { tools = tools.withSize(it) },
                                onOpacity = { tools = tools.withOpacity(it) },
                                onToggleSizeMark = { tools = tools.toggleSizeMark(it) },
                                onToggleOpacityMark = { tools = tools.toggleOpacityMark(it) },
                                canUndo = controller.canUndo,
                                canRedo = controller.canRedo,
                                onUndo = ::undo,
                                onRedo = ::redo,
                                offsetY = sidebarOffset,
                                onMove = { sidebarOffset = (sidebarOffset + it).coerceIn(-sidebarLimit, sidebarLimit) },
                                modifier = Modifier.align(Alignment.CenterStart),
                            )
                            CanvasTopBar(
                                tools = tools,
                                layersOpen = layersOpen,
                                onSelectTool = ::onToolTap,
                                onToggleLayers = {
                                    layersOpen = !layersOpen
                                    if (layersOpen) libraryOpen = false
                                },
                                modifier = Modifier.align(Alignment.TopCenter),
                                libraryOpen = libraryOpen,
                                onHoldTool = ::onToolHold,
                            )
                            val lib = library
                            if (libraryOpen && lib != null) {
                                val previewArgb = MaterialTheme.colorScheme.onSurface.toArgb()
                                BrushLibraryPanel(
                                    library = lib,
                                    tool = tools.tool.brushTool,
                                    preview = { previews.get(it, previewArgb) },
                                    onSelect = { id -> updateLibrary(lib.select(tools.tool.brushTool, id)) },
                                    onChange = ::updateLibrary,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(top = BAR_HEIGHT + 8.dp, end = 12.dp),
                                )
                            }
                            val doc = document
                            if (layersOpen && doc != null) {
                                LayerPanel(
                                    document = doc,
                                    thumbnails = thumbnails,
                                    actions = controller,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(top = BAR_HEIGHT + 8.dp, end = 12.dp),
                                )
                            }
                        } else {
                            FullscreenExitButton(
                                onClick = { fullscreen = false },
                                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                            )
                        }
                        val view = viewport
                        if (viewportHudVisible && view != null) {
                            ViewportHud(
                                view,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = BAR_HEIGHT + 64.dp),
                            )
                        }
                        bannerStep?.let { (step, undone) ->
                            HistoryBanner(
                                text = historyBannerText(step.label, undone),
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = BAR_HEIGHT + 16.dp),
                            )
                        }
                        if (showLatency) {
                            LatencyOverlay(
                                engineVersion = engineVersion,
                                stats = { if (engine.isClosed) null else engine.latencyStats() },
                                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Ein Tipp auf die Leinwand schließt offene Panels (Spec 02 §8) und malt dabei nicht; die übrige Eingabe geht
     * an den Native-Kern.
     */
    private inner class CanvasTouchListener(private val input: EngineInputListener) : View.OnTouchListener {
        private var closingPanel = false

        // Striche sind keine Klicks (siehe EngineInputListener).
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                closingPanel = layersOpen || libraryOpen
                layersOpen = false
                libraryOpen = false
            }
            return if (closingPanel) true else input.onTouch(view, event)
        }
    }

    private fun showBanner(step: HistoryStep, undone: Boolean) {
        bannerStep = step to undone
        bannerToken++
    }

    private companion object {
        /** Vorschaubilder entstehen nach Strichen; viermal pro Sekunde nachsehen reicht. */
        const val THUMBNAIL_POLL_MS = 250L

        /** Strich-Ereignisse etwa jeden Frame abholen. */
        const val STROKE_POLL_MS = 16L

        /** Speicherbudget prüfen etwa einmal pro Sekunde. */
        const val BUDGET_CHECK_TICKS = 60

        /** Undo-Snapshots im Native-Kern (Spec 10 §3: Speicherbudget; Auslagerung auf Disk folgt). */
        const val HISTORY_BUDGET_BYTES = 256L * 1024 * 1024

        /** Pinselbibliothek im App-Speicher. */
        const val LIBRARY_FILE = "pinsel/bibliothek.json"

        /** Änderungen an der Bibliothek gesammelt speichern. */
        const val LIBRARY_SAVE_DELAY_MS = 500L

        /** Anzeigedauer des Banners (Spec 02 §7). */
        const val BANNER_MS = 1200L

        /** Zoom und Winkel bleiben nach einer Geste so lange eingeblendet. */
        const val VIEWPORT_HUD_MS = 1000L

        /** Höhe der oberen Leiste; Panels und Banner beginnen darunter. */
        val BAR_HEIGHT = 52.dp

        /** Ungefähre Höhe der Seitenleiste, begrenzt ihr Verschieben. */
        val SIDEBAR_HEIGHT = 560.dp
    }

    override fun onStop() {
        super.onStop()
        // Beim Verlassen nichts Ungespeichertes zurücklassen (kleine Datei, einmaliges Schreiben).
        val lib = library
        if (libraryDirty && lib != null) {
            librarySave?.cancel()
            if (writeLibrary(lib)) libraryDirty = false
        }
    }

    override fun onDestroy() {
        previews.close()
        engine.close()
        super.onDestroy()
    }
}
