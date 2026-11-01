package app.atelier.canvas

import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.LayerId
import app.atelier.layers.LayerActions

/**
 * Hält das Dokument der geöffneten Leinwand und gibt jede Änderung in der richtigen Reihenfolge an den
 * Native-Kern weiter: beim Duplizieren erst der Stapel mit der neuen Ebene, dann die Pixel; beim Zusammenführen
 * erst die Pixel, dann der Stapel ohne die oberen Ebenen. Gesperrte Ebenen werden nicht verändert, gelöscht,
 * geleert oder zusammengeführt (Spec 04 §1).
 *
 * Nur auf dem Main-Thread benutzen. Undo/Redo setzt hier an (M1-UI-01).
 */
class CanvasController(
    initial: Document,
    private val renderer: DocumentRenderer,
    /** Standardname einer neuen Ebene zur laufenden Nummer, z. B. „Ebene 2". */
    private val layerName: (Int) -> String,
    private val onChange: (Document) -> Unit = {},
) : LayerActions {
    var document: Document = initial
        private set

    init {
        renderer.setDocument(initial)
    }

    override fun addLayer() = apply(document.addLayer(layerName(document.nextLayerNumber)))

    override fun select(id: LayerId) = apply(document.selectLayer(id))

    override fun setVisible(id: LayerId, visible: Boolean) = apply(document.setVisible(id, visible))

    override fun setOpacity(id: LayerId, opacity: Float) = apply(document.setOpacity(id, opacity))

    override fun setBlendMode(id: LayerId, mode: BlendMode) = apply(document.setBlendMode(id, mode))

    override fun setLocked(id: LayerId, locked: Boolean) = apply(document.setLocked(id, locked))

    override fun rename(id: LayerId, name: String) {
        if (name.isNotBlank()) apply(document.rename(id, name.trim()))
    }

    override fun setBackgroundVisible(visible: Boolean) = apply(document.setBackgroundVisible(visible))

    override fun move(id: LayerId, toIndex: Int) = apply(document.moveLayer(id, toIndex))

    override fun canDelete(id: LayerId): Boolean = document.layers.size > 1 && !isLocked(id)

    /** false, wenn die Ebene gesperrt oder die letzte ist. */
    override fun delete(id: LayerId): Boolean {
        if (!canDelete(id)) return false
        apply(document.deleteLayer(id))
        return true
    }

    override fun duplicate(id: LayerId) {
        val next = document.duplicateLayer(id)
        apply(next)
        renderer.copyLayerPixels(id, next.activeLayerId)
    }

    override fun clear(id: LayerId): Boolean {
        if (isLocked(id)) return false
        renderer.clearLayerPixels(id)
        return true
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
        renderer.mergeLayerPixels(result.sources, result.target)
        apply(result.document)
        return true
    }

    private fun isLocked(id: LayerId): Boolean = document.layer(id)?.locked == true

    private fun apply(next: Document) {
        if (next == document) return
        document = next
        renderer.setDocument(next)
        onChange(next)
    }
}
