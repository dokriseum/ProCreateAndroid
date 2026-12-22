package app.atelier.reference

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.atelier.R
import kotlin.math.roundToInt

/**
 * Referenzfenster (Spec 08 §5): schwebend, oben ziehen = verschieben (dockt am Seitenrand an), Ecke unten rechts =
 * Größe, „–" klappt ein. Modi Leinwand (Live-Gesamtansicht), Bild (Pinch, Drehen, Verschieben) und Gesicht
 * (Frontkamera, nur angezeigt). Langes Drücken im Bild oder in der Leinwand nimmt die Farbe darunter (Pipette).
 */
@Composable
fun ReferenceWindow(
    state: ReferenceWindowState,
    onState: (ReferenceWindowState) -> Unit,
    canvasPreview: ImageBitmap?,
    image: ImageBitmap?,
    imageView: ReferenceView,
    onImageView: (ReferenceView) -> Unit,
    onPickImage: () -> Unit,
    onPickColor: (Int) -> Unit,
    onClose: () -> Unit,
    face: @Composable () -> Unit,
) {
    val current by rememberUpdatedState(state)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val parentW = maxWidth.value
        val parentH = maxHeight.value
        val density = LocalDensity.current
        // Gesichtsmalerei im Vollbild (R01 §10): das Fenster füllt die Fläche.
        val full = state.fullscreen && state.mode == ReferenceMode.Face && !state.minimized
        Surface(
            modifier = (
                if (full) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .offset { with(density) { IntOffset(state.x.dp.roundToPx(), state.y.dp.roundToPx()) } }
                        .width(state.width.dp)
                        .height(state.visibleHeight.dp)
                }
                ).testTag("reference-window"),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Column {
                // Titelleiste: ziehen verschiebt.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ReferenceWindowState.TITLE_HEIGHT.dp)
                        .pointerInput(parentW, parentH) {
                            detectDragGestures(
                                onDragEnd = { onState(current.docked(parentW)) },
                            ) { change, drag ->
                                change.consume()
                                onState(current.moved(drag.x / density.density, drag.y / density.density, parentW, parentH))
                            }
                        }
                        .padding(horizontal = 6.dp)
                        .testTag("reference-title"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ReferenceMode.entries.forEach { m ->
                        FilterChip(
                            selected = state.mode == m,
                            onClick = { onState(current.copy(mode = m, minimized = false)) },
                            label = { Text(stringResource(modeLabel(m)), maxLines = 1, softWrap = false) },
                            modifier = Modifier.testTag("reference-mode-${m.name}"),
                        )
                    }
                    Box(Modifier.weight(1f))
                    TextButton(
                        onClick = { onState(current.copy(minimized = !current.minimized)) },
                        modifier = Modifier.testTag("reference-minimize"),
                    ) { Text(if (state.minimized) "+" else "–") }
                    TextButton(onClick = onClose, modifier = Modifier.testTag("reference-close")) { Text("×") }
                }
                if (!state.minimized) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)).background(Color(0xFF202020))) {
                        when (state.mode) {
                            ReferenceMode.Canvas -> PickableImage(canvasPreview, ReferenceView(), null, onPickColor, "reference-canvas")
                            ReferenceMode.Image -> if (image == null) {
                                OutlinedButton(onClick = onPickImage, modifier = Modifier.align(Alignment.Center).testTag("reference-pick-image")) {
                                    Text(stringResource(R.string.reference_pick_image))
                                }
                            } else {
                                PickableImage(image, imageView, onImageView, onPickColor, "reference-image")
                                TextButton(
                                    onClick = onPickImage,
                                    modifier = Modifier.align(Alignment.TopEnd).testTag("reference-replace-image"),
                                ) { Text(stringResource(R.string.reference_replace_image)) }
                            }
                            ReferenceMode.Face -> face()
                        }
                        // Ecke unten rechts: Größe ändern.
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .size(28.dp)
                                .pointerInput(parentW, parentH) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        onState(current.resized(drag.x / density.density, drag.y / density.density, parentW, parentH))
                                    }
                                }
                                .testTag("reference-resize"),
                        ) {
                            Text("◢", color = Color.White.copy(alpha = 0.7f), modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Bild eingepasst; mit [onView] lässt es sich pinchen, drehen und verschieben. Langes Drücken = Farbe nehmen. */
@Composable
private fun PickableImage(
    bitmap: ImageBitmap?,
    view: ReferenceView,
    onView: ((ReferenceView) -> Unit)?,
    onPickColor: (Int) -> Unit,
    tag: String,
) {
    if (bitmap == null) return
    var box by remember { mutableStateOf(Size.Zero) }
    val currentView by rememberUpdatedState(view)
    val pixels = remember(bitmap) { lazy { bitmap.toPixelMap() } }
    var modifier = Modifier.fillMaxSize()
        .pointerInput(bitmap) {
            box = Size(size.width.toFloat(), size.height.toFloat())
            detectTapGestures(onLongPress = { p ->
                val point = ReferenceMath.imagePoint(p, box, Size(bitmap.width.toFloat(), bitmap.height.toFloat()), currentView)
                if (point != null) {
                    val map = pixels.value
                    val c = map[point.x.toInt().coerceIn(0, bitmap.width - 1), point.y.toInt().coerceIn(0, bitmap.height - 1)]
                    if (c.alpha > 0.01f) onPickColor(colorArgb(c.red, c.green, c.blue))
                }
            })
        }
    if (onView != null) {
        modifier = modifier.pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, rotation ->
                onView(currentView.transformed(pan, zoom, Math.toRadians(rotation.toDouble()).toFloat()))
            }
        }
    }
    Box(modifier.testTag(tag)) {
        Image(
            bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = view.zoom
                scaleY = view.zoom
                translationX = view.pan.x
                translationY = view.pan.y
                rotationZ = Math.toDegrees(view.rotation.toDouble()).toFloat()
            },
        )
    }
}

