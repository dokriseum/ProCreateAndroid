package app.atelier.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * Was ein Strich mit der Ebene macht (Spec 03 §5–6); Reihenfolge wie `atelier::BrushTool`. Alle drei nutzen
 * denselben Pinsel: Wischen zieht vorhandene Farbe mit, Radieren nimmt Deckung weg.
 */
enum class BrushTool { Paint, Smudge, Erase }

/** Woran sich die Drehung der Form orientiert (Spec 03 §3.4 „Eingabestil"). */
enum class ShapeInput { Touch, Azimuth }

/**
 * Wie die Dabs eines Strichs zusammenkommen (Spec 03 §4); Reihenfolge wie `atelier::RenderMode`. Lasuren sammeln
 * den Strich und legen ihn mit der Strich-Deckkraft auf die Ebene, Mischungen malen direkt auf die Ebene.
 */
enum class RenderMode { LightGlaze, UniformGlaze, IntenseGlaze, HeavyGlaze, UniformBlending, IntenseBlending }

/**
 * Verjüngung an Anfang und Ende (Spec 03 §3.3), Anteile 0..1. Länge 1 = acht Pinseldurchmesser; [tip] 0 = feine,
 * 1 = dicke Spitze. Entspricht `atelier::TaperParams`.
 */
@Serializable
data class Taper(
    val start: Float = 0f,
    val end: Float = 0f,
    val size: Float = 1f,
    val opacity: Float = 0f,
    val tip: Float = 0f,
) {
    internal fun values() = listOf(start, end, size, opacity, tip).map { it.coerceIn(0f, 1f) }
}

/**
 * Kurve auf [0, 1] → [0, 1] wie der Druckgraph (Spec 03 §3.0, R02 §3): [points] = x0, y0, x1, y1, … mit x
 * aufsteigend, Endpunkte bei x = 0 und x = 1 und bis zu vier Punkte dazwischen, stückweise linear. Leer = Diagonale.
 * Entspricht `atelier::Curve`.
 */
@Serializable
data class Curve(val points: List<Float> = emptyList()) {
    init {
        require(points.size % 2 == 0) { "Punkte als x, y-Paare" }
        val n = points.size / 2
        require(n == 0 || n in 2..MAX_POINTS) { "0 oder 2 bis $MAX_POINTS Punkte" }
        for (i in 0 until n) {
            require(points[2 * i] in 0f..1f && points[2 * i + 1] in 0f..1f) { "Punkte liegen in [0, 1]" }
            if (i > 0) require(points[2 * i] >= points[2 * i - 2]) { "x aufsteigend" }
        }
    }

    val size: Int get() = points.size / 2

    /** Wert an [x] (begrenzt auf [0, 1]); wie in der Engine. */
    fun at(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        if (size < 2) return v
        for (i in 1 until size) {
            val x0 = points[2 * i - 2]
            val y0 = points[2 * i - 1]
            val x1 = points[2 * i]
            val y1 = points[2 * i + 1]
            if (v <= x1 || i == size - 1) {
                return if (x1 > x0) y0 + (y1 - y0) * ((v - x0) / (x1 - x0)).coerceIn(0f, 1f) else y1
            }
        }
        return points.last()
    }

    companion object {
        const val MAX_POINTS = 6
    }
}

/**
 * Kopplung eines Pinselparameters an den Stift (Spec 03 §3.0). Faktor auf den Basiswert:
 * Druck 1 − [pressure]·(1 − Kurve(Druck)); Neigung 1 − [tilt]·q mit q = 0 bis [tiltAngle] (Bogenmaß), dann linear
 * bis 1 bei flachem Stift; Drehung um die Stiftachse 1 − [roll]·(1 − cos)/2. [pressure] 0..1, [tilt] und [roll]
 * −1..1 (negativ verstärkt). Entspricht `atelier::Modulation`.
 */
