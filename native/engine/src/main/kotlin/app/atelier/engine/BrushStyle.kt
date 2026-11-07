package app.atelier.engine

import kotlinx.serialization.Serializable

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
    val minDiameterRatio: Float = 0.15f,
    val renderMode: RenderMode = RenderMode.UniformGlaze,
    // Strichpfad
    val spacingJitter: Float = 0f,
    val jitterLateral: Float = 0f,
    val jitterLinear: Float = 0f,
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
        minDiameterRatio.coerceIn(0f, 1f),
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
    )

    internal fun ints(): IntArray {
        var flags = 0
        if (invertShape) flags = flags or FLAG_INVERT_SHAPE
        if (randomized) flags = flags or FLAG_RANDOMIZED
        if (flipX) flags = flags or FLAG_FLIP_X
        if (flipY) flags = flags or FLAG_FLIP_Y
        return intArrayOf(shape, grain, shapeInput.ordinal, grainMode.ordinal, count, flags, renderMode.ordinal)
    }

    companion object {
        const val MAX_COUNT = 16
        internal const val FLOAT_COUNT = 33
        internal const val INT_COUNT = 7
        private const val FLAG_INVERT_SHAPE = 1
        private const val FLAG_RANDOMIZED = 2
        private const val FLAG_FLIP_X = 4
        private const val FLAG_FLIP_Y = 8
    }
}

/** Graustufenbild für Form oder Körnung: weiß = volle Farbe bzw. volle Wirkung; Zeile 0 oben, ohne Padding. */
class BrushImage(val width: Int, val height: Int, val gray: ByteArray) {
    init {
        require(width > 0 && height > 0) { "Bildgröße muss positiv sein" }
        require(gray.size == width * height) { "Erwartet ${width * height} Bytes, erhalten ${gray.size}" }
    }
}