private fun colorArgb(r: Float, g: Float, b: Float): Int =
    (0xFF shl 24) or ((r * 255f).roundToInt() shl 16) or ((g * 255f).roundToInt() shl 8) or (b * 255f).roundToInt()

fun modeLabel(m: ReferenceMode): Int = when (m) {
    ReferenceMode.Canvas -> R.string.reference_mode_canvas
    ReferenceMode.Image -> R.string.reference_mode_image
    ReferenceMode.Face -> R.string.reference_mode_face
}

/**
 * Frontkamera im Referenzfenster (Spec 08 §5: lokal, keine Aufnahme). Ohne Berechtigung ein Knopf, der sie anfragt.
 * Gespiegelt wie ein Spiegel.
 */
@Composable
fun FaceCamera(hasPermission: Boolean, onRequestPermission: () -> Unit) {
    if (!hasPermission) {
        Box(Modifier.fillMaxSize()) {
            OutlinedButton(onClick = onRequestPermission, modifier = Modifier.align(Alignment.Center).testTag("reference-camera-permission")) {
                Text(stringResource(R.string.reference_camera_permission))
            }
        }
        return
    }
    AndroidView(
        factory = { context -> TextureView(context).also { FrontCameraPreview(context, it).attach() } },
        onRelease = { (it.tag as? FrontCameraPreview)?.close() },
        modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = -1f }.testTag("reference-face"),
    )
}

/** Minimale Camera2-Vorschau der Frontkamera auf eine TextureView. */
private class FrontCameraPreview(private val context: Context, private val view: TextureView) {
    private val thread = HandlerThread("Referenzkamera").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var closed = false

    fun attach() {
        view.tag = this
        if (view.isAvailable) {
            open()
        } else {
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = open()
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = transform()
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    close()
                    return true
                }
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            }
        }
    }

    private var previewW = 1280
    private var previewH = 720
    private var sensorDegrees = 0
    private var front = true

    @SuppressLint("MissingPermission")  // geprüft vom Aufrufer (FaceCamera)
    private fun open() {
        val manager = context.getSystemService(CameraManager::class.java) ?: return
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        } ?: manager.cameraIdList.firstOrNull() ?: return
        val characteristics = manager.getCameraCharacteristics(id)
        sensorDegrees = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        front = characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        sizes.filter { it.width <= 1920 && it.height <= 1080 }.maxByOrNull { it.width * it.height }?.let {
            previewW = it.width
            previewH = it.height
        }
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) {
                        camera.close()
                        return
                    }
                    device = camera
                    startSession(camera)
                }
                override fun onDisconnected(camera: CameraDevice) = camera.close()
                override fun onError(camera: CameraDevice, error: Int) = camera.close()
            }, handler)
        } catch (e: Exception) {
            // Kamera belegt oder nicht verfügbar: Fenster bleibt leer.
        }
    }

    private fun startSession(camera: CameraDevice) {
        val texture = view.surfaceTexture ?: return
        texture.setDefaultBufferSize(previewW, previewH)
        val surface = Surface(texture)
        view.post { transform() }
        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            listOf(OutputConfiguration(surface)),
            { handler.post(it) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (closed) return
                    session = s
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }.build()
                    try {
                        s.setRepeatingRequest(request, null, handler)
                    } catch (e: Exception) {
                        // Sitzung schon beendet
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) = Unit
            },
        )
        try {
            camera.createCaptureSession(config)
        } catch (e: Exception) {
            // Kamera inzwischen geschlossen
        }
    }

    /** Vorschau an die Anzeige drehen und ohne Verzerrung einpassen (Bildschirmdrehung und Sensorlage). */
    private fun transform() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return
        @Suppress("DEPRECATION")
        val display = view.display?.rotation ?: Surface.ROTATION_0
        val displayDegrees = display * 90
        // Sensorlage = Drehung im Uhrzeigersinn bis aufrecht (in der natürlichen Lage); Frontkamera gegenläufig zur Anzeige.
        val rotation = (if (front) (sensorDegrees + displayDegrees) % 360 else (sensorDegrees - displayDegrees + 360) % 360).toFloat()
        val swapped = rotation % 180f != 0f
        // Gedrehtes Kamerabild: Seiten vertauscht, wenn um 90° bzw. 270° gedreht.
        val contentW = if (swapped) previewH.toFloat() else previewW.toFloat()
        val contentH = if (swapped) previewW.toFloat() else previewH.toFloat()
        val fit = minOf(w / contentW, h / contentH)
        val cx = w / 2f
        val cy = h / 2f
        val matrix = Matrix()
        // TextureView streckt den Puffer auf die View: erst zurück auf Pufferformat, dann drehen, dann einpassen.
        matrix.setScale(previewW / w, previewH / h, cx, cy)
        matrix.postRotate(rotation, cx, cy)
        matrix.postScale(fit, fit, cx, cy)
        view.setTransform(matrix)
    }

    fun close() {
        if (closed) return
        closed = true
        session?.close()
        device?.close()
        thread.quitSafely()
    }
}
