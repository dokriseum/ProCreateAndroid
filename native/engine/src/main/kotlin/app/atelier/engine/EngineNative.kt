package app.atelier.engine

import android.view.Surface
import java.nio.ByteBuffer

/**
 * Rohe Native-Aufrufe. Getrennt von [EngineFacade], damit deren Logik
 * (Lebenszyklus, Thread-Bindung) ohne geladene .so getestet werden kann.
 */
internal interface EngineNative {
    fun version(): String
    fun create(width: Int, height: Int): Long
    /** 16-Bit-Leinwand (Spec 01 §2): Ebenen als RGBA16F, sofern die GPU es kann. */
    fun create(width: Int, height: Int, deepColor: Boolean): Long = create(width, height)
    /** Liegen die Ebenen tatsächlich in 16 Bit? */
    fun deepColor(handle: Long): Boolean = false
    /** Druckvorschau (Spec 05 §4): 0 = aus, 1 = gestrichen, 2 = ungestrichen. */
    fun setColorProof(handle: Long, model: Int) {}
    fun setViewAids(handle: Long, values: Float, smoothZoom: Boolean) {}
    /** Wie [readImage] im Speicherformat der Ebenen; int[]{Breite, Höhe, 1 = RGBA16F}. */
    fun readImageNative(handle: Long): Array<Any>? = null
    /** Wie [readImageNative] ohne sichtbares Papier; [deep] = im Speicherformat der Ebenen. */
    fun readImagePlain(handle: Long, deep: Boolean): Array<Any>? = null
    fun setPaper(handle: Long, image: Int, scale: Float, strength: Float, tooth: Float, visibility: Float) = Unit
    fun destroy(handle: Long)
    fun attachSurface(handle: Long, surface: Surface): Boolean
    fun detachSurface(handle: Long)
    fun resize(handle: Long, width: Int, height: Int): Boolean
    fun requestRender(handle: Long)

    /** buffer: Direct-ByteBuffer mit count Samples im Layout von InputSampleLayout. -1 bei ungültigem Puffer. */
    fun pushInput(handle: Long, buffer: ByteBuffer, count: Int): Int

    /** Füllt out mit [LatencyStats.FIELD_COUNT] Werten (Reihenfolge siehe [LatencyStats.fromArray]). */
    fun latencyStats(handle: Long, out: DoubleArray): Boolean

    fun copyLayer(handle: Long, from: Long, to: Long)
    fun mergeLayers(handle: Long, sources: LongArray, target: Long, record: Long): Boolean
    fun clearLayer(handle: Long, layer: Long, record: Long)
    fun applyMask(handle: Long, owner: Long, record: Long) {}
    fun invertLayer(handle: Long, layer: Long, record: Long) {}
    fun fillLayer(handle: Long, layer: Long, argb: Int, record: Long) {}
    /** Auswahl ändern; op = atelier::SelectionOp. */
    fun select(
        handle: Long, op: Int, subtract: Boolean, points: FloatArray?, x: Float, y: Float, threshold: Float,
        amount: Float, layer: Long, mask: ByteArray?, record: Long,
    ) {}
    fun copySelection(handle: Long, from: Long, to: Long) {}
    fun transformBegin(handle: Long, layers: LongArray) {}
    fun adjustBegin(handle: Long, layer: Long, pen: Boolean) {}
    fun adjustSet(handle: Long, kind: Int, values: FloatArray, lut: FloatArray?) {}
    fun adjustPaint(handle: Long, points: FloatArray, radius: Float, opacity: Float) {}
    fun adjustPreview(handle: Long, original: Boolean) {}
    fun adjustCommit(handle: Long, record: Long) {}
    fun adjustCancel(handle: Long) {}
    /** Object[3] = { long[], int[], byte[][] } oder null bei ungültigen Angaben. Braucht keine Engine. */
    fun resizeTiles(
        layers: LongArray, tiles: IntArray, data: Array<ByteArray>, oldWidth: Int, oldHeight: Int, newWidth: Int,
        newHeight: Int, transform: FloatArray, interpolation: Int,
    ): Array<Any>? = null
    fun transformUpdate(
        handle: Long, x: Float, y: Float, width: Float, height: Float, cols: Int, rows: Int, points: FloatArray,
        interpolation: Int,
    ) {}
    fun transformCommit(handle: Long, record: Long) {}
    fun transformCancel(handle: Long) {}
    /** float[]{x, y, Breite, Höhe} oder null ohne Antwort. */
    fun transformBounds(handle: Long): FloatArray? = null
    /** Object[2] = { int[]{Breite, Höhe}, byte[] Maske } oder null ohne Antwort. */
    fun readSelection(handle: Long): Array<Any>? = null

