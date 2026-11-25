package app.atelier.transform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Hilfslinie beim Einrasten (Spec 06 §2.2): senkrecht bei x bzw. waagerecht bei y, Leinwandkoordinaten. */
data class SnapGuide(val vertical: Boolean, val position: Float)

/** Abbildung zwischen Bildschirm (Oberfläche) und Leinwand. */
interface CanvasMapping {
    fun toCanvas(screen: Offset): Offset
    fun toScreen(canvas: Offset): Offset

    /** Bildschirmpixel pro Leinwandpixel. */
    val scale: Float
}

/**
 * Gesten beim Transformieren (Spec 06 §2.3), unabhängig von Android-Ereignissen; Punkte in Bildschirmkoordinaten.
 * - Griffe ziehen (Ecken, Seiten, grüner Drehgriff; beim Verkrümmen die Netzpunkte),
 * - ein Finger im oder neben dem Rahmen ziehen = verschieben, Tippen daneben = 1 Pixel in diese Richtung,
 * - zwei Finger = skalieren und drehen (in Freiform gleichmäßig aus der Mitte).
 * Mit [snapping] rastet Verschieben an Leinwandmitte und -rändern ein (Abstand [snapDistance] Bildschirmpixel),
 * mit [magnetic] Drehen in 15°-Schritten und Verschieben auf Achsen in 15°-Schritten.
 */
