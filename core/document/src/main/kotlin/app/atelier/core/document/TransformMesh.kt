package app.atelier.core.document

/** Abtastung beim Transformieren (Spec 06 §2.2). Reihenfolge = Code im Native-Kern. */
enum class Interpolation { Nearest, Bilinear, Bicubic }

/**
 * Netz einer Transformation (Spec 06 §2): das Quellrechteck (Leinwandpixel) in [cols] × [rows] Felder geteilt; [points]
 * sind die Zielpunkte der (cols + 1) × (rows + 1) Knoten, zeilenweise, x/y abwechselnd.
 */
class TransformMesh(
    val sourceX: Float,
    val sourceY: Float,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val cols: Int,
    val rows: Int,
    val points: FloatArray,
    val interpolation: Interpolation = Interpolation.Bilinear,
) {
    init {
        require(cols >= 1 && rows >= 1) { "Netz braucht mindestens ein Feld" }
        require(points.size == (cols + 1) * (rows + 1) * 2) { "Falsche Anzahl Zielpunkte: ${points.size}" }
    }
}
