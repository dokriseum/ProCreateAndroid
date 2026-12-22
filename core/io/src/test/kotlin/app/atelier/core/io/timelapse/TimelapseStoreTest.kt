package app.atelier.core.io.timelapse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TimelapseStoreTest {

    @TempDir
    lateinit var root: File

    @Test
    fun videogroesseInDenRahmenEingepasstUndDurch16Teilbar() {
        // 3:2 in 1920×1080: die Höhe begrenzt → 1620×1080, auf Vielfache von 16 abgerundet.
        assertEquals(1616 to 1072, TimelapseStore.videoSize(3600, 2400, TimelapseQuality.P1080))
        // A4 hochkant passt in 1080×1920.
        val (pw, ph) = TimelapseStore.videoSize(2480, 3508, TimelapseQuality.P1080)
        assertTrue(pw <= 1080 && ph <= 1920 && pw % 16 == 0 && ph % 16 == 0)
        assertEquals(3840 to 2160, TimelapseStore.videoSize(7680, 4320, TimelapseQuality.K4))
        // Kleine Leinwände werden auf den Rahmen vergrößert.
        assertEquals(1072 to 1072, TimelapseStore.videoSize(100, 100, TimelapseQuality.P1080))
    }

    @Test
    fun stueckeNurLesenOhneAufraeumen() {
        val store = TimelapseStore(File(root, "tl"))
        assertTrue(store.segmentFiles().isEmpty(), "ohne meta.json nichts")
        val meta = TimelapseMeta(width = 16, height = 16, segments = listOf(
            TimelapseSegment("segment_0001.mp4", 300), TimelapseSegment("segment_0002.mp4", 12), TimelapseSegment("segment_0003.mp4", 5),
        ))
        store.save(meta)
        File(store.dir, "segment_0001.mp4").writeBytes(ByteArray(8))
        File(store.dir, "segment_0002.mp4").writeBytes(ByteArray(8))
        // Läuft gerade in einem anderen Fenster: noch nicht in meta.json, darf nicht verschwinden.
        File(store.dir, "segment_0004.mp4").writeBytes(ByteArray(8))
        assertEquals(listOf("segment_0001.mp4", "segment_0002.mp4"), store.segmentFiles().map { it.name })
        assertTrue(File(store.dir, "segment_0004.mp4").isFile)
    }

    @Test
    fun kuerzungWaehltGleichmaessigMitErstemUndLetztem() {
        assertEquals((0 until 10).toList(), TimelapseStore.sampleIndices(10))
        val picked = TimelapseStore.sampleIndices(9000)
        assertEquals(900, picked.size)
        assertEquals(0, picked.first())
        assertEquals(8999, picked.last())
        assertTrue(picked.zipWithNext().all { (a, b) -> b - a in 9..11 })
    }

    @Test
    fun bildImStueckFinden() {
        val segments = listOf(TimelapseSegment("a", 300), TimelapseSegment("b", 120))
        assertEquals(0 to 0, TimelapseStore.locate(segments, 0))
        assertEquals(0 to 299, TimelapseStore.locate(segments, 299))
        assertEquals(1 to 0, TimelapseStore.locate(segments, 300))
        assertEquals(1 to 119, TimelapseStore.locate(segments, 419))
        assertThrows<IndexOutOfBoundsException> { TimelapseStore.locate(segments, 420) }
    }

    @Test
    fun beschreibungUeberstehtNeustartUndUnfertigesFliegtRaus() {
        val store = TimelapseStore(File(root, "timelapse"))
        var meta = store.load()
        assertTrue(meta.enabled)
        assertEquals(0, meta.frames)
        val first = store.nextSegmentFile(meta).apply { writeBytes(byteArrayOf(1)) }
        meta = meta.copy(width = 1616, height = 1072, segments = listOf(TimelapseSegment(first.name, 300)))
        store.save(meta)
        val second = store.nextSegmentFile(meta)
        assertEquals("segment_0002.mp4", second.name)
        second.writeBytes(byteArrayOf(2))  // nie fertig geworden (nicht in meta.json)

        val loaded = store.load()
        assertEquals(meta, loaded)
        assertEquals(300, loaded.frames)
        assertFalse(second.exists())

        val cleared = store.clear(loaded.copy(quality = TimelapseQuality.K4))
        assertEquals(0, cleared.frames)
        assertEquals(TimelapseQuality.K4, store.load().quality)
        assertFalse(first.exists())
    }
}
