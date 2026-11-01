package app.atelier

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import app.atelier.canvas.CanvasController
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.ui.theme.AtelierTheme
import app.atelier.debug.LatencyOverlay
import app.atelier.engine.EngineFacade
import app.atelier.engine.EngineInputListener
import app.atelier.engine.EngineSurfaceCallback
import app.atelier.layers.LayerPanel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var engine: EngineFacade

    private lateinit var controller: CanvasController

    // Bis Galerie und Dateiformat (M1-IO-01/02) gibt es genau eine Leinwand, die nur im Speicher lebt.
    private var document by mutableStateOf<Document?>(null)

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

    // Die Leinwand hat keine Klick-Semantik; Barrierefreiheit der Malfläche folgt mit der echten Oberfläche (M1-UI-02).
    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine = EngineFacade()
        controller = CanvasController(
            Document.create(DocumentId.random(), 2048, 2048, getString(R.string.layer_default_name, 1)),
            engine,
            layerName = { getString(R.string.layer_default_name, it) },
            onChange = { document = it },
        )
        document = controller.document
        val engineVersion = EngineFacade.engineVersion()
        // Diagnose-Overlay nur in debugfähigen Builds (Spec 10 §2, M0-QA-01).
        val showLatency = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        setContent {
            AtelierTheme {
                Scaffold { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        // Leinwand-Oberfläche des Native-Kerns: zeichnet und nimmt Stift-/Touch-Eingabe an.
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                SurfaceView(context).apply {
                                    holder.addCallback(EngineSurfaceCallback(engine))
                                    val input = EngineInputListener(engine)
                                    setOnTouchListener(input)
                                    setOnHoverListener(input)
                                }
                            },
                        )
                        var panelOpen by remember { mutableStateOf(true) }
                        LaunchedEffect(Unit) {
                            while (true) {
                                refreshThumbnails()
                                delay(THUMBNAIL_POLL_MS)
                            }
                        }
                        // Bis zur oberen Werkzeugleiste (M1-UI-02) öffnet ein einzelner Knopf das Ebenen-Panel.
                        Column(
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            FilledTonalButton(onClick = { panelOpen = !panelOpen }) {
                                Text(stringResource(R.string.layers_toggle))
                            }
                            val doc = document
                            if (panelOpen && doc != null) {
                                LayerPanel(
                                    document = doc,
                                    thumbnails = thumbnails,
                                    actions = controller,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                        if (showLatency) {
                            LatencyOverlay(
                                engineVersion = engineVersion,
                                stats = { if (engine.isClosed) null else engine.latencyStats() },
                                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    private companion object {
        /** Vorschaubilder entstehen nach Strichen; viermal pro Sekunde nachsehen reicht. */
        const val THUMBNAIL_POLL_MS = 250L
    }

    override fun onDestroy() {
        engine.close()
        super.onDestroy()
    }
}
