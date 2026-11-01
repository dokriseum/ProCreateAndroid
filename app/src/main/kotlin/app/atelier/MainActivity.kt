package app.atelier

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.atelier.core.ui.theme.AtelierTheme
import app.atelier.debug.LatencyOverlay
import app.atelier.engine.EngineFacade
import app.atelier.engine.EngineInputListener
import app.atelier.engine.EngineSurfaceCallback
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var engine: EngineFacade

    // Die Leinwand hat keine Klick-Semantik; Barrierefreiheit der Malfläche folgt mit der echten Oberfläche (M1-UI-02).
    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine = EngineFacade()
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

    override fun onDestroy() {
        engine.close()
        super.onDestroy()
    }
}
