package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import kotlinx.serialization.Serializable

/**
 * Ein Pinsel der Bibliothek (Spec 03 §1): Parameter, Form- und Körnungsbild und die Startwerte der Seitenleiste.
 * Malen, Wischen und Radieren nutzen denselben Pinsel.
 *
 * [shape] und [grain] benennen Bilder (siehe [BrushTextures]); `style.shape` und `style.grain` bleiben in der Datei 0
 * und werden erst beim Übergeben an die Engine gesetzt ([BrushImageIds]).
 */
@Serializable
data class Brush(
    val id: String,
    val name: String,
    val style: BrushStyle = BrushStyle(),
    val shape: String? = null,
    val grain: String? = null,
    /** Startwert des Größen-Sliders 0..1 (Seitenleiste). */
    val size: Float = ToolValues.DEFAULT_SIZE,
    /** Startwert des Deckkraft-Sliders 0..1 beim Malen. */
    val opacity: Float = 1f,
    /** Vorschau: Strichstärke relativ zur Vorschauhöhe, für sehr feine oder sehr breite Pinsel. */
    val previewScale: Float = 1f,
)

/** Ein Pinselset: geordnete Pinsel-Ids. */
@Serializable
data class BrushSet(
    val id: String,
    val name: String,
    val brushIds: List<String> = emptyList(),
)

/**
 * Größe und Deckkraft eines Werkzeugs als Slider-Werte 0..1 samt Marken (Spec 02 §1.3, R02 §1: bis 4 + 4 Marken,
 * je Pinsel und Werkzeug getrennt).
 */
@Serializable
data class ToolValues(
    val size: Float = DEFAULT_SIZE,
    val opacity: Float = 1f,
    val sizeMarks: List<Float> = emptyList(),
    val opacityMarks: List<Float> = emptyList(),
) {
    companion object {
        const val DEFAULT_SIZE = 0.2f
    }
}

/** Namensregeln für Pinsel und Sets (R02 §2.2): nicht leer, kein Punkt am Anfang, keine Pfad-Sonderzeichen. */
object BrushNames {
    const val MAX_LENGTH = 64
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** Bereinigter Name oder null, wenn er unzulässig ist. */
    fun clean(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() || trimmed.length > MAX_LENGTH -> null
            trimmed.startsWith('.') -> null
            trimmed.any { it in FORBIDDEN || it.isISOControl() } -> null
            else -> trimmed
        }
    }

    /** „Name", „Name 2", „Name 3" … – der erste freie unter taken (Duplikate bekommen eine Nummer, R02 §2.2). */
    fun numbered(base: String, taken: Collection<String>): String {
        val stem = base.replace(Regex(" \\d+$"), "")
        var n = 2
        while ("$stem $n" in taken) n++
        return "$stem $n"
    }
}
