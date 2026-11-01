package app.atelier.core.document

/** Kennung einer Ebene innerhalb eines Dokuments; der Native-Kern ordnet ihr die Pixel-Tiles zu. */
@JvmInline
value class LayerId(val value: Long) {
    init {
        require(value > 0) { "LayerId muss positiv sein, war $value" }
    }

    override fun toString(): String = value.toString()
}

/**
 * Rasterebene (Spec 04 §2). Kotlin hält nur die Metadaten; die Pixel liegen im Native-Kern (Architektur §5).
 * Gruppen, Text und Masken folgen mit M2-LY-04.
 */
data class RasterLayer(
    val id: LayerId,
    val name: String,
    val visible: Boolean = true,
    /** 0..1 */
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.Normal,
    /** Gesperrt: nimmt keine Striche an und kann nicht gelöscht werden (Spec 04 §1). */
    val locked: Boolean = false,
) {
    init {
        require(opacity in 0f..1f) { "Deckkraft muss in 0..1 liegen, war $opacity" }
    }
}

/**
 * Hintergrundfarbe (Spec 04 §2): immer unterste Zeile im Ebenen-Panel, keine Pixel-Ebene.
 * Ausgeblendet ist die Leinwand transparent.
 */
data class Background(
    /** ARGB, nicht premultiplied. */
    val color: Int = WHITE,
    val visible: Boolean = true,
) {
    companion object {
        const val WHITE: Int = 0xFFFFFFFF.toInt()
    }
}
