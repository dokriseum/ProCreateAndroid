package app.atelier.engine

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.AdjustmentParams
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.input.InputPhase
import app.atelier.core.input.InputSampleBatch
import app.atelier.core.input.ToolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prüft die echte JNI-Brücke mit libatelier_engine.so auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class EngineFacadeDeviceTest {

    @Test
    fun versionKommtAusDemNativeKern() {
        assertEquals(3, EngineFacade.engineVersion().split('.').size)
    }

    @Test
    fun lebenszyklusMitEchterOberflaeche() {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(640, 480) }
        val surface = Surface(texture)
        val engine = EngineFacade()
        try {
            assertTrue(engine.attachSurface(surface))
            assertTrue(engine.resize(1280, 800))
            assertFalse(engine.resize(0, 800))
            engine.detachSurface()
            assertFalse(engine.resize(1280, 800))
        } finally {
            engine.close()
            surface.release()
            texture.release()
        }
        assertTrue(engine.isClosed)
    }

    @Test
    fun eingabeGehtDurchDieEchteJniBruecke() {
        val batch = InputSampleBatch(16)
        repeat(16) { batch.add(it.toLong(), it.toFloat(), 1f, 0.5f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Move, 0) }
        EngineFacade().use { engine ->
            assertEquals(16, engine.pushInput(batch))
            batch.clear()
            assertEquals(0, engine.pushInput(batch))
        }
    }

    @Test
    fun latenzwerteKommenDurchDieEchteJniBruecke() {
        EngineFacade().use { engine ->
            val stats = engine.latencyStats()
            assertEquals(0, stats.toSwap.count)  // ohne Oberfläche wurde noch kein Frame gezeichnet
            assertEquals(0L, stats.droppedSamples)
            assertFalse(stats.frontBuffer)
        }
    }

    @Test
    fun ebenenstapelGehtDurchDieEchteJniBruecke() {
        val document = Document.create(DocumentId.random(), 2048, 2048, "Ebene 1")
            .addLayer("Ebene 2")
            .setOpacity(LayerId(2), 0.3f)
            .setBackgroundColor(0xFF204060.toInt())
            .setBackgroundVisible(false)
        EngineFacade().use { engine ->
            engine.setDocument(document)  // würde bei abgelehntem Stapel werfen
            engine.setDocument(document.selectLayer(LayerId(1)))
        }
    }

    @Test
    fun aufzeichnungKommtAlsJsonDurchDieEchteJniBruecke() {
        val batch = InputSampleBatch(3)
        batch.add(1_000L, 100f, 100f, 0.5f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Down, 0)
        batch.add(5_000L, 140f, 110f, 0.6f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Move, 0)
        batch.add(9_000L, 180f, 120f, 0.7f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Up, 0)
        EngineFacade().use { engine ->
            assertEquals("", engine.stopRecording())  // ohne laufende Aufzeichnung
            engine.defineBrushImage(3, BrushImage(2, 1, byteArrayOf(0, -1)))
            engine.startRecording()
            engine.setBrush(30f, 1f, 0xFF336699.toInt(), BrushStyle(renderMode = RenderMode.LightGlaze))
            assertEquals(3, engine.pushInput(batch))
            val json = engine.stopRecording()
            assertTrue(json.contains("\"format\":\"atelier-stroke-recording\""))
            assertTrue(json.contains("\"type\":\"image\""))
            assertTrue(json.contains("\"gray\":\"AP8=\""))  // Base64 von 0x00 0xFF
            assertTrue(json.contains("\"maxDiameter\":30"))
            assertTrue(json.contains("[9000,180,120,0.699999988,0,0,0,2,2,0]"))
        }
    }

    @Test
    fun pipetteLiestDenWeissenHintergrund() {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(640, 480) }
        val surface = Surface(texture)
        val engine = EngineFacade()
        try {
            assertTrue(engine.attachSurface(surface))
            assertTrue(engine.resize(640, 480))
            val serial = engine.requestColorSample(320f, 240f)
            var sample: ColorSample? = null
            // Großzügig: die erste Antwort kommt nach dem ersten Frame, samt Geräteerzeugung (Vulkan-Swapchain).
            val deadline = System.currentTimeMillis() + 10_000
            while (sample == null && System.currentTimeMillis() < deadline) {
                sample = engine.takeColorSample()
                if (sample == null) Thread.sleep(10)
            }
            assertTrue("Antwort der Pipette", sample != null)
            assertEquals(serial, sample!!.serial)
            assertTrue(sample.usable)
            assertEquals(0xFFFFFFFF.toInt(), sample.argb)
            engine.requestColorSample(1f, 1f)
            var outside: ColorSample? = null
            while (outside == null && System.currentTimeMillis() < deadline + 3000) {
                outside = engine.takeColorSample()
                if (outside == null) Thread.sleep(10)
            }
            assertFalse(outside!!.inside)
        } finally {
            engine.close()
            surface.release()
            texture.release()
        }
    }

    @Test
    fun tilesGehenUeberDieJniBrueckeHinUndZurueck() {
        val batch = InputSampleBatch(3)
        batch.add(1_000_000L, 300f, 200f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Down, 0)
        batch.add(9_000_000L, 340f, 240f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Move, 0)
        batch.add(17_000_000L, 380f, 280f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Up, 0)
        fun withSurface(block: (EngineFacade) -> Unit) {
            val texture = SurfaceTexture(false).apply { setDefaultBufferSize(640, 480) }
            val surface = Surface(texture)
            val engine = EngineFacade()
            try {
                assertTrue(engine.attachSurface(surface))
                assertTrue(engine.resize(640, 480))
                block(engine)
            } finally {
                engine.close()
                surface.release()
                texture.release()
            }
        }
        var saved: List<app.atelier.core.document.TileBlob> = emptyList()
        withSurface { engine ->
            engine.setBrush(40f, 1f, 0xFF336699.toInt())
            assertEquals(3, engine.pushInput(batch))
            saved = engine.exportTiles()!!
            assertTrue("gemalte Tiles", saved.isNotEmpty() && saved.none { it.empty })
            assertEquals("danach nichts mehr geändert", 0, engine.exportTiles()!!.size)
        }
        withSurface { engine ->
            engine.importTiles(saved)
            val again = engine.exportTiles(listOf(app.atelier.core.document.LayerId(1)))!!
            assertEquals(saved.toSet(), again.toSet())
        }
    }

    /** Jede Anpassung muss die Brücke passieren und im Kern wirken, auch neu hinzugekommene. */
    @Test
    fun alleAnpassungenWirkenDurchDieEchteJniBruecke() {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(640, 480) }
        val surface = Surface(texture)
        val engine = EngineFacade()
        val layer = LayerId(1)
        val values = mapOf(
            AdjustmentKind.HueSaturationBrightness to floatArrayOf(90f, 0f, 0f),
            AdjustmentKind.ColorBalance to FloatArray(9) { if (it % 3 == 0) 1f else 0f },
            AdjustmentKind.Curves to FloatArray(0),
            AdjustmentKind.GradientMap to floatArrayOf(1f),
            AdjustmentKind.GaussianBlur to floatArrayOf(20f),
            AdjustmentKind.MotionBlur to floatArrayOf(40f, 0f),
            AdjustmentKind.Sharpen to floatArrayOf(1f),
            AdjustmentKind.Noise to floatArrayOf(1f, 8f, 3f, 0.5f, 0f, 0f, 1f),
            AdjustmentKind.PerspectiveBlur to floatArrayOf(1f, 0f, 0f, 0f, 0f),
            AdjustmentKind.Bloom to floatArrayOf(0f, 20f, 1f, 1f),
            AdjustmentKind.Glitch to floatArrayOf(3f, 1f, 8f, 1f, 1f),
            AdjustmentKind.Halftone to floatArrayOf(1f, 12f),
            AdjustmentKind.ChromaticAberration to floatArrayOf(1f, 10f, 0f, 0f, 0f, 0f, 0f),
            AdjustmentKind.Clone to floatArrayOf(30f, 0f),
            AdjustmentKind.Posterize to floatArrayOf(2f),
            AdjustmentKind.BlackWhite to floatArrayOf(1f, 0.3f, 0.89f, 0.59f, 0.7f, 0.11f, 0.41f),
            AdjustmentKind.Temperature to floatArrayOf(1f, 0f),
            AdjustmentKind.Vibrance to floatArrayOf(-1f, 0f),
            AdjustmentKind.Outline to floatArrayOf(6f, 1f, 0f, 0f, 0f),
            AdjustmentKind.LineArt to floatArrayOf(1f, 0f, 1f, 1f, 0f, 0f),
            AdjustmentKind.Pixelate to floatArrayOf(24f),
        )
        assertEquals("Verflüssigen wirkt erst beim Malen", AdjustmentKind.entries - AdjustmentKind.Liquify, values.keys.toList())
        try {
            assertTrue(engine.attachSurface(surface))
            assertTrue(engine.resize(640, 480))
            engine.setBrush(200f, 1f, 0xFF336699.toInt(), BrushStyle(hardness = 0.5f))
            val batch = InputSampleBatch(3)
            batch.add(1_000_000L, 300f, 200f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Down, 0)
            batch.add(9_000_000L, 340f, 240f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Move, 0)
            batch.add(17_000_000L, 380f, 280f, 1f, 0f, 0f, 0, ToolType.Stylus, InputPhase.Up, 0)
            assertEquals(3, engine.pushInput(batch))
            val before = engine.readLayer(layer)!!.rgba
            assertTrue("gemalt", before.any { it.toInt() != 0 })
            for ((kind, v) in values) {
                val lut = when (kind) {
                    AdjustmentKind.Curves -> FloatArray(4 * 256) { if (it < 256) 1f - it / 255f else (it % 256) / 255f }
                    AdjustmentKind.GradientMap -> FloatArray(3 * 256) { if (it % 3 == 0) 1f else 0f }
                    else -> null
                }
                engine.adjustBegin(layer, pen = false)
                engine.adjustSet(AdjustmentParams(kind, v, lut))
                assertFalse("$kind wirkt", before.contentEquals(engine.readLayer(layer)!!.rgba))
                engine.adjustCancel()
                assertTrue("$kind verworfen", before.contentEquals(engine.readLayer(layer)!!.rgba))
            }
        } finally {
            engine.close()
            surface.release()
            texture.release()
        }
    }
}
