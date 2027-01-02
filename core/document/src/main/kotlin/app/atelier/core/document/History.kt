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
    Paper,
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
    AddPage,
    MovePage,
    BackgroundPage,
    AddFrame,
    MoveFrame,
    BackgroundFrame,
    ForegroundFrame,
    Hold,
    DuplicateFrame,
    Tag,
    PasteMask,
    AddFilter,
    EditFilter,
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

    // Modus, in dem ein Schritt entstand (0 = keiner), für „Vereinfachtes Rückgängig" (R01 §8.3).
    private val undoGroups = ArrayDeque<Long>()
    private val redoGroups = ArrayDeque<Long>()

    init {
        require(capacity > 0) { "Kapazität muss positiv sein, war $capacity" }
    }

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    val undoCount: Int get() = undo.size
    val redoCount: Int get() = redo.size

    /** Legt [step] ab; [group] ≠ 0 kennzeichnet den Modus (z. B. eine Auswahl-Sitzung), in dem er entstand. */
    fun push(step: HistoryStep, group: Long = 0) {
        redo.clear()
        redoGroups.clear()
        val top = undo.lastOrNull()
        if (step is DocumentStep && top is DocumentStep && step.coalesceKey != null && step.coalesceKey == top.coalesceKey) {
            undo[undo.lastIndex] = step.copy(before = top.before)
            return
        }
        undo.addLast(step)
        undoGroups.addLast(group)
        while (undo.size > capacity) {
            undo.removeFirst()
            undoGroups.removeFirst()
        }
    }

    /** Modus des jüngsten bzw. nächsten wiederholbaren Schritts; 0 ohne. */
    val undoGroup: Long get() = undoGroups.lastOrNull() ?: 0
    val redoGroup: Long get() = redoGroups.lastOrNull() ?: 0

    /** Nimmt den jüngsten Schritt zurück; null, wenn es keinen gibt. */
    fun undo(): HistoryStep? = undo.removeLastOrNull()?.also {
        redo.addLast(it)
        redoGroups.addLast(undoGroups.removeLast())
    }

    fun redo(): HistoryStep? = redo.removeLastOrNull()?.also {
        undo.addLast(it)
        undoGroups.addLast(redoGroups.removeLast())
    }

    /** Jüngster Schritt, den Rückgängig zurücknähme. */
    val latest: HistoryStep? get() = undo.lastOrNull()

    /** Verwirft den jüngsten Schritt, ohne dass er wiederholbar wird (abgebrochene Füllung). */
    fun dropLatest() {
        if (undo.removeLastOrNull() != null) undoGroups.removeLast()
    }

    /** Verwirft den ältesten Schritt (Speicherbudget); false, wenn höchstens einer übrig ist. */
    fun dropOldest(): Boolean {
        if (undo.size <= 1) return false
        undo.removeFirst()
        undoGroups.removeFirst()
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
