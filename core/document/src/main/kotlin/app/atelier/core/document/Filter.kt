package app.atelier.core.document

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Inhalt einer Filterebene (Spec 13 §5.2): statt Pixeln eine Anpassung, durch die sie alles darunter zeigt. [type] und
 * die Namen in [values] stehen so im Manifest und werden nie umbenannt; einen unbekannten Filter (aus einer neueren
 * App-Version) behält die Ebene samt Werten, er wirkt nur nicht.
 */
data class FilterContent(val type: String, val values: Map<String, List<Float>> = emptyMap()) {

    /** Art der Anpassung; null = diese Version kennt den Filter nicht. */
    val kind: AdjustmentKind? get() = TYPES.entries.firstOrNull { it.value == type }?.key

    /** Parameter für den Native-Kern; fehlende oder unsinnige Werte zählen als neutral. null bei unbekanntem Filter. */
    fun params(): AdjustmentParams? = when (val k = kind) {
        null -> null
        AdjustmentKind.HueSaturationBrightness -> {
            val v = list(HSB, 3)
            AdjustmentParams(k, floatArrayOf(v[0] * 180f, v[1], v[2]))
        }
        AdjustmentKind.ColorBalance -> AdjustmentParams(k, list(BALANCE, 9).toFloatArray())
        AdjustmentKind.Curves -> AdjustmentParams(k, FloatArray(0), CURVES.map { curveLut(curve(it)) }.reduce { a, b -> a + b })
        else -> {
            val stops = GradientPresets.ALL[gradient]
            AdjustmentParams(k, floatArrayOf(strength), gradientLut(stops))
        }
    }

    /** Knoten (x, y) einer Kurve aus [CURVES], 0..1 nach x sortiert; ohne brauchbare Werte die Gerade. */
    fun curve(name: String): List<Pair<Float, Float>> {
        val v = values[name].orEmpty().map { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        val points = v.chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }.sortedBy { it.first }.take(MAX_CURVE_POINTS)
        return points.ifEmpty { listOf(0f to 0f, 1f to 1f) }
    }

    /** Farbton, Sättigung, Helligkeit bzw. die neun Werte der Farbbalance, je −1..1. */
    fun list(name: String, size: Int): List<Float> {
        val v = values[name].orEmpty()
        return List(size) { i -> v.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f }
    }

    /** Verlaufsumsetzung: Nummer in [GradientPresets.ALL]. */
    val gradient: Int
        get() = (values[GRADIENT]?.firstOrNull()?.takeIf { it.isFinite() } ?: 0f).toInt().coerceIn(0, GradientPresets.ALL.lastIndex)

    /** Verlaufsumsetzung: Stärke 0..1. */
    val strength: Float get() = (values[STRENGTH]?.firstOrNull()?.takeIf { it.isFinite() } ?: 1f).coerceIn(0f, 1f)

    companion object {
        const val HSB = "hsb"
        const val BALANCE = "balance"
        const val GRADIENT = "gradient"
        const val STRENGTH = "strength"

        /** Kurven in der Reihenfolge des Kerns: Gesamt, Rot, Grün, Blau. */
        val CURVES = listOf("master", "red", "green", "blue")
        const val MAX_CURVE_POINTS = 11

        private val TYPES = linkedMapOf(
            AdjustmentKind.HueSaturationBrightness to "hue-saturation-brightness",
            AdjustmentKind.Curves to "curves",
            AdjustmentKind.ColorBalance to "color-balance",
            AdjustmentKind.GradientMap to "gradient-map",
        )

        /** Anpassungen, die es als Filterebene gibt, in der Reihenfolge des Menüs. */
        val KINDS: List<AdjustmentKind> get() = TYPES.keys.toList()

        /** Filter der Art [kind] mit [values]. */
        fun of(kind: AdjustmentKind, values: Map<String, List<Float>> = emptyMap()) =
            FilterContent(requireNotNull(TYPES[kind]) { "$kind gibt es nicht als Filterebene" }, values)
    }
}

/** Verlauf aus Farbstopps (Position 0..1 → ARGB) für die Verlaufsumsetzung. */
data class GradientStops(val stops: List<Pair<Float, Int>>) {
    init {
        require(stops.size in 2..12) { "2 bis 12 Farbpunkte" }
    }
}

