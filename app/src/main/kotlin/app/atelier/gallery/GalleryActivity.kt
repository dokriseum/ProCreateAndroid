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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import app.atelier.core.io.CanvasStore
import app.atelier.core.io.formats.ImageFileKind
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredDocument
import app.atelier.core.io.formats.LayeredImage
import app.atelier.core.io.settings.InterfaceStore
import app.atelier.share.DocumentFiles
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

    /** Helle Oberfläche (Spec 02 §4) gilt auch für die Galerie; beim Zurückkehren neu lesen. */
    private var lightInterface by mutableStateOf(false)
    private val thumbnails = mutableStateMapOf<String, ImageBitmap>()
    private val loading = mutableSetOf<String>()

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            lightInterface = withContext(Dispatchers.IO) {
                InterfaceStore(File(filesDir, MainActivity.SETTINGS_FILE)).load().lightInterface
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = CanvasStore(File(filesDir, MainActivity.CANVAS_DIR), BuildConfigInfo.versionName(this))
        lifecycleScope.launch(storeDispatcher) { store.cleanUp() }
        val metrics = resources.displayMetrics
        val templates = CanvasTemplates.all(
            maxOf(metrics.widthPixels, metrics.heightPixels),
            minOf(metrics.widthPixels, metrics.heightPixels),
        )
        setContent {
            AtelierTheme(lightInterface = lightInterface) {
                Scaffold { padding ->
                    GalleryScreen(
                        canvases = canvases,
                        thumbnail = ::thumbnail,
                        templates = templates,
                        actions = actions,
                        modifier = Modifier.fillMaxSize().padding(padding),
                    )
                }
            }
        }
        // Teilen-Ziel (Spec 01 §5): ein geteiltes Bild wird eine neue Leinwand.
        if (savedInstanceState == null) sharedImage(intent)?.let(::importImage)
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
        sharedImage(intent)?.let(::importImage)
    }

    private fun sharedImage(intent: Intent): Uri? {
        if (intent.action != Intent.ACTION_SEND) return null
        @Suppress("DEPRECATION")
        return intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    /**
     * Bild als neue Leinwand (Spec 01 §5): Größe aus dem Bild (lange Kante höchstens [CanvasTemplates.MAX_SIDE]),
     * Name aus dem Dateinamen. Die Pixel liest die Leinwand selbst ein.
     */
    private fun importImage(uri: Uri) {
        lifecycleScope.launch {
            val kind = withContext(storeDispatcher) { runCatching { DocumentFiles.kind(contentResolver, uri) }.getOrNull() }
            if (kind != null && kind != ImageFileKind.Other) {
                importLayered(uri)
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
    private suspend fun importLayered(uri: Uri) {
        val id = DocumentId.random()
        var flattened = false
        val ok = withContext(storeDispatcher) {
            try {
                var image = DocumentFiles.readLayered(contentResolver, uri, CanvasTemplates.MAX_SIDE, MainActivity.MAX_IMPORT_PAGES) {
                    getString(R.string.import_page_name, it)
                }
                val needed = image.rasterCount + image.layers.count { it.mask != null }
                if (needed > layerLimit(image.width, image.height)) {
                    val flat = image.composite ?: image.layers.first { !it.group }.pixels!!
                    image = LayeredImage(image.width, image.height, listOf(ImageLayer(getString(R.string.layer_default_name, 1), flat)))
                    flattened = true
                }
                val document = LayeredDocument.toDocument(image, id) { getString(R.string.layer_default_name, it) }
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

    private fun layerLimit(width: Int, height: Int): Int {
        val am = getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return app.atelier.crop.maxLayers(width, height, info.totalMem, am.largeMemoryClass)
    }

    private suspend fun reload() {
        canvases = withContext(storeDispatcher) { store.list() }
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

        override fun create(width: Int, height: Int, dpi: Int) {
            lifecycleScope.launch {
                val id = DocumentId.random()
                val ok = withContext(storeDispatcher) {
                    runCatching {
                        val document = Document.create(id, width, height, getString(R.string.layer_default_name, 1))
                        store.create(document, "", dpi, System.currentTimeMillis())
                    }.isSuccess
                }
                if (ok) open(id) else showError()
                reload()
            }
        }

        override fun rename(id: DocumentId, name: String) = mutate { store.rename(id, name) }

        override fun duplicate(id: DocumentId) {
            val source = canvases.firstOrNull { it.id == id } ?: return
            val name = getString(R.string.gallery_copy_name, source.name.ifBlank { getString(R.string.gallery_untitled) })
            mutate { store.duplicate(id, DocumentId.random(), name, System.currentTimeMillis()) }
        }

        override fun delete(id: DocumentId) = mutate { store.delete(id) }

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

    private companion object {
        const val REFRESH_MS = 2000L

        /** Bildschirm-Auflösung wie bei den Vorlagen (Spec 01 §2); Bilddateien tragen meist keine verlässliche. */
        const val DEFAULT_IMPORT_DPI = 132
    }
}

/** Dateiauswahl beim Importieren: Bilder, PSD, PDF; PSD hat keinen einheitlichen MIME-Typ. */
private val IMPORT_TYPES = arrayOf(
    "image/*", "application/pdf", "application/x-photoshop", "application/photoshop", "application/psd",
    "application/octet-stream",
)
