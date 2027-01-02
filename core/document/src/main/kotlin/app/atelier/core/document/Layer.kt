package app.atelier.core.document

/** Kennung einer Ebene innerhalb eines Dokuments; der Native-Kern ordnet ihr die Pixel-Tiles zu. */
@JvmInline
value class LayerId(val value: Long) {
    init {
        require(value > 0) { "LayerId muss positiv sein, war $value" }
    }

    override fun toString(): String = value.toString()
}

/** Art einer Ebene (Spec 04 §2). Textebenen folgen mit den Hilfswerkzeugen (Spec 08). */
enum class LayerKind {
    /** Rasterebene mit Pixeln. */
    Raster,

    /** Container ohne eigene Pixel; ihre Kinder stehen im Stapel direkt unter ihr. */
    Group,
}

/**
 * Ebenenmaske (Spec 04 §4): Graustufen-Pixel unter eigener Id im Native-Kern, weiß bzw. unbemalt = sichtbar,
 * schwarz = verborgen.
 */
data class LayerMask(
    val id: LayerId,
    val visible: Boolean = true,
)

/** Farbmarkierung im Ebenen-Panel (Spec 13 §5.1), ohne Wirkung auf das Bild. Gespeichert wird [key]: nie umbenennen. */
enum class LayerTag(val key: String) {
    Red("red"),
    Orange("orange"),
    Yellow("yellow"),
    Green("green"),
    Turquoise("turquoise"),
    Blue("blue"),
    Violet("violet"),
    Grey("grey"),
    ;

    companion object {
        /** Unbekanntes (aus neueren Dateien) bleibt ohne Markierung. */
        fun fromKey(key: String?): LayerTag? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Ebene des Stapels (Spec 04 §2, §7). Kotlin hält nur die Metadaten; die Pixel liegen im Native-Kern (Architektur §5).
 *
 * Gruppen tragen Sichtbarkeit, Deckkraft und Füllmethode; mit [passThrough] (Standard) liegen ihre Kinder direkt auf
 * dem Bild darunter, sonst werden sie isoliert zusammengesetzt und als Ganzes mit [blendMode] gemischt.
 */
data class Layer(
    val id: LayerId,
    val name: String,
    val visible: Boolean = true,
    /** 0..1 */
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.Normal,
    /** Gesperrt: nimmt keine Striche an und kann nicht gelöscht werden (Spec 04 §1). */
    val locked: Boolean = false,
    val kind: LayerKind = LayerKind.Raster,
    /** Gruppe, in der die Ebene liegt; null = oberste Ebene des Stapels. */
    val parentId: LayerId? = null,
    /** Alpha-Sperre (Spec 04 §4): nur Pixel mit Deckung bemalbar, ihre Deckung bleibt. */
    val alphaLock: Boolean = false,
    /** Clipping-Maske: auf die Deckung der Rasterebene darunter beschnitten. */
    val clipping: Boolean = false,
    /** Referenz für ColorDrop auf anderen Ebenen; höchstens eine Ebene im Dokument. */
    val reference: Boolean = false,
    val mask: LayerMask? = null,
    /** Nur Gruppen: im Ebenen-Panel eingeklappt. */
    val collapsed: Boolean = false,
    /** Nur Gruppen: Füllmethode „Durchreichen". */
    val passThrough: Boolean = true,
    /** Folgt der Zeichenhilfe (Spec 08 §1, Assistiertes Zeichnen); im Panel „Unterstützt". */
    val assisted: Boolean = false,
    /** Textebene (Spec 08 §4): Inhalt, aus dem die Pixel entstehen; null = Rasterebene (auch nach Rasterisieren). */
    val text: TextContent? = null,
    /** Private Ebene (Spec 04 Ergänzungen): fehlt im Vorschaubild der Galerie und im Zeitraffer; Label „Privat". */
    val isPrivate: Boolean = false,
    /** Haltedauer im Animationsassistenten (Spec 08 §6): so viele Frames steht dieser Frame zusätzlich. */
    val hold: Int = 0,
    /** Farbmarkierung (Spec 13 §5.1); null = keine. */
    val tag: LayerTag? = null,
    /** Filterebene (Spec 13 §5.2): zeigt alles darunter durch diese Anpassung; null = Ebene mit Pixeln. */
    val filter: FilterContent? = null,
) {
    init {
        require(opacity in 0f..1f) { "Deckkraft muss in 0..1 liegen, war $opacity" }
        require(hold in 0..AnimationSettings.MAX_HOLD) { "Haltedauer in 0..${AnimationSettings.MAX_HOLD}, war $hold" }
        require(filter == null || (kind == LayerKind.Raster && text == null)) { "Eine Filterebene hat keine anderen Inhalte" }
        require(kind == LayerKind.Raster || (mask == null && !clipping && !alphaLock && !reference && !assisted && text == null)) {
            "Gruppen haben keine Maske, kein Clipping, keine Alpha-Sperre, sind keine Referenz und nicht unterstützt"
        }
    }

    val isGroup: Boolean get() = kind == LayerKind.Group

    /** Textebene: wird nicht bemalt, ihre Pixel entstehen aus [text]. */
    val isText: Boolean get() = text != null

    /** Filterebene: hat Werte statt Pixel; bemalen lässt sich nur ihre Maske. */
    val isFilter: Boolean get() = filter != null

    /** Hat die Ebene eigene Pixel (Raster- und Textebenen)? */
    val hasPixels: Boolean get() = !isGroup && !isFilter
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
