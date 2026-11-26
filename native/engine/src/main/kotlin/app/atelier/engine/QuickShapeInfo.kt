package app.atelier.engine

/** Formtyp von QuickShape (Spec 08 §2); [code] entspricht `atelier::ShapeType` im Native-Kern. */
enum class ShapeType(val code: Int) {
    Line(1),
    Arc(2),
    Polyline(3),
    Ellipse(4),
    Circle(5),
    Triangle(6),
    Quad(7),
}

/** Griff einer Form in Leinwandpixeln. */
data class ShapeHandle(val x: Float, val y: Float)

/**
 * Übernommene oder bearbeitete Form: [record] ist der Pixel-Eintrag ihres Strichs (Bearbeiten ersetzt ihn, der
 * Rückgängig-Schritt bleibt), [handles] die Griffe zum Bearbeiten, [canPerfect] ob der Banner-Knopf etwas tut.
 */
data class QuickShapeInfo(
    val record: Long,
    val type: ShapeType,
    val handles: List<ShapeHandle>,
    val canPerfect: Boolean,
)
