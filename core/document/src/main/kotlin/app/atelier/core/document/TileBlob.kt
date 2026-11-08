package app.atelier.core.document

/**
 * Gespeichertes Tile einer Ebene (Spec 09 §1): [tile] = Index im 256er-Raster (y · Spalten + x), [data] die
 * komprimierten Pixel im Format des Native-Kerns; leer = das Tile ist leer.
 */
class TileBlob(val layer: LayerId, val tile: Int, val data: ByteArray) {
    val empty: Boolean get() = data.isEmpty()

    override fun equals(other: Any?) =
        other is TileBlob && other.layer == layer && other.tile == tile && other.data.contentEquals(data)

    override fun hashCode() = (layer.hashCode() * 31 + tile) * 31 + data.contentHashCode()

    override fun toString() = "TileBlob($layer, $tile, ${data.size} B)"

    companion object {
        /** Kantenlänge eines Tiles in Pixeln (wie im Native-Kern). */
        const val SIZE = 256

        fun columns(width: Int) = (width + SIZE - 1) / SIZE
    }
}