    /** Kopieren (Spec 02 §6): wie [readImage], aber die Pixel einer Ebene. */
    fun readLayer(handle: Long, layer: Long): Array<Any>? = null

    /** Siehe [EngineFacade.readFiltered]. */
    fun readFiltered(handle: Long, layer: Long): Array<Any>? = null

    /** Filterebene rasterisieren; vorheriger Stand unter record. */
    fun rasterizeFilter(handle: Long, layer: Long, record: Long) {}

    /** 3D-Malen (Spec 08 §8): Netz (leere Ecken entfernen es); false bei ungültigen Daten. */
    fun setModel(handle: Long, vertices: FloatArray, indices: IntArray, ranges: IntArray, materials: FloatArray): Boolean =
        true
    /** Szene im Layout von [Scene3DState.toFloats]. */
    fun setScene(handle: Long, scene: FloatArray) {}
    /** float[]{u, v, Teil} oder null bei Fehlschuss. */
    fun pick3D(handle: Long, x: Float, y: Float, anyPart: Boolean): FloatArray? = null
    /** Wie [readImage], aber das Bild der 3D-Ansicht. */
    fun readView3D(handle: Long, scene: FloatArray, width: Int, height: Int): Array<Any>? = null

    /** Sichtbarkeit der Auswahlmaske 0..1 (Spec 02 §4). */
    fun setSelectionVisibility(handle: Long, visibility: Float) {}
    fun setSpeedDistance(handle: Long, pxPerSecond: Float) {}

    /** Farbe der Arbeitsfläche um die Leinwand (Spec 13 §8.1). */
    fun setWorkspaceColor(handle: Long, argb: Int) {}
    /** Object[3] = { long[], int[], byte[][] } oder null bei Zeitüberschreitung. */
    fun exportTiles(handle: Long, fullLayers: LongArray, thumbnailSide: Int): Array<Any>?
    fun importTiles(handle: Long, layers: LongArray, tiles: IntArray, data: Array<ByteArray>)
    /** Pixel in Leinwandgröße (RGBA8 premultiplied) ersetzen den Inhalt der Ebene, wo sie etwas zeigen. */
    fun placeImage(handle: Long, layer: Long, rgba: ByteArray)

    /** In die Maske [mask] einfügen; Pixel wie bei [placeImage]. */
    fun pasteMask(handle: Long, mask: Long, rgba: ByteArray, record: Long) {}
    /** Object[2] = { int[]{Breite, Höhe}, byte[] RGBA } oder null ohne Antwort. */
    fun readImage(handle: Long): Array<Any>?
    fun fillPreview(handle: Long, layer: Long, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, boundary: Int, gapPx: Int, mirror: Boolean)
    fun fillCommit(handle: Long, record: Long)
    fun fillCancel(handle: Long, record: Long)
    fun fillCommitting(handle: Long): Boolean
    fun setBrush(
        handle: Long, diameter: Float, opacity: Float, argb: Int, tool: Int, floats: FloatArray, ints: IntArray,
        secondaryArgb: Int, dualFloats: FloatArray?, dualInts: IntArray?, combineMode: Int,
    )
    fun defineBrushImage(handle: Long, id: Int, width: Int, height: Int, gray: ByteArray?)
    fun startRecording(handle: Long)
    fun stopRecording(handle: Long): String
    fun requestColorSample(handle: Long, x: Float, y: Float, activeLayerOnly: Boolean, size: Int): Long
    fun takeColorSample(handle: Long, out: FloatArray): Long
    fun setView(handle: Long, fit: Boolean, scale: Float, rotation: Float, originX: Float, originY: Float, mirrored: Boolean)
    fun swapPixels(handle: Long, record: Long)
    fun retainHistory(handle: Long, layers: LongArray, records: LongArray)

