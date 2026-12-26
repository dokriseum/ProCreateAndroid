package app.atelier.gallery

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
import app.atelier.core.io.formats.ModelImportException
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
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredDocument
import app.atelier.core.io.formats.LayeredImage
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
import app.atelier.share.PendingImports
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

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::importImage)
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::importImage)
    }

    private var canvases by mutableStateOf<List<CanvasInfo>>(emptyList())

    /** Reihenfolge, Stacks und Sortierung (Spec 01 §1, §4). */
    private lateinit var layoutStore: GalleryLayoutStore
    private var layout by mutableStateOf(GalleryLayout())

    /** Teilen bzw. Import im Hintergrund läuft; weitere Aufträge warten nicht, sondern entfallen. */
    private var busy = false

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
        when {
            uris.size == 1 -> importImage(uris[0])
            uris.size > 1 -> importMany(uris)
        }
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
     * Mehrere Dateien als Leinwände, ohne sie zu öffnen ([OffscreenCanvas]); bei einer einzigen und [openSingle]
     * öffnet sie danach. Abgelegte Dateien sind nur hier lesbar, deshalb wird alles in der Galerie gelesen.
     */
    private fun importMany(uris: List<Uri>, openSingle: Boolean = false) {
        if (busy) return
        busy = true
        if (uris.size > 1) Toast.makeText(this, getString(R.string.gallery_importing, uris.size), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val created = ArrayList<DocumentId>()
            for (uri in uris) importQuietly(uri)?.let { created += it }
            busy = false
            reload()
            val failed = uris.size - created.size
            when {
                failed > 0 && uris.size > 1 ->
                    Toast.makeText(this@GalleryActivity, resources.getQuantityString(R.plurals.gallery_import_some_failed, failed, failed), Toast.LENGTH_LONG).show()
                failed > 0 -> Toast.makeText(this@GalleryActivity, R.string.actions_import_error, Toast.LENGTH_SHORT).show()
            }
            if (openSingle && created.size == 1) actions.open(created[0])
        }
    }

    /**
     * Mitgenommene Ebenen ablegen (Spec 04 Ergänzungen, R02 §6.2): je Ebene eine neue Leinwand in Größe und Auflösung
     * der Herkunft, benannt nach der Ebene.
     */
    private fun dropCarried() {
        val load = LayerCarry.current ?: return
        if (busy) return
        busy = true
        lifecycleScope.launch {
            var created = 0
            for (item in load.items) {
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
            busy = false
            reload()
            if (created == 0) {
                Toast.makeText(this@GalleryActivity, R.string.carry_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            LayerCarry.clear()
            Toast.makeText(this@GalleryActivity, resources.getQuantityString(R.plurals.carry_created, created, created), Toast.LENGTH_SHORT).show()
        }
    }

    /** Eine Datei lesen, in einer Leinwand ohne Bildschirm zusammensetzen und speichern; null bei Fehlern. */
    private suspend fun importQuietly(uri: Uri): DocumentId? {
        if (withContext(storeDispatcher) { Model3DImport.isModel(contentResolver, uri) }) return importModel(uri)
        val id = DocumentId.random()
        val prepared = withContext(storeDispatcher) {
            try {
                val kind = DocumentFiles.kind(contentResolver, uri)
                if (kind != ImageFileKind.Other) {
                    val image = layeredFor(uri)
                    val document = LayeredDocument.toDocument(image, id) { getString(R.string.layer_default_name, it) }
                    val pixels = LayeredDocument.targets(image).flatMap { t ->
                        val layer = image.layers[t.index]
                        listOfNotNull(
                            layer.pixels?.let { t.layer to it },
                            t.mask?.let { m -> layer.mask?.let { m to LayeredDocument.maskPixels(it) } },
                        )
                    }
                    document to pixels
                } else {
                    val (imageWidth, imageHeight) = ImageCodec.imageSize(contentResolver, uri)
                    val (width, height) = ImageFit.canvasSize(imageWidth, imageHeight, CanvasTemplates.MAX_SIDE)
                    val document = Document.create(id, width, height, getString(R.string.layer_default_name, 1))
                    val bitmap = ImageCodec.decode(contentResolver, uri, maxOf(width, height))
                    val pixels = ImageCodec.canvasPixels(bitmap, width, height).also { bitmap.recycle() }
                    document to listOf(document.activeLayerId to pixels)
                }
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            } catch (e: SecurityException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        } ?: return null
        val (document, pixels) = prepared
        val saved = OffscreenCanvas.compose(document, pixels, MainActivity.THUMBNAIL_SIDE) ?: return null
        val thumbnail = saved.thumbnail?.let { OffscreenCanvas.encodeThumbnail(it, MainActivity.THUMBNAIL_QUALITY) }
        return withContext(storeDispatcher) {
            runCatching {
                store.save(
                    document, ImageCodec.displayName(contentResolver, uri).orEmpty(), colors = null, tiles = saved.tiles,
                    now = System.currentTimeMillis(), thumbnail = thumbnail, dpi = DEFAULT_IMPORT_DPI,
                )
                id
            }.getOrNull()
        }
    }

    /**
     * 3D-Modell (Spec 08 §8) als neue quadratische Leinwand: die Texturen der Materialien nebeneinander auf einer
     * Ebene, das Netz in model.bin, die Szene im Manifest. null bei Fehlern.
     */
    private suspend fun importModel(uri: Uri): DocumentId? {
        val id = DocumentId.random()
        val prepared = withContext(storeDispatcher) {
            try {
                val packed = ModelPacker.pack(Model3DImport.read(contentResolver, uri))
                val side = Model3DImport.sideFor(packed)
                val document = Document.create(id, side, side, getString(R.string.layer_default_name, 1))
                    .copy(scene3D = Scene3DSettings())
                Triple(document, packed.mesh, Model3DImport.bake(packed, side))
            } catch (e: ModelImportException) {
                null
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            } catch (e: SecurityException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        } ?: return null
        val (document, mesh, pixels) = prepared
        val saved = OffscreenCanvas.compose(document, listOf(document.activeLayerId to pixels), MainActivity.THUMBNAIL_SIDE) ?: return null
        val thumbnail = saved.thumbnail?.let { OffscreenCanvas.encodeThumbnail(it, MainActivity.THUMBNAIL_QUALITY) }
        return withContext(storeDispatcher) {
            runCatching {
                store.saveModel(id, mesh)
                store.save(
                    document, ImageCodec.displayName(contentResolver, uri).orEmpty(), colors = null, tiles = saved.tiles,
                    now = System.currentTimeMillis(), thumbnail = thumbnail, dpi = DEFAULT_IMPORT_DPI,
                )
                id
            }.getOrNull()
        }
    }

    /** PSD/TIFF/PDF als Ebenen; passen sie nicht ins Ebenen-Limit, nur das fertige Bild. Blockiert. */
    private fun layeredFor(uri: Uri): LayeredImage {
        val image = DocumentFiles.readLayered(
            contentResolver, uri, CanvasTemplates.MAX_SIDE, MainActivity.MAX_IMPORT_PAGES,
            backgroundName = getString(R.string.import_background_name),
        ) {
            getString(R.string.import_page_name, it)
        }
        val needed = image.rasterCount + image.layers.count { it.mask != null }
        if (needed <= layerLimit(image.width, image.height)) return image
        val flat = image.composite ?: image.layers.first { !it.group }.pixels!!
        return LayeredImage(image.width, image.height, listOf(ImageLayer(getString(R.string.layer_default_name, 1), flat)))
    }

    /**
     * Bild als neue Leinwand (Spec 01 §5): Größe aus dem Bild (lange Kante höchstens [CanvasTemplates.MAX_SIDE]),
     * Name aus dem Dateinamen. Die Pixel liest die Leinwand selbst ein.
     */
    private fun importImage(uri: Uri) {
        lifecycleScope.launch {
            if (withContext(storeDispatcher) { Model3DImport.isModel(contentResolver, uri) }) {
                val id = importModel(uri)
                reload()
                if (id != null) actions.open(id) else Toast.makeText(this@GalleryActivity, R.string.model3d_import_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val kind = withContext(storeDispatcher) { runCatching { DocumentFiles.kind(contentResolver, uri) }.getOrNull() }
            if (kind != null && kind != ImageFileKind.Other) {
                importLayered(uri, kind)
                return@launch
            }
            val id = DocumentId.random()
            val ok = withContext(storeDispatcher) {
                try {
                    val (imageWidth, imageHeight) = ImageCodec.imageSize(contentResolver, uri)
                    val (width, height) = ImageFit.canvasSize(imageWidth, imageHeight, CanvasTemplates.MAX_SIDE)
                    val document = Document.create(id, width, height, getString(R.string.layer_default_name, 1))
                    store.create(document, ImageCodec.displayName(contentResolver, uri).orEmpty(), DEFAULT_IMPORT_DPI, System.currentTimeMillis())
                    true
                } catch (e: IOException) {
                    false
                } catch (e: SecurityException) {
                    false
                }
            }
            if (ok) {
                startActivity(
                    Intent(this@GalleryActivity, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_CANVAS_ID, id.value)
                        .setData(uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            } else {
                Toast.makeText(this@GalleryActivity, R.string.actions_import_error, Toast.LENGTH_SHORT).show()
            }
            reload()
        }
    }

    /**
     * PSD, TIFF oder PDF als neue Leinwand (Spec 09 §2): Ebenen, Gruppen, Masken und Füllmethoden bzw. Seiten als
     * Ebenen. Passt die Zahl der Ebenen nicht zur Leinwandgröße (Spec 01 §6), wird nur das fertige Bild übernommen.
     */
    private suspend fun importLayered(uri: Uri, kind: ImageFileKind) {
        val id = DocumentId.random()
        var flattened = false
        // Ein einzelnes PDF öffnet im Seitenassistenten (Spec 08 §11): alle Seiten sichtbar, gezeigt wird eine.
        val pdf = kind == ImageFileKind.Pdf
        val ok = withContext(storeDispatcher) {
            try {
                val pages = if (pdf) MAX_PAGE_ASSIST_PAGES else MainActivity.MAX_IMPORT_PAGES
                val side = if (pdf) pdfSide(uri) else CanvasTemplates.MAX_SIDE
                var image = DocumentFiles.readLayered(
                    contentResolver, uri, side, pages, allPagesVisible = pdf,
                    backgroundName = getString(R.string.import_background_name),
                ) {
                    getString(R.string.import_page_name, it)
                }
                val needed = image.rasterCount + image.layers.count { it.mask != null }
                if (needed > layerLimit(image.width, image.height)) {
                    val flat = image.composite ?: image.layers.first { !it.group }.pixels!!
                    image = LayeredImage(image.width, image.height, listOf(ImageLayer(getString(R.string.layer_default_name, 1), flat)))
                    flattened = true
                }
                val document = LayeredDocument.toDocument(image, id) { getString(R.string.layer_default_name, it) }
                    .let { if (pdf && !flattened) it.setPageAssist(true).let { d -> d.selectPage(d.pages.first().id) } else it }
                store.create(document, ImageCodec.displayName(contentResolver, uri).orEmpty(), DEFAULT_IMPORT_DPI, System.currentTimeMillis())
                PendingImports.put(id, image)
                true
            } catch (e: IOException) {
                false
            } catch (e: IllegalArgumentException) {
                false
            } catch (e: SecurityException) {
                false
            } catch (e: OutOfMemoryError) {
                false
            }
        }
        if (ok) {
            if (flattened) Toast.makeText(this, R.string.import_too_many_layers, Toast.LENGTH_LONG).show()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_CANVAS_ID, id.value)
                    .putExtra(MainActivity.EXTRA_LAYERED, true)
                    .setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } else {
            Toast.makeText(this, R.string.actions_import_error, Toast.LENGTH_SHORT).show()
        }
        reload()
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

    /** Teilen aus der Galerie (Spec 01 §3): jede Leinwand in [options] als Datei, ohne sie zu öffnen. */
    private fun shareCanvases(ids: List<String>, options: ExportOptions) {
        if (busy || ids.isEmpty()) return
        busy = true
        Toast.makeText(this, R.string.gallery_share_preparing, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val files = ArrayList<Pair<String, ByteArray>>()
            val used = HashSet<String>()
            for (key in ids) {
                val loaded = withContext(storeDispatcher) { runCatching { store.load(DocumentId(key)) }.getOrNull() } ?: continue
                val bytes = OffscreenCanvas.export(
                    loaded.document, loaded.tiles, options, loaded.dpi, getString(R.string.layers_background),
                ) ?: continue
                var name = ImageFit.fileName(loaded.name, getString(R.string.gallery_untitled), options.format.extension)
                var n = 2
                while (!used.add(name)) name = ImageFit.fileName(
                    loaded.name.ifBlank { getString(R.string.gallery_untitled) } + " ($n)", "", options.format.extension,
                ).also { n++ }
                files += name to bytes
            }
            busy = false
            if (files.isEmpty()) {
                Toast.makeText(this@GalleryActivity, R.string.gallery_share_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val written = withContext(Dispatchers.IO) { ImageShare.writeFiles(this@GalleryActivity, files) }
            startActivity(
                ImageShare.chooserMultiple(this@GalleryActivity, written, options.format.mimeType, getString(R.string.actions_share_title)),
            )
        }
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

        override fun share(keys: List<String>, options: ExportOptions) = shareCanvases(layout.canvasIds(keys), options)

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
