package app.atelier.core.document

/**
 * Gegenstück im Native-Kern, das die Pixel eines Dokuments hält (Architektur §5). Aufrufe werden dort in genau
 * dieser Reihenfolge ausgeführt: Pixel-Operationen beziehen sich auf den Stapel zum Zeitpunkt ihres Aufrufs.
 */
interface DocumentRenderer {
    /** Ebenenstapel und Hintergrund übernehmen; Ebenen werden über ihre LayerId wiedererkannt. */
    fun setDocument(document: Document)

    /** Pixel von [from] nach [to] kopieren; beide Ebenen müssen schon übernommen sein. */
    fun copyLayerPixels(from: LayerId, to: LayerId)

    /**
     * [sources] (Geschwister, unten nach oben, Gruppen samt Inhalt) mit Deckkraft, Füllmethode, Masken und Clipping nach
     * [target] zusammensetzen – vor dem Abgleich. Der vorige Inhalt des Ziels wird unter [record] gesichert. Gruppe
     * glätten: [sources] = ihre Kinder, [target] = die Gruppe.
     */
    fun mergeLayerPixels(sources: List<LayerId>, target: LayerId, record: Long)

    /** Alle Pixel der Ebene entfernen und unter [record] sichern; Name und Eigenschaften bleiben. */
    fun clearLayerPixels(id: LayerId, record: Long)

    /**
     * ColorDrop (Spec 05 §3): Fläche um den Oberflächenpunkt ([x], [y]) auf [id] mit [argb] füllen, als Vorschau –
     * eine weitere ersetzt sie (z. B. mit anderem Schwellwert 0..1). Mit [recolor] (Umfärben, R03 §1.9) wird statt
     * dessen die zusammenhängende ähnliche Farbe unter dem Punkt in [argb] umgefärbt, die Deckung bleibt.
     */
    fun fillPreview(id: LayerId, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean = false, options: FillOptions = FillOptions()) {}

    /** Vorschau übernehmen; den Inhalt davor unter [record] sichern. */
    fun fillCommit(record: Long) {}

    /**
     * Vorschau verwerfen ([record] 0) oder die unter [record] schon übernommene Füllung abbrechen: rechnet sie noch,
     * endet sie ohne Wirkung; ist sie gerade fertig geworden, kehrt der Inhalt davor zurück.
     */
    fun fillCancel(record: Long = 0) {}

    /**
     * Bild einfügen (Spec 09 §2): [canvasPixels] (RGBA8 premultiplied in Leinwandgröße, Zeile 0 oben) ersetzen den
     * Inhalt von [id], wo sie etwas zeigen. Ohne eigenen Pixel-Eintrag: gedacht für eine gerade angelegte Ebene.
     */
    fun placeImage(id: LayerId, canvasPixels: ByteArray) {}

    /**
     * In eine Maske einfügen (Spec 13 §5.1): [canvasPixels] (wie bei [placeImage]) als Helligkeit über den Inhalt der
     * Maske [mask] legen; wo das Bild durchsichtig ist, bleibt sie, wie sie war. Vorher unter [record] sichern.
     */
    fun pasteMaskPixels(mask: LayerId, canvasPixels: ByteArray, record: Long) {}

    /** Maske der Ebene [owner] in ihre Pixel backen (Spec 04 §4: Anwenden), vor dem Abgleich; vorher unter [record] sichern. */
    fun applyMaskPixels(owner: LayerId, record: Long) {}

    /** Filterebene rasterisieren (Spec 13 §5.2): ihr sichtbares Ergebnis wird ihr Pixelinhalt; vor dem Abgleich aufrufen. */
    fun rasterizeFilterPixels(layer: LayerId, record: Long) {}

    /** Farben der Ebene bzw. Maske [id] umkehren (Spec 04 §6); vorher unter [record] sichern. */
    fun invertLayerPixels(id: LayerId, record: Long) {}

    /** Ebene bzw. Maske [id] ganz mit [argb] füllen (mit Alpha-Sperre nur ihre Pixel); vorher unter [record] sichern. */
    fun fillLayerPixels(id: LayerId, argb: Int, record: Long) {}

    /**
     * Auswahl ändern (Spec 06 §1). Aufrufe mit demselben [record] rechnen vom Stand vor dem ersten aus (Vorschau beim
     * Ziehen); dieser Stand liegt unter [record] für Rückgängig ([swapPixels]).
     */
    fun select(op: SelectionOp, record: Long) {}

    /** Ausgewählte Pixel von [from] nach [to] kopieren (Kopieren & Einfügen); ohne Auswahl alles. */
    fun copySelectionPixels(from: LayerId, to: LayerId) {}

    /** Anpassung (Spec 07) auf der Ebene bzw. Maske [layer] beginnen; [pen] = Stift-Modus (nur, wo gemalt wird). */
    fun adjustBegin(layer: LayerId, pen: Boolean) {}

    /** Parameter der Anpassung; die Vorschau rechnet immer vom Original. */
    fun adjustSet(params: AdjustmentParams) {}

    /** Stift-Modus: Punkte (Leinwandpixel, x/y abwechselnd) mit [radius] und [opacity] 0..1 auftragen. */
    fun adjustPaint(points: FloatArray, radius: Float, opacity: Float) {}

    /** Vorher/Nachher: mit [original] das unveränderte Bild zeigen. */
    fun adjustPreview(original: Boolean) {}

    /** Anwenden; den Stand davor unter [record] sichern. */
    fun adjustCommit(record: Long) {}

    fun adjustCancel() {}

    /** Transformieren (Spec 06 §2) beginnen: Inhalt der Ebenen (in der Auswahl) als Original merken. */
    fun transformBegin(layers: List<LayerId>) {}

    /** Vorschau: das Original nach [mesh] abbilden (immer vom Original aus). */
    fun transformUpdate(mesh: TransformMesh) {}

    /** Übernehmen; den Stand davor (Pixel und Auswahl) unter [record] sichern. */
    fun transformCommit(record: Long) {}

    /** Verwerfen: Originale zurück. */
    fun transformCancel() {}

    /** Gesicherte Pixel des Eintrags mit dem aktuellen Inhalt tauschen: Rückgängig und Wiederholen zugleich. */
    fun swapPixels(record: Long)

    /** Nur noch diese Ebenen und Pixel-Einträge aufheben; alles andere erreicht die Historie nicht mehr. */
    fun retainHistory(layers: Set<LayerId>, records: Set<Long>)
}
