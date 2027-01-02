package app.atelier.engine

import android.view.Surface
import app.atelier.core.document.AdjustmentParams
import app.atelier.core.document.Document
import app.atelier.core.document.currentPage
import app.atelier.core.document.isPageHidden
import app.atelier.core.document.onionSkins
import app.atelier.core.document.traceFactors
import app.atelier.core.document.pageOf
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.Interpolation
import app.atelier.core.document.FillOptions
import app.atelier.core.document.LayerId
import app.atelier.core.document.Mesh3D
import app.atelier.core.document.SelectionOp
import app.atelier.core.document.TileBlob
import app.atelier.core.document.TransformMesh
import app.atelier.core.input.InputSampleBatch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Warum der Kern nicht weiterarbeiten kann; Reihenfolge wie im Kern. */
enum class SessionLoss { None, GpuLost, OutOfMemory }

/**
 * Typisierte Hülle um eine Native-Engine-Instanz (eine pro geöffneter Leinwand).
 *
 * Thread-Bindung: Alle Aufrufe müssen vom Thread kommen, der die Instanz erzeugt hat
 * (in der Praxis der Main-Thread, auf dem auch die SurfaceHolder-Callbacks laufen).
 * Der Native-Kern rendert auf seinem eigenen Thread; diese Klasse steuert nur den Lebenszyklus.
 * [detachSurface] blockiert, bis der Render-Thread die Oberfläche losgelassen hat – passend zu
 * `SurfaceHolder.Callback.surfaceDestroyed`, nach dem das System die Oberfläche sofort entfernt.
 *
 * Nach [close] ist die Instanz unbrauchbar; jeder weitere Aufruf außer [close] wirft.
 */
