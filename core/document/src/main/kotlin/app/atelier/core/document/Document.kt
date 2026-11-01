package app.atelier.core.document

/**
 * Leinwand mit Ebenenstapel (Architektur §5, Spec 04). Unveränderlich: jede Operation liefert ein neues
 * Dokument. Das ist die Grundlage für Undo/Redo (M1-UI-01) und für den Abgleich mit dem Native-Kern, der
 * den Stapel nach jeder Änderung vollständig erhält.
 *
 * Noch nicht enthalten (folgen mit den jeweiligen Paketen): DPI, Farbprofil, Bittiefe, Gruppen,
 * Hilfslinien, Animation, gespeicherte Auswahlen.
 */
/** Ergebnis von [Document.mergeLayers]: neues Dokument, Quellebenen (unten nach oben) und Zielebene. */
data class MergeResult(val document: Document, val sources: List<LayerId>, val target: LayerId)

data class Document(
    val id: DocumentId,
    val width: Int,
    val height: Int,
    /** Von unten nach oben; mindestens eine Ebene. */
    val layers: List<RasterLayer>,
    val activeLayerId: LayerId,
    val background: Background = Background(),
    /** Nummer für den Standardnamen der nächsten neuen Ebene („Ebene 2" …). */
    val nextLayerNumber: Int = layers.size + 1,
    /** Nächste freie LayerId; Ids werden nie wiederverwendet, auch nicht nach dem Löschen. */
    val nextLayerId: Long = (layers.maxOfOrNull { it.id.value } ?: 0L) + 1,
) {
    init {
        require(width > 0 && height > 0) { "Leinwandgröße muss positiv sein: ${width}x$height" }
        require(layers.isNotEmpty()) { "Ein Dokument hat mindestens eine Ebene" }
        require(layers.map { it.id }.toSet().size == layers.size) { "LayerIds müssen eindeutig sein" }
        require(layers.any { it.id == activeLayerId }) { "Aktive Ebene $activeLayerId gehört nicht zum Dokument" }
        require(layers.all { it.id.value < nextLayerId }) { "nextLayerId $nextLayerId ist bereits vergeben" }
    }

    val activeLayer: RasterLayer
        get() = layers.first { it.id == activeLayerId }

    val activeIndex: Int
        get() = layers.indexOfFirst { it.id == activeLayerId }

    fun layer(id: LayerId): RasterLayer? = layers.firstOrNull { it.id == id }

    /** Neue, leere Ebene direkt über der aktiven (Spec 04 §1: „+"); sie wird aktiv. */
    fun addLayer(name: String): Document {
        val layer = RasterLayer(LayerId(nextLayerId), name)
        val updated = layers.toMutableList().apply { add(activeIndex + 1, layer) }
        return copy(
            layers = updated,
            activeLayerId = layer.id,
            nextLayerNumber = nextLayerNumber + 1,
            nextLayerId = nextLayerId + 1,
        )
    }

    fun selectLayer(id: LayerId): Document {
        requireLayer(id)
        return if (id == activeLayerId) this else copy(activeLayerId = id)
    }

    fun setVisible(id: LayerId, visible: Boolean): Document = update(id) { it.copy(visible = visible) }

    /** Deckkraft wird auf 0..1 begrenzt. */
    fun setOpacity(id: LayerId, opacity: Float): Document = update(id) { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    fun setBlendMode(id: LayerId, mode: BlendMode): Document = update(id) { it.copy(blendMode = mode) }

    fun setLocked(id: LayerId, locked: Boolean): Document = update(id) { it.copy(locked = locked) }

    fun rename(id: LayerId, name: String): Document = update(id) { it.copy(name = name) }

    /**
     * Entfernt die Ebene. Die letzte verbleibende Ebene und gesperrte Ebenen lassen sich nicht löschen. War sie aktiv,
     * wird die darunterliegende aktiv (bzw. die neue unterste).
     */
    fun deleteLayer(id: LayerId): Document {
        val index = indexOf(id)
        require(layers.size > 1) { "Die letzte Ebene kann nicht gelöscht werden" }
        require(!layers[index].locked) { "Gesperrte Ebene kann nicht gelöscht werden" }
        val remaining = layers.filterNot { it.id == id }
        val active = if (id == activeLayerId) remaining[(index - 1).coerceAtLeast(0)].id else activeLayerId
        return copy(layers = remaining, activeLayerId = active)
    }

    /**
     * Kopie direkt über der Ebene, mit allen Eigenschaften und demselben Namen; sie wird aktiv.
     * Die Pixel kopiert der Native-Kern (DocumentRenderer.copyLayerPixels nach dem Abgleich).
     */
    fun duplicateLayer(id: LayerId): Document {
        val index = indexOf(id)
        val copy = layers[index].copy(id = LayerId(nextLayerId), locked = false)
        return copy(
            layers = layers.toMutableList().apply { add(index + 1, copy) },
            activeLayerId = copy.id,
            nextLayerId = nextLayerId + 1,
        )
    }

    /** Verschiebt die Ebene an Position [toIndex] (0 = ganz unten); begrenzt auf gültige Positionen. */
    fun moveLayer(id: LayerId, toIndex: Int): Document {
        val from = indexOf(id)
        val target = toIndex.coerceIn(0, layers.lastIndex)
        if (from == target) return this
        val moved = layers.toMutableList().apply { add(target, removeAt(from)) }
        return copy(layers = moved)
    }

    /** Untere Nachbarebene, mit der „Nach unten zusammenführen" vereint; null für die unterste. */
    fun layerBelow(id: LayerId): RasterLayer? = layers.getOrNull(indexOf(id) - 1)

    /**
     * Führt die Ebenen von der untersten bis zur obersten der Auswahl zusammen (Pinch über mehrere Ebenen,
     * Spec 04 §1, R02 §6: alles dazwischen gehört dazu). Ergebnis ist die untere Ebene mit ihrem Namen; Deckkraft und
     * Füllmethoden sind eingebacken (Normal, 100 %), die Pixel setzt der Native-Kern zusammen
     * (DocumentRenderer.mergeLayerPixels vor dem Abgleich). Gibt das Dokument und die Quellebenen zurück.
     */
    fun mergeLayers(ids: Collection<LayerId>): MergeResult {
        require(ids.size >= 2) { "Zusammenführen braucht mindestens zwei Ebenen" }
        val indices = ids.map { indexOf(it) }
        val first = indices.min()
        val last = indices.max()
        val sources = layers.subList(first, last + 1)
        val target = sources.first().copy(visible = true, opacity = 1f, blendMode = BlendMode.Normal)
        val removed = sources.drop(1).map { it.id }.toSet()
        val merged = layers.mapNotNull {
            when {
                it.id == target.id -> target
                it.id in removed -> null
                else -> it
            }
        }
        val active = if (activeLayerId in removed) target.id else activeLayerId
        return MergeResult(copy(layers = merged, activeLayerId = active), sources.map { it.id }, target.id)
    }

    /** „Nach unten zusammenführen" (Spec 04 §3): die Ebene mit ihrer unteren Nachbarin. */
    fun mergeDown(id: LayerId): MergeResult {
        val below = requireNotNull(layerBelow(id)) { "Unter der untersten Ebene gibt es nichts zum Zusammenführen" }
        return mergeLayers(listOf(below.id, id))
    }

    fun setBackgroundVisible(visible: Boolean): Document = copy(background = background.copy(visible = visible))

    fun setBackgroundColor(argb: Int): Document = copy(background = background.copy(color = argb))

    private fun update(id: LayerId, change: (RasterLayer) -> RasterLayer): Document {
        requireLayer(id)
        return copy(layers = layers.map { if (it.id == id) change(it) else it })
    }

    private fun requireLayer(id: LayerId) {
        require(layers.any { it.id == id }) { "Ebene $id gehört nicht zum Dokument" }
    }

    private fun indexOf(id: LayerId): Int {
        val index = layers.indexOfFirst { it.id == id }
        require(index >= 0) { "Ebene $id gehört nicht zum Dokument" }
        return index
    }

    companion object {
        /** Neue Leinwand wie im Referenzprodukt: eine leere Ebene auf weißem Hintergrund. */
        fun create(id: DocumentId, width: Int, height: Int, firstLayerName: String): Document {
            val first = RasterLayer(LayerId(1), firstLayerName)
            return Document(id, width, height, listOf(first), first.id)
        }
    }
}
