package app.atelier.core.document

/** Art der Anpassung (Spec 07). Reihenfolge = Code im Native-Kern (atelier::AdjustKind). */
enum class AdjustmentKind {
    HueSaturationBrightness,
    ColorBalance,
    Curves,
    GradientMap,
    GaussianBlur,
    MotionBlur,
    Sharpen,
    Noise,
    PerspectiveBlur,
    Bloom,
    Glitch,
    Halftone,
    ChromaticAberration,
    Clone,
    Liquify,
    Posterize,
    BlackWhite,
    Temperature,
    Vibrance,
    Outline,
    LineArt,
    Pixelate,
    ;

    /** Farbanpassung (sonst Filter), wie die Gruppen im Menü. */
    val isColor: Boolean get() = ordinal <= GradientMap.ordinal || ordinal in Posterize.ordinal..Vibrance.ordinal

    /** Werkzeug mit eigenem Verhalten (Klonen, Verflüssigen) statt Filter: eigene Gruppe im Menü. */
    val isTool: Boolean get() = this == Clone || this == Liquify
}

/**
 * Parameter einer Anpassung für den Native-Kern: [values] wie bei atelier::AdjustParams beschrieben (höchstens 12),
 * [lut] für Kurven (4 × 256: Gesamt, Rot, Grün, Blau) bzw. Verlaufsumsetzung (256 × RGB).
 */
class AdjustmentParams(val kind: AdjustmentKind, val values: FloatArray, val lut: FloatArray? = null) {
    init {
        require(values.size <= 12) { "Höchstens 12 Werte" }
    }
}
