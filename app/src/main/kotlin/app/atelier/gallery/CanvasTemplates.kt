package app.atelier.gallery

import kotlin.math.roundToInt

/** Einheit der Maße im Dialog „Eigene Leinwand" (Spec 01 §2). */
enum class SizeUnit(val perInch: Float) {
    Px(0f),
    Mm(25.4f),
    Cm(2.54f),
    In(1f),
}

/** Vorlage für eine neue Leinwand (Spec 01 §2). */
enum class TemplateKind { Screen, Square, FourK, A4, Photo4x6, UsLetter, FacePaint }

data class CanvasTemplate(val kind: TemplateKind, val width: Int, val height: Int, val dpi: Int)

/** Vorlagen und Umrechnung der Maße; reine Logik, ohne Android. */
object CanvasTemplates {
    /**
     * Größte Seitenlänge: der Strich-Puffer hat Leinwandgröße in 16-Bit-Gleitkomma (8 Byte pro Pixel), mehr passt
     * nicht sicher in den GPU-Speicher mittlerer Geräte. Größere Leinwände folgen mit einem gekachelten Puffer.
     */
    const val MAX_SIDE = 4096
    const val MIN_SIDE = 1
    const val SCREEN_DPI = 132
    const val PRINT_DPI = 300

    /** Die Vorlagen der Liste, Bildschirmgröße zuerst (in Geräte-Pixeln, querformatig wie das Gerät). */
    fun all(screenWidth: Int, screenHeight: Int): List<CanvasTemplate> = listOf(
        CanvasTemplate(TemplateKind.Screen, clamp(screenWidth), clamp(screenHeight), SCREEN_DPI),
        CanvasTemplate(TemplateKind.Square, 2048, 2048, SCREEN_DPI),
        CanvasTemplate(TemplateKind.FourK, 4096, 1714, SCREEN_DPI),
        CanvasTemplate(TemplateKind.A4, toPixels(210f, SizeUnit.Mm, PRINT_DPI), toPixels(297f, SizeUnit.Mm, PRINT_DPI), PRINT_DPI),
        CanvasTemplate(TemplateKind.Photo4x6, toPixels(6f, SizeUnit.In, PRINT_DPI), toPixels(4f, SizeUnit.In, PRINT_DPI), PRINT_DPI),
        CanvasTemplate(TemplateKind.UsLetter, toPixels(8.5f, SizeUnit.In, PRINT_DPI), toPixels(11f, SizeUnit.In, PRINT_DPI), PRINT_DPI),
        // Gesichtsmalerei (R01 §10): quadratisch wie die Gesichtstextur von ARCore.
        CanvasTemplate(TemplateKind.FacePaint, 2048, 2048, SCREEN_DPI),
    )

    /** Maß in Pixel; bei px gilt der Wert selbst. */
    fun toPixels(value: Float, unit: SizeUnit, dpi: Int): Int =
        if (unit == SizeUnit.Px) value.roundToInt() else (value / unit.perInch * dpi).roundToInt()

    /** Pixel in der Einheit (für das Umschalten im Dialog). */
    fun fromPixels(pixels: Int, unit: SizeUnit, dpi: Int): Float =
        if (unit == SizeUnit.Px) pixels.toFloat() else pixels.toFloat() / dpi * unit.perInch

    fun valid(width: Int, height: Int) = width in MIN_SIDE..MAX_SIDE && height in MIN_SIDE..MAX_SIDE

    private fun clamp(side: Int) = side.coerceIn(MIN_SIDE, MAX_SIDE)
}