    /** Übernommene Striche als Paare (Pixel-Eintrag, Ebene) nach out; Rückgabe: Anzahl der Paare. */
    fun takeStrokeEvents(handle: Long, out: LongArray): Int

    /** QuickShape: jüngste Form nach out = [Typ, perfekt möglich, Anzahl Griffe, x0, y0, …]; Rückgabe Eintrag, 0 = keine, -1 = nicht erkannt. */
    fun takeShape(handle: Long, out: FloatArray): Long

    /** Zeitraffer: Aufnahme nach dem nächsten Frame anfordern (lange Kante höchstens [maxSide]). */
    fun requestFrameCapture(handle: Long, maxSide: Int)

    /** Referenzfenster: Gesamtansicht anfordern; [takePreview] wie [takeFrameCapture]. */
    fun requestPreview(handle: Long, maxSide: Int)
    fun takePreview(handle: Long, buffer: ByteBuffer, size: IntArray): Int

    /** Ältestes Bild nach [buffer], Maße nach [size]; 1 = entnommen, 0 = keins, -1 = Puffer zu klein. */
    fun takeFrameCapture(handle: Long, buffer: ByteBuffer, size: IntArray): Int

    /** Zeichenhilfe: Typ-Code (0 = keine), Assistenz, Ursprung, Drehung, Fluchtpunkte als x/y-Paare, Symmetrie samt Zahl der Segmente (Radial). */
    fun setGuide(
        handle: Long,
        type: Int,
        assist: Boolean,
        originX: Float,
        originY: Float,
        rotation: Float,
        vanishing: FloatArray,
        symmetry: Int,
        rotational: Boolean,
        sectors: Int,
    )

    /** QuickShape bearbeiten: op 0 Griff [index] nach (x, y), 1 skalieren mit [amount], 2 perfekt, 3 letzten Strich umwandeln. */
    fun shapeEdit(handle: Long, record: Long, op: Int, index: Int, x: Float, y: Float, amount: Float)
    fun historyBytes(handle: Long): Long

    /** 0 = läuft, 1 = GPU ausgefallen, 2 = GPU-Speicher reicht nicht. */
    fun sessionLoss(handle: Long): Int

    /** Name der GPU; out: Bilder, langsame Bilder, längste Dauer in ms seit dem letzten Abruf. */
    fun takeDiagnostics(handle: Long, out: DoubleArray): String
    fun setMemoryBudget(handle: Long, gpuBytes: Long, storeBytes: Long, directory: String)
    fun trimMemory(handle: Long, critical: Boolean)
    /** Gilt für den Prozess, vor dem ersten Gerät setzen. */
    fun setPipelineDirectory(directory: String)
    /** 0 = ohne Grenze. */
    fun setPreviewRate(handle: Long, framesPerSecond: Int)
    fun finishStrokes(handle: Long): Boolean
    /** out: Bilder, langsamstes Bild in ms, längste Zeit nach dem Absetzen in ms, 1 = es wartet noch Arbeit. */
    fun takeStrokeStats(handle: Long, out: DoubleArray)

    /** Neueres Vorschaubild nach buffer (RGBA8), Breite/Höhe nach size; Rückgabe Version, 0 = keins/kein neueres. */
    fun thumbnail(handle: Long, layer: Long, knownVersion: Long, buffer: ByteBuffer, size: IntArray): Long

    /**
     * Ebenenstapel von unten nach oben als parallele Arrays; false bei ungültigen Längen. [structure] hält je Ebene drei
     * Werte: Art (0 Raster, 1 Gruppe, 2 Maske), Elternteil (Gruppe bzw. Eigentümerin der Maske, 0 = keins) und Bits
     * (1 Alpha-Sperre, 2 Clipping, 4 Referenz, 8 Durchreichen).
     */
    fun setLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        locked: BooleanArray,
        structure: LongArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
        filters: Array<FloatArray?>?,
    ): Boolean
}

