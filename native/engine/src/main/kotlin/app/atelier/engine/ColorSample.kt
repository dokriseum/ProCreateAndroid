package app.atelier.engine

/**
 * Ergebnis der Pipette (Spec 05 §2): [argb] deckend (Farbe ohne Deckung), [alpha] die Deckung an der Stelle.
 * [inside] false, wenn der Punkt außerhalb der Leinwand lag; [serial] = Nummer der Anfrage.
 */
data class ColorSample(val argb: Int, val alpha: Float, val inside: Boolean, val serial: Long = 0L) {
    /** Nur Stellen mit Deckung liefern eine Farbe; durchsichtige ändern nichts. */
    val usable: Boolean get() = inside && alpha > 0f
}
