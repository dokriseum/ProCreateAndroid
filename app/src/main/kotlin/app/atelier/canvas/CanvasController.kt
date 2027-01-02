package app.atelier.canvas

import app.atelier.core.document.AdjustmentParams
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.DocumentStep
import app.atelier.core.document.FillOptions
import app.atelier.core.document.FilterContent
import app.atelier.core.document.filterWorks
import app.atelier.core.document.History
import app.atelier.core.document.HistoryLabel
import app.atelier.core.document.HistoryStep
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerTag
import app.atelier.core.document.Paper
import app.atelier.core.document.Placement
import app.atelier.core.document.SelectionOp
import app.atelier.core.document.StrokeStep
import app.atelier.core.document.TextContent
import app.atelier.core.document.TransformMesh
import app.atelier.core.document.addPage
import app.atelier.core.document.canBeBackground
import app.atelier.core.document.canMovePage
import app.atelier.core.document.movePage
import app.atelier.core.document.nextPage
import app.atelier.core.document.pages
import app.atelier.core.document.previousPage
import app.atelier.core.document.selectPage
import app.atelier.core.document.setBackgroundPage
import app.atelier.core.document.setPageAssist
import app.atelier.core.document.setHold
import app.atelier.core.document.setForegroundFrame
import app.atelier.core.document.setAnimationSettings
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.duplicateFrame
import app.atelier.core.document.canBeForeground
import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.Scene3DSettings
import app.atelier.layers.LayerActions

/**
 * Hält das Dokument der geöffneten Leinwand samt Rückgängig-Historie und gibt jede Änderung in der richtigen
 * Reihenfolge an den Native-Kern weiter: beim Duplizieren erst der Stapel mit der neuen Ebene, dann die Pixel;
 * beim Zusammenführen erst die Pixel, dann der Stapel ohne die oberen Ebenen. Gesperrte Ebenen werden nicht
 * verändert, gelöscht, geleert oder zusammengeführt (Spec 04 §1).
 *
 * Rückgängig und Wiederholen (Architektur §6): erst den Stapel des Ziel-Zustands übernehmen (der Kern belebt dabei
 * entfernte Ebenen samt Pixeln wieder), dann gesicherte Pixel tauschen. Striche meldet der Kern über
 * [onStrokeCommitted]. Die Auswahl der aktiven Ebene ist kein Schritt.
 *
 * Nur auf dem Main-Thread benutzen.
 */