internal object JniEngineNative : EngineNative {

    init {
        System.loadLibrary("atelier_engine")
    }

    override fun version(): String = nativeVersion()
    override fun create(width: Int, height: Int): Long = nativeCreate(width, height, false)
    override fun create(width: Int, height: Int, deepColor: Boolean): Long = nativeCreate(width, height, deepColor)
    override fun deepColor(handle: Long): Boolean = nativeDeepColor(handle)
    override fun setColorProof(handle: Long, model: Int) = nativeSetColorProof(handle, model)
    override fun setViewAids(handle: Long, values: Float, smoothZoom: Boolean) = nativeSetViewAids(handle, values, smoothZoom)
    override fun readImageNative(handle: Long): Array<Any>? = nativeReadImageNative(handle)
    override fun readImagePlain(handle: Long, deep: Boolean): Array<Any>? = nativeReadImagePlain(handle, deep)
    override fun setPaper(handle: Long, image: Int, scale: Float, strength: Float, tooth: Float, visibility: Float) =
        nativeSetPaper(handle, image, scale, strength, tooth, visibility)
    override fun destroy(handle: Long) = nativeDestroy(handle)
    override fun attachSurface(handle: Long, surface: Surface): Boolean = nativeAttachSurface(handle, surface)
    override fun detachSurface(handle: Long) = nativeDetachSurface(handle)
    override fun resize(handle: Long, width: Int, height: Int): Boolean = nativeResize(handle, width, height)
    override fun requestRender(handle: Long) = nativeRequestRender(handle)
    override fun pushInput(handle: Long, buffer: ByteBuffer, count: Int): Int = nativePushInput(handle, buffer, count)
    override fun latencyStats(handle: Long, out: DoubleArray): Boolean = nativeLatencyStats(handle, out)
    override fun copyLayer(handle: Long, from: Long, to: Long) = nativeCopyLayer(handle, from, to)
    override fun mergeLayers(handle: Long, sources: LongArray, target: Long, record: Long): Boolean =
        nativeMergeLayers(handle, sources, target, record)
    override fun clearLayer(handle: Long, layer: Long, record: Long) = nativeClearLayer(handle, layer, record)
    override fun applyMask(handle: Long, owner: Long, record: Long) = nativeApplyMask(handle, owner, record)
    override fun invertLayer(handle: Long, layer: Long, record: Long) = nativeInvertLayer(handle, layer, record)
    override fun fillLayer(handle: Long, layer: Long, argb: Int, record: Long) = nativeFillLayer(handle, layer, argb, record)
    override fun select(
        handle: Long, op: Int, subtract: Boolean, points: FloatArray?, x: Float, y: Float, threshold: Float,
        amount: Float, layer: Long, mask: ByteArray?, record: Long,
    ) = nativeSelect(handle, op, subtract, points, x, y, threshold, amount, layer, mask, record)
    override fun copySelection(handle: Long, from: Long, to: Long) = nativeCopySelection(handle, from, to)
    override fun transformBegin(handle: Long, layers: LongArray) = nativeTransformBegin(handle, layers)
    override fun adjustBegin(handle: Long, layer: Long, pen: Boolean) = nativeAdjustBegin(handle, layer, pen)
    override fun adjustSet(handle: Long, kind: Int, values: FloatArray, lut: FloatArray?) = nativeAdjustSet(handle, kind, values, lut)
    override fun adjustPaint(handle: Long, points: FloatArray, radius: Float, opacity: Float) =
        nativeAdjustPaint(handle, points, radius, opacity)
    override fun adjustPreview(handle: Long, original: Boolean) = nativeAdjustPreview(handle, original)
    override fun adjustCommit(handle: Long, record: Long) = nativeAdjustCommit(handle, record)
    override fun adjustCancel(handle: Long) = nativeAdjustCancel(handle)
    override fun resizeTiles(
        layers: LongArray, tiles: IntArray, data: Array<ByteArray>, oldWidth: Int, oldHeight: Int, newWidth: Int,
        newHeight: Int, transform: FloatArray, interpolation: Int,
    ): Array<Any>? = nativeResizeTiles(layers, tiles, data, oldWidth, oldHeight, newWidth, newHeight, transform, interpolation)
    override fun transformUpdate(
        handle: Long, x: Float, y: Float, width: Float, height: Float, cols: Int, rows: Int, points: FloatArray,
        interpolation: Int,
    ) = nativeTransformUpdate(handle, x, y, width, height, cols, rows, points, interpolation)
    override fun transformCommit(handle: Long, record: Long) = nativeTransformCommit(handle, record)
    override fun transformCancel(handle: Long) = nativeTransformCancel(handle)
    override fun transformBounds(handle: Long): FloatArray? = nativeTransformBounds(handle)
    override fun readSelection(handle: Long): Array<Any>? = nativeReadSelection(handle)

