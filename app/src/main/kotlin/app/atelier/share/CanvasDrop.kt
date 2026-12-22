package app.atelier.share

/**
 * Drag & Drop aus anderen Apps auf die Leinwand (Spec 01 §5, Spec 08 §4): was mit einer abgelegten Datei geschieht.
 * Entschieden wird nach dem MIME-Typ und, weil viele Quellen nur `application/octet-stream` melden, nach der Endung.
 */
enum class CanvasDrop {
    /** Bild als neue Ebene über der aktiven. */
    Image,
    /** Schrift in die Schriftliste. */
    Font,
    /** Pinsel oder Set in die Bibliothek. */
    Brush,
    /** Nichts davon. */
    None;

    companion object {
        private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "bmp", "gif", "avif")
        private val FONT_EXT = setOf("ttf", "otf", "ttc")
        private val BRUSH_EXT = setOf("atbrush", "atbrushset", "brush", "brushset", "abr")

        fun of(mime: String?, fileName: String?): CanvasDrop {
            val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
            val type = mime?.lowercase().orEmpty()
            return when {
                ext in BRUSH_EXT -> Brush
                ext in FONT_EXT || type.startsWith("font/") || type in FONT_TYPES -> Font
                ext in IMAGE_EXT || (type.startsWith("image/") && type !in LAYERED_IMAGE_TYPES) -> Image
                else -> None
            }
        }

        /** Darf ein Ziehen mit diesem MIME-Typ überhaupt angenommen werden (Endung erst beim Ablegen bekannt)? */
        fun accepts(mime: String): Boolean {
            val type = mime.lowercase()
            return type.startsWith("image/") || type.startsWith("font/") || type in FONT_TYPES ||
                type == "application/octet-stream" || type == "application/zip"
        }

        private val FONT_TYPES = setOf("application/x-font-ttf", "application/x-font-otf", "application/font-sfnt", "application/vnd.ms-opentype")
        /** Bilder mit Ebenen gehen über die Galerie (eigene Leinwand), nicht als einzelne Ebene. */
        private val LAYERED_IMAGE_TYPES = setOf("image/vnd.adobe.photoshop", "image/tiff")
    }
}
