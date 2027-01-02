package app.atelier.layers

import app.atelier.core.document.Document
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import app.atelier.core.document.Placement
import kotlin.math.roundToInt

/** Zeile des Panels: eine Ebene (auch Gruppe) oder die Maske ihrer Ebene [layer]. */
internal data class PanelRow(val layer: Layer, val depth: Int, val mask: Boolean = false) {
    val key: String get() = if (mask) "mask-${layer.id}" else "layer-${layer.id}"
}

/** Sichtbare Zeilen von oben nach unten; Inhalt eingeklappter Gruppen fehlt, Masken stehen unter ihrer Ebene. */
internal fun rowsOf(document: Document): List<PanelRow> {
    val rows = mutableListOf<PanelRow>()
    for (layer in document.layers.asReversed()) {
        val ancestors = generateSequence(layer.parentId) { document.layer(it)?.parentId }
        if (ancestors.any { document.layer(it)?.collapsed == true }) continue
        val depth = document.depth(layer.id)
        rows += PanelRow(layer, depth)
        if (layer.mask != null) rows += PanelRow(layer, depth + 1, mask = true)
    }
    return rows
}

/**
 * Umsortieren durch Ziehen (Spec 04 §1, Spec 13 §5.1): die Zeile [start] samt ihrer Maske und dem sichtbaren Inhalt einer
 * Gruppe bewegt sich als Block über die übrigen Zeilen. Wege sind in Zeilenhöhen angegeben.
 */
internal class RowDrag(document: Document, private val rows: List<PanelRow>, val start: Int) {
    val id: LayerId = rows[start].layer.id

    /** Zeilen des Blocks. */
    val size: Int = rows.drop(start).takeWhile { it.layer.id == id || document.isInside(it.layer.id, id) }.size

    private val rest = rows.filterIndexed { i, _ -> i !in this }

    operator fun contains(row: Int): Boolean = row in start until start + size

    /** Wohin die Ebene käme, und wie tief sie dort eingerückt ist. */
    data class Target(val anchor: LayerId, val placement: Placement, val depth: Int)

    /** Platz des Blocks nach dem Loslassen: Zahl der übrigen Zeilen über ihm. Zwischen Ebene und Maske passt nichts. */
    fun slot(offset: Float): Int {
        val slot = (start + offset.roundToInt()).coerceIn(0, rest.size)
        if (rest.getOrNull(slot)?.mask != true) return slot
        return if (slot < start) slot - 1 else slot + 1
    }

    /** Ziel für [slot]; null, wenn sich nichts ändert. */
    fun target(slot: Int): Target? {
        if (slot < start) return rest[slot].let { Target(it.layer.id, Placement.Above, it.depth) }
        if (slot == start) return null
        val above = rest[slot - 1]
        // Unter eine aufgeklappte Gruppe gezogen: oberstes Kind der Gruppe.
        if (above.layer.isGroup && !above.layer.collapsed) return Target(above.layer.id, Placement.Into, above.depth + 1)
        return Target(above.layer.id, Placement.Below, if (above.mask) above.depth - 1 else above.depth)
    }

    /** Um so viele Zeilen rückt die übrige Zeile [row] weg, damit beim Platz [slot] eine Lücke steht. */
    fun shift(row: Int, slot: Int): Int {
        val index = if (row < start) row else row - size
        return index + (if (index >= slot) size else 0) - row
    }

    /** Zeile, über deren Mitte die gezogene liegt: dort gehalten, bildet Loslassen eine Gruppe. */
    fun onto(offset: Float): LayerId? {
        val position = start + offset
        val nearest = position.roundToInt()
        if (nearest in this || kotlin.math.abs(position - nearest) >= ONTO_FRACTION) return null
        return rows.getOrNull(nearest)?.layer?.id
    }

    private companion object {
        /** Anteil der Zeilenhöhe um die Mitte, der als „auf die Ebene" zählt. */
        const val ONTO_FRACTION = 0.3f
    }
}
