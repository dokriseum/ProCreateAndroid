package app.atelier.core.io

/**
 * Fortschritt langer Arbeiten (Spec 13 §1.5). Wer liest oder schreibt, ruft [at] mindestens je Bild oder Ebene mit dem
 * erledigten Anteil 0..1. Ist die Arbeit abgebrochen, wirft [at] eine CancellationException; sie darf nicht als
 * Lesefehler abgefangen werden.
 */
fun interface WorkStep {
    fun at(fraction: Float)

    /** Abschnitt [index] von [count] als eigene Skala 0..1. */
    fun part(index: Int, count: Int): WorkStep = WorkStep { at((index + it.coerceIn(0f, 1f)) / count.coerceAtLeast(1)) }

    companion object {
        val None = WorkStep {}
    }
}