@Serializable
data class Modulation(
    val pressure: Float = 0f,
    val pressureCurve: Curve = Curve(),
    val tilt: Float = 0f,
    val tiltAngle: Float = DEFAULT_TILT_ANGLE,
    val roll: Float = 0f,
) {
    val active: Boolean get() = pressure != 0f || tilt != 0f || roll != 0f

    /** Faktor für Druck 0..1, Neigung und Drehung in Bogenmaß – wie die Engine ihn pro Dab rechnet. */
    fun factor(pressure: Float, tilt: Float = 0f, roll: Float = 0f): Float {
        var f = 1f
        if (this.pressure != 0f) f *= 1f - this.pressure.coerceIn(0f, 1f) * (1f - pressureCurve.at(pressure))
        if (this.tilt != 0f) {
            val start = tiltAngle.coerceIn(0f, HALF_PI - 1e-3f)
            val q = ((abs(tilt) - start) / (HALF_PI - start)).coerceIn(0f, 1f)
            f *= 1f - this.tilt.coerceIn(-1f, 1f) * q
        }
        if (this.roll != 0f) f *= 1f - this.roll.coerceIn(-1f, 1f) * (1f - cos(roll)) * 0.5f
        return max(f, 0f)
    }

    internal fun values(): List<Float> {
        val curve = FloatArray(2 * Curve.MAX_POINTS)
        pressureCurve.points.forEachIndexed { i, v -> curve[i] = v }
        return listOf(
            pressure.coerceIn(0f, 1f), tilt.coerceIn(-1f, 1f), tiltAngle.coerceIn(0f, HALF_PI), roll.coerceIn(-1f, 1f),
            pressureCurve.size.toFloat(),
        ) + curve.toList()
    }

    companion object {
        /** Standard-Neigungsschwelle 9° (R02 §3). */
        const val DEFAULT_TILT_ANGLE = 0.15707963f
        private const val HALF_PI = 1.5707964f
    }
}

/**
 * Die koppelbaren Parameter eines Pinsels (Spec 03 §3.10): Größe, Fluss, Rundheit, Körnungstiefe, Jitter, Deckkraft
 * und Angriff der Nassmischung. Die Größe hängt standardmäßig zu 85 % am Druck. Entspricht `atelier::PenDynamics`.
 */
@Serializable
data class PenDynamics(
    val size: Modulation = Modulation(pressure = 0.85f),
    val flow: Modulation = Modulation(),
    val roundness: Modulation = Modulation(),
    val grainDepth: Modulation = Modulation(),
    val spacingJitter: Modulation = Modulation(),
    val jitterLateral: Modulation = Modulation(),
    val jitterLinear: Modulation = Modulation(),
    val scatter: Modulation = Modulation(),
    val opacity: Modulation = Modulation(),
    val attack: Modulation = Modulation(),
) {
    /** Feste Reihenfolge wie `PenDynamics::at` in der Engine. */
    internal fun all() =
        listOf(size, flow, roundness, grainDepth, spacingJitter, jitterLateral, jitterLinear, scatter, opacity, attack)

    companion object {
        /** Größe linear zwischen [minRatio] (Druck 0) und voll (Druck 1), sonst keine Kopplung. */
        fun sizeRange(minRatio: Float) = PenDynamics(size = Modulation(pressure = 1f - minRatio.coerceIn(0f, 1f)))
    }
}

/** Farbschwankung pro Dab (Stempel) oder pro Strich (Spec 03 §3.8), Anteile 0..1. Entspricht `atelier::ColorJitter`. */
@Serializable
data class ColorJitter(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val brightness: Float = 0f,
    val darkness: Float = 0f,
    /** Stempel: Wahrscheinlichkeit der Sekundärfarbe; Strich: Mischung bis zu diesem Anteil. */
    val secondary: Float = 0f,
) {
    internal fun values() = listOf(hue, saturation, brightness, darkness, secondary).map { it.coerceIn(0f, 1f) }
}

/**
 * Farbe abhängig von Druck, Neigung oder Drehung (Spec 03 §3.8): Farbton verschiebt sich (−1..1), Sättigung und
 * Helligkeit sinken, die Sekundärfarbe mischt sich ein – je weniger Druck bzw. je flacher bzw. je weiter gedreht.
 * Entspricht `atelier::ColorResponse`.
 */
@Serializable
data class ColorResponse(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val brightness: Float = 0f,
    val secondary: Float = 0f,
) {
    internal fun values() = listOf(
        hue.coerceIn(-1f, 1f), saturation.coerceIn(0f, 1f), brightness.coerceIn(0f, 1f), secondary.coerceIn(0f, 1f),
    )
}

/** Farbdynamik (Spec 03 §3.8); Sekundärfarbe = zweite Farbe des Farbpanels. Entspricht `atelier::ColorDynamics`. */
@Serializable
data class ColorDynamics(
    val stamp: ColorJitter = ColorJitter(),
    val stroke: ColorJitter = ColorJitter(),
    val pressure: ColorResponse = ColorResponse(),
    val tilt: ColorResponse = ColorResponse(),
    val roll: ColorResponse = ColorResponse(),
) {
    internal fun values() = stamp.values() + stroke.values() + pressure.values() + tilt.values() + roll.values()
}

