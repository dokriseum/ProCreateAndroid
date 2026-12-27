package app.atelier.core.brushes

import app.atelier.engine.BrushImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Foto → Papierkachel (Spec 13 §3.2): mittleres Quadrat, ungleichmäßige Beleuchtung herausgerechnet, Ränder überblendet,
 * sodass sich die Kachel nahtlos wiederholt, Tonwerte auf den vollen Bereich gespreizt.
 */
object PaperPhoto {
    /** Größte Kachel. */
    const val SIDE = 512

    /** So viel vom Bild (Anteil der Kachel) dient der Überblendung. */
    private const val OVERLAP = 0.25f

    /** Anteil dunkelster und hellster Pixel, der beim Spreizen abgeschnitten wird. */
    private const val CLIP = 0.01f

    /** Kleinstes brauchbares Foto (kurze Kante). */
    const val MIN_SIDE = 40

    /** [gray]: Helligkeit je Pixel, zeilenweise. */
    fun tile(gray: ByteArray, width: Int, height: Int): BrushImage {
        require(gray.size == width * height) { "Erwartet ${width * height} Bytes, erhalten ${gray.size}" }
        val shortSide = min(width, height)
        require(shortSide >= MIN_SIDE) { "Foto zu klein: ${width}x$height" }
        val side = min(SIDE, (shortSide / (1 + OVERLAP)).toInt())
        val overlap = (side * OVERLAP).toInt()
        val source = square(gray, width, height, shortSide, side + overlap)
        val flat = flatten(source, side + overlap)
        val across = blend(flat, side + overlap, side + overlap, side, overlap)
        val tile = transpose(blend(transpose(across, side, side + overlap), side + overlap, side, side, overlap), side, side)
        return BrushImage(side, side, stretch(tile))
    }

    /** Mittleres Quadrat, flächengemittelt auf [target] Pixel. */
    private fun square(gray: ByteArray, width: Int, height: Int, shortSide: Int, target: Int): FloatArray {
        val left = (width - shortSide) / 2
        val top = (height - shortSide) / 2
        fun edge(i: Int) = (i.toLong() * shortSide / target).toInt()
        return FloatArray(target * target) { i ->
            val x0 = edge(i % target)
            val y0 = edge(i / target)
            val x1 = maxOf(edge(i % target + 1), x0 + 1)
            val y1 = maxOf(edge(i / target + 1), y0 + 1)
            var sum = 0
            for (y in y0 until y1) for (x in x0 until x1) sum += gray[(top + y) * width + left + x].toInt() and 0xFF
            sum.toFloat() / ((x1 - x0) * (y1 - y0))
        }
    }

    /** Zieht den weiträumigen Helligkeitsverlauf ab (Mittel über ein Viertel der Kante); übrig bleibt die Struktur um 0. */
    private fun flatten(v: FloatArray, side: Int): FloatArray {
        val sums = DoubleArray((side + 1) * (side + 1))
        for (y in 0 until side) {
            var row = 0.0
            for (x in 0 until side) {
                row += v[y * side + x]
                sums[(y + 1) * (side + 1) + x + 1] = sums[y * (side + 1) + x + 1] + row
            }
        }
        val reach = maxOf(side / 8, 1)
        return FloatArray(side * side) { i ->
            val x = i % side
            val y = i / side
            val x0 = maxOf(x - reach, 0)
            val y0 = maxOf(y - reach, 0)
            val x1 = min(x + reach + 1, side)
            val y1 = min(y + reach + 1, side)
            val sum = sums[y1 * (side + 1) + x1] - sums[y0 * (side + 1) + x1] - sums[y1 * (side + 1) + x0] + sums[y0 * (side + 1) + x0]
            v[i] - (sum / ((x1 - x0) * (y1 - y0))).toFloat()
        }
    }

    /**
     * Kürzt Zeilen von [width] auf [side]: der Überstand rechts geht in den linken Rand über. Gewichte sin/cos halten
     * den Kontrast, weil sich die beiden Stellen nicht gleichen.
     */
    private fun blend(v: FloatArray, width: Int, height: Int, side: Int, overlap: Int): FloatArray = FloatArray(side * height) { i ->
        val x = i % side
        val row = i / side * width
        if (x >= overlap) {
            v[row + x]
        } else {
            val a = (x + 0.5) / overlap * PI / 2
            (v[row + x] * sin(a) + v[row + side + x] * cos(a)).toFloat()
        }
    }

    private fun transpose(v: FloatArray, width: Int, height: Int) = FloatArray(v.size) { i -> v[i % height * width + i / height] }

    private fun stretch(v: FloatArray): ByteArray {
        val sorted = v.sortedArray()
        val low = sorted[(sorted.size * CLIP).toInt()]
        val high = sorted[sorted.size - 1 - (sorted.size * CLIP).toInt()]
        // Einfarbiges Foto: glattes Papier, das überall Farbe annimmt.
        if (high - low < 1f) return ByteArray(v.size) { -1 }
        return ByteArray(v.size) { ((v[it] - low) / (high - low) * 255f).roundToInt().coerceIn(0, 255).toByte() }
    }
}
