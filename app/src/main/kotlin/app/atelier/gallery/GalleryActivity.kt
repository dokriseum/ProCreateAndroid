package app.atelier.gallery

import app.atelier.core.document.Mesh3D
import app.atelier.core.document.LayerId
import app.atelier.text.ImportedTextLayers
import app.atelier.text.FontLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import app.atelier.core.io.WorkStep
import app.atelier.share.orNull
import app.atelier.share.importEach
import app.atelier.share.WorkCard
import app.atelier.share.MediaSaver
import app.atelier.share.ImportReportDialog
import app.atelier.share.ImportProblem
import app.atelier.share.ImportIssue
import app.atelier.share.ImportException
import app.atelier.share.ExportTarget
import app.atelier.share.BackgroundWork
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import app.atelier.share.ImageCodec
import app.atelier.share.ImageFit
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.atelier.layers.CarryBar
import app.atelier.layers.LayerCarry
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.atelier.BuildConfigInfo
import app.atelier.MainActivity
import app.atelier.R
import app.atelier.core.document.ColorProfile
import app.atelier.core.document.Document
import app.atelier.core.document.Scene3DSettings
import app.atelier.core.io.formats.ModelPacker
import app.atelier.model3d.Model3DImport
import app.atelier.core.document.DocumentId
import app.atelier.core.document.pages
import app.atelier.core.document.selectPage
import app.atelier.core.document.setPageAssist
import app.atelier.core.io.CanvasInfo
import app.atelier.core.io.CanvasMotion
import app.atelier.core.io.timelapse.TimelapseStore
import app.atelier.core.io.CanvasStore
import app.atelier.diagnostics.ActivityLog
import app.atelier.core.io.formats.ImageFileKind
import app.atelier.core.io.formats.LayeredDocument
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.settings.InterfaceStore
import app.atelier.core.io.gallery.GalleryLayout
import app.atelier.core.io.gallery.GalleryLayoutStore
import app.atelier.core.io.gallery.GallerySort
import app.atelier.share.DocumentFiles
import app.atelier.share.ExportOptions
import app.atelier.share.ImageShare
import app.atelier.share.OffscreenCanvas
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import app.atelier.core.ui.theme.AtelierTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Startbildschirm (Spec 01): alle Leinwände als Raster. Öffnet eine Leinwand in [MainActivity] und liest die Liste
 * beim Zurückkehren neu ein – das Vorschaubild schreibt die Leinwand beim Verlassen im Hintergrund, deshalb wird
 * die Liste, solange die Galerie sichtbar ist, alle zwei Sekunden aufgefrischt.
 */
@AndroidEntryPoint
class GalleryActivity : ComponentActivity() {

    private lateinit var store: CanvasStore

