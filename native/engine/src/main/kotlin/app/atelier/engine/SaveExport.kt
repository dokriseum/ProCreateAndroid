package app.atelier.engine

import app.atelier.core.document.TileBlob

/** Vorschaubild des fertigen Bilds: RGBA8 premultiplied, Zeile 0 oben. */
class Thumbnail(val width: Int, val height: Int, val rgba: ByteArray)

/** Das fertige Bild in voller Größe (Teilen, Spec 09 §3): RGBA8 premultiplied, Zeile 0 oben. */
class CanvasImage(val width: Int, val height: Int, val rgba: ByteArray)

/** Ergebnis von [EngineFacade.exportForSave]: geänderte Tiles und, wenn möglich, ein Vorschaubild. */
class SaveExport(val tiles: List<TileBlob>, val thumbnail: Thumbnail?)
