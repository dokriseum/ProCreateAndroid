package app.atelier.core.input

import kotlin.math.abs

/**
 * Globale Druckkurve (Spec 02 §4.2): Griffe als x/y-Paare in 0..1, nach x sortiert, der erste bei x = 0, der
 * letzte bei x = 1. Dazwischen verläuft die Kurve als Catmull-Rom-Spline (Hermite mit Tangenten aus den
 * Nachbarn); das Ergebnis wird auf 0..1 begrenzt. Zwei Griffe auf der Diagonale geben den Druck unverändert weiter.
 */
class PressureCurve private constructor(private val xs: FloatArray, private val ys: FloatArray) {

    val size: Int get() = xs.size

    fun x(index: Int): Float = xs[index]
    fun y(index: Int): Float = ys[index]

    /** Griffe als flache Liste x0, y0, x1, y1, … (zum Speichern). */
    fun points(): List<Float> = List(xs.size * 2) { if (it % 2 == 0) xs[it / 2] else ys[it / 2] }

    val isIdentity: Boolean get() = xs.size == 2 && ys[0] == 0f && ys[1] == 1f

    /** Gemessener Druck → ausgegebener Druck. */
    fun map(pressure: Float): Float {
        val p = pressure.coerceIn(0f, 1f)
        if (isIdentity) return p
        var i = 0
        while (i < xs.size - 2 && p > xs[i + 1]) i++
        val x0 = xs[i]
        val x1 = xs[i + 1]
        val h = x1 - x0
        if (h <= EPSILON) return ys[i + 1].coerceIn(0f, 1f)
        val t = (p - x0) / h
        val m0 = tangent(i) * h
        val m1 = tangent(i + 1) * h
        val t2 = t * t
        val t3 = t2 * t
        val y = (2 * t3 - 3 * t2 + 1) * ys[i] + (t3 - 2 * t2 + t) * m0 + (-2 * t3 + 3 * t2) * ys[i + 1] + (t3 - t2) * m1
        return y.coerceIn(0f, 1f)
    }

    /** Steigung am Griff: aus beiden Nachbarn, an den Enden einseitig. */
    private fun tangent(i: Int): Float {
        val a = (i - 1).coerceAtLeast(0)
        val b = (i + 1).coerceAtMost(xs.size - 1)
        val dx = xs[b] - xs[a]
        return if (dx <= EPSILON) 0f else (ys[b] - ys[a]) / dx
    }

    /** Griff [index] nach (x, y); die Enden bleiben bei x = 0 bzw. 1, innere Griffe zwischen ihren Nachbarn. */
    fun moved(index: Int, x: Float, y: Float): PressureCurve {
        if (index !in xs.indices) return this
        val nx = xs.copyOf()
        val ny = ys.copyOf()
        nx[index] = when (index) {
            0 -> 0f
            xs.size - 1 -> 1f
            else -> x.coerceIn(xs[index - 1] + MIN_GAP, xs[index + 1] - MIN_GAP)
        }
        ny[index] = y.coerceIn(0f, 1f)
        return PressureCurve(nx, ny)
    }

    /** Neuer Griff auf der Kurve bei x; null, wenn schon [MAX_HANDLES] da sind oder ein Griff zu nah liegt. */
    fun withHandleAt(x: Float): PressureCurve? {
        if (xs.size >= MAX_HANDLES) return null
        val cx = x.coerceIn(0f, 1f)
        if (xs.any { abs(it - cx) < MIN_GAP * 2 }) return null
        val at = xs.indexOfFirst { it > cx }
        val y = map(cx)
        val nx = xs.toMutableList().apply { add(at, cx) }
        val ny = ys.toMutableList().apply { add(at, y) }
        return PressureCurve(nx.toFloatArray(), ny.toFloatArray())
    }

    /** Innere Griffe lassen sich löschen, die Enden nicht. */
    fun withoutHandle(index: Int): PressureCurve {
        if (index <= 0 || index >= xs.size - 1) return this
        return PressureCurve(
            xs.filterIndexed { i, _ -> i != index }.toFloatArray(),
            ys.filterIndexed { i, _ -> i != index }.toFloatArray(),
        )
    }

    /** Nächster Griff zu (x, y) innerhalb von [radius] (in Kurvenkoordinaten), sonst -1. */
    fun handleNear(x: Float, y: Float, radius: Float): Int {
        var best = -1
        var bestDistance = radius * radius
        for (i in xs.indices) {
            val d = (xs[i] - x) * (xs[i] - x) + (ys[i] - y) * (ys[i] - y)
            if (d <= bestDistance) {
                best = i
                bestDistance = d
            }
        }
        return best
    }

    override fun equals(other: Any?): Boolean =
        other is PressureCurve && xs.contentEquals(other.xs) && ys.contentEquals(other.ys)

    override fun hashCode(): Int = 31 * xs.contentHashCode() + ys.contentHashCode()

    override fun toString(): String = "PressureCurve(${points()})"