/**
 * Dynamik (Spec 03 §3.9): Geschwindigkeit −1..1 (positiv = schnell kleiner/durchsichtiger bzw. größerer Abstand,
 * negativ = langsam), Jitter von Größe und Deckkraft 0..1 pro Dab. Entspricht `atelier::SpeedDynamics`.
 */
@Serializable
data class SpeedDynamics(
    val size: Float = 0f,
    val opacity: Float = 0f,
    val spacing: Float = 0f,
    val jitterSize: Float = 0f,
    val jitterOpacity: Float = 0f,
) {
    internal fun values() = listOf(
        size.coerceIn(-1f, 1f), opacity.coerceIn(-1f, 1f), spacing.coerceIn(-1f, 1f),
        jitterSize.coerceIn(0f, 1f), jitterOpacity.coerceIn(0f, 1f),
    )
}

/**
 * Nassmischung (Spec 03 §3.7), Anteile 0..1. Mit Zug, Ladung oder Unschärfe nimmt der Pinsel Farbe der Ebene mit.
 * Entspricht `atelier::WetMix`.
 */
@Serializable
data class WetMix(
    val dilution: Float = 0f,
    val charge: Float = 0f,
    val attack: Float = 1f,
    val pull: Float = 0f,
    val grade: Float = 0f,
    val blur: Float = 0f,
    val blurJitter: Float = 0f,
    val wetnessJitter: Float = 0f,
) {
    internal fun values() = listOf(dilution, charge, attack, pull, grade, blur, blurJitter, wetnessJitter).map { it.coerceIn(0f, 1f) }
}

/** Wie die Körnung auf der Leinwand liegt (Spec 03 §3.5): mit dem Strich wandernd oder fest wie Papier. */
enum class GrainMode { Moving, Textured }

/**
 * Pinselparameter jenseits von Größe, Deckkraft und Farbe (Spec 03 §3.1, §3.4–3.5); entspricht
 * `atelier::BrushParams`. Anteile 0..1, sofern nicht anders angegeben. [shape] und [grain] verweisen auf Bilder,
 * die mit [EngineFacade.defineBrushImage] hinterlegt wurden; 0 = runde Form mit [hardness] bzw. ohne Körnung.
 * Serialisierbar für Pinseldateien; Werte, die dem Standard entsprechen, lassen sich dort weglassen.
 */
