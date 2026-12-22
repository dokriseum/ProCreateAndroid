package app.atelier.reference

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.atelier.R
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import java.util.EnumSet
import kotlinx.coroutines.delay

/** Einstellungen der Gesichtsmalerei, von der Oberfläche gehalten (gelten für die Sitzung). */
data class FacePaintOptions(
    val cameraOn: Boolean = true,
    val guides: Boolean = false,
)

/**
 * Modus Gesicht im Referenzfenster (R01 §10, Spec 08 §5). Mit ARCore: Frontkamera, die Leinwand als Textur auf dem
 * erkannten Gesicht, live nach jeder Änderung; Foto mit 3-s-Timer, Kamera aus (Kunst auf dem Hintergrund), Vollbild,
 * Hilfslinien auf der Leinwand. Ohne ARCore (oder auf Geräten, die es nicht können): nur die gespiegelte Kamera wie
 * bisher. Die Kameraberechtigung wird erst hier angefragt.
 */
@Composable
fun FacePaint(
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    canvas: ImageBitmap?,
    background: Int,
    options: FacePaintOptions,
    onOptions: (FacePaintOptions) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    guidesKnown: Boolean,
    onUv: (FloatArray) -> Unit,
    onPhoto: (Bitmap) -> Unit,
) {
    if (!hasPermission) {
        FaceCamera(hasPermission = false, onRequestPermission = onRequestPermission)
        return
    }
    val context = LocalContext.current
    var support by remember { mutableStateOf(FaceSupport.Checking) }
    var recheck by remember { mutableIntStateOf(0) }
    LaunchedEffect(recheck) {
        // Die erste Abfrage kann „prüft noch" liefern; dann kurz warten und erneut fragen.
        repeat(CHECK_ATTEMPTS) {
            support = runCatching { FaceSupport.of(ArCoreApk.getInstance().checkAvailability(context)) }
                .getOrDefault(FaceSupport.Unsupported)
            if (support != FaceSupport.Checking) return@LaunchedEffect
            delay(CHECK_INTERVAL_MS)
        }
        support = FaceSupport.Unsupported
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // Nach der Installation aus dem Play Store zurück: erneut prüfen.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && support == FaceSupport.NeedsInstall) recheck++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    when (support) {
        FaceSupport.Checking -> Box(Modifier.fillMaxSize().testTag("face-checking")) {
            Text(stringResource(R.string.face_checking), color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        FaceSupport.NeedsInstall -> Box(Modifier.fillMaxSize()) {
            OutlinedButton(
                onClick = {
                    val activity = context.findActivity() ?: return@OutlinedButton
                    runCatching { ArCoreApk.getInstance().requestInstall(activity, true) }
                        .onFailure { support = FaceSupport.Unsupported }
                },
                modifier = Modifier.align(Alignment.Center).testTag("face-install"),
            ) { Text(stringResource(R.string.face_install)) }
        }
        FaceSupport.Unsupported -> Box(Modifier.fillMaxSize()) {
            FaceCamera(hasPermission = true, onRequestPermission = onRequestPermission)
            Text(
                stringResource(R.string.face_unsupported),
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).background(Color(0x99000000)).padding(6.dp)
                    .testTag("face-unsupported"),
            )
        }
        FaceSupport.Ready -> FaceAr(
            canvas, background, options, onOptions, fullscreen, onFullscreen, guidesKnown, onUv, onPhoto,
            onUnavailable = { support = FaceSupport.Unsupported },
        )
    }
}

@Composable
private fun FaceAr(
    canvas: ImageBitmap?,
    background: Int,
    options: FacePaintOptions,
    onOptions: (FacePaintOptions) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    guidesKnown: Boolean,
    onUv: (FloatArray) -> Unit,
    onPhoto: (Bitmap) -> Unit,
    onUnavailable: () -> Unit,
) {
    val context = LocalContext.current
    val session = remember {
        runCatching {
            Session(context, EnumSet.of(Session.Feature.FRONT_CAMERA)).also { s ->
                s.configure(Config(s).setAugmentedFaceMode(Config.AugmentedFaceMode.MESH3D))
            }
        }.getOrNull()
    }
    if (session == null) {
        LaunchedEffect(Unit) { onUnavailable() }
        return
    }
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }
    var tracking by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    val currentOnUv by rememberUpdatedState(onUv)
    val currentOnPhoto by rememberUpdatedState(onPhoto)
    val renderer = remember {
        FaceRenderer(session) { view?.display?.rotation ?: android.view.Surface.ROTATION_0 }
    }
    renderer.canvas = canvas?.asAndroidBitmap()
    renderer.cameraOn = options.cameraOn
    renderer.background = background
    LaunchedEffect(renderer) {
        renderer.onTracking = { seen -> view?.post { tracking = seen } }
        renderer.onUv = { uv -> view?.post { currentOnUv(uv) } }
    }

    // Vor dem Effekt unten angelegt, also nach ihm aufgeräumt: erst GL-Thread und Sitzung anhalten, dann schließen.
    DisposableEffect(session) { onDispose { session.close() } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        val glView = view
        fun resume() {
            if (runCatching { session.resume() }.isFailure) onUnavailable() else glView?.onResume()
        }
        fun pause() {
            glView?.onPause()
            runCatching { session.pause() }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resume()
                Lifecycle.Event.ON_PAUSE -> pause()
                else -> Unit
            }
        }
        if (glView != null) {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resume()
            lifecycle.addObserver(observer)
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (glView != null) pause()
        }
    }
    LaunchedEffect(countdown) {
        if (countdown <= 0) return@LaunchedEffect
        delay(1000)
        if (countdown == 1) {
            renderer.capture = { bitmap -> view?.post { currentOnPhoto(bitmap) } }
        }
        countdown--
    }

    Box(Modifier.fillMaxSize().testTag("face-ar")) {
        AndroidView(
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    preserveEGLContextOnPause = true
                    setEGLContextClientVersion(2)
                    setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    onPause()  // läuft erst mit der Sitzung (resume oben)
                }.also { view = it }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (!tracking) {
            Text(
                stringResource(R.string.face_no_face),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(Color(0x99000000)).padding(8.dp),
            )
        }
        if (countdown > 0) {
            Text(
                countdown.toString(),
                color = Color.White,
                fontSize = 64.sp,
                modifier = Modifier.align(Alignment.Center).testTag("face-countdown"),
            )
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000))) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = options.cameraOn,
                    onClick = { onOptions(options.copy(cameraOn = !options.cameraOn)) },
                    label = { Text(stringResource(R.string.face_camera)) },
                    modifier = Modifier.testTag("face-camera"),
                )
                FilterChip(
                    selected = countdown > 0,
                    onClick = { if (countdown == 0) countdown = PHOTO_TIMER_SECONDS },
                    label = { Text(stringResource(R.string.face_photo)) },
                    modifier = Modifier.testTag("face-photo"),
                )
                FilterChip(
                    selected = options.guides,
                    onClick = { onOptions(options.copy(guides = !options.guides)) },
                    label = { Text(stringResource(R.string.face_guides)) },
                    modifier = Modifier.testTag("face-guides"),
                )
                FilterChip(
                    selected = fullscreen,
                    onClick = { onFullscreen(!fullscreen) },
                    label = { Text(stringResource(if (fullscreen) R.string.face_exit_fullscreen else R.string.face_fullscreen)) },
                    modifier = Modifier.testTag("face-fullscreen"),
                )
            }
            if (options.guides && !guidesKnown) {
                Text(
                    stringResource(R.string.face_guides_pending),
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            Text(
                stringResource(R.string.face_arcore_notice),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private const val CHECK_ATTEMPTS = 20
private const val CHECK_INTERVAL_MS = 250L
private const val PHOTO_TIMER_SECONDS = 3

/**
 * Hilfslinien der Gesichtsmalerei auf der Leinwand (R01 §10): Augen, Brauen, Nase, Mund und Umriss an der Stelle,
 * an der sie auf dem Gesicht landen. [toScreen] bildet Leinwandpixel auf den Bildschirm ab.
 */
@Composable
fun FaceGuideOverlay(uv: FloatArray, width: Int, height: Int, toScreen: (Offset) -> Offset) {
    val lines = remember(uv, width, height) { FaceGuide.polylines(uv, width, height) }
    Canvas(Modifier.fillMaxSize().testTag("face-guide-overlay")) {
        val stroke = Stroke(width = 1.5.dp.toPx())
        for (line in lines) {
            val path = Path()
            line.forEachIndexed { i, p ->
                val s = toScreen(p)
                if (i == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y)
            }
            drawPath(path, GUIDE_COLOR, style = stroke)
        }
    }
}

private val GUIDE_COLOR = Color(0xCC00A8E8)