    companion object {
        const val MAX_HANDLES = 6
        private const val MIN_GAP = 0.02f
        private const val EPSILON = 1e-6f

        val Identity = PressureCurve(floatArrayOf(0f, 1f), floatArrayOf(0f, 1f))

        /**
         * Aus gespeicherten Paaren x0, y0, …; ungültige Listen (ungerade, zu kurz, zu lang, unsortiert) geben
         * die Diagonale. Die Enden werden auf x = 0 und 1 gelegt.
         */
        fun of(points: List<Float>): PressureCurve {
            if (points.size % 2 != 0 || points.size < 4 || points.size > MAX_HANDLES * 2) return Identity
            if (points.any { it.isNaN() }) return Identity
            val n = points.size / 2
            val xs = FloatArray(n) { points[it * 2].coerceIn(0f, 1f) }
            val ys = FloatArray(n) { points[it * 2 + 1].coerceIn(0f, 1f) }
            for (i in 1 until n) if (xs[i] <= xs[i - 1]) return Identity
            xs[0] = 0f
            xs[n - 1] = 1f
            return PressureCurve(xs, ys)
        }

        /**
         * Kalibrierung (Spec 11 „Kalibrierungsassistent"): Leichter Druck [light] soll etwa 0,2, kräftiger
         * Druck [firm] etwa 0,9 ergeben. Liegen die Messwerte zu dicht oder vertauscht, bleibt die Diagonale.
         */
        fun calibrated(light: Float, firm: Float): PressureCurve {
            val l = light.coerceIn(0f, 1f)
            val f = firm.coerceIn(0f, 1f)
            if (f - l < 0.1f || l < MIN_GAP * 2 || f > 1f - MIN_GAP * 2) return Identity
            return of(listOf(0f, 0f, l, LIGHT_TARGET, f, FIRM_TARGET, 1f, 1f))
        }

        const val LIGHT_TARGET = 0.2f
        const val FIRM_TARGET = 0.9f
    }
}

/**
 * Wert an der Stelle [fraction] (0..1) der sortierten Messwerte, z. B. 0,2 für „leichter Druck". Leere Listen
 * geben NaN.
 */
fun percentile(values: List<Float>, fraction: Float): Float {
    if (values.isEmpty()) return Float.NaN
    val sorted = values.sorted()
    val index = ((sorted.size - 1) * fraction.coerceIn(0f, 1f)).toInt()
    return sorted[index]
}

/**
 * Druck eines Stift-Samples aufbereiten (Spec 02 §4.2): globale [curve] und Spitzen-Anbindung. Mit
 * [tipBinding] (Standard) zählt schon der Aufsetzpunkt mit seinem gemessenen Druck; ohne baut sich der Druck in
 * den ersten [TIP_RAMP_NANOS] eines Strichs von 0 auf, die Spitze setzt also weich auf. Finger bleiben
 * unverändert, sie melden keinen echten Druck. Pro Sample wird nichts allokiert.
 */
class PressureShaping {
    var curve: PressureCurve = PressureCurve.Identity
    var tipBinding: Boolean = true

    private val downNanos = LongArray(MAX_POINTERS)

    fun shape(pointerId: Int, tool: ToolType, phase: InputPhase, pressure: Float, timestampNanos: Long): Float {
        if (tool != ToolType.Stylus && tool != ToolType.Eraser) return pressure
        if (phase == InputPhase.Hover || phase == InputPhase.HoverExit || phase == InputPhase.Cancel) return pressure
        var p = curve.map(pressure)
        if (!tipBinding && pointerId in 0 until MAX_POINTERS) {
            if (phase == InputPhase.Down) downNanos[pointerId] = timestampNanos
            val elapsed = timestampNanos - downNanos[pointerId]
            if (elapsed < TIP_RAMP_NANOS) p *= (elapsed.coerceAtLeast(0L).toFloat() / TIP_RAMP_NANOS)
        }
        return p
    }

    companion object {
        const val TIP_RAMP_NANOS = 40_000_000L
        private const val MAX_POINTERS = 32
    }
}

/**
 * Diagnose „Druck- und Neigungs-Rate" (Spec 02 §4.2): zählt, wie oft sich ein Achsenwert innerhalb der letzten
 * [windowNanos] geändert hat, und gibt das als Hz zurück. Gleichbleibende Werte zählen nicht: ein Stift, der den
 * Druck nur mit 60 Hz meldet, zeigt auch bei 240 Hz Bewegungs-Samples 60 Hz.
 */
class AxisRateMeter(private val windowNanos: Long = 1_000_000_000L) {
    private val times = LongArray(CAPACITY)
    private var start = 0
    private var count = 0
    private var last = Float.NaN

    fun add(timestampNanos: Long, value: Float) {
        if (value == last) return
        last = value
        if (count == CAPACITY) {
            start = (start + 1) % CAPACITY
            count--
        }
        times[(start + count) % CAPACITY] = timestampNanos
        count++
    }

    fun hz(nowNanos: Long): Int {
        while (count > 0 && times[start] < nowNanos - windowNanos) {
            start = (start + 1) % CAPACITY
            count--
        }
        return (count * 1_000_000_000L / windowNanos).toInt()
    }

    fun reset() {
        count = 0
        start = 0
        last = Float.NaN
    }

    private companion object {
        const val CAPACITY = 2048
    }
}