/** Acht Verläufe für die Verlaufsumsetzung (Spec 07). Filterebenen speichern die Nummer: nur hinten ergänzen. */
object GradientPresets {
    val ALL: List<GradientStops> = listOf(
        GradientStops(listOf(0f to 0xFF000000.toInt(), 1f to 0xFFFFFFFF.toInt())),
        GradientStops(listOf(0f to 0xFF1B0E3A.toInt(), 0.5f to 0xFFD9445B.toInt(), 1f to 0xFFFFE08A.toInt())),
        GradientStops(listOf(0f to 0xFF0B1E3F.toInt(), 0.5f to 0xFF2E86AB.toInt(), 1f to 0xFFE8F6FF.toInt())),
        GradientStops(listOf(0f to 0xFF2B1B10.toInt(), 0.6f to 0xFFA0703C.toInt(), 1f to 0xFFF5E6C8.toInt())),
        GradientStops(listOf(0f to 0xFF06281F.toInt(), 0.5f to 0xFF3FA36B.toInt(), 1f to 0xFFE9F7C0.toInt())),
        GradientStops(listOf(0f to 0xFF000000.toInt(), 0.35f to 0xFF7B1FA2.toInt(), 0.7f to 0xFFFF6F00.toInt(), 1f to 0xFFFFFF8D.toInt())),
        GradientStops(listOf(0f to 0xFF263238.toInt(), 0.5f to 0xFF90A4AE.toInt(), 1f to 0xFFFFE0B2.toInt())),
        GradientStops(listOf(0f to 0xFFFFFFFF.toInt(), 1f to 0xFF000000.toInt())),
    )
}

/**
 * 256 Werte einer Kurve durch die Knoten: monotone kubische Interpolation (Fritsch–Carlson), außerhalb der Enden
 * waagerecht.
 */
fun curveLut(points: List<Pair<Float, Float>>): FloatArray {
    val p = points.sortedBy { it.first }.distinctBy { it.first }
    if (p.size < 2) return FloatArray(256) { p.firstOrNull()?.second ?: (it / 255f) }
    val n = p.size
    val d = FloatArray(n - 1) { (p[it + 1].second - p[it].second) / max(1e-6f, p[it + 1].first - p[it].first) }
    val m = FloatArray(n)
    m[0] = d[0]
    m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
    for (i in 0 until n - 1) {
        if (d[i] == 0f) {
            m[i] = 0f
            m[i + 1] = 0f
            continue
        }
        val a = m[i] / d[i]
        val b = m[i + 1] / d[i]
        val s = a * a + b * b
        if (s > 9f) {
            val t = 3f / sqrt(s)
            m[i] = t * a * d[i]
            m[i + 1] = t * b * d[i]
        }
    }
    return FloatArray(256) { k ->
        val x = k / 255f
        val y = when {
            x <= p[0].first -> p[0].second
            x >= p[n - 1].first -> p[n - 1].second
            else -> {
                val i = (0 until n - 1).first { x <= p[it + 1].first }
                val h = p[i + 1].first - p[i].first
                val t = (x - p[i].first) / h
                val t2 = t * t
                val t3 = t2 * t
                (2 * t3 - 3 * t2 + 1) * p[i].second + (t3 - 2 * t2 + t) * h * m[i] +
                    (-2 * t3 + 3 * t2) * p[i + 1].second + (t3 - t2) * h * m[i + 1]
            }
        }
        y.coerceIn(0f, 1f)
    }
}

/** 256 × RGB (0..1) eines Verlaufs, linear zwischen den Farbpunkten. */
fun gradientLut(gradient: GradientStops): FloatArray {
    val stops = gradient.stops.sortedBy { it.first }
    val out = FloatArray(256 * 3)
    for (k in 0 until 256) {
        val x = k / 255f
        val upper = stops.indexOfFirst { it.first >= x }.let { if (it < 0) stops.lastIndex else it }
        val (p0, c0) = stops[max(0, upper - 1)]
        val (p1, c1) = stops[upper]
        val t = if (p1 - p0 < 1e-6f) 0f else ((x - p0) / (p1 - p0)).coerceIn(0f, 1f)
        for ((ch, shift) in listOf(16, 8, 0).withIndex()) {
            val a = ((c0 shr shift) and 0xFF) / 255f
            val b = ((c1 shr shift) and 0xFF) / 255f
            out[k * 3 + ch] = a + (b - a) * t
        }
    }
    return out
}

/** Wirkt die Ebene gerade als Filter (bekannt, eingeblendet, nicht ganz durchsichtig)? */
val Layer.filterWorks: Boolean get() = filter?.kind != null && visible && opacity > 0f

/**
 * Basis der Clipping-Ebene [id], wie der Kern sie sucht: die nächste Ebene mit Pixeln darunter, die selbst nicht
 * beschnitten ist. Ganz unten, über einer Gruppe oder Filterebene null: dann ist das Clipping inaktiv, und die Ebene dient
 * den beschnittenen über ihr als Basis.
 */
fun Document.clippingBase(id: LayerId): Layer? {
    var base: Layer? = null
    for (layer in children(layer(id)?.parentId)) {
        val clipped = layer.clipping && base?.hasPixels == true
        if (layer.id == id) return base.takeIf { clipped }
        if (!clipped) base = layer
    }
    return null
}