class CanvasController(
    initial: Document,
    private val renderer: DocumentRenderer,
    /** Standardname einer neuen Ebene zur laufenden Nummer, z. B. „Ebene 2". */
    private val layerName: (Int) -> String,
    /** Name einer neuen Gruppe, z. B. „Neue Gruppe". */
    private val groupName: () -> String = { "Gruppe" },
    private val onChange: (Document) -> Unit = {},
    /** Rückgängig/Wiederholen-Möglichkeiten haben sich geändert. */
    private val onHistoryChange: () -> Unit = {},
    /** Ein Schritt kam hinzu (undone = null) bzw. wurde zurückgenommen oder wiederholt; für das lokale Protokoll. */
    private val onStep: (HistoryLabel, undone: Boolean?) -> Unit = { _, _ -> },
    /**
     * Bringt jeden schon abgesetzten Strich fertig und meldet ihn über [onStrokeCommitted]. Große Striche zeichnet der
     * Kern über mehrere Bilder (Spec 13 §1.3); vor jedem anderen Schritt muss er in der Historie stehen, sonst nähme
     * Rückgängig den falschen Schritt zurück.
     */
    private val settle: () -> Unit = {},
    capacity: Int = History.DEFAULT_CAPACITY,
) : LayerActions {
    var document: Document = initial
        private set

    private val history = History(capacity)
    private var nextRecord = FIRST_DOCUMENT_RECORD

    private fun newRecord(): Long {
        settle()
        return nextRecord++
    }

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    init {
        renderer.setDocument(initial)
    }

    override fun addLayer() = change(HistoryLabel.AddLayer, document.addLayer(layerName(document.nextLayerNumber)))

    override fun select(id: LayerId) {
        val next = document.selectLayer(id)
        if (next != document) show(next)
    }

    // ------------------------------------------------------------ Seitenassistent (Spec 08 §11)

    /** Seitenassistent an oder aus; kein Rückgängig-Schritt (gehört zur Ansicht). */
    fun setPageAssist(on: Boolean) {
        val next = document.setPageAssist(on)
        if (next != document) show(next)
    }

    /** Seite wählen; kein Rückgängig-Schritt, wie das Wählen einer Ebene. */
    fun selectPage(id: LayerId) {
        val next = document.selectPage(id)
        if (next != document) show(next)
    }

    /** Neue Seite (im Animationsassistenten: neuer Frame) rechts neben der aktuellen. */
    fun addPage() = change(
        if (document.animationAssist) HistoryLabel.AddFrame else HistoryLabel.AddPage,
        document.addPage(layerName(document.nextLayerNumber)),
    )

    /** Nächste Seite bzw. nächster Frame; auf der letzten Stelle neu angelegt (dann ein Rückgängig-Schritt). */
    fun nextPage() {
        val next = document.nextPage(layerName(document.nextLayerNumber))
        if (next.pages.size > document.pages.size) {
            change(if (document.animationAssist) HistoryLabel.AddFrame else HistoryLabel.AddPage, next)
        } else if (next != document) {
            show(next)
        }
    }

    /** Vorherige Seite; false auf der ersten. */
    fun previousPage(): Boolean {
        val next = document.previousPage() ?: return false
        show(next)
        return true
    }

    /** Seite um [step] Stellen nach links ([step] < 0) oder rechts, ein Schritt; false, wenn es nicht geht. */
    fun movePage(id: LayerId, step: Int): Boolean {
        if (!document.canMovePage(id, step)) return false
        var next = document
        repeat(kotlin.math.abs(step)) { if (next.canMovePage(id, step)) next = next.movePage(id, step) }
        change(if (document.animationAssist) HistoryLabel.MoveFrame else HistoryLabel.MovePage, next)
        return true
    }

    // ------------------------------------------------------------ Animationsassistent (Spec 08 §6)

    /** Animationsassistent an oder aus; kein Rückgängig-Schritt (gehört zur Ansicht). */
    fun setAnimationAssist(on: Boolean) {
        val next = document.setAnimationAssist(on)
        if (next != document) show(next)
    }

    /** Einstellungen des Animationsassistenten (Ansicht). */
    fun setAnimationSettings(settings: AnimationSettings) {
        val next = document.setAnimationSettings(settings)
        if (next != document) show(next)
    }

    /** 3D-Szene (Spec 08 §8: Lichtstudio, Kamera); kein Rückgängig-Schritt (gehört zur Ansicht). */
    fun setScene3D(scene: Scene3DSettings) {
        if (document.scene3D == null || document.scene3D == scene) return
        show(document.copy(scene3D = scene))
    }

    /** Haltedauer eines Frames; aufeinanderfolgende Änderungen am selben Frame sind ein Schritt. */
    fun setHold(id: LayerId, frames: Int) =
        change(HistoryLabel.Hold, document.setHold(id, frames), coalesceKey = HistoryLabel.Hold to id)

    /** Frame ganz rechts zum Vordergrund machen oder wieder zum normalen Frame. */
    fun setForegroundFrame(id: LayerId, on: Boolean): Boolean {
        if (on && !document.canBeForeground(id)) return false
        change(HistoryLabel.ForegroundFrame, document.setForegroundFrame(id, on))
        return true
    }

    /** Frame duplizieren: die Kopie daneben, vom Vordergrund links von ihm. */
    fun duplicateFrame(id: LayerId) {
        val result = document.duplicateFrame(id)
        change(HistoryLabel.DuplicateFrame, result.document)
        for ((from, to) in result.copies) renderer.copyLayerPixels(from, to)
    }

    /** Seite ganz links zur Hintergrundseite machen oder wieder zur normalen Seite. */
    fun setBackgroundPage(id: LayerId, on: Boolean): Boolean {
        if (on && !document.canBeBackground(id)) return false
        change(if (document.animationAssist) HistoryLabel.BackgroundFrame else HistoryLabel.BackgroundPage, document.setBackgroundPage(id, on))
        return true
    }

    override fun selectMask(id: LayerId) {
        val next = document.selectMask(id)
        if (next != document) show(next)
    }

    override fun setVisible(id: LayerId, visible: Boolean) = change(HistoryLabel.Visibility, document.setVisible(id, visible))

    override fun setOpacity(id: LayerId, opacity: Float) =
        change(HistoryLabel.Opacity, document.setOpacity(id, opacity), coalesceKey = HistoryLabel.Opacity to id)

    /** Mehrere Ebenen auf dieselbe Deckkraft; den Regler ziehen ist ein Schritt. */
    override fun setOpacityAll(ids: Collection<LayerId>, opacity: Float) =
        change(HistoryLabel.Opacity, document.setOpacity(ids, opacity), coalesceKey = HistoryLabel.Opacity to ids.toSet())

    override fun setTag(ids: Collection<LayerId>, tag: LayerTag?) = change(HistoryLabel.Tag, document.setTag(ids, tag))

    override fun setBlendMode(id: LayerId, mode: BlendMode) = change(HistoryLabel.BlendMode, document.setBlendMode(id, mode))

    override fun setLocked(id: LayerId, locked: Boolean) = change(HistoryLabel.Lock, document.setLocked(id, locked))

    override fun rename(id: LayerId, name: String) {
        if (name.isNotBlank()) change(HistoryLabel.Rename, document.rename(id, name.trim()))
    }

    override fun setBackgroundVisible(visible: Boolean) =
        change(HistoryLabel.Background, document.setBackgroundVisible(visible))

    fun setBackgroundColor(argb: Int) = change(HistoryLabel.Background, document.setBackgroundColor(argb))

    /** Papier (Spec 13 §3.2); Regler ziehen ergibt einen Schritt, eine andere Textur einen eigenen. */
    fun setPaper(paper: Paper?) {
        val key = paper?.takeIf { it.texture == document.paper?.texture }?.let { HistoryLabel.Paper to it.texture }
        change(HistoryLabel.Paper, document.setPaper(paper), coalesceKey = key)
    }

    override fun move(id: LayerId, anchor: LayerId, placement: Placement) =
        change(HistoryLabel.MoveLayer, document.moveLayer(id, anchor, placement))

    override fun canDelete(id: LayerId): Boolean = document.layer(id) != null && document.canDelete(id)

    /** false, wenn die Ebene gesperrt oder die letzte ist. */
    override fun delete(id: LayerId): Boolean {
        if (!canDelete(id)) return false
        change(HistoryLabel.DeleteLayer, document.deleteLayer(id))
        return true
    }

    override fun duplicate(id: LayerId) {
        val result = document.duplicateLayer(id)
        change(HistoryLabel.DuplicateLayer, result.document)
        for ((from, to) in result.copies) renderer.copyLayerPixels(from, to)
    }

    /** Sammelmenü: jede Ebene direkt über ihrem Original kopieren, ein Schritt. */
    override fun duplicateAll(ids: Collection<LayerId>) {
        if (ids.isEmpty()) return
        val result = document.duplicateLayers(ids)
        change(HistoryLabel.DuplicateLayer, result.document)
        for ((from, to) in result.copies) renderer.copyLayerPixels(from, to)
    }

    /** Sammelmenü: alle löschbaren Ebenen in einem Schritt; false, wenn keine gelöscht werden konnte. */
    override fun deleteAll(ids: Collection<LayerId>): Boolean {
        var next = document
        for (id in ids) {
            if (next.layer(id) != null && next.canDelete(id) && !next.isLockedEffectively(id)) next = next.deleteLayer(id)
        }
        if (next == document) return false
        change(HistoryLabel.DeleteLayer, next)
        return true
    }

    /** Solo-Sichtbarkeit (Spec 04 Ergänzungen): an für [id], erneut für dieselbe Ebene aus. Kein Rückgängig-Schritt. */
    override fun toggleSolo(id: LayerId) {
        show(document.setSolo(if (document.soloLayer?.id == id) null else id))
    }

    override fun setPrivate(id: LayerId, on: Boolean) = change(HistoryLabel.Private, document.setPrivate(id, on))

    /** Leeren einer Ebene oder Maske ([id] darf die Id einer Maske sein). */
    override fun clear(id: LayerId): Boolean {
        if (isLocked(id) || document.layer(id)?.hasPixels == false) return false
        val record = newRecord()
        renderer.clearLayerPixels(id, record)
        push(DocumentStep(HistoryLabel.ClearLayer, document, document, record))
        return true
    }

    /**
     * Bild einfügen (Spec 09 §2): neue Ebene [name] über der aktiven mit [canvasPixels] (Leinwandgröße, RGBA8
     * premultiplied). Rückgängig entfernt die Ebene; Wiederholen belebt sie samt Pixeln wieder.
     */
    fun insertImage(name: String, canvasPixels: ByteArray, asPrivate: Boolean = false) {
        val added = document.addLayer(name)
        change(HistoryLabel.InsertImage, if (asPrivate) added.setPrivate(added.activeLayerId, true) else added)
        renderer.placeImage(document.activeLayerId, canvasPixels)
    }

    /**
     * In die Maske [mask] einfügen (Spec 13 §5.1): [canvasPixels] wie bei [insertImage], als Helligkeit. false, wenn es
     * die Maske nicht (mehr) gibt oder ihre Ebene gesperrt ist.
     */
    fun pasteIntoMask(mask: LayerId, canvasPixels: ByteArray): Boolean {
        if (document.maskOwner(mask) == null) return false
        return pixelStep(mask, HistoryLabel.PasteMask) { renderer.pasteMaskPixels(mask, canvasPixels, it) }
    }

    // --- ColorDrop (Spec 05 §3) ---

    private var fillActive = false
    private var fillRecolor = false

    /** Läuft gerade eine Vorschau (ColorDrop oder Umfärben)? */
    val fillPreviewing: Boolean get() = fillActive

    /**
     * Vorschau einer Füllung der aktiven Ebene am Oberflächenpunkt; ersetzt eine laufende. false (und nichts
     * geschieht), wenn die Ebene gesperrt oder ausgeblendet ist. Mit [recolor] wird umgefärbt (R03 §1.9).
     */
    fun previewFill(x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean = false, options: FillOptions = FillOptions()): Boolean {
        if (!canPaint()) return false
        renderer.fillPreview(document.paintTargetId, x, y, paintColor(argb), threshold, recolor, options)
        fillActive = true
        fillRecolor = recolor
        return true
    }

    /** Laufende Vorschau als Schritt „Füllen" bzw. „Umfärben" übernehmen. */
    fun commitFill() {
        if (!fillActive) return
        fillActive = false
        val record = newRecord()
        renderer.fillCommit(record)
        push(DocumentStep(if (fillRecolor) HistoryLabel.Recolor else HistoryLabel.Fill, document, document, record))
    }

    fun cancelFill() {
        if (!fillActive) return
        fillActive = false
        renderer.fillCancel()
    }

    /**
     * Die eben übernommene Füllung abbrechen, solange der Kern sie noch rechnet (Spec 13 §4.1). Sie verschwindet auch
     * aus der Historie. false, wenn inzwischen etwas anderes geschehen ist.
     */
    fun abortFill(): Boolean {
        val step = history.latest as? DocumentStep ?: return false
        val record = step.record ?: return false
        if (fillActive || (step.label != HistoryLabel.Fill && step.label != HistoryLabel.Recolor)) return false
        renderer.fillCancel(record)
        history.dropLatest()
        retain()
        onHistoryChange()
        return true
    }

    override fun canMergeDown(id: LayerId): Boolean {
        val below = document.layer(id)?.let { document.layerBelow(id) } ?: return false
        // Auf eine Filterebene lässt sich nichts legen: für sich allein hat sie kein Bild.
        return !isLocked(id) && !below.locked && !below.isFilter
    }

    override fun combineDown(id: LayerId): Boolean {
        if (document.layer(id)?.let { document.layerBelow(id) } == null) return false
        change(HistoryLabel.Group, document.combineDown(id, groupName()))
        return true
    }

    override fun group(ids: Collection<LayerId>): Boolean {
        val known = ids.filter { document.layer(it) != null }
        if (known.isEmpty()) return false
        change(HistoryLabel.Group, document.groupLayers(known, groupName()))
        return true
    }

    override fun flatten(id: LayerId): Boolean {
        val group = document.layer(id) ?: return false
        if (!group.isGroup || isLocked(id) || document.children(id).isEmpty()) return false
        val result = document.flattenGroup(id)
        val record = newRecord()
        renderer.mergeLayerPixels(result.sources, result.target, record)
        change(HistoryLabel.Flatten, result.document, record = record)
        return true
    }

    override fun setCollapsed(id: LayerId, collapsed: Boolean) = show(document.setCollapsed(id, collapsed))

    override fun setPassThrough(id: LayerId) = change(HistoryLabel.BlendMode, document.setPassThrough(id))

    override fun setAlphaLock(id: LayerId, on: Boolean) = change(HistoryLabel.AlphaLock, document.setAlphaLock(id, on))

    override fun setClipping(id: LayerId, on: Boolean) = change(HistoryLabel.Clipping, document.setClipping(id, on))

    override fun setAssisted(id: LayerId, on: Boolean) = change(HistoryLabel.Assisted, document.setAssisted(id, on))

    // --- Textebenen (Spec 08 §4) ---

    private var textBefore: Document? = null

    /** Neue Textebene über der aktiven; ihre Pixel zeichnet der Aufrufer aus dem Inhalt. */
    fun addText(content: TextContent, fallbackName: String) {
        endSelection()
        change(HistoryLabel.AddText, document.addTextLayer(content, fallbackName))
    }

    /** Bearbeiten beginnen: alle Änderungen bis [endTextEdit] werden ein Rückgängig-Schritt. */
    fun beginTextEdit() {
        if (textBefore == null) textBefore = document
    }

    /** Vorschau einer Änderung während des Bearbeitens (noch kein Schritt). */
    fun previewText(id: LayerId, content: TextContent, fallbackName: String) {
        if (document.layer(id)?.isText != true) return
        show(document.setText(id, content, fallbackName))
    }

    /** Übernehmen (ein Schritt, falls sich etwas geändert hat) oder verwerfen. */
    fun endTextEdit(apply: Boolean) {
        val before = textBefore ?: return
        textBefore = null
        if (!apply) {
            show(before)
        } else if (document != before) {
            push(DocumentStep(HistoryLabel.EditText, before, document))
        }
    }

    /** Textebene bzw. Filterebene in eine Rasterebene wandeln; ein unsichtbarer oder unbekannter Filter bleibt, wie er ist. */
    override fun rasterize(id: LayerId) {
        val layer = document.layer(id) ?: return
        if (layer.isText) {
            change(HistoryLabel.Rasterize, document.rasterize(id))
        } else if (layer.filterWorks && !isLocked(id)) {
            val record = newRecord()
            renderer.rasterizeFilterPixels(id, record)
            change(HistoryLabel.Rasterize, document.rasterize(id), record = record)
        }
    }

    // --- Filterebenen (Spec 13 §5.2) ---

    private var filterBefore: Document? = null
    private var filterLabel = HistoryLabel.EditFilter

    /**
     * Neue Filterebene [name] über der aktiven, gleich zum Bearbeiten: Anlegen und Einstellen sind ein Schritt,
     * Verwerfen entfernt sie wieder. Endet mit [endFilterEdit].
     */
    fun addFilter(content: FilterContent, name: String) {
        endFilterEdit(apply = true)
        endSelection()
        filterBefore = document
        filterLabel = HistoryLabel.AddFilter
        show(document.addFilterLayer(content, name))
    }

    /** Werte einer Filterebene beim Einstellen zeigen; der erste Aufruf beginnt das Bearbeiten (noch kein Schritt). */
    fun previewFilter(id: LayerId, content: FilterContent) {
        if (document.layer(id)?.isFilter != true) return
        if (filterBefore == null) {
            filterBefore = document
            filterLabel = HistoryLabel.EditFilter
        }
        show(document.setFilter(id, content))
    }

    /** Bild ohne den Filter zeigen, solange „Vorschau" gehalten wird; ändert das Dokument nicht. */
    fun peekWithoutFilter(id: LayerId, original: Boolean) {
        if (document.layer(id)?.isFilter == true) renderer.setDocument(if (original) document.setVisible(id, false) else document)
    }

    /** Übernehmen (ein Schritt, falls sich etwas geändert hat) oder die alten Werte herstellen. */
    fun endFilterEdit(apply: Boolean) {
        val before = filterBefore ?: return
        filterBefore = null
        if (!apply) {
            show(keepIdsUnique(before))
        } else if (document != before) {
            push(DocumentStep(filterLabel, before, document))
        }
    }

    /** Vor Operationen, die Pixel verändern (Transformieren, Anpassungen …): Textebenen werden zuerst gerastert. */
    fun rasterizeIfText(id: LayerId) {
        if (document.layer(id)?.isText == true) rasterize(id)
    }

    override fun setReference(id: LayerId, on: Boolean) = change(HistoryLabel.Reference, document.setReference(id, on))

    override fun addMask(id: LayerId) = change(HistoryLabel.Mask, document.addMask(id))

    override fun deleteMask(id: LayerId) = change(HistoryLabel.Mask, document.deleteMask(id))

    override fun setMaskVisible(id: LayerId, visible: Boolean) =
        change(HistoryLabel.Mask, document.setMaskVisible(id, visible))

    /** Maske in die Ebene backen und entfernen (Spec 04 §4: Anwenden). */
    override fun applyMask(id: LayerId): Boolean {
        val layer = document.layer(id) ?: return false
        if (layer.mask == null || layer.locked || layer.isFilter) return false
        val record = newRecord()
        renderer.applyMaskPixels(id, record)
        change(HistoryLabel.ApplyMask, document.deleteMask(id), record = record)
        return true
    }

    /** Farben umkehren; [id] darf eine Maske sein (dann der Maskenwert). */
    override fun invert(id: LayerId): Boolean = pixelStep(id, HistoryLabel.Invert) { renderer.invertLayerPixels(id, it) }

    /** Ebene bzw. Maske ganz mit [argb] füllen (Maske: als Graustufe). */
    override fun fill(id: LayerId, argb: Int): Boolean {
        val color = if (document.maskOwner(id) != null) maskGray(argb) else argb
        return pixelStep(id, HistoryLabel.FillLayer) { renderer.fillLayerPixels(id, color, it) }
    }

    // --- Auswahl (Spec 06 §1) ---

    private var selectionRecord: Long? = null

    /**
     * Auswahl ändern. Mit [continuing] ersetzt der Aufruf die Vorschau des vorigen derselben Geste (Schwellwert ziehen,
     * weiche Kante am Regler) und bleibt ein Schritt; sonst beginnt ein neuer Schritt „Auswahl".
     */
    fun select(op: SelectionOp, continuing: Boolean = false) {
        val running = selectionRecord
        if (continuing && running != null) {
            renderer.select(op, running)
            return
        }
        if (op == SelectionOp.Clear && !document.selectionActive) return
        val active = when (op) {
            SelectionOp.Clear -> false
            is SelectionOp.Feather -> document.selectionActive
            is SelectionOp.Polygon -> document.selectionActive || !op.subtract
            is SelectionOp.Flood -> document.selectionActive || !op.subtract
            is SelectionOp.FromLayer -> document.selectionActive || !op.subtract
            else -> true
        }
        val record = newRecord()
        selectionRecord = record
        renderer.select(op, record)
        change(HistoryLabel.Selection, document.copy(selectionActive = active), record = record)
    }

    /** Die laufende Auswahl-Geste (bzw. das Ziehen am Regler) ist beendet. */
    fun endSelection() {
        selectionRecord = null
    }

    /**
     * Kopieren & Einfügen: die ausgewählten Pixel der aktiven Ebene als neue Ebene [name] darüber (ohne Auswahl die ganze
     * Ebene). false bei Gruppen.
     */
    fun copyPasteSelection(name: String): Boolean {
        val source = document.activeLayer
        if (!source.hasPixels) return false
        change(HistoryLabel.CopyPaste, document.addLayer(name))
        renderer.copySelectionPixels(source.id, document.activeLayerId)
        return true
    }

    /** Auswählen (Spec 04 §3): Deckung der Ebene als Auswahl. */
    override fun selectLayerContent(id: LayerId) {
        if (document.layer(id)?.hasPixels != true) return
        endSelection()
        select(SelectionOp.FromLayer(id))
        endSelection()
    }

    // --- Anpassungen (Spec 07) ---

    var adjustActive: Boolean = false
        private set
    private var adjustChanged = false

    /** Beginnt eine Anpassung der aktiven Ebene bzw. Maske; false, wenn dort nicht gemalt werden darf. */
    fun beginAdjust(pen: Boolean): Boolean {
        if (adjustActive) return true
        // Anpassungen ändern Pixel: eine Textebene wird dafür zuerst gerastert (Spec 08 §4).
        if (!document.maskSelected) rasterizeIfText(document.activeLayerId)
        if (!canPaint()) return false
        renderer.adjustBegin(document.paintTargetId, pen)
        adjustActive = true
        adjustChanged = false
        return true
    }

    fun updateAdjust(params: AdjustmentParams) {
        if (!adjustActive) return
        renderer.adjustSet(params)
        adjustChanged = true
    }

    /** Stift-Modus: Punkte in Leinwandpixeln. */
    fun paintAdjust(points: FloatArray, radius: Float, opacity: Float) {
        if (!adjustActive) return
        renderer.adjustPaint(points, radius, opacity)
        adjustChanged = true
    }

    fun previewAdjust(original: Boolean) {
        if (adjustActive) renderer.adjustPreview(original)
    }

    /** Beendet die Anpassung: mit [apply] (und einer Änderung) als Schritt „Anpassung", sonst verworfen. */
    fun endAdjust(apply: Boolean) {
        if (!adjustActive) return
        adjustActive = false
        if (!apply || !adjustChanged) {
            renderer.adjustCancel()
            return
        }
        val record = newRecord()
        renderer.adjustCommit(record)
        push(DocumentStep(HistoryLabel.Adjustment, document, document, record))
    }

    // --- Transformieren (Spec 06 §2) ---

    var transformActive: Boolean = false
        private set

    /**
     * Ebenen, die Transformieren bewegt: die aktive Rasterebene samt Maske bzw. bei einer Gruppe alle Rasterebenen darin;
     * gesperrte und ausgeblendete nicht.
     */
    fun transformTargets(): List<LayerId> {
        val active = document.activeLayer
        val layers = if (active.isGroup) document.layers.filter { document.isInside(it.id, active.id) } else listOf(active)
        return layers.filter { !it.isGroup && !document.isLockedEffectively(it.id) && document.isShown(it.id) }
            .flatMap { listOfNotNull(it.id.takeIf { _ -> it.hasPixels }, it.mask?.id) }
    }

    /** Beginnt eine Transformation; false, wenn es nichts zu bewegen gibt. */
    fun beginTransform(): Boolean {
        if (transformActive) return true
        val targets = transformTargets()
        if (targets.isEmpty()) return false
        // Transformieren verändert Pixel: betroffene Textebenen in einem Schritt rastern (Spec 08 §4).
        val texts = targets.filter { document.layer(it)?.isText == true }
        if (texts.isNotEmpty()) change(HistoryLabel.Rasterize, texts.fold(document) { d, id -> d.rasterize(id) })
        renderer.transformBegin(targets)
        transformActive = true
        return true
    }

    fun updateTransform(mesh: TransformMesh) {
        if (transformActive) renderer.transformUpdate(mesh)
    }

    /** Beendet die Transformation: mit [changed] als Schritt „Transformieren", sonst ohne Spur. */
    fun endTransform(changed: Boolean) {
        if (!transformActive) return
        transformActive = false
        if (!changed) {
            renderer.transformCancel()
            return
        }
        val record = newRecord()
        renderer.transformCommit(record)
        push(DocumentStep(HistoryLabel.Transform, document, document, record))
    }

    /** Darf gerade auf die aktive Ebene bzw. ihre Maske gemalt werden (sichtbar, nicht gesperrt, keine Gruppe)? */
    fun canPaint(): Boolean {
        val layer = document.activeLayer
        return !layer.isGroup && document.isShown(layer.id) && !document.isLockedEffectively(layer.id) &&
            (!document.maskSelected || layer.mask!!.visible) && (layer.hasPixels && !layer.isText || document.maskSelected)
    }

    /** Farbe, mit der gemalt wird: auf einer Maske die Graustufe (Spec 04 §4). */
    fun paintColor(argb: Int): Int = if (document.maskSelected) maskGray(argb) else argb

    private fun pixelStep(id: LayerId, label: HistoryLabel, apply: (Long) -> Unit): Boolean {
        val layer = document.layer(id) ?: document.maskOwner(id) ?: return false
        if (layer.isGroup || (layer.id == id && layer.isFilter) || document.isLockedEffectively(layer.id)) return false
        val record = newRecord()
        apply(record)
        push(DocumentStep(label, document, document, record))
        return true
    }

    override fun mergeDown(id: LayerId): Boolean {
        if (!canMergeDown(id)) return false
        return merge(listOf(document.layerBelow(id)!!.id, id))
    }

    /** Pinch über mehrere Ebenen: alles von der untersten bis zur obersten Ebene der Auswahl. */
    override fun merge(ids: Collection<LayerId>): Boolean {
        if (ids.size < 2) return false
        val parent = document.layer(document.activeLayerId)?.takeIf { it.id in ids }?.parentId
            ?: document.layer(ids.first())?.parentId
        if (ids.count { document.layer(it)?.parentId == parent } < 2) return false
        val result = document.mergeLayers(ids)
        if (result.sources.any { isLocked(it) } || document.layer(result.target)?.isFilter == true) return false
        // Zusammengesetzt wird, wie angezeigt: Solo darf dabei keine Ebene verschlucken.
        if (document.soloLayer != null) show(document.setSolo(null))
        val record = newRecord()
        renderer.mergeLayerPixels(result.sources, result.target, record)
        change(HistoryLabel.MergeLayers, result.document.setSolo(null), record = record)
        return true
    }

    /** Der Native-Kern hat einen Strich übernommen (Pixel-Eintrag [record]). */
    fun onStrokeCommitted(record: Long, layerId: LayerId) = push(StrokeStep(record, layerId))

    /**
     * Modus, dem neue Schritte angehören (0 = keiner). Mit [simplifiedUndo] nehmen Rückgängig und Wiederholen
     * aufeinanderfolgende Schritte desselben Modus als einen Block (R01 §8.3 „Vereinfachtes Rückgängig").
     */
    var modeGroup: Long = 0
    var simplifiedUndo: Boolean = true
    private var nextGroup = 1L

    /** Beginnt einen neuen Modus-Block (Auswahl, Umfärben …); [endModeGroup] beendet ihn. */
    fun beginModeGroup() {
        modeGroup = nextGroup++
    }

    fun endModeGroup() {
        modeGroup = 0
    }

    /** Nimmt den jüngsten Schritt (bzw. Modus-Block) zurück; liefert ihn für den Banner, null ohne Schritt. */
    fun undo(): HistoryStep? {
        settle()
        val group = history.undoGroup
        var step = undoOne() ?: return null
        while (blocks(group) && history.undoGroup == group) step = undoOne() ?: break
        return step
    }

    fun redo(): HistoryStep? {
        settle()
        val group = history.redoGroup
        var step = redoOne() ?: return null
        while (blocks(group) && history.redoGroup == group) step = redoOne() ?: break
        return step
    }

    /** Ein Block gilt erst nach dem Modus: solange er läuft, geht Rückgängig Schritt für Schritt. */
    private fun blocks(group: Long) = simplifiedUndo && group != 0L && group != modeGroup

    private fun undoOne(): HistoryStep? {
        cancelFill()  // eine stehende Vorschau (Umfärben) verschwindet einfach
        endSelection()
        val step = history.undo() ?: return null
        onStep(step.label, true)
        when (step) {
            is DocumentStep -> {
                document = keepIdsUnique(step.before)
                renderer.setDocument(document)
                step.record?.let(renderer::swapPixels)
                onChange(document)
            }
            is StrokeStep -> renderer.swapPixels(step.record)
        }
        onHistoryChange()
        return step
    }

    private fun redoOne(): HistoryStep? {
        cancelFill()
        endSelection()
        val step = history.redo() ?: return null
        onStep(step.label, false)
        when (step) {
            is DocumentStep -> {
                document = keepIdsUnique(step.after)
                renderer.setDocument(document)
                step.record?.let(renderer::swapPixels)
                onChange(document)
            }
            is StrokeStep -> renderer.swapPixels(step.record)
        }
        onHistoryChange()
        return step
    }

    /**
     * Hält die Historie im Speicherbudget: verwirft älteste Schritte, solange der Kern mehr als [budgetBytes] für
     * Snapshots meldet. Die Meldung hinkt einen Frame hinterher; daher höchstens einen Schritt je Aufruf.
     */
    fun enforceBudget(historyBytes: Long, budgetBytes: Long) {
        if (historyBytes > budgetBytes && history.dropOldest()) {
            retain()
            onHistoryChange()
        }
    }

    /** Gesperrt (bei einer Maske: ihre Ebene), auch durch eine Gruppe darüber. */
    private fun isLocked(id: LayerId): Boolean {
        val layer = document.layer(id) ?: document.maskOwner(id) ?: return false
        return document.isLockedEffectively(layer.id)
    }

    /**
     * Ein früherer Zustand trägt auch einen früheren Id-Zähler. Würde er übernommen, bekäme die nächste neue Ebene
     * eine Id, deren Pixel der Kern womöglich noch für die Historie aufbewahrt – sie erschiene mit fremdem Inhalt.
     * Daher bleibt der Zähler beim höchsten Stand.
     */
    private fun keepIdsUnique(target: Document): Document {
        // Solo, Seiten-, Animationsassistent und 3D-Szene gehören zur Ansicht, nicht zum Verlauf.
        val viewed = target.copy(
            soloLayerId = document.soloLayerId,
            pageAssist = document.pageAssist,
            animationAssist = document.animationAssist,
            animation = document.animation,
            scene3D = document.scene3D,
        )
        return if (viewed.nextLayerId >= document.nextLayerId) viewed else viewed.copy(nextLayerId = document.nextLayerId)
    }

    private fun change(label: HistoryLabel, next: Document, record: Long? = null, coalesceKey: Any? = null) {
        if (next == document && record == null) return
        endFilterEdit(apply = true)  // ein offener Filter ist ein eigener Schritt davor
        if (record == null) settle()  // sonst schon mit newRecord
        val before = document
        show(next)
        push(DocumentStep(label, before, next, record, coalesceKey))
    }

    private fun show(next: Document) {
        document = next
        renderer.setDocument(next)
        onChange(next)
    }

    private fun push(step: HistoryStep) {
        history.push(step, modeGroup)
        onStep(step.label, null)
        retain()
        onHistoryChange()
    }

    /** Teilt dem Kern mit, was die Historie noch erreicht; nicht mehr Wiederholbares wird dort frei. */
    private fun retain() = renderer.retainHistory(history.reachableLayers(document), history.reachableRecords())

    companion object {
        /** Eigene Nummern für Pixel-Einträge; Striche nummeriert der Kern ab 1 (Renderer::kFirstDocumentRecord). */
        const val FIRST_DOCUMENT_RECORD = 1L shl 40

        /** Graustufe (Luminanz) einer Farbe für Masken; Alpha bleibt. */
        fun maskGray(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            val l = ((30 * r + 59 * g + 11 * b + 50) / 100).coerceIn(0, 255)
            return (argb and 0xFF000000.toInt()) or (l shl 16) or (l shl 8) or l
        }
    }
}
