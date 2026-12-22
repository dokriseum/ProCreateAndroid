package app.atelier.crop

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Zuschneiden & Größe ändern (Spec 06 §4) für eine Leinwand [canvasWidth] × [canvasHeight]: Ausschnitt [x], [y],
 * [width], [height] in alten Leinwandpixeln (darf über die Leinwand hinausgehen = erweitern), um seine Mitte gedreht um
 * [angle] (Bogenmaß). Mit [resample] („Leinwand neu berechnen") bleibt der Ausschnitt die ganze Leinwand und ihr Inhalt
 * wird auf [outputWidth] × [outputHeight] skaliert; sonst ist die neue Größe die des Ausschnitts.
 */
data class CropModel(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = canvasWidth.toFloat(),
    val height: Float = canvasHeight.toFloat(),
    val angle: Float = 0f,
    val resample: Boolean = false,
    val outputWidth: Int = canvasWidth,
    val outputHeight: Int = canvasHeight,
) {
    val center: Offset get() = Offset(x + width / 2f, y + height / 2f)

    /** Größe der neuen Leinwand. */
    val newWidth: Int get() = if (resample) outputWidth else width.roundToInt().coerceIn(1, MAX_SIDE)
    val newHeight: Int get() = if (resample) outputHeight else height.roundToInt().coerceIn(1, MAX_SIDE)

    /** Unverändert gegenüber der Leinwand? */
    val isIdentity: Boolean
        get() = newWidth == canvasWidth && newHeight == canvasHeight && abs(angle) < 1e-6f &&
            (resample || (abs(x) < 0.5f && abs(y) < 0.5f))

    /** Ecken des Ausschnitts in alten Leinwandpixeln (oben links, oben rechts, unten rechts, unten links). */
    val corners: List<Offset>
        get() {
            val c = center
            val cs = cos(angle)
            val sn = sin(angle)
            return listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (sx, sy) ->
                val dx = sx * width / 2f
                val dy = sy * height / 2f
                Offset(c.x + cs * dx - sn * dy, c.y + sn * dx + cs * dy)
            }
        }

    /**
     * Abbildung neuer auf alte Leinwandpunkte {a, b, c, d, tx, ty} (x' = a·x + c·y + tx, y' = b·x + d·y + ty) für das
     * Umrechnen der Tiles.
     */
    fun toOld(): FloatArray {
        val sx = width / newWidth
        val sy = height / newHeight
        val cs = cos(angle)
        val sn = sin(angle)
        val a = cs * sx
        val b = sn * sx
        val c = -sn * sy
        val d = cs * sy
        val ncx = newWidth / 2f
        val ncy = newHeight / 2f
        val center = center
        return floatArrayOf(a, b, c, d, center.x - (a * ncx + c * ncy), center.y - (b * ncx + d * ncy))
    }

    /** Neu berechnen an/aus: an = ganze Leinwand, Ausgabe zunächst in der bisherigen Größe. */
    fun withResample(on: Boolean): CropModel = if (on) {
        copy(resample = true, x = 0f, y = 0f, width = canvasWidth.toFloat(), height = canvasHeight.toFloat(), angle = 0f,
            outputWidth = newWidth, outputHeight = newHeight)
    } else {
        copy(resample = false)
    }

    /** Größe aus der Zahleneingabe (Pixel): beim Neuberechnen die Ausgabe, sonst der Ausschnitt ab oben links. */
    fun withSize(w: Int, h: Int): CropModel {
        val nw = w.coerceIn(1, MAX_SIDE)
        val nh = h.coerceIn(1, MAX_SIDE)
        return if (resample) copy(outputWidth = nw, outputHeight = nh) else copy(width = nw.toFloat(), height = nh.toFloat())
    }

    fun rotated(to: Float): CropModel = if (resample) this else copy(angle = to)

    fun moved(dx: Float, dy: Float): CropModel = if (resample) this else copy(x = x + dx, y = y + dy)

    /**
     * Griff ziehen (Ecken 0–3, Seiten 4–7: oben, rechts, unten, links) auf den Leinwandpunkt [to]; die gegenüberliegende
     * Ecke bzw. Seite bleibt. Mit [snapTolerance] > 0 rasten Kanten an den Leinwandrändern ein (nur ungedreht).
     */
    fun withHandle(handle: Int, to: Offset, snapTolerance: Float = 0f): CropModel {
        if (resample) return this
        // In den ungedrehten Rahmen um die Mitte.
        val c = center
        val cs = cos(-angle)
        val sn = sin(-angle)
        val d = to - c
        val lx = cs * d.x - sn * d.y
        val ly = sn * d.x + cs * d.y
        var left = -width / 2f
        var right = width / 2f
        var top = -height / 2f
        var bottom = height / 2f
        val moveLeft = handle == 0 || handle == 3 || handle == 7
        val moveRight = handle == 1 || handle == 2 || handle == 5
        val moveTop = handle == 0 || handle == 1 || handle == 4
        val moveBottom = handle == 2 || handle == 3 || handle == 6
        if (moveLeft) left = minOf(lx, right - MIN_SIZE)
        if (moveRight) right = maxOf(lx, left + MIN_SIZE)
        if (moveTop) top = minOf(ly, bottom - MIN_SIZE)
        if (moveBottom) bottom = maxOf(ly, top + MIN_SIZE)
        // Zurück: die neue Mitte liegt (gedreht) verschoben.
        val mx = (left + right) / 2f
        val my = (top + bottom) / 2f
        val cb = cos(angle)
        val sb = sin(angle)
        val newCenter = Offset(c.x + cb * mx - sb * my, c.y + sb * mx + cb * my)
        val w = right - left
        val h = bottom - top
        var next = copy(x = newCenter.x - w / 2f, y = newCenter.y - h / 2f, width = w, height = h)
        if (snapTolerance > 0f && abs(angle) < 1e-6f) next = next.snappedEdges(snapTolerance, moveLeft, moveRight, moveTop, moveBottom)
        return next
    }

    private fun snappedEdges(tolerance: Float, l: Boolean, r: Boolean, t: Boolean, b: Boolean): CropModel {
        fun snap(v: Float, targets: List<Float>) = targets.firstOrNull { abs(it - v) <= tolerance } ?: v
        val xs = listOf(0f, canvasWidth.toFloat())
        val ys = listOf(0f, canvasHeight.toFloat())
        var left = x
        var right = x + width
        var top = y
        var bottom = y + height
        if (l) left = snap(left, xs)
        if (r) right = snap(right, xs)
        if (t) top = snap(top, ys)
        if (b) bottom = snap(bottom, ys)
        return copy(x = left, y = top, width = right - left, height = bottom - top)
    }

    /** Liegt der Leinwandpunkt im Ausschnitt? */
    fun contains(p: Offset): Boolean {
        val d = p - center
        val cs = cos(-angle)
        val sn = sin(-angle)
        val lx = cs * d.x - sn * d.y
        val ly = sn * d.x + cs * d.y
        return abs(lx) <= width / 2f && abs(ly) <= height / 2f
    }

    companion object {
        /** Seitenlänge wie beim Anlegen (Spec 01 §2). */
        const val MAX_SIDE = 4096
        const val MIN_SIZE = 1f
    }
}

/**
 * Ebenen-Limit (Spec 01 §6): wie viele Ebenen eine Leinwand dieser Größe im Speicherbudget hat.
 * maxLayers = ⌊(Budget − Grundbedarf) / (Breite · Höhe · Bytes je Pixel · 1,1)⌋, Budget = min(0,45 · Gerätespeicher,
 * 0,8 · largeMemoryClass); Bytes je Pixel 4 (RGBA8) oder 8 (16-Bit-Leinwand, RGBA16F).
 */
fun maxLayers(width: Int, height: Int, totalRamBytes: Long, largeMemoryClassMb: Int, bytesPerPixel: Int = 4): Int {
    val budget = minOf(0.45 * totalRamBytes, 0.8 * largeMemoryClassMb * 1024.0 * 1024.0)
    val perLayer = width.toDouble() * height * bytesPerPixel * 1.1
    return max(0, floor((budget - BASE_OVERHEAD_BYTES) / perLayer).toInt())
}

/** Grundbedarf der App ohne Ebenen (Caches, Strich-Puffer, Oberfläche). */
const val BASE_OVERHEAD_BYTES = 160.0 * 1024 * 1024