    /** Alle Dateizugriffe der Galerie nacheinander (der Store ist nicht thread-sicher). */
    private val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        importMany(uris, openSingle = true)
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        importMany(uris, openSingle = true)
    }

    private var canvases by mutableStateOf<List<CanvasInfo>>(emptyList())

    /** Reihenfolge, Stacks und Sortierung (Spec 01 §1, §4). */
    private lateinit var layoutStore: GalleryLayoutStore
    private var layout by mutableStateOf(GalleryLayout())

    /** Teilen bzw. Import im Hintergrund, mit Fortschrittskarte; immer nur einer zur Zeit (Spec 13 §1.5). */
    private val work = BackgroundWork(lifecycleScope)

    /** Dateien, die beim letzten Import fehlen; leer = kein Bericht offen. */
    private var importIssues by mutableStateOf<List<ImportIssue>>(emptyList())

    private val fonts by lazy { FontLibrary(File(filesDir, MainActivity.FONT_DIR)) }

    /** Helle Oberfläche und Größe (Spec 02 §4, 13 §8.1) gelten auch für die Galerie; beim Zurückkehren neu lesen. */
    private var prefs by mutableStateOf(InterfaceSettings())
    private val thumbnails = mutableStateMapOf<String, ImageBitmap>()
    private val loading = mutableSetOf<String>()

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            prefs = withContext(Dispatchers.IO) { InterfaceStore(File(filesDir, MainActivity.SETTINGS_FILE)).load() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = CanvasStore(File(filesDir, MainActivity.CANVAS_DIR), BuildConfigInfo.versionName(this))
        layoutStore = GalleryLayoutStore(File(filesDir, LAYOUT_FILE))
        lifecycleScope.launch(storeDispatcher) { store.cleanUp() }
        val metrics = resources.displayMetrics
        val templates = CanvasTemplates.all(
            maxOf(metrics.widthPixels, metrics.heightPixels),
            minOf(metrics.widthPixels, metrics.heightPixels),
        )
        setContent {
            AtelierTheme(lightInterface = prefs.lightInterface, interfaceScale = prefs.interfaceScale) {
                Scaffold(contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        GalleryScreen(
                            canvases = canvases,
                            thumbnail = ::thumbnail,
                            templates = templates,
                            actions = actions,
                            layout = layout,
                            hoverMedia = ::hoverMedia,
                            modifier = Modifier.fillMaxSize().dragAndDropTarget(
                                shouldStartDragAndDrop = { event -> event.mimeTypes().any(::acceptsMime) },
                                target = dropTarget,
                            ),
                        )
                        WorkCard(work, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
                        if (importIssues.isNotEmpty()) ImportReportDialog(importIssues) { importIssues = emptyList() }
                        // Mitgenommene Ebenen (Spec 04 Ergänzungen): hier je Ebene eine neue Leinwand.
                        LayerCarry.current?.let { load ->
                            CarryBar(
                                load = load,
                                dropLabel = R.string.carry_drop_gallery,
                                onDrop = ::dropCarried,
                                onDiscard = LayerCarry::clear,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                            )
                        }
                    }
                }
            }
        }
        // Teilen-Ziel (Spec 01 §5): geteilte Bilder und Dateien werden neue Leinwände.
        if (savedInstanceState == null) {
            importShared(intent)
            openRequested(intent)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    reload()
                    delay(REFRESH_MS)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        importShared(intent)
        openRequested(intent)
    }

    /** Vom Startbildschirm-Widget: die Leinwand gleich öffnen, die Galerie bleibt darunter (Zurück). */
    private fun openRequested(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_OPEN_CANVAS)?.let { runCatching { DocumentId(it) }.getOrNull() } ?: return
        intent.removeExtra(EXTRA_OPEN_CANVAS)
        lifecycleScope.launch {
            if (withContext(storeDispatcher) { store.exists(id) }) actions.open(id) else showError()
        }
    }

    override fun onStop() {
        super.onStop()
        // Umbenannt, gelöscht oder dupliziert: das Widget zeigt wieder das zuletzt bearbeitete Werk.
        app.atelier.widget.RecentArtworkWidget.refresh(applicationContext)
    }

    // Hover-Vorschau (Spec 01 Ergänzungen): zuletzt geladene Medien je Leinwand und Stand, wenige im Speicher.
    private val hoverCache = object : android.util.LruCache<String, HoverMedia>(HOVER_CACHE) {}

    /** Animation, 3D-Drehteller oder Zeitraffer der Leinwand; null, wenn es nichts abzuspielen gibt. */
    private suspend fun hoverMedia(info: CanvasInfo): HoverMedia? {
        val key = "${info.id.value}@${info.modified}"
        hoverCache.get(key)?.let { return it }
        val media: HoverMedia? = when (info.motion) {
            CanvasMotion.Animation, CanvasMotion.Model3D -> {
                val loaded = withContext(storeDispatcher) { runCatching { store.load(info.id) }.getOrNull() } ?: return null
                val frames = if (info.motion == CanvasMotion.Animation) {
                    OffscreenCanvas.animationFrames(loaded.document, loaded.tiles, HOVER_SIDE, HOVER_MAX_FRAMES)
                } else {
                    val mesh = withContext(storeDispatcher) { store.loadModel(info.id) } ?: return null
                    OffscreenCanvas.turntableFrames(loaded.document, loaded.tiles, mesh, HOVER_SIDE, HOVER_TURNTABLE_FRAMES)
                }
                frames?.let { HoverMedia.Frames(it) }
            }
            CanvasMotion.None -> withContext(storeDispatcher) {
                TimelapseStore(File(store.directory(info.id), MainActivity.TIMELAPSE_DIR)).segmentFiles()
            }.takeIf { it.isNotEmpty() }?.let { HoverMedia.Video(it) }
        }
        if (media != null) hoverCache.put(key, media)
        return media
    }

    /** Eine Datei öffnet als Leinwand, mehrere werden still nacheinander angelegt. */
    private fun importShared(intent: Intent) {
        val uris = sharedUris(intent)
        if (uris.isNotEmpty()) importMany(uris, openSingle = uris.size == 1)
    }

    private fun sharedUris(intent: Intent): List<Uri> {
        @Suppress("DEPRECATION")
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri,
            )
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                ?: intent.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } }.orEmpty()
            else -> emptyList()
        }
    }

    /** Drag & Drop aus anderen Apps (Spec 01 §5): jede abgelegte Datei wird eine Leinwand. */
    private val dropTarget = object : DragAndDropTarget {
        override fun onDrop(event: DragAndDropEvent): Boolean {
            val drag = event.toAndroidDragEvent()
            requestDragAndDropPermissions(drag)
            val clip = drag.clipData ?: return false
            val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            if (uris.isEmpty()) return false
            importMany(uris, openSingle = true)
            return true
        }
    }

    private fun acceptsMime(mime: String): Boolean =
        mime.startsWith("image/") || mime == "application/pdf" || mime in PSD_TYPES || mime == "application/octet-stream" ||
            mime.startsWith("model/") || mime == "application/zip"

    /**
     * Dateien als neue Leinwände, ohne Bildschirm zusammengesetzt ([OffscreenCanvas]); eine einzelne öffnet mit
     * [openSingle] danach. Abgelegte Dateien sind nur hier lesbar, deshalb wird alles in der Galerie gelesen. Eine
     * kaputte Datei hält die übrigen nicht auf; „Abbrechen" nimmt auch die schon angelegten Leinwände wieder zurück.
     */
    private fun importMany(uris: List<Uri>, openSingle: Boolean = false) {
        if (uris.isEmpty()) return
        val started = work.start(getString(R.string.work_importing)) { step ->
            val created = ArrayList<Imported>()
            try {
                val issues = importEach(contentResolver, uris, step) { uri, part -> created += importOne(uri, uris.size == 1, part) }
                reload()
                importIssues = issues
                val notes = created.flatMap { it.notes }.distinct()
                if (notes.isNotEmpty()) Toast.makeText(this@GalleryActivity, notes.joinToString("\n"), Toast.LENGTH_LONG).show()
                if (openSingle && created.size == 1 && issues.isEmpty()) actions.open(created[0].id)
            } catch (e: CancellationException) {
                // Nur wenn jemand „Abbrechen" getippt hat; schließt das System die Galerie, bleibt das Fertige.
                if (work.current?.canceling == true) {
                    withContext(NonCancellable + storeDispatcher) { created.forEach { runCatching { store.delete(it.id) } } }
                }
                throw e
            }
        }
        if (!started) Toast.makeText(this, R.string.work_busy, Toast.LENGTH_SHORT).show()
    }

    /** Neue Leinwand und was dabei anders übernommen wurde als in der Datei. */
    private class Imported(val id: DocumentId, val notes: List<String>)

    /**
     * Mitgenommene Ebenen ablegen (Spec 04 Ergänzungen, R02 §6.2): je Ebene eine neue Leinwand in Größe und Auflösung
     * der Herkunft, benannt nach der Ebene.
     */
    private fun dropCarried() {
        val load = LayerCarry.current ?: return
        work.start(getString(R.string.work_importing)) { step ->
            var created = 0
            for ((i, item) in load.items.withIndex()) {
                step.at(i.toFloat() / load.items.size)
                val pixels = withContext(storeDispatcher) { LayerCarry.read(load, item) } ?: continue
                val document = Document.create(DocumentId.random(), load.width, load.height, item.name)
                val saved = OffscreenCanvas.compose(document, listOf(document.activeLayerId to pixels), MainActivity.THUMBNAIL_SIDE)
                    ?: continue
                val thumbnail = saved.thumbnail?.let { OffscreenCanvas.encodeThumbnail(it, MainActivity.THUMBNAIL_QUALITY) }
                val ok = withContext(storeDispatcher) {
                    runCatching {
                        store.save(
                            document, item.name, colors = null, tiles = saved.tiles, now = System.currentTimeMillis(),
                            thumbnail = thumbnail, dpi = load.dpi,
                        )
                    }.isSuccess
                }
                if (ok) created++
            }
            reload()
            if (created == 0) {
                Toast.makeText(this@GalleryActivity, R.string.carry_failed, Toast.LENGTH_SHORT).show()
                return@start
            }
            LayerCarry.clear()
            Toast.makeText(this@GalleryActivity, resources.getQuantityString(R.plurals.carry_created, created, created), Toast.LENGTH_SHORT).show()
        }
    }

    /** Gelesene Datei: das Dokument und seine Pixel je Ebene und Maske, bei 3D mit Netz. */
    private class Prepared(
        val document: Document,
        val pixels: List<Pair<LayerId, ByteArray>>,
        val mesh: Mesh3D? = null,
        val notes: List<String> = emptyList(),
    )

    /**
     * Eine Datei lesen, in einer Leinwand ohne Bildschirm zusammensetzen und speichern (Spec 01 §5): Größe aus dem Bild
     * (lange Kante höchstens [CanvasTemplates.MAX_SIDE]), Name aus dem Dateinamen. [alone]: als einzige Datei; ein PDF
     * öffnet dann im Seitenassistenten.
     */
    private suspend fun importOne(uri: Uri, alone: Boolean, step: WorkStep): Imported {
        val id = DocumentId.random()
        val reading = WorkStep { step.at(it * 0.6f) }
        val prepared = withContext(storeDispatcher) {
            val kind = DocumentFiles.kind(contentResolver, uri)
            when {
                Model3DImport.isModel(contentResolver, uri) -> readModel(uri, id, reading)
                kind != ImageFileKind.Other -> readLayered(uri, id, kind, alone, reading)
                else -> readImage(uri, id)
            }
        }
        val document = prepared.document
        val saved = OffscreenCanvas.compose(document, prepared.pixels, MainActivity.THUMBNAIL_SIDE, WorkStep { step.at(0.6f + it * 0.3f) })
            ?: throw ImportException(ImportProblem.Failed)
        val thumbnail = saved.thumbnail?.let { OffscreenCanvas.encodeThumbnail(it, MainActivity.THUMBNAIL_QUALITY) }
        step.at(0.9f)
        try {
            withContext(storeDispatcher) {
                prepared.mesh?.let { store.saveModel(id, it) }
                store.save(
                    document, ImageCodec.displayName(contentResolver, uri).orEmpty(), colors = null, tiles = saved.tiles,
                    now = System.currentTimeMillis(), thumbnail = thumbnail, dpi = DEFAULT_IMPORT_DPI,
                )
            }
        } catch (e: Throwable) {  // auch Abbrechen während des Speicherns
            withContext(NonCancellable + storeDispatcher) { runCatching { store.delete(id) } }
            throw e
        }
        return Imported(id, prepared.notes)
    }

    private fun readImage(uri: Uri, id: DocumentId): Prepared {
        val (imageWidth, imageHeight) = ImageCodec.imageSize(contentResolver, uri)
        val (width, height) = ImageFit.canvasSize(imageWidth, imageHeight, CanvasTemplates.MAX_SIDE)
        val document = Document.create(id, width, height, getString(R.string.layer_default_name, 1))
        val bitmap = ImageCodec.decode(contentResolver, uri, maxOf(width, height))
        val pixels = try {
            ImageCodec.canvasPixels(bitmap, width, height)
        } finally {
            bitmap.recycle()
        }
        return Prepared(document, listOf(document.activeLayerId to pixels))
    }

    /**
     * 3D-Modell (Spec 08 §8) als quadratische Leinwand: die Texturen der Materialien nebeneinander auf einer Ebene, das
     * Netz in model.bin, die Szene im Manifest.
     */
    private fun readModel(uri: Uri, id: DocumentId, step: WorkStep): Prepared {
        val model = Model3DImport.read(contentResolver, uri)
        step.at(0.4f)
        val packed = ModelPacker.pack(model)
        val side = Model3DImport.sideFor(packed)
        step.at(0.6f)
        val document = Document.create(id, side, side, getString(R.string.layer_default_name, 1)).copy(scene3D = Scene3DSettings())
        return Prepared(document, listOf(document.activeLayerId to Model3DImport.bake(packed, side)), packed.mesh)
    }

    /**
     * PSD, TIFF, PDF oder .procreate (Spec 09 §2): Ebenen, Gruppen, Masken und Füllmethoden bzw. Seiten als Ebenen.
     * Passt die Zahl der Ebenen nicht zur Leinwandgröße (Spec 01 §6), wird nur das fertige Bild übernommen. Textebenen
     * bleiben Text, wenn ihre Schrift da ist, sonst werden sie ein Bild mit Hinweis.
     */
    private fun readLayered(uri: Uri, id: DocumentId, kind: ImageFileKind, alone: Boolean, step: WorkStep): Prepared {
        // Ein einzelnes PDF öffnet im Seitenassistenten (Spec 08 §11): alle Seiten sichtbar, gezeigt wird eine.
        val paged = alone && kind == ImageFileKind.Pdf
        val image = DocumentFiles.readLayered(
            contentResolver, uri, if (paged) pdfSide(uri) else CanvasTemplates.MAX_SIDE,
            if (paged) MAX_PAGE_ASSIST_PAGES else MainActivity.MAX_IMPORT_PAGES, allPagesVisible = paged,
            backgroundName = getString(R.string.import_background_name), step = step,
        ) {
            getString(R.string.import_page_name, it)
        }
        val needed = image.rasterCount + image.layers.count { it.mask != null }
        if (needed > layerLimit(image.width, image.height)) {
            val flat = image.composite ?: image.layers.first { !it.group }.pixels!!
            val document = Document.create(id, image.width, image.height, getString(R.string.layer_default_name, 1))
            return Prepared(document, listOf(document.activeLayerId to flat), notes = listOf(getString(R.string.import_too_many_layers)))
        }
        val texts = ImportedTextLayers(fonts, DEFAULT_IMPORT_DPI)
        val document = LayeredDocument.toDocument(image, id, texts::content) { getString(R.string.layer_default_name, it) }
            .let { if (paged) it.setPageAssist(true).let { d -> d.selectPage(d.pages.first().id) } else it }
        val pixels = LayeredDocument.targets(image).flatMap { t ->
            val layer = image.layers[t.index]
            listOfNotNull(
                layer.pixels?.let { t.layer to it },
                t.mask?.let { m -> layer.mask?.let { m to LayeredDocument.maskPixels(it) } },
            )
        }
        val note = when {
            texts.rasterized == 0 -> null
            texts.missing.isEmpty() -> resources.getQuantityString(R.plurals.import_text_as_image, texts.rasterized, texts.rasterized)
            else -> resources.getQuantityString(
                R.plurals.import_text_font_missing, texts.rasterized, texts.rasterized, texts.missing.joinToString(", "),
            )
        }
        return Prepared(document, pixels, notes = listOfNotNull(note))
    }

    /**
     * Lange Kante für ein PDF im Seitenassistenten: alle Seiten müssen beim Einlesen in den Speicher und ins
     * Ebenen-Limit passen; sonst kleiner statt nur das erste Bild (Spec 08 §11: 100 Seiten).
     */
    private fun pdfSide(uri: Uri): Int {
        val (w, h, count) = DocumentFiles.pdfInfo(contentResolver, uri)
        val pages = minOf(count, MAX_PAGE_ASSIST_PAGES)
        var side = ImageFit.pagedSide(w, h, pages, CanvasTemplates.MAX_SIDE, Runtime.getRuntime().maxMemory() / 3)
        while (side > MIN_PAGE_SIDE) {
            val (cw, ch) = ImageFit.canvasSize(w, h, side)
            if (pages <= layerLimit(cw, ch)) break
            side = (side * 0.8f).toInt().coerceAtLeast(MIN_PAGE_SIDE)
        }
        return side
    }

    private fun layerLimit(width: Int, height: Int): Int {
        val am = getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return app.atelier.crop.maxLayers(width, height, info.totalMem, am.largeMemoryClass)
    }

    private suspend fun reload() {
        val (list, stored) = withContext(storeDispatcher) { store.list() to layoutStore.load() }
        canvases = list
        layout = stored
    }

    /** Anordnung ändern und speichern; gerechnet wird auf dem aktuellen Stand der Datei. */
    private fun changeLayout(change: (GalleryLayout, List<CanvasInfo>) -> GalleryLayout) {
        lifecycleScope.launch {
            val next = withContext(storeDispatcher) {
                runCatching {
                    val list = store.list()
                    change(layoutStore.load(), list).also(layoutStore::save)
                }.getOrNull()
            }
            if (next == null) showError() else layout = next
        }
    }

    /** Teilen aus der Galerie (Spec 01 §3): jede Leinwand in [options] als Datei, ohne sie zu öffnen; Fehlendes steht im Bericht. */
    private fun shareCanvases(ids: List<String>, options: ExportOptions, target: ExportTarget) {
        if (ids.isEmpty()) return
        val mime = options.format.mimeType
        val started = work.start(getString(R.string.gallery_share_preparing)) { step ->
            val files = ArrayList<Pair<String, ByteArray>>()
            val used = HashSet<String>()
            for ((i, key) in ids.withIndex()) {
                val part = WorkStep { step.at((i + it) * 0.9f / ids.size) }
                part.at(0f)
                val loaded = withContext(storeDispatcher) { orNull { store.load(DocumentId(key)) } } ?: continue
                val bytes = orNull {
                    OffscreenCanvas.export(loaded.document, loaded.tiles, options, loaded.dpi, getString(R.string.layers_background), part)
                } ?: continue
                var name = ImageFit.fileName(loaded.name, getString(R.string.gallery_untitled), options.format.extension)
                var n = 2
                while (!used.add(name)) name = ImageFit.fileName(
                    loaded.name.ifBlank { getString(R.string.gallery_untitled) } + " ($n)", "", options.format.extension,
                ).also { n++ }
                files += name to bytes
            }
            val last = WorkStep { step.at(0.9f + it * 0.1f) }
            val done = files.isNotEmpty() && if (target == ExportTarget.Gallery) {
                MediaSaver.inBackground(contentResolver) { MediaSaver.save(contentResolver, files, mime, last) } != null
            } else {
                shareFiles(files, mime, last)
            }
            val missing = ids.size - files.size
            when {
                !done -> Toast.makeText(this@GalleryActivity, R.string.gallery_share_error, Toast.LENGTH_SHORT).show()
                missing > 0 -> Toast.makeText(
                    this@GalleryActivity, resources.getQuantityString(R.plurals.gallery_share_some_failed, missing, missing), Toast.LENGTH_LONG,
                ).show()
                target == ExportTarget.Gallery -> Toast.makeText(this@GalleryActivity, R.string.actions_saved_gallery, Toast.LENGTH_SHORT).show()
            }
        }
        if (!started) Toast.makeText(this, R.string.work_busy, Toast.LENGTH_SHORT).show()
    }

    private suspend fun shareFiles(files: List<Pair<String, ByteArray>>, mime: String, step: WorkStep): Boolean = try {
        val written = withContext(Dispatchers.IO) { orNull { ImageShare.writeFiles(this@GalleryActivity, files, step) } }
        if (written != null) startActivity(ImageShare.chooserMultiple(this, written, mime, getString(R.string.actions_share_title)))
        written != null
    } catch (e: CancellationException) {
        ImageShare.clear(this)
        throw e
    }

    /** Vorschaubild aus dem Speicher; neu dekodiert, wenn die Leinwand sich geändert hat. */
    private fun thumbnail(info: CanvasInfo): ImageBitmap? {
        val file = info.thumbnail ?: return null
        val key = "${info.id.value}@${file.lastModified()}"
        thumbnails[key]?.let { return it }
        if (loading.add(key)) {
            lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
                if (bitmap != null) {
                    thumbnails.keys.removeAll { it.startsWith(info.id.value + "@") }
                    thumbnails[key] = bitmap
                }
                loading.remove(key)
            }
        }
        // Bis das neue da ist, das alte zeigen.
        return thumbnails.entries.firstOrNull { it.key.startsWith(info.id.value + "@") }?.value
    }

    private val actions = object : GalleryActions {
        override fun open(id: DocumentId) {
            startActivity(Intent(this@GalleryActivity, MainActivity::class.java).putExtra(MainActivity.EXTRA_CANVAS_ID, id.value))
        }

        override fun create(width: Int, height: Int, dpi: Int) = create(width, height, dpi, ColorProfile.Srgb, false)

        override fun create(width: Int, height: Int, dpi: Int, profile: ColorProfile, deepColor: Boolean) {
            lifecycleScope.launch {
                val id = DocumentId.random()
                val ok = withContext(storeDispatcher) {
                    runCatching {
                        val document = Document.create(
                            id, width, height, getString(R.string.layer_default_name, 1), profile, deepColor,
                        )
                        store.create(document, "", dpi, System.currentTimeMillis())
                    }.isSuccess
                }
                if (ok) open(id) else showError()
                reload()
            }
        }

        override fun rename(id: DocumentId, name: String) = mutate { store.rename(id, name) }

        override fun duplicate(id: DocumentId) = duplicateAll(listOf(id.value))

        override fun duplicateAll(keys: List<String>) {
            val ids = layout.canvasIds(keys)
            mutate {
                for (key in ids) {
                    val source = store.list().firstOrNull { it.id.value == key } ?: continue
                    val name = getString(R.string.gallery_copy_name, source.name.ifBlank { getString(R.string.gallery_untitled) })
                    val copy = DocumentId.random()
                    store.duplicate(source.id, copy, name, System.currentTimeMillis())
                    layoutStore.save(layoutStore.load().placeCopy(store.list(), key, copy.value))
                }
            }
        }

        override fun delete(id: DocumentId) = deleteAll(listOf(id.value))

        override fun deleteAll(keys: List<String>) {
            val ids = layout.canvasIds(keys)
            mutate { ids.forEach { store.delete(DocumentId(it)) } }
        }

        override fun move(key: String, beforeKey: String) = changeLayout { l, list -> l.move(list, key, beforeKey) }

        override fun stack(keys: List<String>, target: String?) =
            changeLayout { l, list -> l.stack(list, keys, target, name = getString(R.string.gallery_stack)) }

        override fun unstack(ids: List<String>) = changeLayout { l, list -> l.unstack(list, ids) }

        override fun renameStack(id: String, name: String) = changeLayout { l, _ -> l.renameStack(id, name) }

        override fun sort(sort: GallerySort) = changeLayout { l, list ->
            // Beim Wechsel zu „Manuell" die bisher angezeigte Reihenfolge übernehmen.
            if (sort == GallerySort.Manual) l.settled(list).copy(sort = sort) else l.copy(sort = sort)
        }

        override fun share(keys: List<String>, options: ExportOptions) =
            shareCanvases(layout.canvasIds(keys), options, ExportTarget.Share)

        override fun saveToGallery(keys: List<String>, options: ExportOptions) =
            shareCanvases(layout.canvasIds(keys), options, ExportTarget.Gallery)

        override suspend fun previousState(id: DocumentId) = withContext(storeDispatcher) { store.previousState(id) }

        override fun restorePrevious(id: DocumentId) = mutate {
            store.restorePrevious(id, System.currentTimeMillis())
        }.also { ActivityLog.add("Früheren Stand wiederherstellen") }

        override fun checkGallery() {
            lifecycleScope.launch {
                val result = withContext(storeDispatcher) {
                    try {
                        store.checkAll(System.currentTimeMillis()) { getString(R.string.layer_default_name, it) }
                    } catch (e: IOException) {
                        null
                    }
                }
                ActivityLog.add("Galerie geprüft: $result")
                Toast.makeText(this@GalleryActivity, galleryCheckText(resources, result), Toast.LENGTH_LONG).show()
                reload()
            }
        }

        override fun importFile() = pickFile.launch(IMPORT_TYPES)

        override fun importPhoto() =
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun mutate(change: () -> Unit) {
        lifecycleScope.launch {
            val ok = withContext(storeDispatcher) {
                try {
                    change()
                    true
                } catch (e: IOException) {
                    false
                }
            }
            if (!ok) showError()
            reload()
        }
    }

    private fun showError() = Toast.makeText(this, R.string.gallery_error, Toast.LENGTH_SHORT).show()

    companion object {
        /** Leinwand, die gleich geöffnet wird (Startbildschirm-Widget). */
        const val EXTRA_OPEN_CANVAS = "app.atelier.OPEN_CANVAS"

        private const val REFRESH_MS = 2000L

        /** Hover-Vorschau: lange Kante der Bilder, höchstens so viele Frames, Bilder des Drehtellers, Einträge im Speicher. */
        private const val HOVER_SIDE = 320
        private const val HOVER_MAX_FRAMES = 48
        private const val HOVER_TURNTABLE_FRAMES = 36
        private const val HOVER_CACHE = 3

        /** Seiten eines PDFs im Seitenassistenten (Spec 08 §11). */
        private const val MAX_PAGE_ASSIST_PAGES = 200

        /** Kleinste lange Kante, auf die viele PDF-Seiten verkleinert werden. */
        private const val MIN_PAGE_SIDE = 512

        /** Anordnung der Galerie neben den Leinwänden, nicht in ihrem Verzeichnis. */
        private const val LAYOUT_FILE = "galerie.json"

        /** Bildschirm-Auflösung wie bei den Vorlagen (Spec 01 §2); Bilddateien tragen meist keine verlässliche. */
        private const val DEFAULT_IMPORT_DPI = 132
    }
}

/** Dateiauswahl beim Importieren: Bilder, PSD, PDF; PSD hat keinen einheitlichen MIME-Typ. */
private val PSD_TYPES = setOf("image/vnd.adobe.photoshop", "application/x-photoshop", "application/photoshop", "application/psd")

private val IMPORT_TYPES = arrayOf("image/*", "application/pdf") + PSD_TYPES + "application/octet-stream" + "model/*" + "application/zip"
