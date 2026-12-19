package app.atelier.pages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.addPage
import app.atelier.core.document.backgroundPage
import app.atelier.core.document.currentPage
import app.atelier.core.document.movePage
import app.atelier.core.document.pages
import app.atelier.core.document.selectPage
import app.atelier.core.document.setBackgroundPage
import app.atelier.core.document.setPageAssist
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Zeitleiste des Seitenassistenten (Spec 08 §11). */
@RunWith(AndroidJUnit4::class)
class PageAssistBarTest {

    @get:Rule
    val compose = createComposeRule()

    private var doc by mutableStateOf(
        Document.create(DocumentId.random(), 800, 600, "Seite 1").setPageAssist(true).addPage("Seite 2").addPage("Seite 3"),
    )

    private val actions = object : PageActions {
        override fun select(id: LayerId) { doc = doc.selectPage(id) }
        override fun add() { doc = doc.addPage("Seite ${doc.nextLayerNumber}") }
        override fun duplicate(id: LayerId) { doc = doc.duplicateLayer(id).document }
        override fun delete(id: LayerId) { doc = doc.deleteLayer(id) }
        override fun move(id: LayerId, step: Int) { doc = doc.movePage(id, step) }
        override fun setBackground(id: LayerId, on: Boolean) { doc = doc.setBackgroundPage(id, on) }
    }

    private fun show() = compose.setContent {
        PageAssistBar(document = doc, thumbnails = { null }, actions = actions, canDelete = { doc.canDelete(it) })
    }

    @Test
    fun tippenWaehltUndPlusLegtRechtsDaneben() {
        show()
        compose.onNodeWithTag("page-3").assertIsSelected()
        compose.onNodeWithTag("page-1").performClick()
        compose.onNodeWithTag("page-1").assertIsSelected()
        compose.onNodeWithTag("page-3").assertIsNotSelected()
        compose.onNodeWithTag("page-add").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1L, 4L, 2L, 3L), doc.pages.map { it.id.value })
        assertEquals(LayerId(4), doc.currentPage.id)
    }

    @Test
    fun seitenoptionenVerschiebenUndHintergrund() {
        show()
        compose.onNodeWithTag("page-3").performClick()  // aktuelle Seite erneut: Optionen
        compose.onNodeWithTag("page-right").assertIsNotEnabled()
        compose.onNodeWithTag("page-background").assertIsNotEnabled()  // nur ganz links
        compose.onNodeWithTag("page-left").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1L, 3L, 2L), doc.pages.map { it.id.value })
        compose.onNodeWithTag("page-1").performClick()
        compose.onNodeWithTag("page-1").performClick()
        compose.onNodeWithTag("page-background").performClick()
        compose.waitForIdle()
        assertEquals(LayerId(1), doc.backgroundPage?.id)
        compose.onNodeWithTag("page-2").performClick()
        compose.onNodeWithTag("page-2").performClick()
        compose.onNodeWithTag("page-duplicate").performClick()
        compose.waitForIdle()
        assertEquals(4, doc.pages.size)
        compose.onNodeWithTag("page-2").performClick()
        compose.onNodeWithTag("page-2").performClick()
        compose.onNodeWithTag("page-delete").performClick()
        compose.waitForIdle()
        assertEquals(3, doc.pages.size)
    }
}
