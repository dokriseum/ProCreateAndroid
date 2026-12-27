package app.atelier.share

import app.atelier.core.io.WorkStep
import app.atelier.core.document.Document
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredDocument
import app.atelier.core.io.formats.LayeredImage
import app.atelier.core.io.formats.PsdCodec
import app.atelier.engine.EngineFacade

/**
 * Datei einer Leinwand aus dem Kern (Spec 09 §3), für die offene Leinwand wie für die Galerie ([OffscreenCanvas]).
 * Blockiert – nicht auf dem Main-Thread aufrufen.
 */
object CanvasExporter {

    /** Bild, PDF oder PSD; null, wenn der Kern nicht antwortet. [backgroundName] benennt die PSD-Hintergrundebene. */
    fun build(engine: EngineFacade, doc: Document, options: ExportOptions, dpi: Int, backgroundName: String, step: WorkStep = WorkStep.None): ByteArray? =
        when (options.format) {
            ExportFormat.Psd -> psd(engine, doc, backgroundName, step.part(0, 2))?.let { PsdCodec.write(it, step.part(1, 2)) }
            ExportFormat.Pdf -> engine.readImage(options.paper)?.let { DocumentFiles.writePdf(listOf(it), dpi, options.pdfQuality) }
            else -> {
                // 16-Bit-Leinwand: für 16-Bit-Dateien das Bild in voller Tiefe; CMYK-Leinwand: TIFF in CMYK.
                val image = if (doc.deepColor && options.sixteenBit) engine.readImageDeep(options.paper) else engine.readImage(options.paper)
                step.at(0.4f)  // nach dem Lesen, vor dem Packen
                image?.let { ImageCodec.encode(it, options.copy(printModel = doc.colorProfile.proofModel), dpi) }
            }
        }

    /**
     * PSD aus dem Dokument: jede Ebene mit ihren Pixeln aus dem Kern, Masken als Graustufe, Gruppen mit Füllmethode;
     * ein sichtbarer Hintergrund wird zur untersten Ebene in seiner Farbe. Papier hat dort keine Entsprechung und fehlt.
     */
    fun psd(engine: EngineFacade, doc: Document, backgroundName: String, step: WorkStep = WorkStep.None): LayeredImage? {
        val composite = engine.readImage(paper = false) ?: return null
        val offset = if (doc.background.visible) 1 else 0
        val index = doc.layers.withIndex().associate { (i, l) -> l.id to i + offset }
        val layers = ArrayList<ImageLayer>()
        if (offset == 1) {
            val c = doc.background.color
            val px = ByteArray(doc.width * doc.height * 4)
            for (i in px.indices step 4) {
                px[i] = (c shr 16).toByte(); px[i + 1] = (c shr 8).toByte(); px[i + 2] = c.toByte(); px[i + 3] = 0xFF.toByte()
            }
            layers += ImageLayer(backgroundName, px)
        }
        for ((number, l) in doc.layers.withIndex()) {
            step.at(number.toFloat() / doc.layers.size)
            val parent = l.parentId?.let { index[it] } ?: -1
            layers += if (l.isGroup) {
                ImageLayer(l.name, null, group = true, parent = parent, visible = l.visible, opacity = l.opacity,
                    blendMode = l.blendMode, passThrough = l.passThrough)
            } else {
                val pixels = engine.readLayer(l.id)?.rgba ?: return null
                val mask = l.mask?.let { m -> engine.readLayer(m.id)?.rgba?.let(LayeredDocument::maskValues) }
                ImageLayer(l.name, pixels, parent = parent, visible = l.visible, opacity = l.opacity,
                    blendMode = l.blendMode, clipping = l.clipping, mask = mask, maskVisible = l.mask?.visible ?: true)
            }
        }
        return LayeredImage(doc.width, doc.height, layers, composite.rgba)
    }
}
