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
    /** Radial: Zahl der Segmente, beim Spiegeln immer gerade; ändern über [withSectors] und [withRotational]. */
    val sectors: Int = DEFAULT_SECTORS,
) {
    init {
        require(sectors in MIN_SECTORS..MAX_SECTORS) { "Segmente zwischen $MIN_SECTORS und $MAX_SECTORS" }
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

    /** Zahl der Segmente (Spec 13 §7.1): gespiegelt nur gerade Zahlen, eine ungerade wird zur nächsten geraden. */
    fun withSectors(count: Int): DrawingGuide = copy(sectors = allowedSectors(count, rotational))

    /** Drehen oder spiegeln; die Zahl der Segmente passt sich an. */
    fun withRotational(on: Boolean): DrawingGuide = copy(rotational = on, sectors = allowedSectors(sectors, on))

    /** Zurücksetzen des Ursprungs-Knotens (Knoten antippen): Mitte, ohne Drehung. */
    fun resetOrigin(): DrawingGuide = copy(origin = null, rotation = 0f)

    companion object {
        const val MAX_VANISHING = 3
        const val DEFAULT_HUE = 200f
        const val DEFAULT_GRID = 150f
        const val MIN_GRID = 10f
        const val MAX_GRID = 1000f
        const val MIN_SECTORS = 2
        const val MAX_SECTORS = 32
        const val DEFAULT_SECTORS = 8

        private fun allowedSectors(count: Int, rotational: Boolean): Int {
            val n = count.coerceIn(MIN_SECTORS, MAX_SECTORS)
            return if (rotational) n else n + n % 2
        }
    }
}