    override fun readLayer(handle: Long, layer: Long): Array<Any>? = nativeReadLayer(handle, layer)
    override fun readFiltered(handle: Long, layer: Long): Array<Any>? = nativeReadFiltered(handle, layer)
    override fun rasterizeFilter(handle: Long, layer: Long, record: Long) = nativeRasterizeFilter(handle, layer, record)
    override fun setModel(handle: Long, vertices: FloatArray, indices: IntArray, ranges: IntArray, materials: FloatArray) =
        nativeSetModel(handle, vertices, indices, ranges, materials)
    override fun setScene(handle: Long, scene: FloatArray) = nativeSetScene(handle, scene)
    override fun pick3D(handle: Long, x: Float, y: Float, anyPart: Boolean): FloatArray? = nativePick3D(handle, x, y, anyPart)
    override fun readView3D(handle: Long, scene: FloatArray, width: Int, height: Int): Array<Any>? =
        nativeReadView3D(handle, scene, width, height)
    private external fun nativeSetModel(
        handle: Long, vertices: FloatArray, indices: IntArray, ranges: IntArray, materials: FloatArray,
    ): Boolean
    private external fun nativeSetScene(handle: Long, scene: FloatArray)
    private external fun nativePick3D(handle: Long, x: Float, y: Float, anyPart: Boolean): FloatArray?
    private external fun nativeReadView3D(handle: Long, scene: FloatArray, width: Int, height: Int): Array<Any>?
    override fun setSelectionVisibility(handle: Long, visibility: Float) = nativeSetSelectionVisibility(handle, visibility)
    override fun setSpeedDistance(handle: Long, pxPerSecond: Float) = nativeSetSpeedDistance(handle, pxPerSecond)
    private external fun nativeSetSpeedDistance(handle: Long, pxPerSecond: Float)
    override fun setWorkspaceColor(handle: Long, argb: Int) = nativeSetWorkspaceColor(handle, argb)
    private external fun nativeSetWorkspaceColor(handle: Long, argb: Int)
    private external fun nativeSetSelectionVisibility(handle: Long, visibility: Float)
    override fun exportTiles(handle: Long, fullLayers: LongArray, thumbnailSide: Int): Array<Any>? =
        nativeExportTiles(handle, fullLayers, thumbnailSide)
    override fun importTiles(handle: Long, layers: LongArray, tiles: IntArray, data: Array<ByteArray>) =
        nativeImportTiles(handle, layers, tiles, data)
    override fun placeImage(handle: Long, layer: Long, rgba: ByteArray) = nativePlaceImage(handle, layer, rgba)
    override fun pasteMask(handle: Long, mask: Long, rgba: ByteArray, record: Long) = nativePasteMask(handle, mask, rgba, record)
    override fun readImage(handle: Long): Array<Any>? = nativeReadImage(handle)
    override fun fillPreview(handle: Long, layer: Long, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, boundary: Int, gapPx: Int, mirror: Boolean) =
        nativeFillPreview(handle, layer, x, y, argb, threshold, recolor, boundary, gapPx, mirror)
    override fun fillCommit(handle: Long, record: Long) = nativeFillCommit(handle, record)
    override fun fillCancel(handle: Long, record: Long) = nativeFillCancel(handle, record)
    override fun fillCommitting(handle: Long): Boolean = nativeFillCommitting(handle)
    override fun setView(handle: Long, fit: Boolean, scale: Float, rotation: Float, originX: Float, originY: Float, mirrored: Boolean) =
        nativeSetView(handle, fit, scale, rotation, originX, originY, mirrored)
    override fun setBrush(
        handle: Long, diameter: Float, opacity: Float, argb: Int, tool: Int, floats: FloatArray, ints: IntArray,
        secondaryArgb: Int, dualFloats: FloatArray?, dualInts: IntArray?, combineMode: Int,
    ) = nativeSetBrush(handle, diameter, opacity, argb, tool, floats, ints, secondaryArgb, dualFloats, dualInts, combineMode)
    override fun defineBrushImage(handle: Long, id: Int, width: Int, height: Int, gray: ByteArray?) =
        nativeDefineBrushImage(handle, id, width, height, gray)
    override fun startRecording(handle: Long) = nativeStartRecording(handle)
    override fun stopRecording(handle: Long): String = nativeStopRecording(handle)
    override fun requestColorSample(handle: Long, x: Float, y: Float, activeLayerOnly: Boolean, size: Int): Long =
        nativeRequestColorSample(handle, x, y, activeLayerOnly, size)
    override fun takeColorSample(handle: Long, out: FloatArray): Long = nativeTakeColorSample(handle, out)
    override fun swapPixels(handle: Long, record: Long) = nativeSwapPixels(handle, record)
    override fun retainHistory(handle: Long, layers: LongArray, records: LongArray) =
        nativeRetainHistory(handle, layers, records)
    override fun takeStrokeEvents(handle: Long, out: LongArray): Int = nativeTakeStrokeEvents(handle, out)
    override fun takeShape(handle: Long, out: FloatArray): Long = nativeTakeShape(handle, out)
    override fun requestFrameCapture(handle: Long, maxSide: Int) = nativeRequestFrameCapture(handle, maxSide)
    override fun requestPreview(handle: Long, maxSide: Int) = nativeRequestPreview(handle, maxSide)
    override fun takePreview(handle: Long, buffer: ByteBuffer, size: IntArray): Int = nativeTakePreview(handle, buffer, size)
    override fun takeFrameCapture(handle: Long, buffer: ByteBuffer, size: IntArray): Int =
        nativeTakeFrameCapture(handle, buffer, size)
    override fun setGuide(
        handle: Long,
        type: Int,
        assist: Boolean,
        originX: Float,
        originY: Float,
        rotation: Float,
        vanishing: FloatArray,
        symmetry: Int,
        rotational: Boolean,
        sectors: Int,
    ) = nativeSetGuide(handle, type, assist, originX, originY, rotation, vanishing, symmetry, rotational, sectors)
    override fun shapeEdit(handle: Long, record: Long, op: Int, index: Int, x: Float, y: Float, amount: Float) =
        nativeShapeEdit(handle, record, op, index, x, y, amount)
    override fun historyBytes(handle: Long): Long = nativeHistoryBytes(handle)
    override fun sessionLoss(handle: Long): Int = nativeSessionLoss(handle)
    override fun takeDiagnostics(handle: Long, out: DoubleArray): String = nativeTakeDiagnostics(handle, out)
    override fun setMemoryBudget(handle: Long, gpuBytes: Long, storeBytes: Long, directory: String) =
        nativeSetMemoryBudget(handle, gpuBytes, storeBytes, directory)
    override fun trimMemory(handle: Long, critical: Boolean) = nativeTrimMemory(handle, critical)
    override fun setPipelineDirectory(directory: String) = nativeSetPipelineDirectory(directory)
    override fun setPreviewRate(handle: Long, framesPerSecond: Int) = nativeSetPreviewRate(handle, framesPerSecond)
    override fun finishStrokes(handle: Long): Boolean = nativeFinishStrokes(handle)
    override fun takeStrokeStats(handle: Long, out: DoubleArray) = nativeTakeStrokeStats(handle, out)
    override fun thumbnail(handle: Long, layer: Long, knownVersion: Long, buffer: ByteBuffer, size: IntArray): Long =
        nativeThumbnail(handle, layer, knownVersion, buffer, size)
    override fun setLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        locked: BooleanArray,
        structure: LongArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
        filters: Array<FloatArray?>?,
    ): Boolean =
        nativeSetLayers(handle, ids, visible, opacity, blendModes, locked, structure, activeId, backgroundArgb, backgroundVisible, filters)

    private external fun nativeVersion(): String
    private external fun nativeCreate(width: Int, height: Int, deepColor: Boolean): Long
    private external fun nativeDeepColor(handle: Long): Boolean
    private external fun nativeSetColorProof(handle: Long, model: Int)
    private external fun nativeSetViewAids(handle: Long, values: Float, smoothZoom: Boolean)
    private external fun nativeReadImageNative(handle: Long): Array<Any>?
    private external fun nativeReadImagePlain(handle: Long, deep: Boolean): Array<Any>?
    private external fun nativeSetPaper(handle: Long, image: Int, scale: Float, strength: Float, tooth: Float, visibility: Float)
    private external fun nativeDestroy(handle: Long)
    private external fun nativeAttachSurface(handle: Long, surface: Surface): Boolean
    private external fun nativeDetachSurface(handle: Long)
    private external fun nativeResize(handle: Long, width: Int, height: Int): Boolean
    private external fun nativeRequestRender(handle: Long)
    private external fun nativePushInput(handle: Long, buffer: ByteBuffer, count: Int): Int
    private external fun nativeLatencyStats(handle: Long, out: DoubleArray): Boolean
    private external fun nativeCopyLayer(handle: Long, from: Long, to: Long)
    private external fun nativeMergeLayers(handle: Long, sources: LongArray, target: Long, record: Long): Boolean
    private external fun nativeClearLayer(handle: Long, layer: Long, record: Long)
    private external fun nativeApplyMask(handle: Long, owner: Long, record: Long)
    private external fun nativeInvertLayer(handle: Long, layer: Long, record: Long)
    private external fun nativeFillLayer(handle: Long, layer: Long, argb: Int, record: Long)
    private external fun nativeSelect(
        handle: Long, op: Int, subtract: Boolean, points: FloatArray?, x: Float, y: Float, threshold: Float,
        amount: Float, layer: Long, mask: ByteArray?, record: Long,
    )
    private external fun nativeCopySelection(handle: Long, from: Long, to: Long)
    private external fun nativeTransformBegin(handle: Long, layers: LongArray)
    private external fun nativeAdjustBegin(handle: Long, layer: Long, pen: Boolean)
    private external fun nativeAdjustSet(handle: Long, kind: Int, values: FloatArray, lut: FloatArray?)
    private external fun nativeAdjustPaint(handle: Long, points: FloatArray, radius: Float, opacity: Float)
    private external fun nativeAdjustPreview(handle: Long, original: Boolean)
    private external fun nativeAdjustCommit(handle: Long, record: Long)
    private external fun nativeAdjustCancel(handle: Long)
    private external fun nativeResizeTiles(
        layers: LongArray, tiles: IntArray, data: Array<ByteArray>, oldWidth: Int, oldHeight: Int, newWidth: Int,
        newHeight: Int, transform: FloatArray, interpolation: Int,
    ): Array<Any>?
    private external fun nativeTransformUpdate(
        handle: Long, x: Float, y: Float, width: Float, height: Float, cols: Int, rows: Int, points: FloatArray,
        interpolation: Int,
    )
    private external fun nativeTransformCommit(handle: Long, record: Long)
    private external fun nativeTransformCancel(handle: Long)
    private external fun nativeTransformBounds(handle: Long): FloatArray?
    private external fun nativeReadSelection(handle: Long): Array<Any>?
    private external fun nativeSetView(
        handle: Long, fit: Boolean, scale: Float, rotation: Float, originX: Float, originY: Float, mirrored: Boolean,
    )
    private external fun nativeSetBrush(
        handle: Long, diameter: Float, opacity: Float, argb: Int, tool: Int, floats: FloatArray, ints: IntArray,
        secondaryArgb: Int, dualFloats: FloatArray?, dualInts: IntArray?, combineMode: Int,
    )
    private external fun nativeDefineBrushImage(handle: Long, id: Int, width: Int, height: Int, gray: ByteArray?)
    private external fun nativeStartRecording(handle: Long)
    private external fun nativeStopRecording(handle: Long): String
    private external fun nativeExportTiles(handle: Long, fullLayers: LongArray, thumbnailSide: Int): Array<Any>?
    private external fun nativeImportTiles(handle: Long, layers: LongArray, tiles: IntArray, data: Array<ByteArray>)
    private external fun nativePlaceImage(handle: Long, layer: Long, rgba: ByteArray)
    private external fun nativePasteMask(handle: Long, mask: Long, rgba: ByteArray, record: Long)
    private external fun nativeReadImage(handle: Long): Array<Any>?

    private external fun nativeReadLayer(handle: Long, layer: Long): Array<Any>?
    private external fun nativeReadFiltered(handle: Long, layer: Long): Array<Any>?
    private external fun nativeRasterizeFilter(handle: Long, layer: Long, record: Long)
    private external fun nativeFillPreview(handle: Long, layer: Long, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, boundary: Int, gapPx: Int, mirror: Boolean)
    private external fun nativeFillCommit(handle: Long, record: Long)
    private external fun nativeFillCancel(handle: Long, record: Long)
    private external fun nativeFillCommitting(handle: Long): Boolean
    private external fun nativeRequestColorSample(
        handle: Long, x: Float, y: Float, activeLayerOnly: Boolean, size: Int,
    ): Long
    private external fun nativeTakeColorSample(handle: Long, out: FloatArray): Long
    private external fun nativeSwapPixels(handle: Long, record: Long)
    private external fun nativeRetainHistory(handle: Long, layers: LongArray, records: LongArray)
    private external fun nativeTakeStrokeEvents(handle: Long, out: LongArray): Int
    private external fun nativeTakeShape(handle: Long, out: FloatArray): Long
    private external fun nativeRequestFrameCapture(handle: Long, maxSide: Int)
    private external fun nativeRequestPreview(handle: Long, maxSide: Int)
    private external fun nativeTakePreview(handle: Long, buffer: ByteBuffer, size: IntArray): Int
    private external fun nativeTakeFrameCapture(handle: Long, buffer: ByteBuffer, size: IntArray): Int
    private external fun nativeSetGuide(
        handle: Long,
        type: Int,
        assist: Boolean,
        originX: Float,
        originY: Float,
        rotation: Float,
        vanishing: FloatArray,
        symmetry: Int,
        rotational: Boolean,
        sectors: Int,
    )
    private external fun nativeShapeEdit(handle: Long, record: Long, op: Int, index: Int, x: Float, y: Float, amount: Float)
    private external fun nativeHistoryBytes(handle: Long): Long
    private external fun nativeSessionLoss(handle: Long): Int
    private external fun nativeTakeDiagnostics(handle: Long, out: DoubleArray): String
    private external fun nativeSetMemoryBudget(handle: Long, gpuBytes: Long, storeBytes: Long, directory: String)
    private external fun nativeTrimMemory(handle: Long, critical: Boolean)
    private external fun nativeSetPipelineDirectory(directory: String)
    private external fun nativeSetPreviewRate(handle: Long, framesPerSecond: Int)
    private external fun nativeFinishStrokes(handle: Long): Boolean
    private external fun nativeTakeStrokeStats(handle: Long, out: DoubleArray)
    private external fun nativeThumbnail(
        handle: Long,
        layer: Long,
        knownVersion: Long,
        buffer: ByteBuffer,
        size: IntArray,
    ): Long
    private external fun nativeSetLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        locked: BooleanArray,
        structure: LongArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
        filters: Array<FloatArray?>?,
    ): Boolean
}
