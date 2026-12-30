package app.atelier.core.document

/** Was eine Füllung begrenzt (Spec 13 §4.1); gefüllt wird immer die aktive Ebene. [code] kennt der Native-Kern. */
enum class FillBoundary(val code: Int) {
    /** Nur die Linien der aktiven Ebene. */
    Layer(0),

    /** Die Referenz-Ebene; ohne eine die aktive Ebene. */
    Reference(1),

    /** Alles Sichtbare samt Hintergrund. */
    Visible(2),
}

/** Einstellungen der Füllung neben dem Schwellwert. */
data class FillOptions(
    val boundary: FillBoundary = FillBoundary.Reference,
    /** Lückenschluss: Öffnungen bis zu dieser Breite in Leinwandpixeln halten die Füllung auf; 0 = aus. */
    val gapPx: Int = 0,
    /** Mit Symmetrie füllt ein Tropfen auch die gespiegelten Stellen. */
    val mirror: Boolean = false,
) {
    companion object {
        const val MAX_GAP_PX = 32
    }
}