class TransformTool(
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val onChange: (TransformModel) -> Unit,
    private val slop: Float = 12f,
    private val handleRadius: Float = 36f,
    private val rotateHandleOffset: Float = 56f,
) {
    var model by mutableStateOf<TransformModel?>(null)
        private set
    var mode by mutableStateOf(TransformMode.Freeform)
        private set
    var snapping by mutableStateOf(false)
    var magnetic by mutableStateOf(false)

    /** Einrast-Abstand in Bildschirmpixeln (1–50). */
    var snapDistance by mutableFloatStateOf(10f)
    var guides by mutableStateOf<List<SnapGuide>>(emptyList())
        private set

    private var start: TransformModel? = null
    private var grab: Grab = Grab.None
    private var downScreen = Offset.Zero
    private var dragged = false
    private var pinchStart: Pair<Offset, Offset>? = null

    private sealed interface Grab {
        data object None : Grab
        data object Move : Grab
        data object Outside : Grab
        data object Rotate : Grab
        data class Handle(val index: Int) : Grab
        data class WarpPoint(val index: Int) : Grab
    }

    fun begin(initial: TransformModel) {
        model = initial
        mode = TransformMode.Freeform
        guides = emptyList()
    }

    fun end() {
        model = null
        guides = emptyList()
        grab = Grab.None
        pinchStart = null
    }

    fun selectMode(next: TransformMode) {
        mode = next
        val m = model ?: return
        if (next == TransformMode.Warp) set(m.withWarpGrid())
    }

    /** Werkzeugleiste: Abbildung des ganzen Modells. */
    fun apply(change: (TransformModel) -> TransformModel) {
        val m = model ?: return
        set(change(m))
    }

    /** Ort des grünen Drehgriffs auf dem Bildschirm: über der Mitte der oberen Seite. */
    fun rotateHandle(mapping: CanvasMapping): Offset? {
        val m = model ?: return null
        val top = mapping.toScreen(m.edgeMids[0])
        val c = mapping.toScreen(m.center)
        val dir = top - c
        val len = dir.getDistance()
        return if (len < 1e-3f) top else top + dir / len * rotateHandleOffset
    }

    fun onDown(screen: Offset, mapping: CanvasMapping) {
        val m = model ?: return
        start = m
        downScreen = screen
        dragged = false
        pinchStart = null
        grab = hit(screen, m, mapping)
    }

    fun onMove(screen: Offset, mapping: CanvasMapping) {
        val s = start ?: return
        if (pinchStart != null) return
        if (!dragged && (screen - downScreen).getDistance() > slop) dragged = true
        if (!dragged) return
        val from = mapping.toCanvas(downScreen)
        val to = mapping.toCanvas(screen)
        when (val g = grab) {
            Grab.Move, Grab.Outside -> {
                var d = to - from
                if (magnetic) d = snapDirection(d)
                var next = s.translated(d.x, d.y)
                if (snapping) next = snapped(next, mapping)
                set(next)
            }
            Grab.Rotate -> {
                val c = s.center
                var angle = angleOf(to - c) - angleOf(from - c)
                if (magnetic) angle = snapAngle(angle)
                set(s.rotated(angle, c))
            }
            is Grab.Handle -> set(s.withHandle(g.index, to, mode))
            is Grab.WarpPoint -> set(s.withWarpPoint(g.index, s.warp!![g.index] + (to - from)))
            Grab.None -> Unit
        }
    }

    /** Zwei Finger: skalieren und drehen um ihren Mittelpunkt, verschieben mit ihm. */
    fun onPinch(a: Offset, b: Offset, mapping: CanvasMapping) {
        val first = pinchStart ?: run {
            pinchStart = a to b
            start = model  // zwei Finger beginnen vom aktuellen Stand
            return
        }
        val s = start ?: return
        val a0 = mapping.toCanvas(first.first)
        val b0 = mapping.toCanvas(first.second)
        val a1 = mapping.toCanvas(a)
        val b1 = mapping.toCanvas(b)
        val d0 = (b0 - a0).getDistance()
        if (d0 < 1e-3f) return
        val factor = (b1 - a1).getDistance() / d0
        var angle = angleOf(b1 - a1) - angleOf(b0 - a0)
        if (magnetic) angle = snapAngle(angle)
        val mid0 = (a0 + b0) / 2f
        val mid1 = (a1 + b1) / 2f
        dragged = true
        set(s.scaled(factor, mid0).rotated(angle, mid0).translated(mid1.x - mid0.x, mid1.y - mid0.y))
    }

    fun onUp(screen: Offset, mapping: CanvasMapping) {
        val m = model
        if (m != null && !dragged && grab == Grab.Outside) {
            // Antippen neben dem Rahmen: 1 Leinwandpixel in Richtung des Tippens („Nudge").
            val d = mapping.toCanvas(screen) - m.center
            set(if (abs(d.x) >= abs(d.y)) m.translated(if (d.x > 0) 1f else -1f, 0f) else m.translated(0f, if (d.y > 0) 1f else -1f))
        }
        start = null
        grab = Grab.None
        pinchStart = null
        guides = emptyList()
    }

    private fun set(next: TransformModel) {
        model = next
        onChange(next)
    }

    private fun hit(screen: Offset, m: TransformModel, mapping: CanvasMapping): Grab {
        fun near(p: Offset) = (mapping.toScreen(p) - screen).getDistance() <= handleRadius
        if (mode == TransformMode.Warp && m.warp != null) {
            val index = m.warp.indices.minByOrNull { (mapping.toScreen(m.warp[it]) - screen).getDistance() }
            if (index != null && near(m.warp[index])) return Grab.WarpPoint(index)
        } else {
            rotateHandle(mapping)?.let { if ((it - screen).getDistance() <= handleRadius) return Grab.Rotate }
            for (i in 0 until 4) if (near(m.corners[i])) return Grab.Handle(i)
            for (i in 0 until 4) if (near(m.edgeMids[i])) return Grab.Handle(4 + i)
        }
        return if (inside(mapping.toCanvas(screen), m)) Grab.Move else Grab.Outside
    }

    /** Einrasten: Mitte an der Leinwandmitte, Ränder des Rahmens an den Leinwandrändern. */
    private fun snapped(next: TransformModel, mapping: CanvasMapping): TransformModel {
        val tolerance = snapDistance / mapping.scale
        val points = next.warp ?: next.corners
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val top = points.minOf { it.y }
        val bottom = points.maxOf { it.y }
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        fun best(candidates: List<Pair<Float, Float>>): Pair<Float, Float>? =
            candidates.filter { abs(it.first - it.second) <= tolerance }.minByOrNull { abs(it.first - it.second) }
        val w = canvasWidth.toFloat()
        val h = canvasHeight.toFloat()
        val sx = best(listOf(cx to w / 2f, left to 0f, right to w, left to w / 2f, right to w / 2f))
        val sy = best(listOf(cy to h / 2f, top to 0f, bottom to h, top to h / 2f, bottom to h / 2f))
        val found = mutableListOf<SnapGuide>()
        var dx = 0f
        var dy = 0f
        if (sx != null) {
            dx = sx.second - sx.first
            found += SnapGuide(vertical = true, position = sx.second)
        }
        if (sy != null) {
            dy = sy.second - sy.first
            found += SnapGuide(vertical = false, position = sy.second)
        }
        guides = found
        return if (dx == 0f && dy == 0f) next else next.translated(dx, dy)
    }

    companion object {
        private const val STEP = (PI / 12).toFloat()  // 15°

        fun angleOf(v: Offset) = atan2(v.y, v.x)

        fun snapAngle(angle: Float) = (angle / STEP).roundToInt() * STEP

        /** Verschiebung auf die nächste Richtung in 15°-Schritten legen. */
        fun snapDirection(d: Offset): Offset {
            val length = hypot(d.x, d.y)
            if (length < 1e-3f) return d
            val angle = snapAngle(angleOf(d))
            val along = d.x * cos(angle) + d.y * sin(angle)
            return Offset(cos(angle) * along, sin(angle) * along)
        }

        /** Liegt p im Vierseit des Modells (bzw. in der Hülle des Netzes)? */
        fun inside(p: Offset, m: TransformModel): Boolean {
            val poly = m.warp?.let { w -> listOf(w[0], w[3], w[15], w[12]) } ?: m.corners
            var inside = false
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            }
            return inside
        }
    }
}
