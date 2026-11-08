package app.atelier.core.io

import app.atelier.core.document.Background
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.RasterLayer
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * `manifest.json` einer Leinwand (Spec 09 §1): Formatversion, Leinwand-Metadaten, Ebenen samt ihrer Tile-Dateien
 * und die Farben der Leinwand. Tile-Dateien tragen die Revision im Namen (`<x>_<y>-<revision>.lz4`): eine
 * Speicherung schreibt neue Dateien und tauscht erst zum Schluss das Manifest – ein Abbruch hinterlässt immer
 * einen vollständigen alten oder neuen Stand.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CanvasManifest(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    /** App-Version, die zuletzt gespeichert hat (Diagnose). */
    val app: String = "",
    val id: String,
    val name: String = "",
    val created: Long = 0,
    val modified: Long = 0,
    /** Zählt die Speicherungen; Teil der Tile-Dateinamen. */
    val revision: Long = 0,
    val width: Int,
    val height: Int,
    /** Auflösung für Druck und Maße in mm/in (Spec 01 §2); ändert keine Pixel. */
    val dpi: Int = DEFAULT_DPI,
    val tileSize: Int = TILE_SIZE,
    val background: ManifestBackground = ManifestBackground(),
    /** Von unten nach oben. */
    val layers: List<ManifestLayer>,
    val activeLayer: Long,
    val nextLayerNumber: Int,
    val nextLayerId: Long,
    val colors: CanvasColors? = null,
) {
    fun toDocument(): Document = Document(
        id = DocumentId(id),
        width = width,
        height = height,
        layers = layers.map { it.toLayer() },
        activeLayerId = LayerId(activeLayer),
        background = Background(background.color, background.visible),
        nextLayerNumber = nextLayerNumber,
        nextLayerId = nextLayerId,
    )

    companion object {
        const val FORMAT = "atelier-canvas"
        const val VERSION = 1
        const val TILE_SIZE = 256
        const val DEFAULT_DPI = 132
    }
}

@Serializable
data class ManifestBackground(val color: Int = Background.WHITE, val visible: Boolean = true)

@Serializable
data class ManifestLayer(
    val id: Long,
    val name: String,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    /** [BlendMode.code]; unbekannte Werte werden zu Normal. */
    val blendMode: Int = 0,
    val locked: Boolean = false,
    /** Tile „x_y" → Dateiname unter `layers/<id>/tiles/`; leere Tiles fehlen. */
    val tiles: Map<String, String> = emptyMap(),
) {
    fun toLayer() = RasterLayer(
        id = LayerId(id),
        name = name,
        visible = visible,
        opacity = opacity.coerceIn(0f, 1f),
        blendMode = BlendMode.entries.firstOrNull { it.code == blendMode } ?: BlendMode.Normal,
        locked = locked,
    )
}

/**
 * Farben der Leinwand (Spec 05 §1: Verlauf pro Kunstwerk): Primär- und Sekundärfarbe als Farbton (0..360),
 * Sättigung und Helligkeit, dazu der Verlauf als ARGB, neueste zuerst.
 */
@Serializable
data class CanvasColors(
    val primary: List<Float>,
    val secondary: List<Float>,
    val history: List<Int> = emptyList(),
)
