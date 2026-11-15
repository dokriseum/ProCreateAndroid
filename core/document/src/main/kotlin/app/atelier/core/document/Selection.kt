package app.atelier.core.document

/** Änderung der Auswahl (Spec 06 §1); Punkte in Oberflächenkoordinaten wie die Eingabe. */
sealed interface SelectionOp {
    /** Geschlossene Fläche (Freihand, Rechteck, Ellipse): x/y abwechselnd. */
    class Polygon(val points: FloatArray, val subtract: Boolean = false) : SelectionOp {
        init {
            require(points.size >= 6 && points.size % 2 == 0) { "Ein Polygon braucht mindestens drei Punkte" }
        }
    }

    /** Automatisch: zusammenhängende Fläche um ([x], [y]) in der aktiven bzw. Referenz-Ebene. */
    data class Flood(val x: Float, val y: Float, val threshold: Float, val subtract: Boolean = false) : SelectionOp

    /** Umkehren; ohne Auswahl wird alles ausgewählt. */
    data object Invert : SelectionOp

    /** Auswahl aufheben. */
    data object Clear : SelectionOp

    data object All : SelectionOp

    /** Weiche Kante mit [radius] Leinwandpixeln, vom Stand vor dem Regler aus. */
    data class Feather(val radius: Float) : SelectionOp

    /** Deckung einer Ebene (Spec 04: Auswählen). */
    data class FromLayer(val layer: LayerId, val subtract: Boolean = false) : SelectionOp

    /** Gespeicherte Auswahl: Maske in Leinwandgröße, 1 Byte je Pixel. */
    class Load(val mask: ByteArray) : SelectionOp
}
