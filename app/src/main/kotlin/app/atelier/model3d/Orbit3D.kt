package app.atelier.model3d

import app.atelier.core.document.Camera3D
import kotlin.math.PI

/**
 * Kamera der 3D-Ansicht aus Gesten (Spec 08 §8): ein Finger dreht um das Modell, zwei Finger verschieben und zoomen.
 * Werte in Bildschirmpixeln; [height] ist die Höhe der Ansicht.
 */
object Orbit3D {
    /** Eine Wischbewegung über die ganze Höhe dreht um 180°. */
    private const val RADIANS_PER_HEIGHT = PI.toFloat()

    fun orbit(camera: Camera3D, dx: Float, dy: Float, height: Float): Camera3D {
        val h = height.coerceAtLeast(1f)
        val yaw = wrap(camera.yaw - dx / h * RADIANS_PER_HEIGHT)
        val pitch = (camera.pitch + dy / h * RADIANS_PER_HEIGHT).coerceIn(-Camera3D.MAX_PITCH, Camera3D.MAX_PITCH)
        return camera.copy(yaw = yaw, pitch = pitch)
    }

    /**
     * Verschieben um ([panX], [panY]) Pixel und Zoomen um [scale]. Bei Zoom 1 entspricht die halbe Höhe etwa einem
     * Modellradius; die Verschiebung folgt so ungefähr dem Finger.
     */
    fun transform(camera: Camera3D, panX: Float, panY: Float, scale: Float, height: Float): Camera3D {
        val h = height.coerceAtLeast(1f)
        val zoom = (camera.zoom * scale).coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)
        val perPixel = 2.2f / h / zoom
        return camera.copy(
            zoom = zoom,
            panX = (camera.panX - panX * perPixel).coerceIn(-5f, 5f),
            panY = (camera.panY + panY * perPixel).coerceIn(-5f, 5f),
        )
    }

    /** Eingepasst: Modell mittig in voller Größe, Blickrichtung bleibt. */
    fun fit(camera: Camera3D): Camera3D = camera.copy(zoom = 1f, panX = 0f, panY = 0f)

    private fun wrap(a: Float): Float {
        val twoPi = (2 * PI).toFloat()
        var v = a % twoPi
        if (v > PI) v -= twoPi
        if (v < -PI) v += twoPi
        return v
    }
}
