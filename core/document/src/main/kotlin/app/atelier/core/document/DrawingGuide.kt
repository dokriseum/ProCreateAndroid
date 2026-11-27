package app.atelier.core.document

/** Typ der Zeichenhilfe (Spec 08 §1); [code] entspricht `atelier::GuideType` im Native-Kern. */
enum class GuideType(val code: Int) {
    Grid(1),
    Isometric(2),
    Perspective(3),
    Symmetry(4),
}

/** Symmetrie-Variante; [code] entspricht `atelier::SymmetryMode`. */
enum class SymmetryMode(val code: Int) {
    Vertical(0),
    Horizontal(1),
    Quadrant(2),
    Radial(3),
}

/** Punkt in Leinwandpixeln. */
data class GuidePoint(val x: Float, val y: Float)

/**
 * Zeichenhilfe einer Leinwand (Spec 08 §1). Gehört nicht zum Rückgängig-Verlauf; ob eine Ebene ihr folgt
 * („Unterstützt"), steht an der Ebene ([Layer.assisted]).
 *
 * Ursprung und Fluchtpunkte in Leinwandpixeln; ohne Ursprung gilt die Leinwandmitte.
 */
data class DrawingGuide(
    val enabled: Boolean = false,
    val type: GuideType = GuideType.Grid,
    /** Linienfarbe als Farbton 0..360. */
    val hue: Float = DEFAULT_HUE,
    /** 0 = unsichtbar … 1 = voll. */
    val opacity: Float = 0.6f,
    /** 0 = unsichtbar … 1 = deutlich. */
    val thickness: Float = 0.3f,
    /** Rastergröße in Leinwandpixeln (Raster und Isometrisch). */
    val gridSize: Float = DEFAULT_GRID,
    val origin: GuidePoint? = null,
    /** Drehung in Bogenmaß (Raster, Isometrisch, Symmetrieachsen). */
    val rotation: Float = 0f,
    /** Perspektive: höchstens [MAX_VANISHING] Fluchtpunkte; ihre Anzahl ergibt 1-, 2- oder 3-Punkt. */
    val vanishing: List<GuidePoint> = emptyList(),
    val symmetry: SymmetryMode = SymmetryMode.Vertical,
    /** Drehen statt spiegeln. */
    val rotational: Boolean = false,
) {
    init {
        require(vanishing.size <= MAX_VANISHING) { "Höchstens $MAX_VANISHING Fluchtpunkte" }
    }

    fun originOr(width: Int, height: Int): GuidePoint = origin ?: GuidePoint(width / 2f, height / 2f)

    /** Fluchtpunkt hinzufügen (Tippen im Editor); bei drei Punkten nichts. */
    fun addVanishing(point: GuidePoint): DrawingGuide =
        if (vanishing.size >= MAX_VANISHING) this else copy(vanishing = vanishing + point)

    fun moveVanishing(index: Int, point: GuidePoint): DrawingGuide =
        if (index !in vanishing.indices) this else copy(vanishing = vanishing.toMutableList().also { it[index] = point })

    fun removeVanishing(index: Int): DrawingGuide =
        if (index !in vanishing.indices) this else copy(vanishing = vanishing.filterIndexed { i, _ -> i != index })

    /** Zurücksetzen des Ursprungs-Knotens (Knoten antippen): Mitte, ohne Drehung. */
    fun resetOrigin(): DrawingGuide = copy(origin = null, rotation = 0f)

    companion object {
        const val MAX_VANISHING = 3
        const val DEFAULT_HUE = 200f
        const val DEFAULT_GRID = 150f
        const val MIN_GRID = 10f
        const val MAX_GRID = 1000f
    }
}