@Serializable
data class BrushStyle(
    val spacing: Float = 0.1f,
    val hardness: Float = 0.8f,
    val flow: Float = 1f,
    val renderMode: RenderMode = RenderMode.UniformGlaze,
    // Strichpfad
    val spacingJitter: Float = 0f,
    val jitterLateral: Float = 0f,
    val jitterLinear: Float = 0f,
    /** Abfall: der Strich blendet über seine Länge aus; 0 = aus, 1 = nach einem Durchmesser. */
    val fallOff: Float = 0f,
    // Form
    val shape: Int = 0,
    val invertShape: Boolean = false,
    val shapeInput: ShapeInput = ShapeInput.Touch,
    /** −1 (folgt gegenläufig) … 0 (fest) … +1 (folgt Strich bzw. Azimut). */
    val rotation: Float = 0f,
    val scatter: Float = 0f,
    val count: Int = 1,
    val countJitter: Float = 0f,
    val randomized: Boolean = false,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    val roundness: Float = 1f,
    // Körnung
    val grain: Int = 0,
    val grainMode: GrainMode = GrainMode.Textured,
    /** Leinwandpixel pro Pixel des Körnungsbilds. */
    val grainScale: Float = 1f,
    val grainMovement: Float = 1f,
    val grainRotation: Float = 0f,
    val grainDepth: Float = 1f,
    val grainDepthMin: Float = 0f,
    val grainDepthJitter: Float = 0f,
    val grainOffsetJitter: Float = 0f,
    // Stabilisierung (§3.2)
    val streamLine: Float = 0f,
    val streamLinePressure: Float = 0f,
    val stabilization: Float = 0f,
    val motionFilter: Float = 0f,
    val motionExpression: Float = 0f,
    // Verjüngung (§3.3): Stift und Finger getrennt
    val pressureTaper: Taper = Taper(),
    val touchTaper: Taper = Taper(),
    // Kopplung an Druck, Neigung und Drehung (§3.0, §3.10)
    val dynamics: PenDynamics = PenDynamics(),
    // Farbdynamik, Dynamik, Nassmischung (§3.7–3.9)
    val colorDynamics: ColorDynamics = ColorDynamics(),
    val speedDynamics: SpeedDynamics = SpeedDynamics(),
    val wetMix: WetMix = WetMix(),
    /** Lasso-Füllung (Spec 13 §3.1): der Strich füllt die umfahrene Fläche, statt zu malen. Nicht beim Wischen. */
    val lassoFill: Boolean = false,
    /** Dabei nur eine Linie zeigen und erst beim Absetzen füllen: Einstellung der App, nicht des Pinsels. */
    @Transient val lassoOutline: Boolean = false,
    /** Nimmt das Papier der Leinwand nicht an (Spec 13 §3.2). */
    val ignorePaper: Boolean = false,
) {
    init {
        require(shape >= 0 && grain >= 0) { "Bild-Ids sind nicht negativ" }
        require(count in 1..MAX_COUNT) { "Anzahl 1 bis $MAX_COUNT" }
        require(spacing > 0f) { "Abstand muss positiv sein" }
        require(grainScale > 0f) { "Körnungsskalierung muss positiv sein" }
    }

    /** Werte für die JNI-Grenze; Reihenfolge wie `BrushFloat` und `BrushInt` in engine_jni.cpp. */
    internal fun floats(): FloatArray = floatArrayOf(
        spacing,
        hardness.coerceIn(0f, 1f),
        flow.coerceIn(0f, 1f),
        spacingJitter.coerceIn(0f, 1f),
        jitterLateral.coerceIn(0f, 1f),
        jitterLinear.coerceIn(0f, 1f),
        rotation.coerceIn(-1f, 1f),
        scatter.coerceIn(0f, 1f),
        countJitter.coerceIn(0f, 1f),
        roundness.coerceIn(0f, 1f),
        grainScale,
        grainMovement.coerceIn(0f, 1f),
        grainRotation.coerceIn(-1f, 1f),
        grainDepth.coerceIn(0f, 1f),
        grainDepthMin.coerceIn(0f, 1f),
        grainDepthJitter.coerceIn(0f, 1f),
        grainOffsetJitter.coerceIn(0f, 1f),
        streamLine.coerceIn(0f, 1f),
        streamLinePressure.coerceIn(0f, 1f),
        stabilization.coerceIn(0f, 1f),
        motionFilter.coerceIn(0f, 1f),
        motionExpression.coerceIn(0f, 1f),
        *pressureTaper.values().toFloatArray(),
        *touchTaper.values().toFloatArray(),
        *dynamics.all().flatMap { it.values() }.toFloatArray(),
        fallOff.coerceIn(0f, 1f),
        *colorDynamics.values().toFloatArray(),
        *speedDynamics.values().toFloatArray(),
        *wetMix.values().toFloatArray(),
    )

    internal fun ints(): IntArray {
        var flags = 0
        if (invertShape) flags = flags or FLAG_INVERT_SHAPE
        if (randomized) flags = flags or FLAG_RANDOMIZED
        if (flipX) flags = flags or FLAG_FLIP_X
        if (flipY) flags = flags or FLAG_FLIP_Y
        if (lassoFill) flags = flags or FLAG_LASSO
        if (lassoOutline) flags = flags or FLAG_LASSO_OUTLINE
        if (ignorePaper) flags = flags or FLAG_IGNORE_PAPER
        return intArrayOf(shape, grain, shapeInput.ordinal, grainMode.ordinal, count, flags, renderMode.ordinal)
    }

    companion object {
        const val MAX_COUNT = 16
        internal const val FLOAT_COUNT = 32 + 10 * (5 + 2 * Curve.MAX_POINTS) + 1 + 22 + 5 + 8
        internal const val INT_COUNT = 7
        private const val FLAG_INVERT_SHAPE = 1
        private const val FLAG_RANDOMIZED = 2
        private const val FLAG_FLIP_X = 4
        private const val FLAG_FLIP_Y = 8
        private const val FLAG_LASSO = 16
        private const val FLAG_LASSO_OUTLINE = 32
        private const val FLAG_IGNORE_PAPER = 64
    }
}

/**
 * Zweiter Teil eines Dual Brush (Spec 03 §3.14): eigene Pinselparameter, mit [combineMode] (Code einer Füllmethode wie
 * `atelier::BlendMode`) auf den ersten gelegt. Größe, Deckkraft und Farben kommen vom ersten Teil.
 */
data class DualStyle(val style: BrushStyle, val combineMode: Int = 0)

/** Graustufenbild für Form oder Körnung: weiß = volle Farbe bzw. volle Wirkung; Zeile 0 oben, ohne Padding. */
class BrushImage(val width: Int, val height: Int, val gray: ByteArray) {
    init {
        require(width > 0 && height > 0) { "Bildgröße muss positiv sein" }
        require(gray.size == width * height) { "Erwartet ${width * height} Bytes, erhalten ${gray.size}" }
    }
}
