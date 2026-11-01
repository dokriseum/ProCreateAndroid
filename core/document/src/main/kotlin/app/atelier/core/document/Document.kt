package app.atelier.core.document

/**
 * Leinwand mit Ebenenstapel (Architektur §5, Spec 04). Unveränderlich: jede Operation liefert ein neues
 * Dokument. Das ist die Grundlage für Undo/Redo (M1-UI-01) und für den Abgleich mit dem Native-Kern, der
 * den Stapel nach jeder Änderung vollständig erhält.
 *
 * Noch nicht enthalten (folgen mit den jeweiligen Paketen): DPI, Farbprofil, Bittiefe, Gruppen,
 * Hilfslinien, Animation, gespeicherte Auswahlen.
 */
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

    fun setBackgroundVisible(visible: Boolean): Document = copy(background = background.copy(visible = visible))

    fun setBackgroundColor(argb: Int): Document = copy(background = background.copy(color = argb))

    private fun update(id: LayerId, change: (RasterLayer) -> RasterLayer): Document {
        requireLayer(id)
        return copy(layers = layers.map { if (it.id == id) change(it) else it })
    }

    private fun requireLayer(id: LayerId) {
        require(layers.any { it.id == id }) { "Ebene $id gehört nicht zum Dokument" }
    }

    companion object {
        /** Neue Leinwand wie im Referenzprodukt: eine leere Ebene auf weißem Hintergrund. */
        fun create(id: DocumentId, width: Int, height: Int, firstLayerName: String): Document {
            val first = RasterLayer(LayerId(1), firstLayerName)
            return Document(id, width, height, listOf(first), first.id)
        }
    }
}
