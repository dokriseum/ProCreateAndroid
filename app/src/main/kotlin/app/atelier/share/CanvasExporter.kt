package app.atelier.share

import app.atelier.core.io.WorkStep
import app.atelier.core.document.Document
import app.atelier.core.document.Layer
import app.atelier.core.document.clippingBase
import app.atelier.core.document.filterWorks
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
     * Filterebenen sind eingerechnet ([psdPlan]).
     */
    fun psd(engine: EngineFacade, doc: Document, backgroundName: String, step: WorkStep = WorkStep.None): LayeredImage? {
        val composite = engine.readImage(paper = false) ?: return null
        val offset = if (doc.background.visible) 1 else 0
        val plan = psdPlan(doc)
        val index = plan.withIndex().associate { (i, p) -> p.layer.id to i + offset }
        val layers = ArrayList<ImageLayer>()
        if (offset == 1) {
            val c = doc.background.color
            val px = ByteArray(doc.width * doc.height * 4)
            for (i in px.indices step 4) {
                px[i] = (c shr 16).toByte(); px[i + 1] = (c shr 8).toByte(); px[i + 2] = c.toByte(); px[i + 3] = 0xFF.toByte()
            }
            layers += ImageLayer(backgroundName, px)
        }
        for ((number, p) in plan.withIndex()) {
            val l = p.layer
            step.at(number.toFloat() / plan.size)
            val parent = l.parentId?.let { index[it] } ?: -1
            layers += if (l.isGroup) {
                ImageLayer(l.name, null, group = true, parent = parent, visible = p.visible, opacity = l.opacity,
                    blendMode = l.blendMode, passThrough = p.passThrough)
            } else if (l.isFilter) {
                ImageLayer(l.name, engine.readFiltered(l.id)?.rgba ?: return null, parent = parent)
            } else {
                val pixels = (if (p.filtered) engine.readFiltered(l.id) else engine.readLayer(l.id))?.rgba ?: return null
                val mask = l.mask?.let { m -> engine.readLayer(m.id)?.rgba?.let(LayeredDocument::maskValues) }
                ImageLayer(l.name, pixels, parent = parent, visible = p.visible, opacity = l.opacity,
                    blendMode = l.blendMode, clipping = p.clipping, mask = mask, maskVisible = l.mask?.visible ?: true)
            }
        }
        return LayeredImage(doc.width, doc.height, layers, composite.rgba)
    }

    /** Ebene der PSD-Datei; [filtered] = Pixel durch die auf die Ebene beschnittenen Filter. */
    internal data class PsdLayer(
        val layer: Layer, val visible: Boolean, val passThrough: Boolean, val clipping: Boolean, val filtered: Boolean,
    )

    /**
     * Welche Ebenen in die PSD kommen (Spec 13 §5.2). PSD-Einstellungsebenen rechnen anders, daher wird das Ergebnis
     * gespeichert: die oberste wirksame Filterebene einer Gruppe (bzw. der obersten Ebene) wird zum Bild bis
     * einschließlich ihr, was darunter liegt, bleibt ausgeblendet erhalten. Auf eine Ebene beschnittene Filter stecken
     * in deren Pixeln; wirkungslose und verdeckte entfallen.
     */
    internal fun psdPlan(doc: Document): List<PsdLayer> {
        val working = doc.layers.filter { it.filterWorks }
        val attached = working.mapNotNullTo(HashSet()) { doc.clippingBase(it.id)?.id }
        val free = working.filter { doc.clippingBase(it.id) == null }
        val baked = free.groupBy { it.parentId }.mapValues { (_, filters) -> filters.last() }
        val order = doc.layers.withIndex().associate { (i, l) -> l.id to i }
        return doc.layers.filter { !it.isFilter || it == baked[it.parentId] }.map { l ->
            val top = baked[l.parentId]
            val covered = top != null && order.getValue(l.id) < order.getValue(top.id)
            val siblings = doc.children(l.parentId)
            val onFilter = siblings.getOrNull(siblings.indexOf(l) - 1)?.isFilter == true && doc.clippingBase(l.id) == null
            PsdLayer(
                l, visible = l.visible && !covered, passThrough = l.passThrough && l.id !in baked,
                clipping = l.clipping && !onFilter, filtered = l.id in attached,
            )
        }
    }
}
