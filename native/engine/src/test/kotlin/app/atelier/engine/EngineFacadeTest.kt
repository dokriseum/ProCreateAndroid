package app.atelier.engine

import app.atelier.core.document.FillBoundary
import app.atelier.core.document.FillOptions
import app.atelier.core.document.addPage
import app.atelier.core.document.frameForOutput
import app.atelier.core.document.setAnimationSettings
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.selectPage
import app.atelier.core.document.setBackgroundPage
import app.atelier.core.document.setPageAssist
import android.graphics.SurfaceTexture
import android.view.Surface
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.GuidePoint
import app.atelier.core.document.GuideType
import app.atelier.core.document.LayerId
import app.atelier.core.input.InputPhase
import app.atelier.core.input.InputSampleBatch
import app.atelier.core.input.ToolType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.util.concurrent.Executors

class EngineFacadeTest {

    private class FakeNative(
        private val attachSucceeds: Boolean = true,
        private val acceptInput: (Int) -> Int = { it },
    ) : EngineNative {
        val calls = mutableListOf<String>()
        var live = 0

        override fun version() = "0.0.0"
        var createdSize = 0 to 0
        override fun create(width: Int, height: Int): Long {
            calls += "create"; live++; createdSize = width to height; return 42L
        }
        override fun destroy(handle: Long) {
            calls += "destroy($handle)"; live--
        }
        override fun attachSurface(handle: Long, surface: Surface): Boolean {
            calls += "attach"; return attachSucceeds
        }
        override fun detachSurface(handle: Long) {
            calls += "detach"
        }
        override fun resize(handle: Long, width: Int, height: Int): Boolean {
            calls += "resize($width,$height)"; return true
        }
        override fun requestRender(handle: Long) {
            calls += "render"
        }
        var lastInputBuffer: ByteBuffer? = null
        var layers: Triple<List<Long>, List<Boolean>, List<Float>>? = null
        var activeLayer = 0L
        var modes: List<Int> = emptyList()
        var structure: List<Long> = emptyList()
        var filters: List<FloatArray?>? = null
        var background = 0 to false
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
        ): Boolean {
            calls += "layers"
            this.filters = filters?.toList()
            this.structure = structure.toList()
            layers = Triple(ids.toList(), visible.toList(), opacity.toList())
            modes = blendModes.toList()
            activeLayer = activeId
            background = backgroundArgb to backgroundVisible
            return true
        }
        override fun setView(handle: Long, fit: Boolean, scale: Float, rotation: Float, originX: Float, originY: Float, mirrored: Boolean) {
            calls += if (fit) "fit" else "view($scale,$rotation,$originX,$originY" + (if (mirrored) ",gespiegelt)" else ")")
        }
        var brushFloats = FloatArray(0)
        var brushInts = IntArray(0)
        var brushTool = -1
        var brushSecondary = 0
        var brushDual: FloatArray? = null
        var brushCombine = -1
        override fun setBrush(
            handle: Long, diameter: Float, opacity: Float, argb: Int, tool: Int, floats: FloatArray, ints: IntArray,
            secondaryArgb: Int, dualFloats: FloatArray?, dualInts: IntArray?, combineMode: Int,
        ) {
            calls += "brush($diameter,$opacity,${Integer.toHexString(argb)})"
            brushTool = tool
            brushSecondary = secondaryArgb
            brushDual = dualFloats
            brushCombine = combineMode
            brushFloats = floats
            brushInts = ints
        }
        override fun defineBrushImage(handle: Long, id: Int, width: Int, height: Int, gray: ByteArray?) {
            calls += "image($id,$width,$height,${gray?.size})"
        }
        override fun startRecording(handle: Long) {
            calls += "record"
        }
        var sampleRequests = mutableListOf<String>()
        var sampleReply: Pair<Long, FloatArray>? = null
        override fun requestColorSample(handle: Long, x: Float, y: Float, activeLayerOnly: Boolean, size: Int): Long {
            sampleRequests += "$x,$y,$activeLayerOnly,$size"
            return sampleRequests.size.toLong()
        }
        override fun takeColorSample(handle: Long, out: FloatArray): Long {
            val reply = sampleReply ?: return -1L
            reply.second.copyInto(out)
            sampleReply = null
            return reply.first
        }
        override fun stopRecording(handle: Long): String {
            calls += "stop"
            return "{}"
        }
        override fun copyLayer(handle: Long, from: Long, to: Long) {
            calls += "copy($from,$to)"
        }
        override fun mergeLayers(handle: Long, sources: LongArray, target: Long, record: Long): Boolean {
            calls += "merge(${sources.joinToString()}->$target#$record)"
            return sources.size >= 2
        }
        override fun clearLayer(handle: Long, layer: Long, record: Long) {
            calls += "clear($layer#$record)"
        }
        override fun fillPreview(handle: Long, layer: Long, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, boundary: Int, gapPx: Int, mirror: Boolean) {
            calls += (if (recolor) "recolor" else "fill") + "($layer,$x,$y,${Integer.toHexString(argb)},$threshold)"
            fillOptions = Triple(boundary, gapPx, mirror)
        }
        override fun fillCommit(handle: Long, record: Long) {
            calls += "fillCommit($record)"
        }
        var fillOptions: Triple<Int, Int, Boolean>? = null
        var committing = false
        override fun fillCancel(handle: Long, record: Long) {
            calls += if (record == 0L) "fillCancel" else "fillCancel($record)"
        }
        override fun fillCommitting(handle: Long) = committing
        var exportReply: Array<Any>? = null
        var exportedFull: List<Long> = emptyList()
        override fun exportTiles(handle: Long, fullLayers: LongArray, thumbnailSide: Int): Array<Any>? {
            exportedFull = fullLayers.toList()
            return exportReply
        }
        override fun importTiles(handle: Long, layers: LongArray, tiles: IntArray, data: Array<ByteArray>) {
            calls += "import(${layers.toList()},${tiles.toList()},${data.map { it.size }})"
        }
        override fun swapPixels(handle: Long, record: Long) {
            calls += "swap($record)"
        }
        var imageReply: Array<Any>? = null
        override fun placeImage(handle: Long, layer: Long, rgba: ByteArray) {
            calls += "place($layer,${rgba.size})"
        }
        override fun pasteMask(handle: Long, mask: Long, rgba: ByteArray, record: Long) {
            calls += "pasteMask($mask,${rgba.size},$record)"
        }
        override fun readImage(handle: Long): Array<Any>? = imageReply
        override fun readImagePlain(handle: Long, deep: Boolean): Array<Any>? {
            calls += "plain($deep)"
            return imageReply
        }
        override fun setPaper(handle: Long, image: Int, scale: Float, strength: Float, tooth: Float, visibility: Float) {
            calls += "paper($image,$scale,$strength,$tooth,$visibility)"
        }

