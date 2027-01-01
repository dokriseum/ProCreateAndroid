package app.atelier.core.document

/** Durchpausen wirkt auf dieser Leinwand: nicht beim Animieren (dort zeigt es die Zwiebelhaut) und nicht auf 3D-Modellen. */
val Document.canTrace: Boolean get() = !animationAssist && scene3D == null

/**
 * Durchpausen (Spec 13 §2.2), nur für die Anzeige: Deckkraft-Faktor aller Ebenen, die hinter die aktive zurücktreten,
 * bei [strength] 0 (aus) bis 1. Voll bleiben die aktive Ebene, ihr Inhalt (Gruppe) und die Gruppen, in denen sie liegt.
 * Jede Ebene wird höchstens einmal abgeschwächt: eine Gruppe als Ganzes, bei „Durchreichen" ihr Inhalt, damit dessen
 * Füllmethoden weiter auf das Bild darunter wirken.
 */
fun Document.traceFactors(strength: Float): Map<LayerId, Float> {
    if (!(strength > 0f) || !canTrace) return emptyMap()
    val factor = 1f - strength.coerceAtMost(1f)
    fun outside(id: LayerId) = id != activeLayerId && !isInside(activeLayerId, id) && !isInside(id, activeLayerId)
    fun asWhole(layer: Layer) = outside(layer.id) && !(layer.isGroup && layer.passThrough)
    return layers.filter { layer ->
        asWhole(layer) && generateSequence(layer.parentId?.let(::layer)) { it.parentId?.let(::layer) }.none(::asWhole)
    }.associate { it.id to factor }
}
