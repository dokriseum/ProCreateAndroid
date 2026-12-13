package app.atelier.core.document

/** Wofür ein Rückgängig-Schritt steht; die App zeigt dazu den Banner-Text (Spec 02 §7). */
enum class HistoryLabel {
    Stroke,
    AddLayer,
    DeleteLayer,
    DuplicateLayer,
    MoveLayer,
    MergeLayers,
    ClearLayer,
    Fill,
    Recolor,
    Visibility,
    Opacity,
    BlendMode,
    Lock,
    Rename,
    Background,
    InsertImage,
    Group,
    Flatten,
    AlphaLock,
    Assisted,
    AddText,
    EditText,
    Rasterize,
    Clipping,
    Reference,
    Mask,
    ApplyMask,
    Invert,
    FillLayer,
    Selection,
    CopyPaste,
    Transform,
    Adjustment,
    Private,
}

/** Ein Schritt der Historie (Architektur §6). */
sealed interface HistoryStep {
    val label: HistoryLabel
}

/**
 * Änderung am Dokument. [record] verweist auf gesicherte Pixel im Native-Kern (Leeren, Zusammenführen); entfernte
 * oder wiederkehrende Ebenen brauchen keinen, ihre Pixel hält der Kern, solange die Historie sie erreicht.
 */
data class DocumentStep(
    override val label: HistoryLabel,
    val before: Document,
    val after: Document,
    val record: Long? = null,
    /** Aufeinanderfolgende Schritte mit gleichem Schlüssel werden zu einem (z. B. Deckkraft-Regler ziehen). */
    val coalesceKey: Any? = null,
) : HistoryStep

/** Übernommener Pinselstrich: nur Pixel, das Dokument bleibt gleich. */
data class StrokeStep(val record: Long, val layerId: LayerId) : HistoryStep {
    override val label: HistoryLabel get() = HistoryLabel.Stroke
}

/**
 * Rückgängig/Wiederholen-Stapel mit fester Tiefe (Spec 10 §2: 250 Schritte auf High-End-Geräten).
 * Ein neuer Schritt verwirft alles Wiederholbare.
 */
class History(val capacity: Int = DEFAULT_CAPACITY) {
    private val undo = ArrayDeque<HistoryStep>()
    private val redo = ArrayDeque<HistoryStep>()

    init {
        require(capacity > 0) { "Kapazität muss positiv sein, war $capacity" }
    }

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    val undoCount: Int get() = undo.size
    val redoCount: Int get() = redo.size

    fun push(step: HistoryStep) {
        redo.clear()
        val top = undo.lastOrNull()
        if (step is DocumentStep && top is DocumentStep && step.coalesceKey != null && step.coalesceKey == top.coalesceKey) {
            undo[undo.lastIndex] = step.copy(before = top.before)
            return
        }
        undo.addLast(step)
        while (undo.size > capacity) undo.removeFirst()
    }

    /** Nimmt den jüngsten Schritt zurück; null, wenn es keinen gibt. */
    fun undo(): HistoryStep? = undo.removeLastOrNull()?.also { redo.addLast(it) }

    fun redo(): HistoryStep? = redo.removeLastOrNull()?.also { undo.addLast(it) }

    /** Verwirft den ältesten Schritt (Speicherbudget); false, wenn höchstens einer übrig ist. */
    fun dropOldest(): Boolean {
        if (undo.size <= 1) return false
        undo.removeFirst()
        return true
    }

    /** Ebenen, die ein Schritt noch zurückbringen kann – deren Pixel muss der Native-Kern behalten. */
    fun reachableLayers(current: Document): Set<LayerId> {
        val ids = current.allIds.toMutableSet()
        for (step in undo + redo) {
            when (step) {
                is DocumentStep -> {
                    ids += step.before.allIds
                    ids += step.after.allIds
                }
                is StrokeStep -> ids += step.layerId
            }
        }
        return ids
    }

    /** Pixel-Einträge, auf die ein Schritt verweist. */
    fun reachableRecords(): Set<Long> = (undo + redo).mapNotNullTo(mutableSetOf()) {
        when (it) {
            is DocumentStep -> it.record
            is StrokeStep -> it.record
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 250
    }
}
