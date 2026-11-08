package app.atelier.canvas

import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.DocumentStep
import app.atelier.core.document.History
import app.atelier.core.document.HistoryLabel
import app.atelier.core.document.HistoryStep
import app.atelier.core.document.LayerId
import app.atelier.core.document.StrokeStep
import app.atelier.layers.LayerActions

/**
 * Hält das Dokument der geöffneten Leinwand samt Rückgängig-Historie und gibt jede Änderung in der richtigen
 * Reihenfolge an den Native-Kern weiter: beim Duplizieren erst der Stapel mit der neuen Ebene, dann die Pixel;
 * beim Zusammenführen erst die Pixel, dann der Stapel ohne die oberen Ebenen. Gesperrte Ebenen werden nicht
 * verändert, gelöscht, geleert oder zusammengeführt (Spec 04 §1).
 *
 * Rückgängig und Wiederholen (Architektur §6): erst den Stapel des Ziel-Zustands übernehmen (der Kern belebt dabei
 * entfernte Ebenen samt Pixeln wieder), dann gesicherte Pixel tauschen. Striche meldet der Kern über
 * [onStrokeCommitted]. Die Auswahl der aktiven Ebene ist kein Schritt.
 *
 * Nur auf dem Main-Thread benutzen.
 */
class CanvasController(
    initial: Document,
    private val renderer: DocumentRenderer,
    /** Standardname einer neuen Ebene zur laufenden Nummer, z. B. „Ebene 2". */
    private val layerName: (Int) -> String,
    private val onChange: (Document) -> Unit = {},
    /** Rückgängig/Wiederholen-Möglichkeiten haben sich geändert. */
    private val onHistoryChange: () -> Unit = {},
    capacity: Int = History.DEFAULT_CAPACITY,
) : LayerActions {
    var document: Document = initial
        private set

    private val history = History(capacity)
    private var nextRecord = FIRST_DOCUMENT_RECORD

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    init {
        renderer.setDocument(initial)
    }

    override fun addLayer() = change(HistoryLabel.AddLayer, document.addLayer(layerName(document.nextLayerNumber)))

    override fun select(id: LayerId) {
        val next = document.selectLayer(id)
        if (next != document) show(next)
    }

    override fun setVisible(id: LayerId, visible: Boolean) = change(HistoryLabel.Visibility, document.setVisible(id, visible))

    override fun setOpacity(id: LayerId, opacity: Float) =
        change(HistoryLabel.Opacity, document.setOpacity(id, opacity), coalesceKey = HistoryLabel.Opacity to id)

    override fun setBlendMode(id: LayerId, mode: BlendMode) = change(HistoryLabel.BlendMode, document.setBlendMode(id, mode))

    override fun setLocked(id: LayerId, locked: Boolean) = change(HistoryLabel.Lock, document.setLocked(id, locked))

    override fun rename(id: LayerId, name: String) {
        if (name.isNotBlank()) change(HistoryLabel.Rename, document.rename(id, name.trim()))
    }

    override fun setBackgroundVisible(visible: Boolean) =
        change(HistoryLabel.Background, document.setBackgroundVisible(visible))

    override fun move(id: LayerId, toIndex: Int) = change(HistoryLabel.MoveLayer, document.moveLayer(id, toIndex))

    override fun canDelete(id: LayerId): Boolean = document.layers.size > 1 && !isLocked(id)

    /** false, wenn die Ebene gesperrt oder die letzte ist. */
    override fun delete(id: LayerId): Boolean {
        if (!canDelete(id)) return false
        change(HistoryLabel.DeleteLayer, document.deleteLayer(id))
        return true
    }

    override fun duplicate(id: LayerId) {
        val next = document.duplicateLayer(id)
        change(HistoryLabel.DuplicateLayer, next)
        renderer.copyLayerPixels(id, next.activeLayerId)
    }

    override fun clear(id: LayerId): Boolean {
        if (isLocked(id)) return false
        val record = nextRecord++
        renderer.clearLayerPixels(id, record)
        push(DocumentStep(HistoryLabel.ClearLayer, document, document, record))
        return true
    }

    /**
     * Bild einfügen (Spec 09 §2): neue Ebene [name] über der aktiven mit [canvasPixels] (Leinwandgröße, RGBA8
     * premultiplied). Rückgängig entfernt die Ebene; Wiederholen belebt sie samt Pixeln wieder.
     */
    fun insertImage(name: String, canvasPixels: ByteArray) {
        change(HistoryLabel.InsertImage, document.addLayer(name))
        renderer.placeImage(document.activeLayerId, canvasPixels)
    }

    // --- ColorDrop (Spec 05 §3) ---

    private var fillActive = false

    /**
     * Vorschau einer Füllung der aktiven Ebene am Oberflächenpunkt; ersetzt eine laufende. false (und nichts
     * geschieht), wenn die Ebene gesperrt oder ausgeblendet ist.
     */
    fun previewFill(x: Float, y: Float, argb: Int, threshold: Float): Boolean {
        val layer = document.activeLayer
        if (layer.locked || !layer.visible) return false
        renderer.fillPreview(layer.id, x, y, argb, threshold)
        fillActive = true
        return true
    }

    /** Laufende Vorschau als Schritt „Füllen" übernehmen. */
    fun commitFill() {
        if (!fillActive) return
        fillActive = false
        val record = nextRecord++
        renderer.fillCommit(record)
        push(DocumentStep(HistoryLabel.Fill, document, document, record))
    }

    fun cancelFill() {
        if (!fillActive) return
        fillActive = false
        renderer.fillCancel()
    }

    override fun canMergeDown(id: LayerId): Boolean {
        val below = document.layerBelow(id) ?: return false
        return !isLocked(id) && !below.locked
    }

    override fun mergeDown(id: LayerId): Boolean {
        if (!canMergeDown(id)) return false
        return merge(listOf(document.layerBelow(id)!!.id, id))
    }

    /** Pinch über mehrere Ebenen: alles von der untersten bis zur obersten Ebene der Auswahl. */
    override fun merge(ids: Collection<LayerId>): Boolean {
        if (ids.size < 2) return false
        val result = document.mergeLayers(ids)
        if (result.sources.any { isLocked(it) }) return false
        val record = nextRecord++
        renderer.mergeLayerPixels(result.sources, result.target, record)
        change(HistoryLabel.MergeLayers, result.document, record = record)
        return true
    }

    /** Der Native-Kern hat einen Strich übernommen (Pixel-Eintrag [record]). */
    fun onStrokeCommitted(record: Long, layerId: LayerId) = push(StrokeStep(record, layerId))

    /** Nimmt den jüngsten Schritt zurück; liefert ihn für den Banner, null ohne Schritt. */
    fun undo(): HistoryStep? {
        val step = history.undo() ?: return null
        when (step) {
            is DocumentStep -> {
                document = keepIdsUnique(step.before)
                renderer.setDocument(document)
                step.record?.let(renderer::swapPixels)
                onChange(document)
            }
            is StrokeStep -> renderer.swapPixels(step.record)
        }
        onHistoryChange()
        return step
    }

    fun redo(): HistoryStep? {
        val step = history.redo() ?: return null
        when (step) {
            is DocumentStep -> {
                document = keepIdsUnique(step.after)
                renderer.setDocument(document)
                step.record?.let(renderer::swapPixels)
                onChange(document)
            }
            is StrokeStep -> renderer.swapPixels(step.record)
        }
        onHistoryChange()
        return step
    }

    /**
     * Hält die Historie im Speicherbudget: verwirft älteste Schritte, solange der Kern mehr als [budgetBytes] für
     * Snapshots meldet. Die Meldung hinkt einen Frame hinterher; daher höchstens einen Schritt je Aufruf.
     */
    fun enforceBudget(historyBytes: Long, budgetBytes: Long) {
        if (historyBytes > budgetBytes && history.dropOldest()) {
            retain()
            onHistoryChange()
        }
    }

    private fun isLocked(id: LayerId): Boolean = document.layer(id)?.locked == true

    /**
     * Ein früherer Zustand trägt auch einen früheren Id-Zähler. Würde er übernommen, bekäme die nächste neue Ebene
     * eine Id, deren Pixel der Kern womöglich noch für die Historie aufbewahrt – sie erschiene mit fremdem Inhalt.
     * Daher bleibt der Zähler beim höchsten Stand.
     */
    private fun keepIdsUnique(target: Document): Document =
        if (target.nextLayerId >= document.nextLayerId) target else target.copy(nextLayerId = document.nextLayerId)

    private fun change(label: HistoryLabel, next: Document, record: Long? = null, coalesceKey: Any? = null) {
        if (next == document && record == null) return
        val before = document
        show(next)
        push(DocumentStep(label, before, next, record, coalesceKey))
    }

    private fun show(next: Document) {
        document = next
        renderer.setDocument(next)
        onChange(next)
    }

    private fun push(step: HistoryStep) {
        history.push(step)
        retain()
        onHistoryChange()
    }

    /** Teilt dem Kern mit, was die Historie noch erreicht; nicht mehr Wiederholbares wird dort frei. */
    private fun retain() = renderer.retainHistory(history.reachableLayers(document), history.reachableRecords())

    companion object {
        /** Eigene Nummern für Pixel-Einträge; Striche nummeriert der Kern ab 1 (Renderer::kFirstDocumentRecord). */
        const val FIRST_DOCUMENT_RECORD = 1L shl 40
    }
}
