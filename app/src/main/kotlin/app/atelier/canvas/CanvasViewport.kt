package app.atelier.canvas

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ansicht der Leinwand (Spec 02 §2): Leinwandpunkt (0, 0) liegt bei ([originX], [originY]) in Oberflächenpixeln,
 * gedreht um [rotation] (Bogenmaß, im Uhrzeigersinn), [scale] Oberflächenpixel pro Leinwandpixel. Entspricht
 * `ViewTransform` im Native-Kern. [fitted] = eingepasst; dann rechnet der Kern selbst und folgt Größenänderungen.
 */
data class CanvasViewport(
    val scale: Float,
    val rotation: Float = 0f,
    val originX: Float = 0f,
    val originY: Float = 0f,
    val fitted: Boolean = false,
    /** Waagerecht gespiegelt gezeigt (Spec 13 §2.2): erst gespiegelt, dann gedreht. Die Leinwand bleibt, wie sie ist. */
    val mirrored: Boolean = false,
) {
    /** Zoom in Prozent (100 = ein Leinwandpixel pro Bildschirmpixel). */
    val zoomPercent: Int get() = (scale * 100).roundToInt()

    /** Drehung in Grad, 0 bis 359. */
    val degrees: Int get() = Math.floorMod((rotation * 180 / PI).roundToInt(), 360)

    /**
     * Ein Schritt einer Zwei-Finger-Geste: um ([focusX], [focusY]) zoomen (begrenzt auf [MIN_ZOOM]–[MAX_ZOOM])
     * und drehen, dann verschieben.
     */
    fun transformed(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float): CanvasViewport {
        val newScale = (this.scale * scale).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val factor = newScale / this.scale
        val (x, y) = rotateAround(originX, originY, focusX, focusY, rotation, factor)
        return CanvasViewport(newScale, this.rotation + rotation, x + panX, y + panY, mirrored = mirrored)
    }

    /** Was auf dem Bildschirm zu sehen ist, an der Senkrechten durch [centerX] gespiegelt. */
    fun flipped(centerX: Float): CanvasViewport =
        copy(rotation = if (rotation == 0f) 0f else -rotation, originX = 2 * centerX - originX, fitted = false, mirrored = !mirrored)

    /** „Aufrecht": Drehung um den Punkt ([pivotX], [pivotY]) zurücknehmen, Zoom und Spiegelung bleiben. */
    fun upright(pivotX: Float, pivotY: Float): CanvasViewport {
        val (x, y) = rotateAround(originX, originY, pivotX, pivotY, -rotation, 1f)
        return copy(rotation = 0f, originX = x, originY = y)
    }

    /** Rastet auf 0/90/180/270° ein, wenn die Drehung höchstens [SNAP_DEGREES] davon abweicht (Drehpunkt pivot). */
    fun snapped(pivotX: Float, pivotY: Float): CanvasViewport {
        val quarter = (PI / 2).toFloat()
        val target = (rotation / quarter).roundToInt() * quarter
        val delta = target - rotation
        if (abs(delta) > SNAP_DEGREES * PI.toFloat() / 180f || delta == 0f) return this
        val (x, y) = rotateAround(originX, originY, pivotX, pivotY, delta, 1f)
        return copy(rotation = target, originX = x, originY = y)
    }

    /** Leinwandpunkt auf dem Bildschirm (für Tests und die Anzeige). */
    fun screenX(canvasX: Float, canvasY: Float) = originX + scale * (cos(rotation) * side * canvasX - sin(rotation) * canvasY)
    fun screenY(canvasX: Float, canvasY: Float) = originY + scale * (sin(rotation) * side * canvasX + cos(rotation) * canvasY)

    /** Leinwandpunkt unter einem Bildschirmpunkt. */
    fun canvasX(screenX: Float, screenY: Float) =
        side * (cos(rotation) * (screenX - originX) + sin(rotation) * (screenY - originY)) / scale
    fun canvasY(screenX: Float, screenY: Float) = (cos(rotation) * (screenY - originY) - sin(rotation) * (screenX - originX)) / scale

    private val side: Float get() = if (mirrored) -1f else 1f

    companion object {
        /** Spec 02 §2: 1 %–3200 %. */
        const val MIN_ZOOM = 0.01f
        const val MAX_ZOOM = 32f
        const val SNAP_DEGREES = 5f

        /** Mindestabstand zum Rand beim Einpassen; wie `Renderer::kCanvasMargin`. */
        const val FIT_MARGIN = 24f

        /**
         * Eingepasst und zentriert, wie der Native-Kern es ohne Ansicht zeigt. Mit Rändern ([left], [top], [right],
         * [bottom] in Oberflächenpixeln) liegt die Leinwand im verbleibenden Bereich, etwa zwischen den Leisten
         * (Erweiterte Einstellungen „Leinwand innerhalb der Oberfläche einpassen").
         */
        fun fit(
            surfaceWidth: Int,
            surfaceHeight: Int,
            canvasWidth: Int,
            canvasHeight: Int,
            left: Float = 0f,
            top: Float = 0f,
            right: Float = 0f,
            bottom: Float = 0f,
            mirrored: Boolean = false,
        ): CanvasViewport {
            val areaW = surfaceWidth - left - right
            val areaH = surfaceHeight - top - bottom
            val availableW = maxOf(1f, areaW - 2 * FIT_MARGIN)
            val availableH = maxOf(1f, areaH - 2 * FIT_MARGIN)
            val scale = minOf(availableW / canvasWidth, availableH / canvasHeight)
            return CanvasViewport(
                scale = scale,
                originX = left + (areaW + (if (mirrored) 1 else -1) * canvasWidth * scale) / 2,
                originY = top + (areaH - canvasHeight * scale) / 2,
                fitted = true,
                mirrored = mirrored,
            )
        }

        private fun rotateAround(x: Float, y: Float, px: Float, py: Float, angle: Float, factor: Float): Pair<Float, Float> {
            val dx = (x - px) * factor
            val dy = (y - py) * factor
            val c = cos(angle)
            val s = sin(angle)
            return (px + c * dx - s * dy) to (py + s * dx + c * dy)
        }
    }
}
