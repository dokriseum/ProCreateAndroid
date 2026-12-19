package app.atelier.share

import kotlin.math.max
import kotlin.math.roundToInt

/** Lage eines Bilds in Leinwandpixeln. */
data class Placement(val left: Int, val top: Int, val width: Int, val height: Int)

/** Größen beim Einfügen eines Bilds (Spec 09 §2). */
object ImageFit {

    /**
     * Bild auf eine bestehende Leinwand: mittig, in Originalgröße oder – wenn es nicht passt – verkleinert, bis es
     * ganz hineinpasst. Vergrößert wird nie.
     */
    fun place(imageWidth: Int, imageHeight: Int, canvasWidth: Int, canvasHeight: Int): Placement {
        require(imageWidth > 0 && imageHeight > 0 && canvasWidth > 0 && canvasHeight > 0)
        val scale = minOf(1f, canvasWidth.toFloat() / imageWidth, canvasHeight.toFloat() / imageHeight)
        val width = max(1, (imageWidth * scale).roundToInt()).coerceAtMost(canvasWidth)
        val height = max(1, (imageHeight * scale).roundToInt()).coerceAtMost(canvasHeight)
        return Placement((canvasWidth - width) / 2, (canvasHeight - height) / 2, width, height)
    }

    /** Bild als neue Leinwand: Originalgröße, die lange Kante höchstens [maxSide], Seitenverhältnis bleibt. */
    fun canvasSize(imageWidth: Int, imageHeight: Int, maxSide: Int): Pair<Int, Int> {
        require(imageWidth > 0 && imageHeight > 0 && maxSide > 0)
        val scale = minOf(1f, maxSide.toFloat() / max(imageWidth, imageHeight))
        return max(1, (imageWidth * scale).roundToInt()).coerceAtMost(maxSide) to
            max(1, (imageHeight * scale).roundToInt()).coerceAtMost(maxSide)
    }

    /**
     * Lange Kante für [pages] Seiten der Größe [pageWidth] × [pageHeight], damit alle zusammen (RGBA8) in
     * [budgetBytes] passen; höchstens [maxSide], mindestens [minSide] (Seitenassistent mit vielen PDF-Seiten).
     */
    fun pagedSide(pageWidth: Int, pageHeight: Int, pages: Int, maxSide: Int, budgetBytes: Long, minSide: Int = 512): Int {
        require(pageWidth > 0 && pageHeight > 0 && pages > 0 && maxSide > 0)
        val (w, h) = canvasSize(pageWidth, pageHeight, maxSide)
        val needed = pages.toDouble() * w * h * 4
        val side = max(w, h)
        if (needed <= budgetBytes) return side
        val scale = kotlin.math.sqrt(budgetBytes / needed)
        return (side * scale).toInt().coerceIn(minOf(minSide, side), side)
    }

    /** Dateiname zum Teilen: Name der Leinwand ohne Zeichen, die Dateisysteme nicht mögen. */
    fun fileName(name: String, fallback: String, extension: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(MAX_NAME)
        return "${cleaned.ifEmpty { fallback }}.$extension"
    }

    private const val MAX_NAME = 80
}
