package app.atelier.model3d

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Environment3D
import app.atelier.core.document.Light3D
import app.atelier.core.document.Scene3DSettings
import app.atelier.spokenAs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lichtstudio (Spec 08 §8): bis zu vier Lichter mit Farbton, Sättigung, Intensität und Richtung (auch durch Ziehen
 * auf der Kugel), Umgebungen, Umgebung zeigen und Belichtung 0–500 %. Jede Änderung gilt sofort.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LightStudioPanel(
    scene: Scene3DSettings,
    onChange: (Scene3DSettings) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val index = selected.coerceIn(0, (scene.lights.size - 1).coerceAtLeast(0))
    val light = scene.lights.getOrNull(index)
    fun setLight(l: Light3D) = onChange(scene.copy(lights = scene.lights.toMutableList().also { it[index] = l }))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        shadowElevation = 6.dp,
        modifier = modifier.width(400.dp).testTag("light-studio"),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.light_studio), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.light_lights), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                scene.lights.forEachIndexed { i, _ ->
                    FilterChip(
                        selected = i == index,
                        onClick = { selected = i },
                        label = { Text(stringResource(R.string.light_name, i + 1)) },
                        modifier = Modifier.testTag("light-$i"),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val full = scene.lights.size >= Scene3DSettings.MAX_LIGHTS
                OutlinedButton(
                    onClick = {
                        onChange(scene.copy(lights = scene.lights + Light3D()))
                        selected = scene.lights.size
                    },
                    enabled = !full,
                    modifier = Modifier.testTag("light-add"),
                ) { Text(stringResource(R.string.light_add)) }
                OutlinedButton(
                    onClick = {
                        light?.let {
                            onChange(scene.copy(lights = scene.lights + it.copy(azimuth = it.azimuth + 45f)))
                            selected = scene.lights.size
                        }
                    },
                    enabled = !full && light != null,
                    modifier = Modifier.testTag("light-duplicate"),
                ) { Text(stringResource(R.string.light_duplicate)) }
                OutlinedButton(
                    onClick = {
                        onChange(scene.copy(lights = scene.lights.filterIndexed { i, _ -> i != index }))
                        selected = (index - 1).coerceAtLeast(0)
                    },
                    enabled = light != null,
                    modifier = Modifier.testTag("light-delete"),
                ) { Text(stringResource(R.string.light_delete)) }
            }
            if (light != null) {
                LightSphere(scene.lights, index, onMove = { az, el -> setLight(light.copy(azimuth = az, elevation = el)) })
                val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(light.color or 0xFF000000.toInt(), it) }
                fun withColor(h: Float, s: Float) = light.copy(color = android.graphics.Color.HSVToColor(floatArrayOf(h, s, 1f)) and 0xFFFFFF)
                LabeledSlider(
                    stringResource(R.string.light_hue, hsv[0].roundToInt()), "light-hue", hsv[0], 0f..360f,
                ) { setLight(withColor(it, hsv[1])) }
                LabeledSlider(
                    stringResource(R.string.light_saturation, (hsv[1] * 100).roundToInt()), "light-saturation", hsv[1], 0f..1f,
                ) { setLight(withColor(hsv[0], it)) }
                LabeledSlider(
                    stringResource(R.string.light_intensity, (light.intensity * 100).roundToInt()), "light-intensity",
                    light.intensity, 0f..Light3D.MAX_INTENSITY,
                ) { setLight(light.copy(intensity = it)) }
                LabeledSlider(
                    stringResource(R.string.light_azimuth, light.azimuth.roundToInt()), "light-azimuth",
                    normalize(light.azimuth), -180f..180f,
                ) { setLight(light.copy(azimuth = it)) }
                LabeledSlider(
                    stringResource(R.string.light_elevation, light.elevation.roundToInt()), "light-elevation",
                    light.elevation, -90f..90f,
                ) { setLight(light.copy(elevation = it)) }
            }
            Text(stringResource(R.string.light_environment), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Environment3D.entries.forEach { env ->
                    FilterChip(
                        selected = scene.environment == env,
                        onClick = { onChange(scene.copy(environment = env)) },
                        label = { Text(stringResource(environmentLabel(env))) },
                        modifier = Modifier.testTag("environment-${env.name}"),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.light_show_environment),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = scene.showEnvironment,
                    onCheckedChange = { onChange(scene.copy(showEnvironment = it)) },
                    modifier = Modifier.spokenAs(stringResource(R.string.light_show_environment)).testTag("light-show-environment"),
                )
            }
            LabeledSlider(
                stringResource(R.string.light_exposure, (scene.exposure * 100).roundToInt()), "light-exposure",
                scene.exposure, 0f..Scene3DSettings.MAX_EXPOSURE,
            ) { onChange(scene.copy(exposure = it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onChange(scene.copy(lights = Scene3DSettings.DEFAULT_LIGHTS, environment = Environment3D.Studio, exposure = 1f)) },
                    modifier = Modifier.testTag("light-reset"),
                ) { Text(stringResource(R.string.light_reset)) }
                Button(onClick = onDone, modifier = Modifier.testTag("light-studio-done")) { Text(stringResource(R.string.light_done)) }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String, tag: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit,
) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = value.coerceIn(range),
        onValueChange = onChange,
        valueRange = range,
        modifier = Modifier.spokenAs(label).testTag(tag),
    )
}

