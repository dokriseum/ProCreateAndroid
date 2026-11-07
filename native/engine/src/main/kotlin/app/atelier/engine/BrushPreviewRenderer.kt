package app.atelier.engine

/**
 * Rechnet Strichvorschauen für die Pinselbibliothek (Spec 03 §1): eine liegende S-Kurve mit an- und abschwellendem
 * Druck auf transparentem Grund. Nutzt einen eigenen GPU-Kontext ohne Fenster.
 *
 * Nicht thread-sicher und an den Thread gebunden, auf dem [create] lief: alle Aufrufe von dort aus.
 */
class BrushPreviewRenderer private constructor(private var handle: Long) : AutoCloseable {

    val isClosed: Boolean get() = handle == 0L

    /** Hinterlegt ein Form- oder Körnungsbild unter [id] (> 0); null entfernt es. Wie [EngineFacade.defineBrushImage]. */
    fun defineImage(id: Int, image: BrushImage?) {
        check(!isClosed) { "Vorschau ist geschlossen" }
        require(id > 0) { "Bild-Ids beginnen bei 1" }
        nativeDefineImage(handle, id, image?.width ?: 0, image?.height ?: 0, image?.gray)
    }

    /**
     * Probestrich mit [style] und [diameter] (Durchmesser bei vollem Druck in Pixeln) in [argb] (Alpha ignoriert)
     * auf einer Fläche [width] × [height]. Ergebnis: RGBA8 premultiplied, Zeile 0 oben – wie
     * `Bitmap.copyPixelsFromBuffer` es erwartet; null bei Fehler.
     */
    fun render(style: BrushStyle, diameter: Float, argb: Int, width: Int, height: Int, opacity: Float = 1f): ByteArray? {
        check(!isClosed) { "Vorschau ist geschlossen" }
        require(width > 0 && height > 0) { "Größe muss positiv sein" }
        require(diameter > 0f) { "Durchmesser muss positiv sein" }
        return nativeRender(handle, diameter, opacity.coerceIn(0f, 1f), argb, style.floats(), style.ints(), width, height)
    }

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    companion object {
        /** null, wenn kein GPU-Kontext ohne Fenster angelegt werden kann. */
        fun create(): BrushPreviewRenderer? {
            JniEngineNative.version()  // lädt die Bibliothek
            val handle = nativeCreate()
            return if (handle == 0L) null else BrushPreviewRenderer(handle)
        }

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeDefineImage(handle: Long, id: Int, width: Int, height: Int, gray: ByteArray?)
        @JvmStatic private external fun nativeRender(
            handle: Long, diameter: Float, opacity: Float, argb: Int, floats: FloatArray, ints: IntArray,
            width: Int, height: Int,
        ): ByteArray?
    }
}
