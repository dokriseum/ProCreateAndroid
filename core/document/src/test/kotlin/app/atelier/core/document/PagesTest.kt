package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PagesTest {

    private fun threePages(): Document =
        Document.create(DocumentId.random(), 800, 600, "Seite 1").setPageAssist(true).addPage("Seite 2").addPage("Seite 3")

    @Test
    fun `Seiten sind die obersten Knoten von links nach rechts`() {
        val doc = threePages()
        assertEquals(listOf("Seite 1", "Seite 2", "Seite 3"), doc.pages.map { it.name })
        assertEquals("Seite 3", doc.currentPage.name)
        assertEquals(2, doc.currentPageIndex)
        // Eine Gruppe ist eine Seite; ihr Inhalt gehört dazu.
        val grouped = doc.groupLayers(listOf(LayerId(2)), "Gruppe")
        assertEquals(listOf("Seite 1", "Gruppe", "Seite 3"), grouped.pages.map { it.name })
        assertEquals("Gruppe", grouped.pageOf(LayerId(2))!!.name)
    }

    @Test
    fun `neue Seite rechts neben der aktuellen und Blaettern`() {
        val doc = threePages().selectPage(LayerId(1)).addPage("Neu")
        assertEquals(listOf("Seite 1", "Neu", "Seite 2", "Seite 3"), doc.pages.map { it.name })
        assertEquals("Neu", doc.currentPage.name)

        val next = doc.nextPage("x")
        assertEquals("Seite 2", next.currentPage.name)
        // Auf der letzten Seite legt „Nächste Seite" eine neue an.
        val last = next.nextPage("x").nextPage("Seite 5")
        assertEquals("Seite 5", last.currentPage.name)
        assertEquals(5, last.pages.size)

        assertEquals("Seite 1", doc.previousPage()!!.currentPage.name)
        assertNull(doc.selectPage(LayerId(1)).previousPage())
    }

    @Test
    fun `nur aktuelle Seite und Hintergrund sind zu sehen`() {
        val doc = threePages().selectPage(LayerId(2))
        assertFalse(doc.isPageHidden(LayerId(2)))
        assertTrue(doc.isPageHidden(LayerId(1)))
        assertTrue(doc.isPageHidden(LayerId(3)))
        val withBackground = doc.setBackgroundPage(LayerId(1), true)
        assertFalse(withBackground.isPageHidden(LayerId(1)))
        assertTrue(withBackground.isPageHidden(LayerId(3)))
        // Ohne Seitenassistent ist nichts ausgeblendet.
        assertFalse(withBackground.setPageAssist(false).isPageHidden(LayerId(3)))
    }

    @Test
    fun `Hintergrund nur ganz links und bleibt dort`() {
        val doc = threePages()
        assertThrows<IllegalArgumentException> { doc.setBackgroundPage(LayerId(2), true) }
        assertFalse(Document.create(DocumentId.random(), 10, 10, "a").canBeBackground(LayerId(1)))

        val bg = doc.setBackgroundPage(LayerId(1), true)
        assertEquals(LayerId(1), bg.backgroundPage!!.id)
        assertFalse(bg.canMovePage(LayerId(1), 1))
        assertFalse(bg.canMovePage(LayerId(2), -1))
        assertSame(bg, bg.movePage(LayerId(2), -1))

        val moved = bg.movePage(LayerId(2), 1)
        assertEquals(listOf("Seite 1", "Seite 3", "Seite 2"), moved.pages.map { it.name })
        // Liegt die Seite nicht mehr ganz links (z. B. im Ebenen-Panel verschoben), gilt sie nicht mehr als Hintergrund.
        val shifted = bg.moveLayer(LayerId(1), LayerId(3), Placement.Above)
        assertNull(shifted.backgroundPage)
        assertNull(bg.setBackgroundPage(LayerId(1), false).backgroundPage)
    }

    @Test
    fun `Verschieben ohne Hintergrund in beide Richtungen`() {
        val doc = threePages()
        val left = doc.movePage(LayerId(3), -1)
        assertEquals(listOf("Seite 1", "Seite 3", "Seite 2"), left.pages.map { it.name })
        assertEquals(listOf("Seite 3", "Seite 1", "Seite 2"), left.movePage(LayerId(3), -1).pages.map { it.name })
        assertFalse(doc.canMovePage(LayerId(3), 1))
        assertFalse(doc.canMovePage(LayerId(1), -1))
    }
}