/**
 * Lichter auf der Vorderseite einer Kugel (von der Kamera aus gesehen): Ziehen oder Tippen setzt die Richtung des
 * gewählten Lichts. Rückseitige Lichter erscheinen hohl am Rand.
 */
@Composable
private fun LightSphere(lights: List<Light3D>, selected: Int, onMove: (azimuth: Float, elevation: Float) -> Unit) {
    val move by rememberUpdatedState(onMove)
    val description = stringResource(R.string.light_sphere)
    val ring = MaterialTheme.colorScheme.outline
    val accent = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = Modifier
            .size(150.dp)
            .semantics { contentDescription = description }
            .testTag("light-sphere")
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { p -> sphereDirection(p, size.width).let { move(it.first, it.second) } }) { change, _ ->
                    sphereDirection(change.position, size.width).let { move(it.first, it.second) }
                }
            }
            .pointerInput(Unit) { detectTapGestures { p -> sphereDirection(p, size.width).let { move(it.first, it.second) } } },
    ) {
        val r = size.width / 2f
        drawCircle(Color(0xFF3A3A3E), radius = r)
        drawCircle(ring, radius = r, style = Stroke(width = 2f))
        lights.forEachIndexed { i, l ->
            val az = Math.toRadians(l.azimuth.toDouble())
            val el = Math.toRadians(l.elevation.toDouble())
            val x = (cos(el) * sin(az)).toFloat()
            val y = sin(el).toFloat()
            val front = cos(el) * cos(az) >= 0
            val c = Offset(r + x * r, r - y * r)
            val color = Color(0xFF000000.toInt() or l.color)
            if (front) drawCircle(color, radius = if (i == selected) 11f else 8f, center = c)
            else drawCircle(color, radius = 8f, center = c, style = Stroke(width = 3f))
            if (i == selected) drawCircle(accent, radius = 14f, center = c, style = Stroke(width = 3f))
        }
    }
}

/** Punkt auf der Kugelansicht (Breite [width] px) → Azimut und Höhe in Grad, Vorderseite. */
internal fun sphereDirection(p: Offset, width: Int): Pair<Float, Float> {
    val r = width / 2f
    var x = (p.x - r) / r
    var y = (r - p.y) / r
    val l = sqrt(x * x + y * y)
    if (l > 1f) {
        x /= l
        y /= l
    }
    val z = sqrt((1f - x * x - y * y).coerceAtLeast(0f))
    return Math.toDegrees(atan2(x, z).toDouble()).toFloat() to Math.toDegrees(asin(y.coerceIn(-1f, 1f)).toDouble()).toFloat()
}

private fun normalize(degrees: Float): Float {
    var d = degrees % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
}

private fun environmentLabel(env: Environment3D) = when (env) {
    Environment3D.Studio -> R.string.environment_studio
    Environment3D.Daylight -> R.string.environment_daylight
    Environment3D.Sunset -> R.string.environment_sunset
    Environment3D.Night -> R.string.environment_night
    Environment3D.Neutral -> R.string.environment_neutral
}
