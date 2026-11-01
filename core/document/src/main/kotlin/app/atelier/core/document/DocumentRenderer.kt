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
     * [sources] (unten nach oben) mit Deckkraft und Füllmethode nach [target] zusammensetzen – vor dem Abgleich.
     * Der vorige Inhalt des Ziels wird unter [record] gesichert.
     */
    fun mergeLayerPixels(sources: List<LayerId>, target: LayerId, record: Long)

    /** Alle Pixel der Ebene entfernen und unter [record] sichern; Name und Eigenschaften bleiben. */
    fun clearLayerPixels(id: LayerId, record: Long)

    /** Gesicherte Pixel des Eintrags mit dem aktuellen Inhalt tauschen: Rückgängig und Wiederholen zugleich. */
    fun swapPixels(record: Long)

    /** Nur noch diese Ebenen und Pixel-Einträge aufheben; alles andere erreicht die Historie nicht mehr. */
    fun retainHistory(layers: Set<LayerId>, records: Set<Long>)
}
