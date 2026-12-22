package app.atelier.engine

import app.atelier.core.document.Camera3D
import app.atelier.core.document.Scene3DSettings

/** Treffer des Strahltests: UV in der Leinwand (0..1) und Teil des Modells. */
data class Pick3D(val u: Float, val v: Float, val part: Int)

/**
 * Was der Kern für die 3D-Ansicht braucht (Spec 08 §8): Lichtstudio und Kamera aus [settings], dazu die Teilwahl
 * mit ihrem Blinken und für Bild-Exporte ein durchsichtiger Hintergrund.
 */
data class Scene3DState(
    val active: Boolean,
    val settings: Scene3DSettings,
    val camera: Camera3D = settings.camera,
    val selectedPart: Int = -1,
    val highlight: Float = 0f,
    val transparent: Boolean = false,
    val fovY: Float = DEFAULT_FOV,
) {
    /** Layout des Kerns (engine_jni.cpp, sceneFromJava). */
    fun toFloats(): FloatArray {
        val out = FloatArray(FLOATS)
        out[0] = if (active) 1f else 0f
        out[1] = camera.yaw
        out[2] = camera.pitch
        out[3] = camera.zoom
        out[4] = camera.panX
        out[5] = camera.panY
        out[6] = fovY
        val lights = settings.lights.take(Scene3DSettings.MAX_LIGHTS)
        out[7] = lights.size.toFloat()
        rgb(settings.environment.sky, out, 8)
        rgb(settings.environment.horizon, out, 11)
        rgb(settings.environment.ground, out, 14)
        out[17] = settings.exposure
        out[18] = if (settings.showEnvironment) 1f else 0f
        out[19] = if (transparent) 1f else 0f
        out[20] = selectedPart.toFloat()
        out[21] = highlight
        lights.forEachIndexed { i, l ->
            val o = 22 + i * 6
            out[o] = Math.toRadians(l.azimuth.toDouble()).toFloat()
            out[o + 1] = Math.toRadians(l.elevation.toDouble()).toFloat()
            rgb(l.color, out, o + 2)
            out[o + 5] = l.intensity
        }
        return out
    }

    companion object {
        const val FLOATS = 22 + 4 * 6
        const val DEFAULT_FOV = 0.7f

        private fun rgb(color: Int, out: FloatArray, at: Int) {
            out[at] = ((color shr 16) and 0xFF) / 255f
            out[at + 1] = ((color shr 8) and 0xFF) / 255f
            out[at + 2] = (color and 0xFF) / 255f
        }
    }
}
