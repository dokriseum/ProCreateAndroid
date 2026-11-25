package app.atelier.transform

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.Interpolation
import app.atelier.core.document.TransformMesh
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Modus der Transformation (Spec 06 §2.1). */
enum class TransformMode { Freeform, Uniform, Distort, Warp }

/** Rechteck in Leinwandpixeln. */
data class CanvasRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val center: Offset get() = Offset(x + width / 2f, y + height / 2f)
}

/**
 * Lage des transformierten Inhalts in Leinwandpixeln (Spec 06 §2): die Ecken des Quellrechtecks [source] liegen bei
 * [corners] (oben links, oben rechts, unten rechts, unten links). Beim Verkrümmen kommt ein 4 × 4-Netz aus
 * Kontrollpunkten [warp] dazu (Bézier-Fläche, zeilenweise). Alle Änderungen sind Abbildungen der Punkte; daraus
 * entsteht das Netz für den Native-Kern ([mesh]), immer bezogen auf das unveränderte Original.
 */
data class TransformModel(
    val source: CanvasRect,
    val corners: List<Offset>,
    val warp: List<Offset>? = null,
) {
    init {
        require(corners.size == 4) { "Vier Ecken" }
        require(warp == null || warp.size == WARP_POINTS * WARP_POINTS) { "Verkrümmen braucht 4 × 4 Punkte" }
    }

    /** Mittelpunkt des Rahmens. */
    val center: Offset get() = corners.reduce { a, b -> a + b } / 4f

    /** Mitten der Seiten: oben, rechts, unten, links. */
    val edgeMids: List<Offset> get() = List(4) { (corners[it] + corners[(it + 1) % 4]) / 2f }

    /** Unverändert gegenüber dem Original? */
    val isIdentity: Boolean get() = warp == null && corners == initial(source).corners

    fun map(f: (Offset) -> Offset): TransformModel = copy(corners = corners.map(f), warp = warp?.map(f))

    fun translated(dx: Float, dy: Float): TransformModel = map { Offset(it.x + dx, it.y + dy) }

    /** Drehen um [pivot] (Bogenmaß, im Uhrzeigersinn auf dem Bildschirm). */
    fun rotated(angle: Float, pivot: Offset = center): TransformModel {
        val c = cos(angle)
        val s = sin(angle)
        return map {
            val d = it - pivot
            Offset(pivot.x + c * d.x - s * d.y, pivot.y + s * d.x + c * d.y)
        }
    }

    /** Gleichmäßig um [pivot] skalieren. */
    fun scaled(factor: Float, pivot: Offset = center): TransformModel = map { pivot + (it - pivot) * factor }

    /**
     * Abbildung im Rahmen: ein Punkt p = anchor + a·U + b·V (U, V = Kanten des Rahmens ab der Ecke oben links) wird zu
     * anchor + (a·[sa])·U + (b·[sb])·V – Skalieren entlang der Rahmenachsen bzw. Spiegeln.
     */
    private fun scaledInFrame(anchor: Offset, sa: Float, sb: Float): TransformModel {
        val u = corners[1] - corners[0]
        val v = corners[3] - corners[0]
        val det = u.x * v.y - u.y * v.x
        if (abs(det) < 1e-6f) return this
        return map {
            val d = it - anchor
            val a = (d.x * v.y - d.y * v.x) / det
            val b = (u.x * d.y - u.y * d.x) / det
            anchor + u * (a * sa) + v * (b * sb)
        }
    }

    fun flippedHorizontally(): TransformModel = scaledInFrame(center, -1f, 1f)

    fun flippedVertically(): TransformModel = scaledInFrame(center, 1f, -1f)

    /**
     * Griff ziehen. Ecken 0–3 und Seiten 4–7 (oben, rechts, unten, links): Freiform skaliert entlang der Achsen mit
     * der gegenüberliegenden Ecke bzw. Seite fest, Gleichmäßig hält das Seitenverhältnis, Verzerren verschiebt die Ecke
     * frei bzw. schert an der Seite. [start] ist das Modell bei Beginn des Ziehens, [handle] der Griff, [to] der neue Ort
     * des Griffs (Leinwand).
     */
    fun withHandle(handle: Int, to: Offset, mode: TransformMode): TransformModel {
        if (mode == TransformMode.Distort) {
            return if (handle < 4) {
                copy(corners = corners.toMutableList().also { it[handle] = to }, warp = null)
            } else {
                val e = handle - 4
                val delta = to - edgeMids[e]
                copy(
                    corners = corners.toMutableList().also {
                        it[e] = it[e] + delta
                        it[(e + 1) % 4] = it[(e + 1) % 4] + delta
                    },
                    warp = null,
                )
            }
        }
        val u = corners[1] - corners[0]
        val v = corners[3] - corners[0]
        val det = u.x * v.y - u.y * v.x
        if (abs(det) < 1e-6f) return this
        // Lage des Griffs und des Ziels in Rahmenkoordinaten (0..1) ab der Ecke oben links.
        fun local(p: Offset): Pair<Float, Float> {
            val d = p - corners[0]
            return (d.x * v.y - d.y * v.x) / det to (u.x * d.y - u.y * d.x) / det
        }
        val handlePos = if (handle < 4) corners[handle] else edgeMids[handle - 4]
        val (ha, hb) = local(handlePos)
        val (ta, tb) = local(to)
        // Fester Punkt: gegenüberliegende Ecke bzw. Seitenmitte.
        val fixedA = 1f - ha
        val fixedB = 1f - hb
        val anchor = corners[0] + u * fixedA + v * fixedB
        var sa = if (abs(ha - fixedA) > 1e-6f) (ta - fixedA) / (ha - fixedA) else 1f
        var sb = if (abs(hb - fixedB) > 1e-6f) (tb - fixedB) / (hb - fixedB) else 1f
        val edge = handle >= 4
        if (mode == TransformMode.Uniform) {
            val s = when {
                edge && (handle == 5 || handle == 7) -> sa
                edge -> sb
                else -> (sa + sb) / 2f
            }
            sa = s
            sb = s
        } else if (edge) {
            if (handle == 5 || handle == 7) sb = 1f else sa = 1f
        }
        return scaledInFrame(anchor, sa, sb)
    }

    /** Verkrümmen beginnen: Netz aus dem Rahmen (gleichmäßig verteilt), falls noch keins da ist. */
    fun withWarpGrid(): TransformModel {
        if (warp != null) return this
        val h = homography()
        return copy(warp = List(WARP_POINTS * WARP_POINTS) { k ->
            val i = k % WARP_POINTS
            val j = k / WARP_POINTS
            h(i / (WARP_POINTS - 1f), j / (WARP_POINTS - 1f))
        })
    }

    fun withWarpPoint(index: Int, to: Offset): TransformModel =
        withWarpGrid().let { m -> m.copy(warp = m.warp!!.toMutableList().also { it[index] = to }) }

    /** So groß wie möglich in die Leinwand einpassen, mittig (Spec 06 §2.2: An Bildschirm anpassen). */
    fun fittedTo(canvasWidth: Int, canvasHeight: Int): TransformModel {
        val points = warp ?: corners
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val top = points.minOf { it.y }
        val bottom = points.maxOf { it.y }
        if (right - left < 1e-3f || bottom - top < 1e-3f) return this
        val s = min(canvasWidth / (right - left), canvasHeight / (bottom - top))
        val from = Offset((left + right) / 2f, (top + bottom) / 2f)
        val to = Offset(canvasWidth / 2f, canvasHeight / 2f)
        return map { to + (it - from) * s }
    }

    /** Projektive Abbildung des Einheitsquadrats auf die Ecken (Verzerren, Spec 06 §2.1: Homographie). */
    fun homography(): (Float, Float) -> Offset {
        val (p0, p1, p2, p3) = corners
        val sx = p0.x - p1.x + p2.x - p3.x
        val sy = p0.y - p1.y + p2.y - p3.y
        val a: Float
        val b: Float
        val d: Float
        val e: Float
        val g: Float
        val h: Float
        if (abs(sx) < 1e-6f && abs(sy) < 1e-6f) {
            a = p1.x - p0.x; b = p3.x - p0.x; d = p1.y - p0.y; e = p3.y - p0.y; g = 0f; h = 0f
        } else {
            val dx1 = p1.x - p2.x
            val dx2 = p3.x - p2.x
            val dy1 = p1.y - p2.y
            val dy2 = p3.y - p2.y
            val den = dx1 * dy2 - dx2 * dy1
            g = if (abs(den) < 1e-9f) 0f else (sx * dy2 - dx2 * sy) / den
            h = if (abs(den) < 1e-9f) 0f else (dx1 * sy - sx * dy1) / den
            a = p1.x - p0.x + g * p1.x
            b = p3.x - p0.x + h * p3.x
            d = p1.y - p0.y + g * p1.y
            e = p3.y - p0.y + h * p3.y
        }
        return { u, v ->
            val w = g * u + h * v + 1f
            Offset((a * u + b * v + p0.x) / w, (d * u + e * v + p0.y) / w)
        }
    }

    /** Netz für den Native-Kern: [divisions] × [divisions] Felder über dem Quellrechteck. */
    fun mesh(interpolation: Interpolation = Interpolation.Bilinear, divisions: Int = MESH_DIVISIONS): TransformMesh {
        val n = divisions + 1
        val points = FloatArray(n * n * 2)
        val grid = warp
        val h = homography()
        for (j in 0 until n) {
            for (i in 0 until n) {
                val u = i / divisions.toFloat()
                val v = j / divisions.toFloat()
                val p = if (grid != null) bezier(grid, u, v) else h(u, v)
                val k = (j * n + i) * 2
                points[k] = p.x
                points[k + 1] = p.y
            }
        }
        return TransformMesh(source.x, source.y, source.width, source.height, divisions, divisions, points, interpolation)
    }

    companion object {
        const val WARP_POINTS = 4
        const val MESH_DIVISIONS = 16
        const val QUARTER_TURN = (PI / 4).toFloat()

        fun initial(source: CanvasRect) = TransformModel(
            source,
            listOf(
                Offset(source.x, source.y),
                Offset(source.x + source.width, source.y),
                Offset(source.x + source.width, source.y + source.height),
                Offset(source.x, source.y + source.height),
            ),
        )

        /** Bikubische Bézier-Fläche aus 4 × 4 Kontrollpunkten. */
        fun bezier(grid: List<Offset>, u: Float, v: Float): Offset {
            fun basis(t: Float) = floatArrayOf((1 - t) * (1 - t) * (1 - t), 3 * t * (1 - t) * (1 - t), 3 * t * t * (1 - t), t * t * t)
            val bu = basis(u)
            val bv = basis(v)
            var x = 0f
            var y = 0f
            for (j in 0 until 4) {
                for (i in 0 until 4) {
                    val w = bu[i] * bv[j]
                    x += grid[j * 4 + i].x * w
                    y += grid[j * 4 + i].y * w
                }
            }
            return Offset(x, y)
        }
    }
}