class EngineFacade internal constructor(
    private val native: EngineNative,
    /** Leinwandgröße in Pixeln; muss zum Dokument passen ([setDocument]). */
    val canvasWidth: Int = DEFAULT_CANVAS_SIZE,
    val canvasHeight: Int = DEFAULT_CANVAS_SIZE,
    /** 16-Bit-Leinwand (Spec 01 §2): Ebenen als RGBA16F, wenn die GPU es kann ([deepColor]). */
    deepColorWanted: Boolean = false,
) : AutoCloseable, DocumentRenderer {

    constructor(
        canvasWidth: Int = DEFAULT_CANVAS_SIZE,
        canvasHeight: Int = DEFAULT_CANVAS_SIZE,
        deepColor: Boolean = false,
    ) : this(JniEngineNative, canvasWidth, canvasHeight, deepColor)

    private val ownerThread: Thread = Thread.currentThread()
    private var handle: Long =
        if (deepColorWanted) native.create(canvasWidth, canvasHeight, true) else native.create(canvasWidth, canvasHeight)

    /** Liegen die Ebenen in 16 Bit? Bis zum ersten Gerät der Wunsch, danach das Ergebnis. */
    val deepColor: Boolean
        get() = !isClosed && native.deepColor(handle)

    /** Druckvorschau einer CMYK-Leinwand (Spec 05 §4): 0 = aus, 1 = gestrichen, 2 = ungestrichen. */
    fun setColorProof(model: Int) {
        checkUsable()
        native.setColorProof(handle, model)
    }

    /**
     * Ansichtshilfen nur für den Bildschirm (Spec 13 §2.2): Werteansicht mit [valueContrast] (0 = aus, 1 = unverändert)
     * und [smoothZoom], Glättung auch über 400 %.
     */
    fun setViewAids(valueContrast: Float, smoothZoom: Boolean) {
        checkUsable()
        require(valueContrast >= 0f) { "Kontrast darf nicht negativ sein" }
        native.setViewAids(handle, valueContrast, smoothZoom)
    }

    /** Durchpausen (Spec 13 §2.2): so weit treten die übrigen Ebenen zurück, 0 = aus. Gilt ab dem nächsten [setDocument]. */
    var traceStrength: Float = 0f

    init {
        check(handle != 0L) { "Native-Engine konnte nicht erzeugt werden" }
    }

    val isClosed: Boolean
        get() = handle == 0L

    var hasSurface: Boolean = false
        private set

    /** Bindet die Oberfläche an; eine vorher angebundene wird ersetzt. false, wenn kein Fenster erzeugt werden konnte. */
    fun attachSurface(surface: Surface): Boolean {
        checkUsable()
        hasSurface = native.attachSurface(handle, surface)
        return hasSurface
    }

    fun detachSurface() {
        checkUsable()
        if (hasSurface) {
            native.detachSurface(handle)
            hasSurface = false
        }
    }

    /** Größe der angebundenen Oberfläche in Pixeln. false ohne Oberfläche oder bei ungültiger Größe. */
    fun resize(width: Int, height: Int): Boolean {
        checkUsable()
        return native.resize(handle, width, height)
    }

    /** Fordert einen neuen Frame an; der Native-Kern zeichnet asynchron auf seinem Render-Thread. */
    fun requestRender() {
        checkUsable()
        native.requestRender(handle)
    }

    /**
     * Übergibt die Samples an den Render-Thread, ohne auf ihn zu warten. Der Stapel kann danach sofort
     * wiederverwendet werden. Gibt die Anzahl angenommener Samples zurück; weniger als [InputSampleBatch.count]
     * bedeutet, dass die Native-Warteschlange voll war.
     */
    fun pushInput(batch: InputSampleBatch): Int {
        checkUsable()
        if (batch.isEmpty) return 0
        val accepted = native.pushInput(handle, batch.buffer, batch.count)
        check(accepted >= 0) { "Native-Kern hat den Eingabepuffer abgelehnt" }
        return accepted
    }

    /**
     * Übergibt Ebenenstapel und Hintergrund des Dokuments an den Native-Kern. Nach jeder Änderung am Dokument
     * aufrufen; der Kern gleicht über die LayerIds ab und zeichnet asynchron neu (Architektur §5).
     */
    override fun setDocument(document: Document) {
        checkUsable()
        val entries = nativeEntries(document, traceStrength)
        val structure = LongArray(entries.size * 3)
        entries.forEachIndexed { i, e ->
            structure[i * 3] = e.kind.toLong()
            structure[i * 3 + 1] = e.parent
            structure[i * 3 + 2] = (e.flags.toLong() and 0xFFFFFFFFL) or (e.view.toLong() shl 32)
        }
        val accepted = native.setLayers(
            handle,
            LongArray(entries.size) { entries[it].id },
            BooleanArray(entries.size) { entries[it].visible },
            FloatArray(entries.size) { entries[it].opacity },
            IntArray(entries.size) { entries[it].blendMode },
            BooleanArray(entries.size) { entries[it].locked },
            structure,
            document.paintTargetId.value,
            document.background.color,
            document.background.visible,
            if (entries.any { it.filter != null }) Array(entries.size) { entries[it].filter } else null,
        )
        check(accepted) { "Native-Kern hat den Ebenenstapel abgelehnt" }
    }

    override fun select(op: SelectionOp, record: Long) {
        checkUsable()
        when (op) {
            is SelectionOp.Polygon -> native.select(handle, 0, op.subtract, op.points, 0f, 0f, 0f, 0f, 0, null, record)
            is SelectionOp.Flood ->
                native.select(handle, 1, op.subtract, null, op.x, op.y, op.threshold.coerceIn(0f, 1f), 0f, 0, null, record)
            SelectionOp.Invert -> native.select(handle, 2, false, null, 0f, 0f, 0f, 0f, 0, null, record)
            SelectionOp.Clear -> native.select(handle, 3, false, null, 0f, 0f, 0f, 0f, 0, null, record)
            SelectionOp.All -> native.select(handle, 4, false, null, 0f, 0f, 0f, 0f, 0, null, record)
            is SelectionOp.Feather -> native.select(handle, 5, false, null, 0f, 0f, 0f, op.radius, 0, null, record)
            is SelectionOp.FromLayer -> native.select(handle, 6, op.subtract, null, 0f, 0f, 0f, 0f, op.layer.value, null, record)
            is SelectionOp.Load -> native.select(handle, 7, false, null, 0f, 0f, 0f, 0f, 0, op.mask, record)
        }
    }

    override fun adjustBegin(layer: LayerId, pen: Boolean) {
        checkUsable()
        native.adjustBegin(handle, layer.value, pen)
    }

    override fun adjustSet(params: AdjustmentParams) {
        checkUsable()
        native.adjustSet(handle, params.kind.ordinal, params.values, params.lut)
    }

    override fun adjustPaint(points: FloatArray, radius: Float, opacity: Float) {
        checkUsable()
        native.adjustPaint(handle, points, radius, opacity)
    }

    override fun adjustPreview(original: Boolean) {
        checkUsable()
        native.adjustPreview(handle, original)
    }

    override fun adjustCommit(record: Long) {
        checkUsable()
        native.adjustCommit(handle, record)
    }

    override fun adjustCancel() {
        checkUsable()
        native.adjustCancel(handle)
    }

    override fun transformBegin(layers: List<LayerId>) {
        checkUsable()
        native.transformBegin(handle, LongArray(layers.size) { layers[it].value })
    }

    override fun transformUpdate(mesh: TransformMesh) {
        checkUsable()
        native.transformUpdate(
            handle, mesh.sourceX, mesh.sourceY, mesh.sourceWidth, mesh.sourceHeight, mesh.cols, mesh.rows, mesh.points,
            mesh.interpolation.ordinal,
        )
    }

    override fun transformCommit(record: Long) {
        checkUsable()
        native.transformCommit(handle, record)
    }

    override fun transformCancel() {
        checkUsable()
        native.transformCancel(handle)
    }

    /**
     * Rahmen des Inhalts der laufenden Transformation (Leinwandpixel: x, y, Breite, Höhe), sobald [transformBegin]
     * angewendet ist; Breite 0 = kein Inhalt, null ohne Antwort. Blockiert – nicht auf dem Main-Thread aufrufen.
     */
    fun transformBounds(): FloatArray? = if (isClosed) null else native.transformBounds(handle)

    override fun copySelectionPixels(from: LayerId, to: LayerId) {
        checkUsable()
        native.copySelection(handle, from.value, to.value)
    }

    /**
     * Aktuelle Auswahl als Maske in Leinwandgröße (1 Byte je Pixel), null ohne Auswahl oder Antwort. Blockiert, bis alles
     * vorher Übergebene angewendet ist – nicht auf dem Main-Thread aufrufen.
     */
    fun readSelection(): ByteArray? {
        if (isClosed) return null
        val result = native.readSelection(handle) ?: return null
        val size = result[0] as IntArray
        val mask = result[1] as ByteArray
        return mask.takeIf { it.isNotEmpty() && it.size == size[0] * size[1] }
    }

    override fun applyMaskPixels(owner: LayerId, record: Long) {
        checkUsable()
        native.applyMask(handle, owner.value, record)
    }

    override fun rasterizeFilterPixels(layer: LayerId, record: Long) {
        checkUsable()
        native.rasterizeFilter(handle, layer.value, record)
    }

    override fun invertLayerPixels(id: LayerId, record: Long) {
        checkUsable()
        native.invertLayer(handle, id.value, record)
    }

    override fun fillLayerPixels(id: LayerId, argb: Int, record: Long) {
        checkUsable()
        native.fillLayer(handle, id.value, argb, record)
    }

    override fun copyLayerPixels(from: LayerId, to: LayerId) {
        checkUsable()
        native.copyLayer(handle, from.value, to.value)
    }

    override fun mergeLayerPixels(sources: List<LayerId>, target: LayerId, record: Long) {
        checkUsable()
        check(native.mergeLayers(handle, LongArray(sources.size) { sources[it].value }, target.value, record)) {
            "Zusammenführen braucht mindestens eine Quellebene"
        }
    }

    /**
     * Speichern (Spec 09 §1): Tiles, die sich seit dem letzten Aufruf geändert haben, und alle Tiles der Ebenen in
     * [fullLayers] (z. B. neu im Dokument). Blockiert, bis der Render-Thread alles vorher Übergebene angewendet hat –
     * nicht auf dem Main-Thread aufrufen. null, wenn das nicht gelang; die Änderungen bleiben dann vorgemerkt.
     */
    fun exportTiles(fullLayers: Collection<LayerId> = emptyList()): List<TileBlob>? = exportForSave(fullLayers, 0)?.tiles

    /**
     * Wie [exportTiles], dazu ein Vorschaubild des fertigen Bilds mit langer Kante höchstens [thumbnailSide] (0 = keins;
     * ohne GPU, z. B. im Hintergrund, ebenfalls keins).
     */
    fun exportForSave(fullLayers: Collection<LayerId>, thumbnailSide: Int): SaveExport? {
        if (isClosed) return null
        val result = native.exportTiles(handle, fullLayers.map { it.value }.toLongArray(), thumbnailSide) ?: return null
        val layers = result[0] as LongArray
        val tiles = result[1] as IntArray
        @Suppress("UNCHECKED_CAST")
        val data = result[2] as Array<ByteArray>
        val size = result.getOrNull(3) as? IntArray
        val pixels = result.getOrNull(4) as? ByteArray
        val thumbnail = if (size != null && pixels != null && pixels.isNotEmpty()) {
            Thumbnail(size[0], size[1], pixels)
        } else {
            null
        }
        return SaveExport(layers.indices.map { TileBlob(LayerId(layers[it]), tiles[it], data[it]) }, thumbnail)
    }

    /** Laden: gespeicherte Tiles in die (schon übergebenen) Ebenen schreiben; leere werden übergangen. */
    fun importTiles(tiles: List<TileBlob>) {
        checkUsable()
        val present = tiles.filterNot { it.empty }
        if (present.isEmpty()) return
        native.importTiles(
            handle,
            present.map { it.layer.value }.toLongArray(),
            present.map { it.tile }.toIntArray(),
            present.map { it.data }.toTypedArray(),
        )
    }

    /** Bild einfügen (Spec 09 §2): [canvasPixels] in Leinwandgröße, RGBA8 premultiplied, Zeile 0 oben. */
    override fun placeImage(id: LayerId, canvasPixels: ByteArray) {
        checkUsable()
        require(canvasPixels.size == canvasWidth * canvasHeight * 4) { "Pixel müssen die Leinwand abdecken" }
        native.placeImage(handle, id.value, canvasPixels)
    }

    override fun pasteMaskPixels(mask: LayerId, canvasPixels: ByteArray, record: Long) {
        checkUsable()
        require(canvasPixels.size == canvasWidth * canvasHeight * 4) { "Pixel müssen die Leinwand abdecken" }
        native.pasteMask(handle, mask.value, canvasPixels, record)
    }

    /**
     * Das fertige Bild in voller Größe zum Teilen (Spec 09 §3), sobald alles vorher Übergebene angewendet ist.
     * Blockiert – nicht auf dem Main-Thread aufrufen. null ohne Antwort oder ohne GPU (App im Hintergrund).
     * Ohne [paper] fehlt das Papier unter dem Bild (Spec 13 §3.2); was es an Farbe abgewiesen hat, bleibt.
     */
    fun readImage(paper: Boolean = true): CanvasImage? {
        if (isClosed) return null
        val result = (if (paper) native.readImage(handle) else native.readImagePlain(handle, deep = false)) ?: return null
        val size = result[0] as IntArray
        val rgba = result[1] as ByteArray
        if (size[0] <= 0 || size[1] <= 0 || rgba.size != size[0] * size[1] * 4) return null
        return CanvasImage(size[0], size[1], rgba)
    }

    /**
     * Wie [readImage]; von einer 16-Bit-Leinwand mit dem Bild in voller Tiefe ([CanvasImage.half], 16-Bit-Export).
     * Blockiert wie [readImage].
     */
    fun readImageDeep(paper: Boolean = true): CanvasImage? {
        if (isClosed) return null
        if (!deepColor) return readImage(paper)
        val result = (if (paper) native.readImageNative(handle) else native.readImagePlain(handle, deep = true)) ?: return null
        val size = result[0] as IntArray
        val pixels = result[1] as ByteArray
        if (size.size < 3 || size[0] <= 0 || size[1] <= 0) return null
        if (size[2] == 0) return if (pixels.size == size[0] * size[1] * 4) CanvasImage(size[0], size[1], pixels) else null
        if (pixels.size != size[0] * size[1] * 8) return null
        return CanvasImage(size[0], size[1], HalfFloat.toRgba8(pixels), pixels)
    }

    /**
     * Kopieren (Spec 02 §6): Pixel der Ebene [id] in Leinwandgröße (RGBA8 premultiplied, Zeile 0 oben), sobald alles
     * vorher Übergebene angewendet ist. Blockiert – nicht auf dem Main-Thread aufrufen. null ohne Antwort, ohne GPU
     * oder ohne diese Ebene.
     */
    /** Sichtbarkeit der Auswahlmaske 0..1 (Spec 02 §4), gilt ab dem nächsten Frame. */
    /** Maximale Geschwindigkeitsdistanz (R01 §8.3): Leinwandpixel pro Sekunde, die als 100 % Geschwindigkeit gelten. */
    fun setSpeedDistance(pxPerSecond: Float) {
        checkUsable()
        require(pxPerSecond > 0f) { "Geschwindigkeit muss positiv sein" }
        native.setSpeedDistance(handle, pxPerSecond)
    }

    /** Farbe der Arbeitsfläche um die Leinwand (Spec 13 §8.1), immer deckend. */
    fun setWorkspaceColor(argb: Int) {
        checkUsable()
        native.setWorkspaceColor(handle, argb)
    }

    fun setSelectionVisibility(visibility: Float) {
        checkUsable()
        native.setSelectionVisibility(handle, visibility.coerceIn(0f, 1f))
    }

    // ------------------------------------------------------------ 3D-Malen (Spec 08 §8)

    /** Netz der 3D-Ansicht; null entfernt es. false bei ungültigen Daten. */
    fun setModel(mesh: Mesh3D?): Boolean {
        checkUsable()
        if (mesh == null) return native.setModel(handle, FloatArray(0), IntArray(0), IntArray(0), FloatArray(0))
        val ranges = IntArray(mesh.parts.size * 2)
        val materials = FloatArray(mesh.parts.size * 2)
        mesh.parts.forEachIndexed { i, p ->
            ranges[i * 2] = p.firstIndex
            ranges[i * 2 + 1] = p.indexCount
            materials[i * 2] = p.metallic
            materials[i * 2 + 1] = p.roughness
        }
        return native.setModel(handle, mesh.vertices, mesh.indices, ranges, materials)
    }

    /** Ansicht und Licht; mit [Scene3DState.active] zeigt der Bildschirm das Modell und Striche malen darauf. */
    fun setScene(state: Scene3DState) {
        checkUsable()
        native.setScene(handle, state.toFloats())
    }

    /** Strahltest an einem Oberflächenpunkt mit der zuletzt gesetzten Szene; [anyPart] ignoriert die Teilwahl. */
    fun pick3D(x: Float, y: Float, anyPart: Boolean = false): Pick3D? {
        if (isClosed) return null
        val r = native.pick3D(handle, x, y, anyPart) ?: return null
        return Pick3D(r[0], r[1], r[2].toInt())
    }

    /** Bild der 3D-Ansicht mit [state] in [width] × [height] (RGBA8 premultiplied). Blockiert. */
    fun readView3D(state: Scene3DState, width: Int, height: Int): CanvasImage? {
        if (isClosed) return null
        val result = native.readView3D(handle, state.toFloats(), width, height) ?: return null
        val size = result[0] as IntArray
        val rgba = result[1] as ByteArray
        if (size[0] <= 0 || size[1] <= 0 || rgba.size != size[0] * size[1] * 4) return null
        return CanvasImage(size[0], size[1], rgba)
    }

    fun readLayer(id: LayerId): CanvasImage? = if (isClosed) null else layerImage(native.readLayer(handle, id.value))

    /**
     * Für Formate ohne Filterebenen (Spec 13 §5.2): bei einer Filterebene das Bild bis einschließlich ihr, bei einer
     * Rasterebene ihre Pixel durch die auf sie beschnittenen Filter. Blockiert wie [readLayer].
     */
    fun readFiltered(id: LayerId): CanvasImage? = if (isClosed) null else layerImage(native.readFiltered(handle, id.value))

    private fun layerImage(result: Array<Any>?): CanvasImage? {
        if (result == null) return null
        val size = result[0] as IntArray
        val rgba = result[1] as ByteArray
        if (size[0] <= 0 || size[1] <= 0 || rgba.size != size[0] * size[1] * 4) return null
        return CanvasImage(size[0], size[1], rgba)
    }

    override fun fillPreview(id: LayerId, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, options: FillOptions) {
        checkUsable()
        native.fillPreview(
            handle, id.value, x, y, argb, threshold.coerceIn(0f, 1f), recolor,
            options.boundary.code, options.gapPx.coerceIn(0, FillOptions.MAX_GAP_PX), options.mirror,
        )
    }

    override fun fillCommit(record: Long) {
        checkUsable()
        native.fillCommit(handle, record)
    }

    override fun fillCancel(record: Long) {
        checkUsable()
        native.fillCancel(handle, record)
    }

    /** Rechnet oder wächst eine übernommene Füllung noch? Dann lässt sie sich mit [fillCancel] abbrechen. */
    fun fillCommitting(): Boolean = !isClosed && native.fillCommitting(handle)

    override fun clearLayerPixels(id: LayerId, record: Long) {
        checkUsable()
        native.clearLayer(handle, id.value, record)
    }

    /**
     * Ansicht der Leinwand: Leinwandpunkt (0, 0) bei ([originX], [originY]) in Oberflächenpixeln, gedreht um
     * [rotation] (Bogenmaß, im Uhrzeigersinn), [scale] Oberflächenpixel pro Leinwandpixel; [mirrored] = vor dem Drehen
     * waagerecht gespiegelt.
     */
    fun setView(scale: Float, rotation: Float, originX: Float, originY: Float, mirrored: Boolean = false) {
        checkUsable()
        require(scale > 0f) { "Zoom muss positiv sein" }
        native.setView(handle, false, scale, rotation, originX, originY, mirrored)
    }

    /** Leinwand wieder eingepasst und zentriert zeigen. */
    fun fitView() {
        checkUsable()
        native.setView(handle, true, 1f, 0f, 0f, 0f, false)
    }

    /**
     * Pinsel für folgende Striche: Durchmesser bei vollem Druck in Leinwandpixeln, Strich-Deckkraft 0..1,
     * Farbe (ARGB, Alpha wird ignoriert), Werkzeug und die übrigen Pinselparameter. Beim Wischen ist die
     * Deckkraft die Wischstärke, beim Radieren der Anteil, der entfernt wird; die Farbe zählt dann nicht.
     * Die Stift-Rückseite radiert immer. [secondaryArgb] ist die Sekundärfarbe der Farbdynamik (Spec 03 §3.8),
     * [dual] der zweite Teil eines Dual Brush (§3.14).
     */
    fun setBrush(
        diameter: Float,
        opacity: Float,
        argb: Int,
        style: BrushStyle = BrushStyle(),
        tool: BrushTool = BrushTool.Paint,
        secondaryArgb: Int = DEFAULT_SECONDARY,
        dual: DualStyle? = null,
    ) {
        checkUsable()
        require(diameter > 0f) { "Durchmesser muss positiv sein" }
        native.setBrush(
            handle, diameter, opacity.coerceIn(0f, 1f), argb, tool.ordinal, style.floats(), style.ints(), secondaryArgb,
            dual?.style?.floats(), dual?.style?.ints(), dual?.combineMode ?: 0,
        )
    }

    /**
     * Hinterlegt ein Form- oder Körnungsbild unter [id] (> 0), auf das [BrushStyle.shape] und [BrushStyle.grain]
     * verweisen; ein erneuter Aufruf ersetzt es. Vor dem ersten Pinsel aufrufen, der es nutzt.
     */
    fun defineBrushImage(id: Int, image: BrushImage) {
        checkUsable()
        require(id > 0) { "Bild-Ids beginnen bei 1" }
        native.defineBrushImage(handle, id, image.width, image.height, image.gray)
    }

    /**
     * Papier der Leinwand (Spec 13 §3.2) für folgende Striche und die Anzeige: [image] ist eine Id von
     * [defineBrushImage] (0 = kein Papier), [scale] Leinwandpixel je Bildpixel, der Rest Anteile 0..1.
     */
    fun setPaper(image: Int, scale: Float = 1f, strength: Float = 0f, tooth: Float = 0f, visibility: Float = 0f) {
        checkUsable()
        require(image >= 0 && scale > 0f) { "Bild-Id nicht negativ, Größe positiv" }
        native.setPaper(handle, image, scale, strength.coerceIn(0f, 1f), tooth.coerceIn(0f, 1f), visibility.coerceIn(0f, 1f))
    }

    /**
     * Beginnt eine Strich-Aufzeichnung (Spec 10 §4): Pinsel, Pinselbilder, Ansicht und alle Eingabe-Samples in
     * Reihenfolge, wiedergebbar für Golden-Image-Tests. Eine laufende Aufzeichnung beginnt von vorn.
     */
    fun startRecording() {
        checkUsable()
        native.startRecording(handle)
    }

    /**
     * Beendet die Aufzeichnung, sobald alles bisher Übergebene angewendet ist, und liefert sie als JSON
     * (Format `atelier-stroke-recording`); leer, wenn keine lief. Blockiert kurz.
     */
    fun stopRecording(): String {
        checkUsable()
        return native.stopRecording(handle)
    }

    /**
     * Pipette (Spec 05 §2): fragt die Farbe am Oberflächenpunkt ([x], [y]) an – aus dem fertigen Bild oder nur der
     * aktiven Ebene, gemittelt über [size] × [size] Leinwandpixel. Das Ergebnis kommt nach dem nächsten Frame über
     * [takeColorSample]; eine neue Anfrage ersetzt eine noch offene. Liefert die Nummer der Anfrage.
     */
    fun requestColorSample(x: Float, y: Float, activeLayerOnly: Boolean = false, size: Int = 1): Long {
        checkUsable()
        return native.requestColorSample(handle, x, y, activeLayerOnly, size.coerceIn(1, 64))
    }

    /** Jüngstes, noch nicht abgeholtes Ergebnis der Pipette; null, wenn keins da ist. */
    fun takeColorSample(): ColorSample? {
        if (isClosed) return null
        val result = native.takeColorSample(handle, sampleBuffer)
        if (result < 0L) return null
        if (result == 0L) return ColorSample(0, 0f, inside = false)
        val channel = { v: Float -> (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt() }
        val argb = (0xFF shl 24) or (channel(sampleBuffer[0]) shl 16) or (channel(sampleBuffer[1]) shl 8) or
            channel(sampleBuffer[2])
        return ColorSample(argb, sampleBuffer[3].coerceIn(0f, 1f), inside = true, serial = result)
    }

    private val sampleBuffer = FloatArray(4)

    /** Entfernt das Bild [id]; Pinsel, die darauf verweisen, malen danach rund bzw. ohne Körnung. */
    fun removeBrushImage(id: Int) {
        checkUsable()
        require(id > 0) { "Bild-Ids beginnen bei 1" }
        native.defineBrushImage(handle, id, 0, 0, null)
    }

    override fun swapPixels(record: Long) {
        checkUsable()
        native.swapPixels(handle, record)
    }

    override fun retainHistory(layers: Set<LayerId>, records: Set<Long>) {
        checkUsable()
        native.retainHistory(handle, layers.map { it.value }.toLongArray(), records.toLongArray())
    }

    private val strokeEvents = LongArray(STROKE_EVENT_BATCH * 2)

    /** Übernimmt alle seit dem letzten Aufruf übernommenen Striche, älteste zuerst. */
    fun drainStrokeEvents(consumer: (record: Long, layer: LayerId) -> Unit) {
        checkUsable()
        while (true) {
            val count = native.takeStrokeEvents(handle, strokeEvents)
            for (i in 0 until count) consumer(strokeEvents[i * 2], LayerId(strokeEvents[i * 2 + 1]))
            if (count < STROKE_EVENT_BATCH) return
        }
    }

    /**
     * Zeichenhilfe für folgende Striche (Spec 08 §1). [assist] = die aktive Ebene folgt ihr: dann richten Raster,
     * Isometrisch und Perspektive den Strich aus, Symmetrie malt gespiegelt. Ausgeschaltet (null) wirkt nichts.
     */
    fun setGuide(guide: DrawingGuide?, assist: Boolean, canvasWidth: Int, canvasHeight: Int) {
        checkUsable()
        val g = guide?.takeIf { it.enabled }
        if (g == null) {
            native.setGuide(handle, 0, false, 0f, 0f, 0f, FloatArray(0), 0, false, DrawingGuide.DEFAULT_SECTORS)
            return
        }
        val origin = g.originOr(canvasWidth, canvasHeight)
        val vanishing = FloatArray(g.vanishing.size * 2) { if (it % 2 == 0) g.vanishing[it / 2].x else g.vanishing[it / 2].y }
        native.setGuide(
            handle, g.type.code, assist, origin.x, origin.y, g.rotation, vanishing, g.symmetry.code, g.rotational, g.sectors,
        )
    }

    /** Zeitraffer (Spec 08 §7): fertiges Bild nach dem nächsten Frame aufnehmen; kostet den Aufrufer fast nichts. */
    fun requestFrameCapture(maxSide: Int) {
        checkUsable()
        if (maxSide > 0) native.requestFrameCapture(handle, maxSide)
    }

    /** Aufgenommenes Bild: RGBA8 premultiplied, Zeile 0 oben; [pixels] gilt bis zum nächsten [takeFrameCapture]. */
    class FrameCapture(val width: Int, val height: Int, val pixels: ByteBuffer)

    /** Referenzfenster (Spec 08 §5): verkleinerte Gesamtansicht nach dem nächsten Frame anfordern. */
    fun requestPreview(maxSide: Int) {
        checkUsable()
        if (maxSide > 0) native.requestPreview(handle, maxSide)
    }

    private var previewBuffer: ByteBuffer = ByteBuffer.allocateDirect(0)
    private val previewSize = IntArray(2)

    /** Neueste Gesamtansicht (RGBA8 premultiplied; [FrameCapture.pixels] gilt bis zum nächsten Aufruf) oder null. */
    fun takePreview(): FrameCapture? {
        checkUsable()
        var result = native.takePreview(handle, previewBuffer, previewSize)
        if (result < 0) {
            previewBuffer = ByteBuffer.allocateDirect(previewSize[0] * previewSize[1] * 4).order(ByteOrder.nativeOrder())
            result = native.takePreview(handle, previewBuffer, previewSize)
        }
        if (result != 1) return null
        previewBuffer.rewind()
        previewBuffer.limit(previewSize[0] * previewSize[1] * 4)
        return FrameCapture(previewSize[0], previewSize[1], previewBuffer)
    }

    private var captureBuffer: ByteBuffer = ByteBuffer.allocateDirect(0)
    private val captureSize = IntArray(2)

    /**
     * Ältestes aufgenommene Bild oder null. Wie [exportForSave] von einem Hintergrund-Thread aus (genau einem: der
     * Zeitraffer-Aufnahme); die Engine darf erst geschlossen werden, wenn dieser Thread fertig ist.
     */
    fun takeFrameCapture(): FrameCapture? {
        if (isClosed) return null
        var result = native.takeFrameCapture(handle, captureBuffer, captureSize)
        if (result < 0) {
            captureBuffer = ByteBuffer.allocateDirect(captureSize[0] * captureSize[1] * 4).order(ByteOrder.nativeOrder())
            result = native.takeFrameCapture(handle, captureBuffer, captureSize)
        }
        if (result != 1) return null
        captureBuffer.rewind()
        captureBuffer.limit(captureSize[0] * captureSize[1] * 4)
        return FrameCapture(captureSize[0], captureSize[1], captureBuffer)
    }

    private val shapeBuffer = FloatArray(3 + MAX_SHAPE_HANDLES * 2)

    /** QuickShape (Spec 08 §2): jüngste übernommene oder bearbeitete Form seit dem letzten Aufruf, sonst null;
     * [onUnrecognized], wenn [shapeLastStroke] nichts umwandeln konnte. */
    fun takeShape(onUnrecognized: () -> Unit = {}): QuickShapeInfo? {
        checkUsable()
        val record = native.takeShape(handle, shapeBuffer)
        if (record == SHAPE_UNRECOGNIZED) {
            onUnrecognized()
            return null
        }
        if (record == 0L) return null
        val type = ShapeType.entries.firstOrNull { it.code == shapeBuffer[0].toInt() } ?: return null
        val count = shapeBuffer[2].toInt().coerceIn(0, MAX_SHAPE_HANDLES)
        val handles = List(count) { ShapeHandle(shapeBuffer[3 + it * 2], shapeBuffer[4 + it * 2]) }
        return QuickShapeInfo(record, type, handles, canPerfect = shapeBuffer[1] != 0f)
    }

    /** Griff [index] der Form [record] nach ([x], [y]) in Leinwandpixeln verschieben. */
    fun moveShapeHandle(record: Long, index: Int, x: Float, y: Float) {
        checkUsable()
        native.shapeEdit(handle, record, SHAPE_MOVE, index, x, y, 0f)
    }

    /** Form [record] um ihre Mitte mit [factor] skalieren. */
    fun scaleShape(record: Long, factor: Float) {
        checkUsable()
        if (factor > 0f && factor.isFinite()) native.shapeEdit(handle, record, SHAPE_SCALE, 0, 0f, 0f, factor)
    }

    /** Form [record] perfekt machen (Kreis, 15°, gleichseitig, Quadrat) bzw. Kreis zurück zur Ellipse. */
    fun perfectShape(record: Long) {
        checkUsable()
        native.shapeEdit(handle, record, SHAPE_PERFECT, 0, 0f, 0f, 0f)
    }

    /**
     * Den zuletzt übernommenen Strich nachträglich in eine Form umwandeln; das Ergebnis kommt über [takeShape], der
     * Rückgängig-Schritt bleibt derselbe.
     */
    fun shapeLastStroke() {
        checkUsable()
        native.shapeEdit(handle, 0L, SHAPE_LAST_STROKE, 0, 0f, 0f, 0f)
    }

    /** Speicher der Undo-Snapshots im Native-Kern in Bytes (für das Budget der Historie). */
    fun historyBytes(): Long {
        checkUsable()
        return native.historyBytes(handle)
    }

    /**
     * Ist die Sitzung des Kerns zu Ende (Spec 13 §1.1)? Dann zeichnet und exportiert er nichts mehr: die Leinwand aus
     * dem gespeicherten Stand mit einer neuen Engine öffnen.
     */
    val sessionLoss: SessionLoss
        get() = if (isClosed) SessionLoss.None else SessionLoss.entries.getOrElse(native.sessionLoss(handle)) { SessionLoss.GpuLost }

    /**
     * Speicher für Ebenen: höchstens [gpuBytes] auf der GPU (die aktive Ebene bleibt immer dort), der Rest komprimiert
     * bis [storeBytes] im Arbeitsspeicher und darüber in einer Datei in [directory]. 0 = unbegrenzt.
     */
    fun setMemoryBudget(gpuBytes: Long, storeBytes: Long, directory: File) {
        checkUsable()
        require(gpuBytes >= 0 && storeBytes >= 0) { "Budget darf nicht negativ sein" }
        native.setMemoryBudget(handle, gpuBytes, storeBytes, directory.path)
    }

    /** Speicherdruck: ruhende Ebenen von der GPU nehmen; [critical] lagert zusätzlich auf den Gerätespeicher aus. */
    fun trimMemory(critical: Boolean) {
        if (!isClosed) native.trimMemory(handle, critical)
    }

    /** Puffer für Vorschaubilder; der Inhalt gilt bis zum nächsten Aufruf von [thumbnail]. */
    val thumbnailBuffer: ByteBuffer = ByteBuffer.allocateDirect(THUMBNAIL_BYTES).order(ByteOrder.nativeOrder())
    private val thumbnailSize = IntArray(2)

    /**
     * Schreibt ein neueres Vorschaubild der Ebene als RGBA8 (premultiplied, Zeile 0 oben – passend für
     * Bitmap.copyPixelsFromBuffer) nach [thumbnailBuffer]. null, wenn es keins gibt oder [knownVersion] aktuell ist.
     */
    fun thumbnail(id: LayerId, knownVersion: Long): ThumbnailInfo? {
        checkUsable()
        thumbnailBuffer.clear()
        val version = native.thumbnail(handle, id.value, knownVersion, thumbnailBuffer, thumbnailSize)
        return if (version > 0) ThumbnailInfo(version, thumbnailSize[0], thumbnailSize[1]) else null
    }

    private val latencyBuffer = DoubleArray(LatencyStats.FIELD_COUNT)

    /** Aktuelle Latenzwerte für das Diagnose-Overlay (M0-QA-01). */
    fun latencyStats(): LatencyStats {
        checkUsable()
        check(native.latencyStats(handle, latencyBuffer)) { "Native-Kern hat die Latenzwerte nicht geliefert" }
        return LatencyStats.fromArray(latencyBuffer)
    }

    /** Bildrate der Vorschau begrenzen (Wärme, Energiesparen); 0 = ohne Grenze. Alle Eingabepunkte zählen weiter. */
    fun setPreviewRate(framesPerSecond: Int) {
        require(framesPerSecond >= 0) { "Bildrate darf nicht negativ sein" }
        if (!isClosed) native.setPreviewRate(handle, framesPerSecond)
    }

    /**
     * Zeichnet alles bisher Eingegebene fertig, sodass [drainStrokeEvents] jeden abgesetzten Strich kennt. Wartet nur,
     * wenn etwas offen ist: vor Schritten, die auf dem fertigen Bild aufbauen (Rückgängig, Pixel-Befehle).
     */
    fun finishStrokes(): Boolean {
        checkUsable()
        return native.finishStrokes(handle)
    }

    /** Messung für das Performance-Gate (Spec 10 §2); zählt danach neu. */
    fun takeStrokeStats(): StrokeStats {
        checkUsable()
        val v = DoubleArray(4)
        native.takeStrokeStats(handle, v)
        return StrokeStats(frames = v[0].toLong(), slowestFrameMs = v[1], settleMs = v[2], pending = v[3] != 0.0)
    }

    /** Für das lokale Protokoll (Spec 13 §1.2); zählt danach neu. */
    fun takeDiagnostics(): EngineDiagnostics {
        checkUsable()
        val values = DoubleArray(3)
        val gpu = native.takeDiagnostics(handle, values)
        return EngineDiagnostics(gpu, values[0].toLong(), values[1].toLong(), values[2])
    }

    override fun close() {
        checkThread()
        if (isClosed) return
        if (hasSurface) {
            native.detachSurface(handle)
            hasSurface = false
        }
        native.destroy(handle)
        handle = 0L
    }

    private fun checkUsable() {
        checkThread()
        check(!isClosed) { "EngineFacade wurde bereits geschlossen" }
    }

    private fun checkThread() {
        check(Thread.currentThread() === ownerThread) {
            "EngineFacade darf nur auf dem Thread \"${ownerThread.name}\" benutzt werden, " +
                "nicht auf \"${Thread.currentThread().name}\""
        }
    }

    /** Kennung und Maße eines Vorschaubilds in [thumbnailBuffer]. */
    data class ThumbnailInfo(val version: Long, val width: Int, val height: Int)

    companion object {
        /** Sekundärfarbe ohne Farbpanel: Weiß. */
        const val DEFAULT_SECONDARY = 0xFFFFFFFF.toInt()

        /** Leinwandgröße, wenn keine angegeben ist. */
        const val DEFAULT_CANVAS_SIZE = 2048

        /** Größtes Vorschaubild: 128 × 128 RGBA8 (Renderer::kThumbnailSize). */
        const val THUMBNAIL_BYTES = 128 * 128 * 4

        /** Striche je Abholung; mehr werden in weiteren Runden geholt. */
        private const val STROKE_EVENT_BATCH = 32
        private const val MAX_SHAPE_HANDLES = 16
        private const val SHAPE_MOVE = 0
        private const val SHAPE_SCALE = 1
        private const val SHAPE_PERFECT = 2
        private const val SHAPE_LAST_STROKE = 3
        private const val SHAPE_UNRECOGNIZED = -1L

        /** Versionsstring des Native-Kerns. */
        fun engineVersion(): String = JniEngineNative.version()

        /** Ordner für übersetzte Vulkan-Pipelines; gilt für alle Engines, vor der ersten aufrufen. */
        fun setPipelineDirectory(directory: File) = JniEngineNative.setPipelineDirectory(directory.absolutePath)
    }
}

/** Eine Zeile des Ebenenstapels für den Native-Kern (LayerDesc); Masken als eigene Einträge nach ihrer Ebene. */
internal data class NativeLayerEntry(
    val id: Long,
    val visible: Boolean,
    val opacity: Float,
    val blendMode: Int,
    val locked: Boolean,
    /** 0 Raster, 1 Gruppe, 2 Maske, 3 Filterebene */
    val kind: Int,
    /** Gruppe bzw. Eigentümerin der Maske; 0 = keins */
    val parent: Long,
    /**
     * 1 Alpha-Sperre, 2 Clipping, 4 Referenz, 8 Durchreichen, 16 durch Solo ausgeblendet, 32 privat; nur Anzeige:
     * 64 trotz Ausblenden gezeigt (Zwiebelhaut), 128 in [view] eingefärbt, 256 durch Durchpausen abgeschwächt
     */
    val flags: Int,
    /** Nur Anzeige: ARGB, A = Deckkraft-Faktor, RGB = Farbe bei Flag 128; 0 = unverändert. */
    val view: Int = 0,
    /** Filterebene: siehe [filterWords]; null = unbekannter Filter, wirkungslos. */
    val filter: FloatArray? = null,
)

/** Anzeige-Wort für den Kern: Deckkraft-Faktor im Alpha (mindestens 1/255, 0 hieße „unverändert"), Farbe in RGB. */
private fun viewWord(opacity: Float, color: Int): Int {
    val a = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(1, 255)
    return (a shl 24) or (color and 0xFFFFFF)
}

/** Filterebene für den Kern: Art, zwölf Werte, dann die Tabelle. */
private fun filterWords(p: AdjustmentParams): FloatArray =
    floatArrayOf(p.kind.ordinal.toFloat()) + p.values.copyOf(12) + (p.lut ?: FloatArray(0))

internal fun nativeEntries(document: Document, traceStrength: Float = 0f): List<NativeLayerEntry> {
    val skins = document.onionSkins()
    val traced = document.traceFactors(traceStrength)
    val current = if (document.animationAssist) document.currentPage.id else null
    return document.layers.flatMap { layer ->
        val flags = (if (layer.alphaLock) 1 else 0) or (if (layer.clipping) 2 else 0) or (if (layer.reference) 4 else 0) or
            (if (layer.isGroup && layer.passThrough) 8 else 0) or (if (document.isSoloHidden(layer.id)) 16 else 0) or
            (if (layer.isPrivate) 32 else 0)
        // Seiten außer der aktuellen (und der Hintergrundseite) sind im Seitenassistenten wirklich unsichtbar, anders als
        // Solo auch beim Teilen und im Galerie-Vorschaubild (Spec 08 §11): exportiert wird die aktuelle Seite.
        val visible = layer.visible && !document.isPageHidden(layer.id)
        // Animationsassistent (Spec 08 §6), nur in der Anzeige: Zwiebelhaut zeigt benachbarte Frames eingefärbt und
        // schwächer (die Farbe am Frame selbst, sein Inhalt wird nur gezeigt), „Primärframe mischen" den aktuellen halb.
        val onion = if (layer.visible && skins.isNotEmpty()) document.pageOf(layer.id)?.let { skins[it.id] } else null
        val page = layer.parentId == null
        val view = when {
            onion != null && page -> viewWord(onion.opacity, onion.color)
            document.animationAssist && document.animation.blendPrimary && page && layer.id == current &&
                document.animation.onionFrames > 0 -> viewWord(0.5f, 0)
            layer.id in traced -> viewWord(traced.getValue(layer.id), 0)
            else -> 0
        }
        val viewFlags = (if (onion != null) 64 else 0) or (if (onion != null && page) 128 else 0) or
            (if (layer.id in traced) 256 else 0)
        val own = NativeLayerEntry(
            // Textebenen nimmt der Kern wie gesperrte: Striche malen nicht hinein, ihre Pixel entstehen aus dem Text.
            layer.id.value, visible, layer.opacity, layer.blendMode.code, layer.locked || layer.isText,
            if (layer.isGroup) 1 else if (layer.isFilter) 3 else 0, layer.parentId?.value ?: 0L, flags or viewFlags, view,
            layer.filter?.params()?.let(::filterWords),
        )
        val mask = layer.mask?.let { NativeLayerEntry(it.id.value, it.visible, 1f, 0, layer.locked, 2, layer.id.value, 0) }
        listOfNotNull(own, mask)
    }
}

/**
 * Zuschneiden und Größe ändern (Spec 06 §4): gespeicherte Tiles einer Leinwand [oldWidth] × [oldHeight] in die Größe
 * [newWidth] × [newHeight] umrechnen. [toOld] bildet neue auf alte Leinwandpunkte ab ({a, b, c, d, tx, ty}: x' = a·x +
 * c·y + tx, y' = b·x + d·y + ty). Leere Tiles fehlen im Ergebnis. Rechenintensiv: nicht auf dem Main-Thread.
 */
fun resizeCanvasTiles(
    tiles: List<TileBlob>, oldWidth: Int, oldHeight: Int, newWidth: Int, newHeight: Int, toOld: FloatArray,
    interpolation: Interpolation = Interpolation.Bilinear,
): List<TileBlob>? {
    val result = JniEngineNative.resizeTiles(
        LongArray(tiles.size) { tiles[it].layer.value }, IntArray(tiles.size) { tiles[it].tile },
        Array(tiles.size) { tiles[it].data }, oldWidth, oldHeight, newWidth, newHeight, toOld, interpolation.ordinal,
    ) ?: return null
    val layers = result[0] as LongArray
    val indices = result[1] as IntArray
    @Suppress("UNCHECKED_CAST")
    val data = result[2] as Array<ByteArray>
    return List(layers.size) { TileBlob(LayerId(layers[it]), indices[it], data[it]) }
}
