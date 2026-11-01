package app.atelier.debug

/** Einordnung eines Latenzwerts in die Budgets aus Spec 10 §2 (Stift-zu-Pixel, ohne Vorhersage). */
enum class LatencyRating {
    /** Im Budget der High-End-Klasse. */
    WithinHighEnd,

    /** Über High-End, aber innerhalb der Grenze für Mittelklasse-Geräte. */
    WithinMidRange,

    /** Über der Mittelklasse-Grenze. */
    OverBudget,
}

object LatencyBudget {
    const val HIGH_END_MS = 25.0
    const val MID_RANGE_MS = 40.0

    fun rate(latencyMs: Double): LatencyRating = when {
        latencyMs <= HIGH_END_MS -> LatencyRating.WithinHighEnd
        latencyMs <= MID_RANGE_MS -> LatencyRating.WithinMidRange
        else -> LatencyRating.OverBudget
    }
}
