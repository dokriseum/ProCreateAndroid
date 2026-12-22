package app.atelier.core.document

/**
 * Farbprofil einer Leinwand (Spec 01 §2, 05 §4), beim Erstellen gewählt. Gemalt wird immer in RGB; CMYK-Profile
 * zeigen die Leinwand in der Druckvorschau ([proofModel], native color_proof.h) und exportieren TIFF in CMYK.
 * Ohne ICC-Profile: die CMYK-Profile sind ein eigenes Druckmodell, keine genormten Druckbedingungen.
 */
enum class ColorProfile(val code: String, val proofModel: Int) {
    Srgb("srgb", 0),
    /** Generisches CMYK auf gestrichenem Papier, Gesamtfarbauftrag 300 %. */
    CmykCoated("cmyk-coated", 1),
    /** CMYK auf ungestrichenem Papier, Gesamtfarbauftrag 260 %. */
    CmykUncoated("cmyk-uncoated", 2),
    ;

    val cmyk: Boolean get() = proofModel != 0

    companion object {
        /** Unbekannte Codes (neuere App-Version) zählen als sRGB. */
        fun of(code: String?): ColorProfile = entries.firstOrNull { it.code == code } ?: Srgb
    }
}
