package app.atelier.timelapse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class YuvConverterTest {

    @Test
    fun bt601MitEingeschraenktemBereich() {
        assertEquals(16, YuvConverter.luma(0xFF000000.toInt()))
        assertEquals(235, YuvConverter.luma(0xFFFFFFFF.toInt()))
        assertEquals(128, YuvConverter.chromaU(128, 128, 128))
        assertEquals(128, YuvConverter.chromaV(128, 128, 128))
        // Rot: V hoch, U niedrig; Blau umgekehrt.
        assertEquals(240, YuvConverter.chromaV(255, 0, 0))
        assertEquals(240, YuvConverter.chromaU(0, 0, 255))
        assertEquals("0:00", clock(0))
        assertEquals("1:05", clock(65_400))
    }

    @Test
    fun bitrateWaechstMitDerFlaecheInGrenzen() {
        assertEquals(1_000_000, SegmentWriter.bitrate(128, 96))
        assertEquals(1920 * 1080 * 4, SegmentWriter.bitrate(1920, 1080))
        assertEquals(3840 * 2160 * 4, SegmentWriter.bitrate(3840, 2160))
        assertEquals(40_000_000, SegmentWriter.bitrate(8000, 8000))
    }
}
