package app.atelier.adjust

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.AdjustmentParams
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Wirkung im Modus Ebene (ganze Ebene bzw. Auswahl) oder Stift (nur wo gemalt wird), Spec 07. */
enum class AdjustMode { Layer, Pen }

/** Kanal der Kurven (Spec 07, R03 §4: Gamma, Rot, Grün, Blau). */
enum class CurveChannel { Master, Red, Green, Blue }

/** Typ des Rauschens (Spec 07). */
enum class NoiseType { Clouds, Billows, Ridges }

/** Verlauf aus Farbstopps (Position 0..1 → ARGB) für die Verlaufsumsetzung. */
data class GradientStops(val stops: List<Pair<Float, Int>>) {
    init {
        require(stops.size in 2..12) { "2 bis 12 Farbpunkte" }
    }
}

/**
 * Einstellungen aller Anpassungen der Sitzung (Spec 07); daraus entstehen die Parameter für den Native-Kern ([params]).
 * Unveränderlich. Der Hauptwert ([mainValue]) ist der, den waagerechtes Wischen auf der Leinwand ändert.
 */
data class AdjustSettings(
    val kind: AdjustmentKind,
    val mode: AdjustMode = AdjustMode.Layer,
    /** HSB: −1…1 (Farbton = ±180°). */
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val brightness: Float = 0f,
    /** Farbbalance: Tiefen, Mitten, Lichter je Cyan↔Rot, Magenta↔Grün, Gelb↔Blau (−1…1). */
    val balance: List<Float> = List(9) { 0f },
    /** Bereich der Farbbalance-Regler: 0 Tiefen, 1 Mitten (Standard), 2 Lichter. */
    val balanceRange: Int = 1,
    /** Kurven je Kanal: Knoten (x, y) 0..1, nach x sortiert, höchstens [MAX_CURVE_POINTS]. */
    val curves: Map<CurveChannel, List<Offset>> = CurveChannel.entries.associateWith { IDENTITY_CURVE },
    val curveChannel: CurveChannel = CurveChannel.Master,
    val gradient: Int = 0,
    val gradientStrength: Float = 1f,
    /** Weichzeichner, Bewegung, Schärfen, Rauschen: Stärke 0..1. */
    val amount: Float = 0f,
    /** Bewegungsunschärfe: Richtung (Bogenmaß). */
    val angle: Float = 0f,
    val noiseScale: Float = 0.3f,
    val noiseOctaves: Int = 3,
    val noiseTurbulence: Float = 0.5f,
    val noiseType: NoiseType = NoiseType.Clouds,
    val noiseOverlay: Boolean = false,
    val seed: Int = 1,
) {
    /** Hauptwert (−1…1 bei HSB-Sättigung, sonst 0…1). */
    val mainValue: Float
        get() = when (kind) {
            AdjustmentKind.HueSaturationBrightness -> saturation
            AdjustmentKind.ColorBalance -> balance[balanceRange * 3]
            AdjustmentKind.Curves -> 0f
            AdjustmentKind.GradientMap -> gradientStrength
            else -> amount
        }

    /** Hauptwert für die Anzeige in Prozent. */
    val mainPercent: Int get() = (mainValue * 100).roundToInt()

    fun withMainValue(value: Float): AdjustSettings = when (kind) {
        AdjustmentKind.HueSaturationBrightness -> copy(saturation = value.coerceIn(-1f, 1f))
        AdjustmentKind.ColorBalance -> copy(balance = balance.toMutableList().also { it[balanceRange * 3] = value.coerceIn(-1f, 1f) })
        AdjustmentKind.Curves -> this
        AdjustmentKind.GradientMap -> copy(gradientStrength = value.coerceIn(0f, 1f))
        else -> copy(amount = value.coerceIn(0f, 1f))
    }

    /** Untere Grenze des Hauptwerts (für das Wischen). */
    val mainMin: Float
        get() = if (kind == AdjustmentKind.HueSaturationBrightness || kind == AdjustmentKind.ColorBalance) -1f else 0f

    /** Zurücksetzen: dieselbe Anpassung und derselbe Modus, alle Werte neutral. */
    fun reset(): AdjustSettings = AdjustSettings(kind, mode, seed = seed)

    /** Kurvenknoten setzen bzw. hinzufügen (Kanal [curveChannel]); Endpunkte behalten ihr x. */
    fun withCurve(points: List<Offset>): AdjustSettings {
        val sorted = points.map { Offset(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }.sortedBy { it.x }.take(MAX_CURVE_POINTS)
        return copy(curves = curves + (curveChannel to sorted))
    }

    /** Parameter für den Native-Kern; [longSide] = lange Leinwandkante (Radien wachsen mit der Leinwand). */
    fun params(longSide: Int): AdjustmentParams = when (kind) {
        AdjustmentKind.HueSaturationBrightness ->
            AdjustmentParams(kind, floatArrayOf(hue * 180f, saturation, brightness))
        AdjustmentKind.ColorBalance -> AdjustmentParams(kind, balance.toFloatArray())
        AdjustmentKind.Curves -> AdjustmentParams(
            kind, FloatArray(0),
            CurveChannel.entries.map { curveLut(curves.getValue(it)) }.reduce { a, b -> a + b },
        )
        AdjustmentKind.GradientMap -> AdjustmentParams(
            kind, floatArrayOf(gradientStrength), gradientLut(GRADIENT_PRESETS[gradient.coerceIn(0, GRADIENT_PRESETS.lastIndex)]),
        )
        AdjustmentKind.GaussianBlur -> AdjustmentParams(kind, floatArrayOf(amount * longSide * BLUR_MAX))
        AdjustmentKind.MotionBlur -> AdjustmentParams(kind, floatArrayOf(amount * longSide * MOTION_MAX, angle))
        AdjustmentKind.Sharpen -> AdjustmentParams(kind, floatArrayOf(amount))
        AdjustmentKind.Noise -> AdjustmentParams(
            kind,
            floatArrayOf(
                amount, 2f + noiseScale * longSide * NOISE_SCALE_MAX, noiseOctaves.toFloat(), noiseTurbulence,
                noiseType.ordinal.toFloat(), if (noiseOverlay) 1f else 0f, seed.toFloat(),
            ),
        )
    }

    companion object {
        const val MAX_CURVE_POINTS = 11
        val IDENTITY_CURVE = listOf(Offset(0f, 0f), Offset(1f, 1f))

        /** Weichzeichner bei 100 %: Radius als Anteil der langen Kante (≈ 200 px bei 2560). */
        const val BLUR_MAX = 0.078f
        const val MOTION_MAX = 0.1f
        const val NOISE_SCALE_MAX = 0.1f

        /** Acht Verläufe für die Verlaufsumsetzung (Spec 07, R03 §4). */
        val GRADIENT_PRESETS: List<GradientStops> = listOf(
            GradientStops(listOf(0f to 0xFF000000.toInt(), 1f to 0xFFFFFFFF.toInt())),
            GradientStops(listOf(0f to 0xFF1B0E3A.toInt(), 0.5f to 0xFFD9445B.toInt(), 1f to 0xFFFFE08A.toInt())),
            GradientStops(listOf(0f to 0xFF0B1E3F.toInt(), 0.5f to 0xFF2E86AB.toInt(), 1f to 0xFFE8F6FF.toInt())),
            GradientStops(listOf(0f to 0xFF2B1B10.toInt(), 0.6f to 0xFFA0703C.toInt(), 1f to 0xFFF5E6C8.toInt())),
            GradientStops(listOf(0f to 0xFF06281F.toInt(), 0.5f to 0xFF3FA36B.toInt(), 1f to 0xFFE9F7C0.toInt())),
            GradientStops(listOf(0f to 0xFF000000.toInt(), 0.35f to 0xFF7B1FA2.toInt(), 0.7f to 0xFFFF6F00.toInt(), 1f to 0xFFFFFF8D.toInt())),
            GradientStops(listOf(0f to 0xFF263238.toInt(), 0.5f to 0xFF90A4AE.toInt(), 1f to 0xFFFFE0B2.toInt())),
            GradientStops(listOf(0f to 0xFFFFFFFF.toInt(), 1f to 0xFF000000.toInt())),
        )

        /**
         * 256 Werte einer Kurve durch die Knoten: monotone kubische Interpolation (Fritsch–Carlson), außerhalb der Enden
         * waagerecht.
         */
        fun curveLut(points: List<Offset>): FloatArray {
            val p = points.sortedBy { it.x }.distinctBy { it.x }
            val out = FloatArray(256)
            if (p.size < 2) {
                for (i in 0 until 256) out[i] = p.firstOrNull()?.y ?: i / 255f
                return out
            }
            val n = p.size
            val d = FloatArray(n - 1) { (p[it + 1].y - p[it].y) / max(1e-6f, p[it + 1].x - p[it].x) }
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
                    val t = 3f / kotlin.math.sqrt(s)
                    m[i] = t * a * d[i]
                    m[i + 1] = t * b * d[i]
                }
            }
            for (k in 0 until 256) {
                val x = k / 255f
                val y = when {
                    x <= p[0].x -> p[0].y
                    x >= p[n - 1].x -> p[n - 1].y
                    else -> {
                        val i = (0 until n - 1).first { x <= p[it + 1].x }
                        val h = p[i + 1].x - p[i].x
                        val t = (x - p[i].x) / h
                        val t2 = t * t
                        val t3 = t2 * t
                        (2 * t3 - 3 * t2 + 1) * p[i].y + (t3 - 2 * t2 + t) * h * m[i] +
                            (-2 * t3 + 3 * t2) * p[i + 1].y + (t3 - t2) * h * m[i + 1]
                    }
                }
                out[k] = min(1f, max(0f, y))
            }
            return out
        }

        /** 256 × RGB (0..1) eines Verlaufs, linear zwischen den Farbpunkten. */
        fun gradientLut(gradient: GradientStops): FloatArray {
            val stops = gradient.stops.sortedBy { it.first }
            val out = FloatArray(256 * 3)
            for (k in 0 until 256) {
                val x = k / 255f
                val upper = stops.indexOfFirst { it.first >= x }.let { if (it < 0) stops.lastIndex else it }
                val lower = max(0, upper - 1)
                val (p0, c0) = stops[lower]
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
    }
}
