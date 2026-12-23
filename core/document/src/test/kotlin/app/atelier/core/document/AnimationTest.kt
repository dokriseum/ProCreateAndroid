package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AnimationTest {

    /** Frames 1–4, der letzte aktiv. */
    private fun fourFrames(): Document = Document.create(DocumentId.random(), 400, 300, "Frame 1").setAnimationAssist(true)
        .addPage("Frame 2").addPage("Frame 3").addPage("Frame 4")

    @Test
    fun `Animations- und Seitenassistent schliessen sich aus`() {
        val doc = fourFrames()
        assertTrue(doc.animationAssist)
        val pages = doc.setPageAssist(true)
        assertTrue(pages.pageAssist)
        assertFalse(pages.animationAssist)
        assertFalse(pages.setAnimationAssist(true).pageAssist)
    }

    @Test
    fun `nur aktueller Frame sowie Hinter- und Vordergrund sind sichtbar`() {
        val doc = fourFrames().setBackgroundPage(LayerId(1), true).setForegroundFrame(LayerId(4), true).selectPage(LayerId(2))
        assertFalse(doc.isPageHidden(LayerId(1)))
        assertFalse(doc.isPageHidden(LayerId(2)))
        assertTrue(doc.isPageHidden(LayerId(3)))
        assertFalse(doc.isPageHidden(LayerId(4)))
        assertEquals(listOf(LayerId(2), LayerId(3)), doc.animatedFrames.map { it.id })
        // Ohne Animationsassistent zählt der Vordergrund nicht.
        assertTrue(doc.setPageAssist(true).isPageHidden(LayerId(4)))
    }

    @Test
    fun `Vordergrund nur ganz rechts, und nichts kommt an ihm vorbei`() {
        val doc = fourFrames()
        assertThrows<IllegalArgumentException> { doc.setForegroundFrame(LayerId(3), true) }
        val fg = doc.setForegroundFrame(LayerId(4), true)
        assertEquals(LayerId(4), fg.foregroundFrame?.id)
        assertFalse(fg.canMovePage(LayerId(4), -1))
        assertFalse(fg.canMovePage(LayerId(3), 1))
        assertTrue(fg.canMovePage(LayerId(3), -1))
        // Neuer Frame auf dem Vordergrund entsteht links davon.
        val added = fg.addPage("Neu")
        assertEquals(listOf("Frame 1", "Frame 2", "Frame 3", "Neu", "Frame 4"), added.pages.map { it.name })
        assertEquals(LayerId(4), added.foregroundFrame?.id)
        // Duplizieren des Vordergrunds: die Kopie liegt links, der Vordergrund bleibt ganz rechts.
        val copy = fg.duplicateFrame(LayerId(4)).document
        assertEquals(LayerId(4), copy.pages.last().id)
        assertEquals(LayerId(4), copy.foregroundFrame?.id)
        assertEquals(5, copy.pages.size)
        // Hintergrund und Vordergrund sind nie derselbe Frame.
        val two = Document.create(DocumentId.random(), 10, 10, "a").addPage("b").setForegroundFrame(LayerId(2), true)
        assertFalse(two.canBeBackground(LayerId(2)))
        assertTrue(two.canBeBackground(LayerId(1)))
        // Rutscht er von rechts weg, gilt er nicht mehr.
        assertNull(fg.moveLayer(LayerId(4), LayerId(3), Placement.Below).foregroundFrame)
    }

    @Test
    fun `Bildfolge mit Haltedauer und Ping-Pong`() {
        val doc = fourFrames().setHold(LayerId(2), 2).setBackgroundPage(LayerId(1), true)
        assertEquals(listOf(2L, 2L, 2L, 3L, 4L), doc.frameSequence(PlaybackMode.Loop).map { it.value })
        assertEquals(listOf(2L, 2L, 2L, 3L, 4L), doc.frameSequence(PlaybackMode.Once).map { it.value })
        // Hin und zurück: die Enden nicht doppelt.
        assertEquals(listOf(2L, 2L, 2L, 3L, 4L, 3L), doc.frameSequence(PlaybackMode.PingPong).map { it.value })
        assertEquals(500L, doc.animationDurationMs(10))
        assertEquals(
            listOf(FrameRun(LayerId(2), 3), FrameRun(LayerId(3), 1), FrameRun(LayerId(4), 1), FrameRun(LayerId(3), 1)),
            doc.frameRuns(PlaybackMode.PingPong),
        )
        assertEquals(120, doc.setHold(LayerId(3), 500).pages[2].hold)
        assertThrows<IllegalArgumentException> { doc.setHold(LayerId(99), 1) }
    }

    @Test
    fun `Zwiebelhaut vor und nach dem aktuellen Frame, weiter weg schwaecher`() {
        val settings = AnimationSettings(onionFrames = 2, onionOpacity = 0.8f)
        val doc = fourFrames().setAnimationSettings(settings).selectPage(LayerId(2))
        val skins = doc.onionSkins()
        assertEquals(setOf(LayerId(1), LayerId(3), LayerId(4)), skins.keys)
        assertEquals(OnionSkin(settings.previousColor, 0.8f), skins[LayerId(1)])
        assertEquals(OnionSkin(settings.nextColor, 0.8f), skins[LayerId(3)])
        assertEquals(OnionSkin(settings.nextColor, 0.4f), skins[LayerId(4)])
        // Gruppenframe: ihr Inhalt gehört zur Zwiebelhaut.
        val grouped = doc.groupLayers(listOf(LayerId(3)), "Gruppe")
        val group = grouped.pages[2].id
        assertEquals(settings.nextColor, grouped.onionSkinOf(LayerId(3))?.color)
        assertEquals(grouped.onionSkinOf(group), grouped.onionSkinOf(LayerId(3)))
        // Aus: keine; ohne Animationsassistent: keine; für die Ausgabe: keine.
        assertTrue(doc.setAnimationSettings(settings.copy(onionFrames = 0)).onionSkins().isEmpty())
        assertTrue(doc.setAnimationAssist(false).onionSkins().isEmpty())
        val out = doc.frameForOutput(LayerId(3))
        assertTrue(out.onionSkins().isEmpty())
        assertEquals(LayerId(3), out.currentPage.id)
        assertTrue(out.isPageHidden(LayerId(2)))
    }

    @Test
    fun `Einstellungen pruefen ihre Grenzen`() {
        assertThrows<IllegalArgumentException> { AnimationSettings(fps = 0) }
        assertThrows<IllegalArgumentException> { AnimationSettings(fps = 61) }
        assertThrows<IllegalArgumentException> { AnimationSettings(onionFrames = 13) }
        assertThrows<IllegalArgumentException> { AnimationSettings(onionOpacity = 1.5f) }
        assertThrows<IllegalArgumentException> { Layer(LayerId(1), "x", hold = 121) }
    }

    @Test
    fun `Zwiebelhaut aus und wieder an behaelt die Einstellungen`() {
        val s = AnimationSettings(onionFrames = 5, onionOpacity = 0.3f)
        val off = s.withOnionSkin(false)
        assertFalse(off.showsOnionSkin)
        assertEquals(s, off.withOnionSkin(true, frames = 5))
        assertEquals(s, s.withOnionSkin(true), "schon an: unverändert")
        // Steht nur die Deckkraft auf null, bringt Einschalten eine sichtbare zurück.
        val hidden = s.copy(onionOpacity = 0f)
        assertFalse(hidden.showsOnionSkin)
        assertEquals(5, hidden.withOnionSkin(true).onionFrames)
        assertTrue(hidden.withOnionSkin(true).showsOnionSkin)
    }
}
