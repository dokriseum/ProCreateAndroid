package app.atelier.core.document

/**
 * Füllmethode einer Ebene (Spec 04 §5), gruppiert wie im Referenzprodukt.
 * [code] entspricht `atelier::BlendMode` im Native-Kern und wird gespeichert: Werte nie umnummerieren.
 */
enum class BlendMode(val code: Int) {
    Normal(0),

    // Abdunkeln
    Multiply(1),
    Darken(2),

    /** Formel im Referenzprodukt undokumentiert; vorläufig wie [Darken] (Spec 04, offene Frage). */
    Shade(3),
    ColorBurn(4),
    LinearBurn(5),
    DarkerColor(6),

    // Aufhellen
    Lighten(7),
    Screen(8),
    ColorDodge(9),

    /** „Linear abwedeln (Hinzufügen)". */
    LinearDodge(10),
    LighterColor(11),

    // Kontrast
    Overlay(12),
    SoftLight(13),
    HardLight(14),
    VividLight(15),
    LinearLight(16),
    PinLight(17),
    HardMix(18),

    // Differenz
    Difference(19),
    Exclusion(20),
    Subtract(21),
    Divide(22),

    // Farbe
    Hue(23),
    Saturation(24),
    Color(25),
    Luminosity(26),
    ;

    companion object {
        /** Unbekannte Codes (z. B. aus neueren Dateien) fallen auf [Normal] zurück. */
        fun fromCode(code: Int): BlendMode = entries.firstOrNull { it.code == code } ?: Normal
    }
}
