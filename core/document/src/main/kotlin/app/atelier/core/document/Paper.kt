package app.atelier.core.document

/**
 * Papier einer Leinwand (Spec 13 §3.2): eine Textur, die fest auf der Leinwand liegt und allen Pinseln Körnung gibt.
 * Seine Farbe ist die Hintergrundfarbe ([Background.color]). Anteile 0..1; Werte außerhalb werden begrenzt ([of]).
 */
data class Paper(
    /** Name einer Körnung: eingebaut oder eigenes Bild der Bildablage. */
    val texture: String,
    /** Leinwandpixel je Bildpixel. */
    val scale: Float = 1f,
    /** Wie viel Farbe die tiefsten Stellen abweisen. */
    val strength: Float = 0.6f,
    /** Zahnung: 0 = weicher, 1 = harter Übergang zwischen Erhebung und Vertiefung. */
    val tooth: Float = 0.3f,
    /** Wie deutlich das Papier unter dem Bild zu sehen ist; 0 = gar nicht. */
    val visibility: Float = 0.5f,
) {
    init {
        require(texture.isNotEmpty()) { "Papier braucht eine Textur" }
        require(scale in MIN_SCALE..MAX_SCALE) { "Größe in $MIN_SCALE..$MAX_SCALE, war $scale" }
        require(strength in 0f..1f && tooth in 0f..1f && visibility in 0f..1f) { "Anteile liegen in 0..1" }
    }

    companion object {
        const val MIN_SCALE = 0.25f
        const val MAX_SCALE = 4f

        fun of(texture: String, scale: Float, strength: Float, tooth: Float, visibility: Float): Paper? {
            if (texture.isEmpty() || listOf(scale, strength, tooth, visibility).any { !it.isFinite() }) return null
            return Paper(
                texture, scale.coerceIn(MIN_SCALE, MAX_SCALE), strength.coerceIn(0f, 1f), tooth.coerceIn(0f, 1f), visibility.coerceIn(0f, 1f),
            )
        }
    }
}
