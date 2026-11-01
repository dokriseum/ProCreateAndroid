package app.atelier.layers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.canvas.CanvasController
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.LayerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Gesten des Ebenen-Panels (Spec 04 §1) mit synthetischen Touch-Events auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class LayerPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private class RecordingRenderer : DocumentRenderer {
        val calls = mutableListOf<String>()
        override fun setDocument(document: Document) {}
        override fun copyLayerPixels(from: LayerId, to: LayerId) {
            calls += "copy($from>$to)"
        }
        override fun mergeLayerPixels(sources: List<LayerId>, target: LayerId, record: Long) {
            calls += "merge(${sources.joinToString(",")}>$target)"
        }
        override fun clearLayerPixels(id: LayerId, record: Long) {
            calls += "clear($id)"
        }
        override fun swapPixels(record: Long) {
            calls += "swap"
        }
        override fun retainHistory(layers: Set<LayerId>, records: Set<Long>) {}
    }

    private val renderer = RecordingRenderer()
    private lateinit var controller: CanvasController
    private val document get() = controller.document
    private fun ids() = document.layers.map { it.id.value }

    /** Drei Ebenen (1 unten, 3 oben und aktiv). */
    @Before
    fun setUp() {
        var doc by mutableStateOf(Document.create(DocumentId.random(), 2048, 2048, "Ebene 1"))
        controller = CanvasController(doc, renderer, { "Ebene $it" }, onChange = { doc = it })
        controller.addLayer()
        controller.addLayer()
        doc = controller.document
        compose.setContent { LayerPanel(document = doc, thumbnails = emptyMap(), actions = controller) }
    }

    private fun row(id: Long) = compose.onNodeWithTag("layer-row-$id")

    @Test
    fun tippenAktiviertDieEbene() {
        row(1).performClick()
        assertEquals(LayerId(1), document.activeLayerId)
    }

    @Test
    fun tippenAufDieAktiveOeffnetDasOptionsmenueZumUmbenennen() {
        row(3).performClick()
        compose.onNodeWithTag("layer-option-rename").performClick()
        compose.onNodeWithTag("layer-rename-field").performTextReplacement("Tusche")
        compose.onNodeWithTag("layer-rename-confirm").performClick()
        assertEquals("Tusche", document.activeLayer.name)
    }

    @Test
    fun optionsmenueFuehrtNachUntenZusammen() {
        row(3).performClick()
        compose.onNodeWithTag("layer-option-merge-down").performClick()
        assertEquals(listOf(1L, 2L), ids())
        assertEquals(listOf("merge(2,3>2)"), renderer.calls)
    }

    @Test
    fun wischenNachLinksZeigtAktionenZumLoeschen() {
        row(2).performTouchInput { swipeLeft() }
        compose.onNodeWithTag("layer-action-delete-2").performClick()
        assertEquals(listOf(1L, 3L), ids())
    }

    @Test
    fun wischenNachLinksDupliziertUndSperrt() {
        row(1).performTouchInput { swipeLeft() }
        compose.onNodeWithTag("layer-action-duplicate-1").performClick()
        assertEquals(listOf(1L, 4L, 2L, 3L), ids())
        assertEquals(listOf("copy(1>4)"), renderer.calls)

        row(2).performTouchInput { swipeLeft() }
        compose.onNodeWithTag("layer-action-lock-2").performClick()
        assertTrue(document.layer(LayerId(2))!!.locked)
        row(2).performTouchInput { swipeLeft() }
        compose.onNodeWithTag("layer-action-delete-2").assertIsNotEnabled()  // gesperrt
    }

    @Test
    fun wischenNachRechtsWaehltAusUndFuehrtMitDerAktivenZusammen() {
        row(1).performTouchInput { swipeRight() }
        compose.onNodeWithTag("layer-selection-merge").performClick()
        assertEquals(listOf(1L), ids())  // 1 bis 3 inklusive der Ebene dazwischen
        assertEquals(listOf("merge(1,2,3>1)"), renderer.calls)
    }

    @Test
    fun langesDrueckenUndZiehenSortiertUm() {
        // Oberste Zeile (Ebene 3) zwei Zeilen nach unten: wird die unterste.
        row(3).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, height * 2f))
            up()
        }
        assertEquals(listOf(3L, 1L, 2L), ids())
    }

    @Test
    fun pinchUeberZeilenFuehrtSieZusammen() {
        compose.onNodeWithTag("layer-rows").performTouchInput {
            // Erste Zeile (Ebene 3) und letzte Zeile (Ebene 1) zusammenschieben.
            val rowHeight = height / 3f
            pinch(
                start0 = Offset(centerX, rowHeight * 0.5f),
                end0 = Offset(centerX, height * 0.45f),
                start1 = Offset(centerX, rowHeight * 2.5f),
                end1 = Offset(centerX, height * 0.55f),
            )
        }
        assertEquals(listOf(1L), ids())
        assertEquals(listOf("merge(1,2,3>1)"), renderer.calls)
    }

    @Test
    fun fuellmethodenKuerzelOeffnetFuellmethodeUndDeckkraft() {
        compose.onNodeWithTag("layer-mode-2").performClick()
        compose.onNodeWithTag("layer-blend-Multiply").performClick()
        assertEquals(BlendMode.Multiply, document.layer(LayerId(2))!!.blendMode)
    }

    @Test
    fun sichtbarkeitUndHintergrund() {
        compose.onNodeWithTag("layer-visible-1").performClick()
        assertFalse(document.layer(LayerId(1))!!.visible)
        compose.onNodeWithTag("layer-background-visible").performClick()
        assertFalse(document.background.visible)
    }

    @Test
    fun plusLegtEbeneUeberDerAktivenAn() {
        row(1).performClick()
        compose.onNodeWithTag("layer-add").performClick()
        assertEquals(listOf(1L, 4L, 2L, 3L), ids())
        assertEquals(LayerId(4), document.activeLayerId)
    }

    @Test
    fun langesDrueckenOhneBewegungAktiviertNur() {
        row(1).performTouchInput { longClick() }
        assertEquals(listOf(1L, 2L, 3L), ids())
    }
}
