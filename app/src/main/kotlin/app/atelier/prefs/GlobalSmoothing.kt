package app.atelier.prefs

import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.engine.BrushStyle

/**
 * Globale Stabilisierung und Bewegungsfilterung (Spec 02 §4.2) wirken zusätzlich zu den Werten des Pinsels: zwei
 * Anteile a und b ergeben 1 − (1 − a)(1 − b), ein Pinsel ohne Glättung bekommt also genau den globalen Wert, und
 * keiner der beiden kann den anderen abschwächen. Der Ausdruck kommt von der stärkeren Bewegungsfilterung.
 */
fun BrushStyle.withGlobalSmoothing(prefs: InterfaceSettings): BrushStyle {
    if (prefs.stabilization <= 0f && prefs.motionFilter <= 0f) return this
    return copy(
        stabilization = combine(stabilization, prefs.stabilization),
        motionFilter = combine(motionFilter, prefs.motionFilter),
        motionExpression = if (prefs.motionFilter > motionFilter) prefs.motionExpression else motionExpression,
    )
}

/** Lasso-Füllung (Spec 13 §3.1): der Schalter der App gilt für alle Pinsel, sonst entscheidet der Pinsel. */
fun BrushStyle.withLasso(prefs: InterfaceSettings): BrushStyle {
    val fill = lassoFill || prefs.lassoFill
    return if (fill) copy(lassoFill = true, lassoOutline = prefs.lassoOutline) else this
}

private fun combine(a: Float, b: Float): Float = 1f - (1f - a.coerceIn(0f, 1f)) * (1f - b.coerceIn(0f, 1f))

/**
 * Durchmesser in Leinwandpixeln für den nächsten Strich. Mit dynamischem Pinselskalieren (Spec 02 §4) bezieht sich
 * die Größe auf den Bildschirm: bei Zoom 200 % malt derselbe Sliderwert halb so breit auf der Leinwand.
 */
fun strokeDiameter(diameter: Float, viewScale: Float, dynamic: Boolean): Float =
    if (dynamic && viewScale > 0f) (diameter / viewScale).coerceAtLeast(MIN_DIAMETER) else diameter

private const val MIN_DIAMETER = 0.5f
