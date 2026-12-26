package app.atelier.timelapse

import org.junit.Assert.assertThrows
import app.atelier.core.io.WorkStep
import kotlin.coroutines.cancellation.CancellationException
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.io.timelapse.TimelapseMeta
import app.atelier.core.io.timelapse.TimelapseSegment
import app.atelier.core.io.timelapse.TimelapseStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Zeitraffer-Video (Spec 08 §7): Stücke schreiben, aneinanderhängen und auf 30 Sekunden kürzen. */
@RunWith(AndroidJUnit4::class)
class TimelapseVideoTest {

    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "timelapse-test").apply {
        deleteRecursively()
        mkdirs()
    }
    private val store = TimelapseStore(dir)

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun solid(color: Int, w: Int = 120, h: Int = 80) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** Stück mit [count] Bildern; Bild i ist rot bei geradem, blau bei ungeradem [colorOf]. */
    private fun segment(name: String, count: Int, colorOf: (Int) -> Int = { Color.RED }): TimelapseSegment {
        val writer = SegmentWriter(File(dir, name), 128, 96)
        repeat(count) { i ->
            val b = solid(colorOf(i))
            writer.write(b)
            b.recycle()
        }
        writer.finish()
        return TimelapseSegment(name, count)
    }

    private fun frameCount(file: File): Int = MediaMetadataRetriever().run {
        setDataSource(file.path)
        val n = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
        release()
        n
    }

    private fun near(a: Int, b: Int) = abs(a - b) < 40

    @Test
    fun stueckEnthaeltAlleBilderInDerRichtigenFarbeUndGroesse() {
        val s = segment("a.mp4", 12) { if (it < 6) Color.RED else Color.BLUE }
        val file = File(dir, s.file)
        assertEquals(12, frameCount(file))
        val r = MediaMetadataRetriever().apply { setDataSource(file.path) }
        assertEquals("128", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
        val first = r.getFrameAtIndex(0)!!.getPixel(64, 48)
        val last = r.getFrameAtIndex(11)!!.getPixel(64, 48)
        r.release()
        assertTrue("rot: ${Integer.toHexString(first)}", near(Color.red(first), 255) && near(Color.blue(first), 0))
        assertTrue("blau: ${Integer.toHexString(last)}", near(Color.blue(last), 255) && near(Color.red(last), 0))
    }

    @Test
    fun stueckeWerdenOhneNeukodierenAneinandergehaengt() {
        val meta = TimelapseMeta(width = 128, height = 96, segments = listOf(segment("a.mp4", 10), segment("b.mp4", 7) { Color.BLUE }))
        val out = File(dir, "full.mp4")
        assertTrue(TimelapseExporter.merge(store, meta, out))
        assertEquals(17, frameCount(out))
        val r = MediaMetadataRetriever().apply { setDataSource(out.path) }
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val tail = r.getFrameAtIndex(16)!!.getPixel(64, 48)
        r.release()
        assertTrue("Dauer etwa 17/30 s: $duration", duration in 500L..640L)
        assertTrue(near(Color.blue(tail), 255))
    }

    @Test
    fun kuerzungAufDreissigSekunden() {
        val meta = TimelapseMeta(width = 128, height = 96, segments = listOf(segment("a.mp4", 450), segment("b.mp4", 451) { Color.BLUE }))
        val out = File(dir, "short.mp4")
        var last = 0f
        assertTrue(TimelapseExporter.short(store, meta, out) { last = it })
        assertEquals(1f, last, 1e-4f)
        assertEquals(TimelapseStore.SHORT_FRAMES, frameCount(out))
        // Wenige Bilder: nichts zu kürzen.
        val small = TimelapseMeta(width = 128, height = 96, segments = listOf(segment("c.mp4", 5)))
        assertTrue(TimelapseExporter.short(store, small, File(dir, "small.mp4")))
        assertEquals(5, frameCount(File(dir, "small.mp4")))
    }

    @Test
    fun abbrechenHinterlaesstKeineDatei() {
        val meta = TimelapseMeta(width = 128, height = 96, segments = listOf(segment("a.mp4", 600), segment("b.mp4", 450)))
        val stop = WorkStep { if (it > 0f) throw CancellationException("Test") }
        val out = File(dir, "abbruch.mp4")
        assertThrows(CancellationException::class.java) { TimelapseExporter.merge(store, meta, out, stop) }
        assertTrue(!out.exists())
        assertThrows(CancellationException::class.java) { TimelapseExporter.short(store, meta, out, stop) }
        assertTrue(!out.exists())
    }

    @Test
    fun bilderAndererGroesseWerdenEingepasst() {
        val writer = SegmentWriter(File(dir, "fit.mp4"), 128, 96)
        writer.write(solid(Color.GREEN, 40, 80))  // hochkant in quer: schwarze Ränder links und rechts
        writer.finish()
        val r = MediaMetadataRetriever().apply { setDataSource(File(dir, "fit.mp4").path) }
        val frame = r.getFrameAtIndex(0)!!
        r.release()
        assertTrue(near(Color.green(frame.getPixel(64, 48)), 255))
        assertTrue(Color.green(frame.getPixel(4, 48)) < 40)
    }
}
