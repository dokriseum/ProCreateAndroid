package app.atelier.widget

import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import app.atelier.gallery.nextFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Startbildschirm-Widget und Hover-Vorschau (Spec 01 Ergänzungen). */
class RecentArtworkTest {

    private fun info(name: String, modified: Long, created: Long = 0) =
        CanvasInfo(DocumentId.random(), name, modified, 100, 100, created)

    @Test
    fun `zuletzt bearbeitetes Werk`() {
        assertNull(RecentArtwork.pick(emptyList()))
        val list = listOf(info("alt", 10), info("neu", 30), info("mitte", 20))
        assertEquals("neu", RecentArtwork.pick(list)?.name)
        // Gleiche Zeit: das zuletzt angelegte.
        assertEquals("b", RecentArtwork.pick(listOf(info("a", 5, created = 1), info("b", 5, created = 2)))?.name)
    }

    @Test
    fun `Vorschaubild verkleinert dekodieren`() {
        assertEquals(1, RecentArtwork.sampleSize(512, 512, 512))
        assertEquals(1, RecentArtwork.sampleSize(800, 300, 512))
        assertEquals(2, RecentArtwork.sampleSize(1024, 768, 512))
        assertEquals(4, RecentArtwork.sampleSize(300, 2048, 512))
        assertEquals(1, RecentArtwork.sampleSize(0, 0, 512))
    }

    @Test
    fun `Hover-Vorschau laeuft in Schleife`() {
        assertEquals(1, nextFrame(0, 3))
        assertEquals(0, nextFrame(2, 3))
        assertEquals(0, nextFrame(0, 0))
    }
}
