package app.atelier.layers

import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.canvas.CanvasController
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.BlendMode
import app.atelier.core.document.FilterContent
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        override fun invertLayerPixels(id: LayerId, record: Long) {
            calls += "invert($id)"
        }
        override fun swapPixels(record: Long) {
            calls += "swap"
        }
        override fun retainHistory(layers: Set<LayerId>, records: Set<Long>) {}
    }

    private val renderer = RecordingRenderer()
    private val thumbnails = mutableStateMapOf<LayerId, ImageBitmap>()
    private lateinit var controller: CanvasController
    private val document get() = controller.document
    private val filterCalls = mutableListOf<String>()
    private val actions by lazy {
        object : LayerActions by controller {
            override fun addFilter(kind: AdjustmentKind) {
                filterCalls += "add $kind"
                controller.addFilter(FilterContent.of(kind), "Filter")
                controller.endFilterEdit(apply = true)
            }

            override fun editFilter(id: LayerId) {
                filterCalls += "edit $id"
            }
        }
    }
    private fun ids() = document.layers.map { it.id.value }

    /** Drei Ebenen (1 unten, 3 oben und aktiv). */
    @Before
    fun setUp() {
        var doc by mutableStateOf(Document.create(DocumentId.random(), 2048, 2048, "Ebene 1"))
        controller = CanvasController(doc, renderer, { "Ebene $it" }, onChange = { doc = it })
        controller.addLayer()
        controller.addLayer()
        doc = controller.document
        compose.setContent { LayerPanel(document = doc, thumbnails = thumbnails, actions = actions) }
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

    /** Filterebene (Spec 13 §5.2): Menü für die Art, Zeichen statt Miniatur, nur passende Optionen. */
    @Test
    fun filterebeneAnlegenUndBearbeiten() {
        compose.onNodeWithTag("layer-add-filter").performClick()
        compose.onNodeWithTag("layer-add-filter-Curves").performClick()
        assertEquals(listOf(1L, 2L, 3L, 4L), ids())
        assertTrue(document.activeLayer.isFilter)
        compose.onNodeWithTag("layer-filter-4").performClick()
        assertEquals(listOf("add Curves", "edit 4"), filterCalls)
        row(4).performClick()
        compose.onNodeWithTag("layer-option-fill").assertDoesNotExist()
        compose.onNodeWithTag("layer-option-invert").assertDoesNotExist()
        compose.onNodeWithTag("layer-option-rasterize").performClick()
        assertTrue(document.activeLayer.hasPixels)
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

    // --- Gruppen, Masken, Alpha-Sperre (Spec 04 §1–4) ---

    @Test
    fun gruppeLaesstSichEinklappenUndRueckteinIhrenInhalt() {
        compose.runOnIdle { controller.group(listOf(LayerId(2), LayerId(3))) }
        row(4).assertIsDisplayed()
        row(2).assertIsDisplayed()
        compose.onNodeWithTag("layer-collapse-4").performClick()
        row(2).assertDoesNotExist()
        row(3).assertDoesNotExist()
        assertTrue(document.layer(LayerId(4))!!.collapsed)
        compose.onNodeWithTag("layer-collapse-4").performClick()
        row(3).assertIsDisplayed()
    }

    @Test
    fun maskeHatEigeneZeileUndMenue() {
        compose.runOnIdle { controller.addMask(LayerId(3)) }
        val mask = compose.onNodeWithTag("mask-row-3")
        mask.assertIsDisplayed()
        assertTrue(document.maskSelected)
        row(3).performClick()  // Ebene selbst auswählen
        assertFalse(document.maskSelected)
        mask.performClick()
        assertTrue(document.maskSelected)
        mask.performClick()  // aktive Maske: Menü
        compose.onNodeWithTag("mask-option-invert").performClick()
        assertEquals(listOf("invert(4)"), renderer.calls.filter { it.startsWith("invert") })
        compose.onNodeWithTag("mask-visible-3").performClick()
        assertFalse(document.layer(LayerId(3))!!.mask!!.visible)
        mask.performClick()
        compose.onNodeWithTag("mask-option-delete").performClick()
        compose.onNodeWithTag("mask-row-3").assertDoesNotExist()
    }

    @Test
    fun optionsmenueSchaltetAlphaSperreClippingUndReferenz() {
        row(3).performClick()
        compose.onNodeWithTag("layer-option-alpha-lock").performClick()
        row(3).performClick()
        compose.onNodeWithTag("layer-option-clipping").performClick()
        row(3).performClick()
        compose.onNodeWithTag("layer-option-reference").performClick()
        val layer = document.layer(LayerId(3))!!
        assertTrue(layer.alphaLock && layer.clipping && layer.reference)
        compose.onNodeWithTag("layer-labels-3", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("layer-clipping-3", useUnmergedTree = true).assertIsDisplayed()
        row(3).performClick()
        compose.onNodeWithTag("layer-option-mask").performClick()
        assertNotNull(document.layer(LayerId(3))!!.mask)
    }

    @Test
    fun zweiFingerNachRechtsSchaltetDieAlphaSperre() {
        row(2).performTouchInput {
            down(0, Offset(width * 0.2f, height * 0.3f))
            down(1, Offset(width * 0.2f, height * 0.7f))
            repeat(6) {
                moveBy(0, Offset(width * 0.08f, 0f))
                moveBy(1, Offset(width * 0.08f, 0f))
            }
            up(0)
            up(1)
        }
        assertTrue(document.layer(LayerId(2))!!.alphaLock)
        assertEquals(LayerId(3), document.activeLayerId)  // kein Antippen, keine Auswahl
    }

    @Test
    fun ueberEinerEbeneHaltenUndLoslassenBildetEineGruppe() {
        // Ebene 3 auf Ebene 2 ziehen, dort halten, loslassen.
        row(3).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, height * 1f))
            advanceEventTime(700)
            moveBy(Offset(0f, 1f))
            up()
        }
        val group = document.layers.last()
        assertTrue(group.isGroup)
        assertEquals(listOf(LayerId(2), LayerId(3)), document.children(group.id).map { it.id })
    }

    @Test
    fun gruppeGlaettenUeberDasOptionsmenue() {
        compose.runOnIdle {
            controller.group(listOf(LayerId(2), LayerId(3)))
            controller.select(LayerId(4))
        }
        row(4).performClick()
        compose.onNodeWithTag("layer-option-flatten").performClick()
        assertEquals(listOf(1L, 4L), ids())
        assertFalse(document.layer(LayerId(4))!!.isGroup)
        assertTrue(renderer.calls.contains("merge(2,3>4)"))
    }

    @Test
    fun haekchenHaltenSchaltetSoloUndBannerSchaltetAus() {
        compose.onNodeWithTag("layer-visible-2").performTouchInput { longClick() }
        assertEquals(LayerId(2), document.soloLayerId)
        assertTrue(document.layers.all { it.visible })
        compose.onNodeWithTag("layer-solo-banner").assertIsDisplayed()
        compose.onNodeWithTag("layer-labels-2", useUnmergedTree = true).assertIsDisplayed()
        // Erneut halten schaltet aus; über den Banner ebenso.
        compose.onNodeWithTag("layer-visible-2").performTouchInput { longClick() }
        assertEquals(null, document.soloLayerId)
        compose.onNodeWithTag("layer-visible-3").performTouchInput { longClick() }
        compose.onNodeWithTag("layer-solo-banner").performClick()
        assertEquals(null, document.soloLayerId)
        compose.onNodeWithTag("layer-solo-banner").assertDoesNotExist()
    }

    @Test
    fun sammelmenueWaehltAlleUndDupliziertJedeEbene() {
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-select-all").performClick()
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-duplicate").performClick()
        // Kopie direkt über jedem Original.
        assertEquals(listOf(1L, 4L, 2L, 5L, 3L, 6L), ids())
        assertEquals(listOf("copy(1>4)", "copy(2>5)", "copy(3>6)"), renderer.calls)
        // Auswahl ist danach leer: das Sammelmenü wirkt nur noch auf die aktive Ebene.
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-delete").performClick()
        assertEquals(listOf(1L, 4L, 2L, 5L, 3L), ids())
    }

    @Test
    fun sammelmenueFuehrtZusammenUndGruppiert() {
        row(1).performTouchInput { swipeRight() }
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-group").performClick()
        assertTrue(document.layer(LayerId(4))!!.isGroup)
        assertEquals(LayerId(4), document.layer(LayerId(1))!!.parentId)
        assertEquals(LayerId(4), document.layer(LayerId(3))!!.parentId)
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-deselect-all").assertIsNotEnabled()
    }

    @Test
    fun privateEbeneTraegtDasLabel() {
        row(3).performClick()  // aktiv: Optionen
        compose.onNodeWithTag("layer-option-private").performScrollTo().performClick()
        assertTrue(document.layer(LayerId(3))!!.isPrivate)
        compose.onNodeWithTag("layer-labels-3", useUnmergedTree = true).assertIsDisplayed()
    }

    // --- Ebenenkomfort (Spec 13 §5.1) ---

    @Test
    fun farbmarkierungUeberDasOptionsmenueUndDasSammelmenue() {
        row(3).performClick()
        compose.onNodeWithTag("layer-option-tag").performScrollTo().performClick()
        compose.onNodeWithTag("layer-tag-Blue").performClick()
        assertEquals(LayerTag.Blue, document.layer(LayerId(3))!!.tag)
        compose.onNodeWithTag("layer-tag-of-3", useUnmergedTree = true).assertIsDisplayed()
        // Mit ausgewählter Ebene 1 gilt das Sammelmenü für beide.
        row(1).performTouchInput { swipeRight() }
        compose.onNodeWithTag("layer-title").performClick()
        compose.onNodeWithTag("layer-bulk-tag").performClick()
        compose.onNodeWithTag("layer-tag-Red").performClick()
        assertEquals(listOf(LayerTag.Red, null, LayerTag.Red), document.layers.map { it.tag })
        row(3).performClick()
        compose.onNodeWithTag("layer-option-tag").performScrollTo().performClick()
        compose.onNodeWithTag("layer-tag-Red").assertIsSelected()
        compose.onNodeWithTag("layer-tag-none").performClick()
        compose.onNodeWithTag("layer-tag-of-3", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun deckkraftGiltFuerAlleAusgewaehltenAlsEinSchritt() {
        row(1).performTouchInput { swipeRight() }
        compose.onNodeWithTag("layer-mode-1").performClick()
        compose.onNodeWithTag("layer-opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
        compose.onNodeWithTag("layer-opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(0.3f) }
        assertEquals(listOf(0.3f, 1f, 0.3f), document.layers.map { it.opacity })
        compose.runOnIdle { controller.undo() }
        assertEquals(listOf(1f, 1f, 1f), document.layers.map { it.opacity })
    }

    @Test
    fun nichtAusgewaehlteEbeneBehaeltIhreEigeneDeckkraft() {
        row(1).performTouchInput { swipeRight() }
        compose.onNodeWithTag("layer-mode-2").performClick()
        compose.onNodeWithTag("layer-opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(0.3f) }
        assertEquals(listOf(1f, 0.3f, 1f), document.layers.map { it.opacity })
    }

    @Test
    fun beimZiehenMachenDieZeilenPlatz() {
        val top = row(3).getUnclippedBoundsInRoot().top
        val second = row(2).getUnclippedBoundsInRoot().top
        row(3).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, height * 2f))
        }
        row(2).assertTopPositionInRootIsEqualTo(top)  // aufgerückt
        row(1).assertTopPositionInRootIsEqualTo(second)
        row(3).performTouchInput { up() }
        assertEquals(listOf(3L, 1L, 2L), ids())
    }

    @Test
    fun amRandScrolltDieListeBeimZiehenMit() {
        compose.runOnIdle { repeat(17) { controller.addLayer() } }  // 20 Ebenen, mehr als ins Panel passen
        row(20).performTouchInput { down(center) }
        // Die Uhr selbst weiterstellen: eine Wartezeit am Ende des Blocks verfiele, und statt zu ziehen würde gescrollt.
        compose.mainClock.advanceTimeBy(1_000)
        // Bis an den unteren Rand ziehen und dort bleiben: die Liste läuft bis zum Ende durch.
        val list = compose.onNodeWithTag("layer-panel").getUnclippedBoundsInRoot()
        row(20).performTouchInput { moveBy(Offset(0f, (list.bottom - list.top).toPx() - height * 1.5f)) }
        compose.waitForIdle()
        row(20).performTouchInput { up() }
        assertEquals("ganz unten", 20L, ids().first())
    }

    @Test
    fun aufgeklappteGruppeLaesstSichAlsGanzesVerschieben() {
        compose.runOnIdle { controller.group(listOf(LayerId(2), LayerId(3))) }
        // Zeilen: Gruppe 4, 3, 2, 1. Eine Zeile nach unten: unter Ebene 1.
        row(4).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, height * 1f))
            up()
        }
        assertEquals(listOf(2L, 3L, 4L, 1L), ids())
    }

    @Test
    fun eingeklappteGruppeZeigtEinBildIhresInhalts() {
        compose.runOnIdle { controller.group(listOf(LayerId(2), LayerId(3))) }
        compose.runOnIdle { thumbnails[LayerId(2)] = createBitmap(8, 8).apply { eraseColor(Color.RED) }.asImageBitmap() }
        compose.onNodeWithTag("layer-group-image-4", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("layer-collapse-4").performClick()
        compose.onNodeWithTag("layer-group-image-4", useUnmergedTree = true).assertIsDisplayed()
    }
}