        var layerRead = 0L

        override fun readLayer(handle: Long, layer: Long): Array<Any>? {
            layerRead = layer
            return imageReply
        }
        var model: Triple<FloatArray, IntArray, Pair<IntArray, FloatArray>>? = null
        var scene: FloatArray? = null
        override fun setModel(handle: Long, vertices: FloatArray, indices: IntArray, ranges: IntArray, materials: FloatArray): Boolean {
            model = Triple(vertices, indices, ranges to materials)
            return true
        }
        override fun setScene(handle: Long, scene: FloatArray) {
            this.scene = scene
        }
        override fun pick3D(handle: Long, x: Float, y: Float, anyPart: Boolean): FloatArray? =
            if (x < 0f) null else floatArrayOf(0.25f, 0.5f, if (anyPart) 1f else 0f)
        override fun retainHistory(handle: Long, layers: LongArray, records: LongArray) {
            calls += "retain(${layers.joinToString()}|${records.joinToString()})"
        }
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
        ) {
            calls += "guide($type,$assist,$originX,$originY,${vanishing.joinToString()},$symmetry,$rotational,$sectors)"
        }
        var previewRequests = mutableListOf<Int>()
        var preview: Pair<IntArray, ByteArray>? = null
        override fun requestPreview(handle: Long, maxSide: Int) {
            previewRequests += maxSide
        }
        override fun takePreview(handle: Long, buffer: ByteBuffer, size: IntArray): Int {
            val (dims, bytes) = preview ?: return 0
            dims.copyInto(size)
            if (buffer.capacity() < bytes.size) return -1
            buffer.clear()
            buffer.put(bytes)
            preview = null
            return 1
        }
        var captureRequests = mutableListOf<Int>()
        var capture: Pair<IntArray, ByteArray>? = null
        override fun requestFrameCapture(handle: Long, maxSide: Int) {
            captureRequests += maxSide
        }
        override fun takeFrameCapture(handle: Long, buffer: ByteBuffer, size: IntArray): Int {
            val (dims, bytes) = capture ?: return 0
            dims.copyInto(size)
            if (buffer.capacity() < bytes.size) return -1
            buffer.clear()
            buffer.put(bytes)
            capture = null
            return 1
        }
        var shapeReply: Pair<Long, FloatArray>? = null
        override fun takeShape(handle: Long, out: FloatArray): Long {
            val (record, values) = shapeReply ?: return 0
            values.copyInto(out)
            shapeReply = null
            return record
        }
        override fun shapeEdit(handle: Long, record: Long, op: Int, index: Int, x: Float, y: Float, amount: Float) {
            calls += "shape($record,$op,$index,$x,$y,$amount)"
        }
        val pendingStrokes = ArrayDeque<Pair<Long, Long>>()
        override fun takeStrokeEvents(handle: Long, out: LongArray): Int {
            var n = 0
            while (n < out.size / 2 && pendingStrokes.isNotEmpty()) {
                val (record, layer) = pendingStrokes.removeFirst()
                out[n * 2] = record
                out[n * 2 + 1] = layer
                n++
            }
            return n
        }
        override fun historyBytes(handle: Long): Long = 1234
        var loss = 0
        val memoryCalls = mutableListOf<String>()
        override fun sessionLoss(handle: Long): Int = loss
        override fun takeDiagnostics(handle: Long, out: DoubleArray): String {
            doubleArrayOf(120.0, 3.0, 61.5).copyInto(out)
            return "GPU"
        }
        override fun setMemoryBudget(handle: Long, gpuBytes: Long, storeBytes: Long, directory: String) {
            memoryCalls += "budget $gpuBytes $storeBytes $directory"
        }
        override fun trimMemory(handle: Long, critical: Boolean) {
            memoryCalls += "trim $critical"
        }
        override fun setPipelineDirectory(directory: String) {
            calls += "pipelines"
        }
        override fun setPreviewRate(handle: Long, framesPerSecond: Int) {
            calls += "previewRate($framesPerSecond)"
        }
        override fun finishStrokes(handle: Long): Boolean {
            calls += "finishStrokes"
            return true
        }
        override fun takeStrokeStats(handle: Long, out: DoubleArray) {
            doubleArrayOf(12.0, 21.5, 180.0, 1.0).copyInto(out)
        }
        var thumbnailVersion = 0L
        override fun thumbnail(handle: Long, layer: Long, knownVersion: Long, buffer: ByteBuffer, size: IntArray): Long {
            calls += "thumbnail($layer)"
            if (thumbnailVersion <= knownVersion) return 0
            size[0] = 2
            size[1] = 3
            return thumbnailVersion
        }
        var latency = DoubleArray(LatencyStats.FIELD_COUNT)
        override fun latencyStats(handle: Long, out: DoubleArray): Boolean {
            calls += "latency"
            latency.copyInto(out)
            return true
        }
        override fun pushInput(handle: Long, buffer: ByteBuffer, count: Int): Int {
            calls += "input($count)"
            lastInputBuffer = buffer
            return acceptInput(count)
        }
    }

    private fun batch(count: Int) = InputSampleBatch(8).apply {
        repeat(count) { add(0L, it.toFloat(), 0f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Move, 0) }
    }

    // Unit-Tests laufen gegen die android.jar-Attrappen (isReturnDefaultValues = true).
    private fun surface() = Surface(SurfaceTexture(false))

    @Test
    fun `voller Lebenszyklus ruft Native in richtiger Reihenfolge`() {
        val native = FakeNative()
        val engine = EngineFacade(native)

        assertTrue(engine.attachSurface(surface()))
        assertTrue(engine.resize(800, 600))
        engine.detachSurface()
        engine.close()

        assertEquals(listOf("create", "attach", "resize(800,600)", "detach", "destroy(42)"), native.calls)
        assertEquals(0, native.live)
    }

    @Test
    fun `close loest angebundene Oberflaeche und ist idempotent`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.attachSurface(surface())

        engine.close()
        engine.close()

        assertEquals(listOf("create", "attach", "detach", "destroy(42)"), native.calls)
        assertTrue(engine.isClosed)
        assertFalse(engine.hasSurface)
    }

    @Test
    fun `detach ohne Oberflaeche ruft Native nicht auf`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.detachSurface()
        assertEquals(listOf("create"), native.calls)
    }

    @Test
    fun `fehlgeschlagenes Anbinden setzt hasSurface nicht`() {
        val engine = EngineFacade(FakeNative(attachSucceeds = false))
        assertFalse(engine.attachSurface(surface()))
        assertFalse(engine.hasSurface)
    }

    @Test
    fun `Aufrufe nach close werfen`() {
        val engine = EngineFacade(FakeNative())
        engine.close()
        assertThrows<IllegalStateException> { engine.attachSurface(surface()) }
        assertThrows<IllegalStateException> { engine.resize(1, 1) }
        assertThrows<IllegalStateException> { engine.detachSurface() }
        assertThrows<IllegalStateException> { engine.requestRender() }
    }

    @Test
    fun `requestRender wird an Native weitergereicht`() {
        val native = FakeNative()
        EngineFacade(native).use { it.requestRender() }
        assertEquals(listOf("create", "render", "destroy(42)"), native.calls)
    }

    @Test
    fun `Aufruf von fremdem Thread wirft`() {
        val engine = EngineFacade(FakeNative())
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Throwable?> {
                runCatching { engine.resize(10, 10) }.exceptionOrNull()
            }.get()
            assertTrue(result is IllegalStateException, "erwartet IllegalStateException, war $result")
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `Handle 0 beim Erzeugen wirft`() {
        val native = object : EngineNative by FakeNative() {
            override fun create(width: Int, height: Int): Long = 0L
        }
        assertThrows<IllegalStateException> { EngineFacade(native) }
    }

    @Test
    fun `pushInput uebergibt Puffer und Anzahl`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        val samples = batch(3)
        assertEquals(3, engine.pushInput(samples))
        assertEquals(listOf("create", "input(3)"), native.calls)
        assertTrue(native.lastInputBuffer === samples.buffer)
    }

    @Test
    fun `leerer Stapel ruft Native nicht auf`() {
        val native = FakeNative()
        assertEquals(0, EngineFacade(native).pushInput(batch(0)))
        assertEquals(listOf("create"), native.calls)
    }

    @Test
    fun `volle Native-Warteschlange meldet weniger angenommene Samples`() {
        val engine = EngineFacade(FakeNative(acceptInput = { it - 1 }))
        assertEquals(2, engine.pushInput(batch(3)))
    }

    @Test
    fun `abgelehnter Puffer wirft`() {
        val engine = EngineFacade(FakeNative(acceptInput = { -1 }))
        assertThrows<IllegalStateException> { engine.pushInput(batch(1)) }
    }

    @Test
    fun `pushInput nach close wirft`() {
        val engine = EngineFacade(FakeNative())
        engine.close()
        assertThrows<IllegalStateException> { engine.pushInput(batch(1)) }
    }

    @Test
    fun `latencyStats liest die Werte des Native-Kerns`() {
        val native = FakeNative()
        native.latency = doubleArrayOf(1.0, 7.0, 7.0, 7.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0)
        val stats = EngineFacade(native).latencyStats()
        assertEquals(7.0, stats.toSwap.lastMs)
        assertTrue(stats.frontBuffer)
        assertEquals(RenderBackend.Gles, stats.backend)
        assertEquals(listOf("create", "latency"), native.calls)
    }

    @Test
    fun `latencyStats nach close wirft`() {
        val engine = EngineFacade(FakeNative())
        engine.close()
        assertThrows<IllegalStateException> { engine.latencyStats() }
    }

    @Test
    fun `setDocument uebergibt den Ebenenstapel von unten nach oben`() {
        val native = FakeNative()
        val document = Document.create(DocumentId.random(), 2048, 2048, "Ebene 1")
            .addLayer("Ebene 2")
            .setOpacity(LayerId(2), 0.5f)
            .setVisible(LayerId(1), false)
            .setBackgroundVisible(false)
            .setBlendMode(LayerId(2), app.atelier.core.document.BlendMode.Screen)
        EngineFacade(native).setDocument(document)
        assertEquals(Triple(listOf(1L, 2L), listOf(false, true), listOf(1f, 0.5f)), native.layers)
        assertEquals(2L, native.activeLayer)
        assertEquals(listOf(0, 8), native.modes)
        assertEquals(document.background.color to false, native.background)
    }

    @Test
    fun `setDocument nach close wirft`() {
        val engine = EngineFacade(FakeNative())
        engine.close()
        assertThrows<IllegalStateException> {
            engine.setDocument(Document.create(DocumentId.random(), 64, 64, "Ebene 1"))
        }
    }

    @Test
    fun `Ansicht und Einpassen werden weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setView(2f, 0.5f, 10f, 20f)
        engine.fitView()
        engine.setView(2f, 0.5f, 10f, 20f, mirrored = true)
        assertEquals(listOf("create", "view(2.0,0.5,10.0,20.0)", "fit", "view(2.0,0.5,10.0,20.0,gespiegelt)"), native.calls)
        assertThrows<IllegalArgumentException> { engine.setView(0f, 0f, 0f, 0f) }
    }

    @Test
    fun `Pinsel wird mit begrenzter Deckkraft weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setBrush(40f, 1.5f, 0xFF102030.toInt())
        assertEquals("brush(40.0,1.0,ff102030)", native.calls.last())
        assertThrows<IllegalArgumentException> { engine.setBrush(0f, 1f, 0) }
    }

    @Test
    fun `Werkzeug wird als Ordinalzahl weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setBrush(10f, 1f, 0)
        assertEquals(0, native.brushTool)
        engine.setBrush(10f, 0.5f, 0, tool = BrushTool.Smudge)
        assertEquals(1, native.brushTool)
        engine.setBrush(10f, 0.5f, 0, tool = BrushTool.Erase)
        assertEquals(2, native.brushTool)
    }

    @Test
    fun `Pinselstil wird in fester Reihenfolge und begrenzt weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setBrush(
            20f, 1f, 0,
            BrushStyle(
                spacing = 0.3f, rotation = -2f, scatter = 0.5f, roundness = 0.4f, shape = 3, grain = 7,
                grainMode = GrainMode.Moving, shapeInput = ShapeInput.Azimuth, count = 5, grainDepth = 1.4f,
                invertShape = true, flipY = true, renderMode = RenderMode.HeavyGlaze,
                streamLine = 0.6f, motionExpression = 2f,
                pressureTaper = Taper(start = 0.2f, end = 0.3f), touchTaper = Taper(tip = 0.7f),
                fallOff = 1.5f,
            ),
        )
        val f = native.brushFloats
        assertEquals(BrushStyle.FLOAT_COUNT, f.size)
        assertEquals(1f, f[BrushStyle.FLOAT_COUNT - 36])   // Abfall begrenzt, hinter den Kopplungen
        assertEquals(0.3f, f[0])     // Abstand
        assertEquals(-1f, f[6])      // Drehung begrenzt
        assertEquals(0.5f, f[7])     // Streuung
        assertEquals(0.4f, f[9])     // Rundheit
        assertEquals(1f, f[13])      // Tiefe begrenzt
        assertEquals(0.6f, f[17])    // StreamLine
        assertEquals(1f, f[21])      // Ausdruck begrenzt
        assertEquals(listOf(0.2f, 0.3f, 1f, 0f, 0f), f.slice(22..26))  // Stift-Verjüngung
        assertEquals(0.7f, f[31])    // Finger: Spitze
        // Kopplungen ab 32, je 17 Werte; Standard: Größe zu 85 % am Druck, Diagonale.
        assertEquals(listOf(0.85f, 0f, Modulation.DEFAULT_TILT_ANGLE, 0f, 0f), f.slice(32..36))
        assertEquals(listOf(3, 7, 1, 0, 5, 1 or 8, 3), native.brushInts.toList())
        engine.setBrush(20f, 1f, 0, BrushStyle(lassoFill = true))
        assertEquals(16, native.brushInts[5])
        engine.setBrush(20f, 1f, 0, BrushStyle(lassoFill = true, lassoOutline = true))
        assertEquals(16 or 32, native.brushInts[5])
        assertThrows<IllegalArgumentException> { BrushStyle(count = 17) }
        assertThrows<IllegalArgumentException> { BrushStyle(shape = -1) }
    }

    @Test
    fun `Kopplungen werden mit Kurve und Grenzen weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        val curve = Curve(listOf(0f, 0f, 0.5f, 0.8f, 1f, 1f))
        engine.setBrush(
            20f, 1f, 0,
            BrushStyle(dynamics = PenDynamics(flow = Modulation(pressure = 2f, pressureCurve = curve, tilt = -3f, roll = 0.5f))),
        )
        val flow = native.brushFloats.slice(32 + 17 until 32 + 2 * 17)
        assertEquals(listOf(1f, -1f, Modulation.DEFAULT_TILT_ANGLE, 0.5f, 3f), flow.take(5))
        assertEquals(listOf(0f, 0f, 0.5f, 0.8f, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f), flow.drop(5))
    }

    @Test
    fun `Kopplung rechnet wie die Engine`() {
        val m = Modulation(pressure = 0.85f)
        assertEquals(0.15f, m.factor(0f), 1e-6f)
        assertEquals(1f, m.factor(1f), 1e-6f)
        val curve = Modulation(pressure = 1f, pressureCurve = Curve(listOf(0f, 0f, 0.5f, 0.8f, 1f, 1f)))
        assertEquals(0.4f, curve.factor(0.25f), 1e-6f)
        val tilt = Modulation(tilt = -1f, tiltAngle = 0f)
        assertEquals(2f, tilt.factor(1f, tilt = (Math.PI / 2).toFloat()), 1e-3f)
        assertEquals(1.5f, tilt.factor(1f, tilt = (Math.PI / 4).toFloat()), 1e-3f)
        assertEquals(0.5f, Modulation(roll = 0.5f).factor(1f, roll = Math.PI.toFloat()), 1e-6f)
        assertThrows<IllegalArgumentException> { Curve(listOf(0f, 0f, 0.6f, 1f, 0.5f, 1f)) }
        assertThrows<IllegalArgumentException> { Curve(listOf(0f, 0f)) }
    }

    @Test
    fun `Leinwandgroesse geht an die Engine, Vorschaubild kommt mit`() {
        val native = FakeNative()
        val engine = EngineFacade(native, 2480, 3508)
        assertEquals(2480 to 3508, native.createdSize)
        assertEquals(2480, engine.canvasWidth)
        native.exportReply = arrayOf(LongArray(0), IntArray(0), arrayOf<ByteArray>(), intArrayOf(2, 1), ByteArray(8) { 1 })
        val export = engine.exportForSave(emptyList(), 512)!!
        assertEquals(2, export.thumbnail!!.width)
        assertEquals(1, export.thumbnail!!.height)
        native.exportReply = arrayOf(LongArray(0), IntArray(0), arrayOf<ByteArray>(), intArrayOf(0, 0), ByteArray(0))
        assertEquals(null, engine.exportForSave(emptyList(), 512)!!.thumbnail, "ohne GPU kein Vorschaubild")
    }

    @Test
    fun `Papier geht begrenzt an den Kern, Bild lesen auch ohne Papier`() {
        val native = FakeNative()
        val engine = EngineFacade(native, 4, 2)
        engine.setPaper(3, 2f, 1.5f, 0.25f, -1f)
        engine.setPaper(0)
        assertEquals(listOf("paper(3,2.0,1.0,0.25,0.0)", "paper(0,1.0,0.0,0.0,0.0)"), native.calls.filter { it.startsWith("paper") })
        assertThrows<IllegalArgumentException> { engine.setPaper(-1) }
        assertThrows<IllegalArgumentException> { engine.setPaper(1, 0f) }
        native.imageReply = arrayOf(intArrayOf(4, 2), ByteArray(32) { 7 })
        assertEquals(4, engine.readImage(paper = false)!!.width)
        engine.readImageDeep(paper = false)
        engine.readImage()
        assertEquals(listOf("plain(false)", "plain(false)"), native.calls.filter { it.startsWith("plain") })
        engine.setBrush(20f, 1f, 0, BrushStyle(ignorePaper = true))
        assertEquals(64, native.brushInts[5])
    }

    @Test
    fun `Bild einfuegen verlangt Leinwandgroesse, Bild lesen packt aus`() {
        val native = FakeNative()
        val engine = EngineFacade(native, 4, 2)
        engine.placeImage(app.atelier.core.document.LayerId(3), ByteArray(4 * 2 * 4))
        assertTrue(native.calls.contains("place(3,32)"))
        assertThrows<IllegalArgumentException> {
            engine.placeImage(app.atelier.core.document.LayerId(3), ByteArray(8))
        }
        engine.pasteMaskPixels(app.atelier.core.document.LayerId(5), ByteArray(4 * 2 * 4), 9)
        assertTrue(native.calls.contains("pasteMask(5,32,9)"))
        assertThrows<IllegalArgumentException> {
            engine.pasteMaskPixels(app.atelier.core.document.LayerId(5), ByteArray(8), 9)
        }
        assertEquals(null, engine.readImage(), "ohne Antwort")
        native.imageReply = arrayOf(intArrayOf(4, 2), ByteArray(32) { 7 })
        val image = engine.readImage()!!
        assertEquals(4, image.width)
        assertEquals(2, image.height)
        assertEquals(7, image.rgba[31].toInt())
        native.imageReply = arrayOf(intArrayOf(0, 0), ByteArray(0))
        assertEquals(null, engine.readImage(), "ohne GPU kein Bild")
        assertEquals(null, engine.readLayer(app.atelier.core.document.LayerId(5)), "leer: ohne GPU oder Ebene")
        assertEquals(5L, native.layerRead)
        native.imageReply = arrayOf(intArrayOf(4, 2), ByteArray(32) { 9 })
        assertEquals(9, engine.readLayer(app.atelier.core.document.LayerId(5))!!.rgba[0].toInt())
    }

    @Test
    fun `Tiles werden fuer Speichern und Laden umgepackt`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        assertEquals(null, engine.exportTiles(listOf(app.atelier.core.document.LayerId(2))))
        assertEquals(listOf(2L), native.exportedFull)
        native.exportReply = arrayOf(longArrayOf(1, 2), intArrayOf(0, 5), arrayOf(byteArrayOf(1, 2, 3), ByteArray(0)))
        val blobs = engine.exportTiles()!!
        assertEquals(2, blobs.size)
        assertEquals(app.atelier.core.document.LayerId(2), blobs[1].layer)
        assertEquals(5, blobs[1].tile)
        assertEquals(true, blobs[1].empty)
        engine.importTiles(blobs)
        assertEquals("import([1],[0],[3])", native.calls.last())
    }

    @Test
    fun `ColorDrop wird mit begrenztem Schwellwert weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.fillPreview(app.atelier.core.document.LayerId(3), 10f, 20f, 0xFF102030.toInt(), 1.5f)
        engine.fillCommit(42L)
        engine.fillCancel()
        assertEquals(listOf("fill(3,10.0,20.0,ff102030,1.0)", "fillCommit(42)", "fillCancel"), native.calls.takeLast(3))
        engine.fillPreview(app.atelier.core.document.LayerId(3), 1f, 2f, 0xFF102030.toInt(), 0.3f, recolor = true)
        assertEquals("recolor(3,1.0,2.0,ff102030,0.3)", native.calls.last())
    }

    @Test
    fun `Grenze, Lücke und Symmetrie der Füllung kommen an`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        val id = app.atelier.core.document.LayerId(3)
        engine.fillPreview(id, 1f, 2f, 0, 0.3f)
        assertEquals(Triple(1, 0, false), native.fillOptions, "Standard: Referenz-Ebene, keine Lücken")
        engine.fillPreview(id, 1f, 2f, 0, 0.3f, options = FillOptions(FillBoundary.Visible, gapPx = 99, mirror = true))
        assertEquals(Triple(2, 32, true), native.fillOptions, "Lücke begrenzt")
        engine.fillPreview(id, 1f, 2f, 0, 0.3f, options = FillOptions(FillBoundary.Layer, gapPx = -1))
        assertEquals(Triple(0, 0, false), native.fillOptions)
        assertEquals(false, engine.fillCommitting())
        native.committing = true
        assertEquals(true, engine.fillCommitting())
        engine.fillCancel(42L)
        assertEquals("fillCancel(42)", native.calls.last())
        engine.close()
        assertEquals(false, engine.fillCommitting(), "nach dem Schließen nicht mehr fragen")
    }

    @Test
    fun `Pipette fragt an und liefert deckende Farbe mit Deckung`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        assertEquals(1L, engine.requestColorSample(10f, 20f, activeLayerOnly = true, size = 99))
        assertEquals(listOf("10.0,20.0,true,64"), native.sampleRequests)
        assertEquals(null, engine.takeColorSample())
        native.sampleReply = 7L to floatArrayOf(1f, 0.5f, 0f, 0.25f)
        assertEquals(ColorSample(0xFFFF8000.toInt(), 0.25f, inside = true, serial = 7L), engine.takeColorSample())
        native.sampleReply = 0L to FloatArray(4)
        val outside = engine.takeColorSample()!!
        assertEquals(false, outside.inside)
        assertEquals(false, outside.usable)
    }

    @Test
    fun `Aufzeichnung wird gestartet und als JSON geliefert`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.startRecording()
        assertEquals("{}", engine.stopRecording())
        assertEquals(listOf("create", "record", "stop"), native.calls)
        engine.close()
        assertThrows<IllegalStateException> { engine.startRecording() }
    }

    @Test
    fun `Pinselbilder werden hinterlegt und entfernt`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.defineBrushImage(2, BrushImage(4, 3, ByteArray(12)))
        engine.removeBrushImage(2)
        assertEquals(listOf("create", "image(2,4,3,12)", "image(2,0,0,null)"), native.calls)
        assertThrows<IllegalArgumentException> { engine.defineBrushImage(0, BrushImage(1, 1, ByteArray(1))) }
        assertThrows<IllegalArgumentException> { BrushImage(2, 2, ByteArray(3)) }
    }

    @Test
    fun `Pixelbefehle werden mit LayerIds weitergereicht`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.copyLayerPixels(LayerId(1), LayerId(2))
        engine.mergeLayerPixels(listOf(LayerId(1), LayerId(2)), LayerId(1), 7)
        engine.clearLayerPixels(LayerId(3), 8)
        engine.swapPixels(8)
        engine.retainHistory(setOf(LayerId(1)), setOf(7L, 8L))
        assertEquals(
            listOf("create", "copy(1,2)", "merge(1, 2->1#7)", "clear(3#8)", "swap(8)", "retain(1|7, 8)"),
            native.calls,
        )
        assertThrows<IllegalStateException> { engine.mergeLayerPixels(listOf(LayerId(1)), LayerId(1), 9) }
    }

    @Test
    fun `Vorschaubild nur wenn neuer`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        assertEquals(null, engine.thumbnail(LayerId(1), 0))
        native.thumbnailVersion = 4
        assertEquals(EngineFacade.ThumbnailInfo(4, 2, 3), engine.thumbnail(LayerId(1), 0))
        assertEquals(null, engine.thumbnail(LayerId(1), 4))
    }

    @Test
    fun `Strich-Ereignisse werden vollstaendig und in Reihenfolge abgeholt`() {
        val native = FakeNative()
        repeat(70) { native.pendingStrokes += (it + 1L) to 1L }  // mehr als eine Abholrunde
        val seen = mutableListOf<Long>()
        val engine = EngineFacade(native)
        engine.drainStrokeEvents { record, layer ->
            assertEquals(LayerId(1), layer)
            seen += record
        }
        assertEquals((1L..70L).toList(), seen)
        assertEquals(1234L, engine.historyBytes())
    }

    @Test
    fun `Speicherbudget und Ausfall der GPU`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        assertEquals(SessionLoss.None, engine.sessionLoss)
        engine.setMemoryBudget(100, 50, java.io.File("ablage"))
        engine.trimMemory(critical = true)
        assertEquals(listOf("budget 100 50 ablage", "trim true"), native.memoryCalls)
        native.loss = 2
        assertEquals(SessionLoss.OutOfMemory, engine.sessionLoss)
        assertEquals(EngineDiagnostics("GPU", 120, 3, 61.5), engine.takeDiagnostics())
        engine.close()
        engine.trimMemory(critical = false)  // onTrimMemory kann nach dem Schließen kommen
        assertEquals(2, native.memoryCalls.size)
        assertEquals(SessionLoss.None, engine.sessionLoss)
    }

    @Test
    fun `Zeichenhilfe geht mit Ursprung und Fluchtpunkten an den Kern`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setGuide(DrawingGuide(enabled = true, type = GuideType.Symmetry, sectors = 12), assist = true, canvasWidth = 100, canvasHeight = 60)
        engine.setGuide(
            DrawingGuide(enabled = true, type = GuideType.Perspective, vanishing = listOf(GuidePoint(1f, 2f))),
            assist = false, canvasWidth = 100, canvasHeight = 60,
        )
        engine.setGuide(DrawingGuide(enabled = false), assist = true, canvasWidth = 100, canvasHeight = 60)
        assertEquals(
            listOf(
                "create",
                "guide(4,true,50.0,30.0,,0,false,12)",
                "guide(3,false,50.0,30.0,1.0, 2.0,0,false,8)",
                "guide(0,false,0.0,0.0,,0,false,8)",
            ),
            native.calls,
        )
    }

    @Test
    fun `Gesamtansicht fuer das Referenzfenster`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.requestPreview(512)
        assertEquals(listOf(512), native.previewRequests)
        assertEquals(null, engine.takePreview())
        native.preview = intArrayOf(1, 2) to byteArrayOf(9, 9, 9, 9, 7, 7, 7, 7)
        val p = engine.takePreview()!!
        assertEquals(1, p.width)
        assertEquals(2, p.height)
        assertEquals(7.toByte(), p.pixels.get(4))
    }

    @Test
    fun `Zeitraffer-Aufnahme waechst den Puffer bei Bedarf`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.requestFrameCapture(1920)
        engine.requestFrameCapture(0)  // ungültig: nichts
        assertEquals(listOf(1920), native.captureRequests)
        assertEquals(null, engine.takeFrameCapture())
        native.capture = intArrayOf(2, 1) to byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val frame = engine.takeFrameCapture()!!
        assertEquals(2, frame.width)
        assertEquals(1, frame.height)
        assertEquals(8, frame.pixels.remaining())
        assertEquals(5.toByte(), frame.pixels.get(4))
        assertEquals(null, engine.takeFrameCapture())
    }

    @Test
    fun `Letzten Strich umwandeln, ohne Form wird gemeldet`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.shapeLastStroke()
        assertEquals("shape(0,3,0,0.0,0.0,0.0)", native.calls.last())
        var unrecognized = 0
        assertEquals(null, engine.takeShape { unrecognized++ })
        assertEquals(0, unrecognized, "noch keine Antwort")
        native.shapeReply = -1L to floatArrayOf()
        assertEquals(null, engine.takeShape { unrecognized++ })
        assertEquals(1, unrecognized)
    }

    @Test
    fun `QuickShape wird abgeholt und bearbeitet`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        assertEquals(null, engine.takeShape())
        native.shapeReply = 9L to floatArrayOf(5f, 1f, 2f, 10f, 20f, 30f, 40f)
        assertEquals(
            QuickShapeInfo(9, ShapeType.Circle, listOf(ShapeHandle(10f, 20f), ShapeHandle(30f, 40f)), canPerfect = true),
            engine.takeShape(),
        )
        assertEquals(null, engine.takeShape())
        engine.moveShapeHandle(9, 1, 3f, 4f)
        engine.scaleShape(9, 0.5f)
        engine.scaleShape(9, 0f)  // ungültig: nichts
        engine.perfectShape(9)
        assertEquals(
            listOf("create", "shape(9,0,1,3.0,4.0,0.0)", "shape(9,1,0,0.0,0.0,0.5)", "shape(9,2,0,0.0,0.0,0.0)"),
            native.calls,
        )
    }

    @Test
    fun `Farbdynamik, Nassmischung und Dual Brush gehen an den Native-Kern`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.setBrush(
            10f, 1f, 0,
            BrushStyle(wetMix = WetMix(pull = 0.5f), colorDynamics = ColorDynamics(stamp = ColorJitter(hue = 2f))),
            secondaryArgb = 0xFF00FF00.toInt(),
            dual = DualStyle(BrushStyle(count = 3), combineMode = 1),
        )
        val f = native.brushFloats
        val wet = BrushStyle.FLOAT_COUNT - 8
        assertEquals(1f, f[wet + 2])    // Angriff, Standard 1
        assertEquals(0.5f, f[wet + 3])  // Zug
        assertEquals(1f, f[wet - 5 - 22])  // Farbton-Jitter begrenzt
        assertEquals(0xFF00FF00.toInt(), native.brushSecondary)
        assertEquals(BrushStyle.FLOAT_COUNT, native.brushDual!!.size)
        assertEquals(1, native.brushCombine)
        engine.setBrush(10f, 1f, 0)
        assertEquals(null, native.brushDual)
        assertEquals(EngineFacade.DEFAULT_SECONDARY, native.brushSecondary)
    }


    @Test
    fun `Ebenenstapel mit Gruppe und Maske geht als flache Liste an den Kern`() {
        val doc = app.atelier.core.document.Document.create(app.atelier.core.document.DocumentId.random(), 100, 100, "a")
            .addLayer("b")
            .setClipping(app.atelier.core.document.LayerId(2), true)
            .groupLayers(listOf(app.atelier.core.document.LayerId(2)), "G")
            .addMask(app.atelier.core.document.LayerId(2))
        val entries = nativeEntries(doc)
        assertEquals(listOf(1L, 2L, 4L, 3L), entries.map { it.id })
        assertEquals(listOf(0, 0, 2, 1), entries.map { it.kind })
        assertEquals(listOf(0L, 3L, 2L, 0L), entries.map { it.parent })
        assertEquals(listOf(0, 2, 0, 8), entries.map { it.flags })
        assertEquals(app.atelier.core.document.LayerId(4), doc.paintTargetId)
        // Solo auf Ebene 1 blendet die Gruppe samt Inhalt aus (16); private Ebenen tragen 32.
        val solo = nativeEntries(doc.setPrivate(app.atelier.core.document.LayerId(1), true).setSolo(app.atelier.core.document.LayerId(1)))
        assertEquals(listOf(32, 2 or 16, 0, 8 or 16), solo.map { it.flags }, "Masken folgen ihrer Ebene")
        assertEquals(listOf(true, true, true, true), solo.map { it.visible }, "die Sichtbarkeit selbst bleibt")
    }

    @Test
    fun `Filterebenen gehen mit Art, Werten und Tabelle an den Kern, unbekannte ohne`() {
        val kind = app.atelier.core.document.AdjustmentKind.GradientMap
        val doc = app.atelier.core.document.Document.create(app.atelier.core.document.DocumentId.random(), 100, 100, "a")
            .addFilterLayer(app.atelier.core.document.FilterContent.of(kind), "F")
            .addFilterLayer(app.atelier.core.document.FilterContent("neu"), "N")
        val entries = nativeEntries(doc)
        assertEquals(listOf(0, 3, 3), entries.map { it.kind })
        assertEquals(listOf(null, 1 + 12 + 3 * 256, null), entries.map { it.filter?.size })
        assertEquals(kind.ordinal.toFloat(), entries[1].filter!![0])
        assertEquals(1f, entries[1].filter!![1], "volle Stärke")
        assertEquals(false, entries[1].locked, "sonst ließe sich ihre Maske nicht bemalen")
    }

    @Test
    fun `Seitenassistent macht andere Seiten wirklich unsichtbar, die Hintergrundseite nicht`() {
        val doc = app.atelier.core.document.Document.create(app.atelier.core.document.DocumentId.random(), 100, 100, "1")
            .setPageAssist(true).addPage("2").addPage("3")
            .setBackgroundPage(app.atelier.core.document.LayerId(1), true)
        val entries = nativeEntries(doc.selectPage(app.atelier.core.document.LayerId(2)))
        assertEquals(listOf(true, true, false), entries.map { it.visible }, "Seite 3 ist aus, auch beim Teilen")
        assertEquals(listOf(0, 0, 0), entries.map { it.flags }, "kein Solo-Kennzeichen")
        assertEquals(listOf(true, true, true), nativeEntries(doc.setPageAssist(false)).map { it.visible })
    }

    @Test
    fun `Zwiebelhaut geht nur als Anzeige-Kennzeichen an den Kern`() {
        val settings = app.atelier.core.document.AnimationSettings(onionFrames = 1, onionOpacity = 1f, blendPrimary = true)
        val doc = Document.create(DocumentId.random(), 100, 100, "1").setAnimationAssist(true).addPage("2").addPage("3")
            .setAnimationSettings(settings).selectPage(LayerId(2))
        val entries = nativeEntries(doc)
        assertEquals(listOf(false, true, false), entries.map { it.visible }, "im Dokument nur der aktuelle Frame")
        assertEquals(listOf(64 or 128, 0, 64 or 128), entries.map { it.flags })
        assertEquals(0xFF000000.toInt() or (settings.previousColor and 0xFFFFFF), entries[0].view)
        assertEquals(0xFF000000.toInt() or (settings.nextColor and 0xFFFFFF), entries[2].view)
        assertEquals(128 shl 24, entries[1].view, "Primärframe halb")
        // Gruppenframe: Farbe an der Gruppe, ihr Inhalt wird nur gezeigt.
        val grouped = doc.groupLayers(listOf(LayerId(2)), "G").selectPage(LayerId(1))
        val e = nativeEntries(grouped).associateBy { it.id }
        val group = grouped.layers.first { it.isGroup }.id.value
        assertEquals(64 or 128, e.getValue(group).flags and 192)
        assertEquals(64, e.getValue(2).flags and 192)
        assertEquals(0, e.getValue(2).view)
        // Ausgabe eines Frames: keine Zwiebelhaut, keine Mischung.
        val out = nativeEntries(doc.frameForOutput(LayerId(2)))
        assertTrue(out.all { it.flags and 192 == 0 && it.view == 0 })
    }

    @Test
    fun `Durchpausen geht nur als Anzeige-Kennzeichen an den Kern`() {
        val doc = Document.create(DocumentId.random(), 100, 100, "1").addLayer("2")
        val entries = nativeEntries(doc, traceStrength = 0.6f)
        assertEquals(listOf(256, 0), entries.map { it.flags })
        assertEquals(listOf(102 shl 24, 0), entries.map { it.view })
        assertEquals(listOf(1f, 1f), entries.map { it.opacity }, "die Deckkraft laut Dokument bleibt")
        assertTrue(nativeEntries(doc).all { it.flags == 0 && it.view == 0 })
        // Der Stand gilt ab dem nächsten Abgleich.
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.traceStrength = 0.6f
        engine.setDocument(doc)
        assertEquals(256L, native.structure[2] and 0xFFFFFFFFL)
    }

    @Test
    fun `3D-Modell und Szene gehen im Layout des Kerns an den Kern`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        val mesh = app.atelier.core.document.Mesh3D(
            FloatArray(24) { it.toFloat() }, intArrayOf(0, 1, 2, 2, 1, 0),
            listOf(
                app.atelier.core.document.MeshPart("A", 0, 3, 0.1f, 0.2f),
                app.atelier.core.document.MeshPart("B", 3, 3, 1f, 0.9f),
            ),
        )
        assertTrue(engine.setModel(mesh))
        val (v, i, rm) = native.model!!
        assertEquals(24, v.size)
        assertEquals(6, i.size)
        assertEquals(listOf(0, 3, 3, 3), rm.first.toList())
        assertEquals(listOf(0.1f, 0.2f, 1f, 0.9f), rm.second.toList())
        val settings = app.atelier.core.document.Scene3DSettings(
            lights = listOf(app.atelier.core.document.Light3D(azimuth = 90f, elevation = 0f, color = 0xFF0000, intensity = 2f)),
            exposure = 1.5f,
            showEnvironment = true,
        )
        engine.setScene(Scene3DState(active = true, settings = settings, selectedPart = 1, highlight = 0.5f))
        val f = native.scene!!
        assertEquals(Scene3DState.FLOATS, f.size)
        assertEquals(1f, f[0])
        assertEquals(1f, f[7], "ein Licht")
        assertEquals(1.5f, f[17])
        assertEquals(1f, f[18])
        assertEquals(1f, f[20])
        assertEquals(0.5f, f[21])
        assertEquals(Math.PI.toFloat() / 2, f[22], 1e-5f)
        assertEquals(listOf(1f, 0f, 0f, 2f), listOf(f[24], f[25], f[26], f[27]))
        assertEquals(Pick3D(0.25f, 0.5f, 0), engine.pick3D(10f, 10f))
        assertEquals(1, engine.pick3D(10f, 10f, anyPart = true)!!.part)
        assertEquals(null, engine.pick3D(-1f, 0f))
        assertTrue(engine.setModel(null))
        assertEquals(0, native.model!!.first.size)
    }

    @Test
    fun `Strichmessung, Fertigzeichnen und Bildrate gehen an den Kern`() {
        val native = FakeNative()
        val facade = EngineFacade(native)
        assertEquals(StrokeStats(frames = 12, slowestFrameMs = 21.5, settleMs = 180.0, pending = true), facade.takeStrokeStats())
        assertTrue(facade.finishStrokes())
        facade.setPreviewRate(30)
        assertEquals(listOf("finishStrokes", "previewRate(30)"), native.calls.takeLast(2))
        assertThrows<IllegalArgumentException> { facade.setPreviewRate(-1) }
        facade.close()
        facade.setPreviewRate(60)  // nach dem Schließen ohne Wirkung
        assertTrue("previewRate(60)" !in native.calls)
    }
}
