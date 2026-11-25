package app.atelier.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Obere Leiste und Seitenleiste der Leinwand (Spec 02 §1). */
@RunWith(AndroidJUnit4::class)
class CanvasChromeTest {

    @get:Rule
    val compose = createComposeRule()

    private var tools by mutableStateOf(ToolState())
    private var layersOpen by mutableStateOf(false)
    private var offset by mutableFloatStateOf(0f)
    private var undos = 0

    private fun showSidebar(onRight: Boolean = false) = compose.setContent {
        Box {
            CanvasSidebar(
                tools = tools,
                onSize = { tools = tools.withSize(it) },
                onOpacity = { tools = tools.withOpacity(it) },
                onToggleSizeMark = { tools = tools.toggleSizeMark(it) },
                onToggleOpacityMark = { tools = tools.toggleOpacityMark(it) },
                canUndo = true,
                canRedo = false,
                onUndo = { undos++ },
                onRedo = {},
                offsetY = offset,
                onMove = { offset += it },
                onRight = onRight,
            )
        }
    }

    @Test
    fun tippenAufDenSliderSpringtZumWert() {
        showSidebar()
        compose.onNodeWithTag("sidebar-size").performTouchInput { click(topCenter.copy(y = height * 0.25f)) }
        assertEquals(0.75f, tools.current.size, 0.02f)
        compose.onNodeWithTag("sidebar-opacity").performTouchInput { click(bottomCenter.copy(y = height - 1f)) }
        assertEquals(0f, tools.current.opacity, 0.02f)
    }

    @Test
    fun ziehenAendertRelativUndSeitlichFeiner() {
        showSidebar()
        compose.onNodeWithTag("sidebar-size").performTouchInput {
            down(center)  // springt auf 0,5
            moveBy(androidx.compose.ui.geometry.Offset(0f, -height * 0.2f))  // +0,2
            up()
        }
        assertEquals(0.7f, tools.current.size, 0.02f)
        compose.onNodeWithTag("sidebar-size").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(width * 30f, 0f))  // weit seitlich weg
            moveBy(androidx.compose.ui.geometry.Offset(0f, -height * 0.2f))  // nur noch ein Zehntel
            up()
        }
        assertEquals(0.52f, tools.current.size, 0.02f)
    }

    @Test
    fun blaseSpeichertUndEntferntMarken() {
        showSidebar()
        compose.onNodeWithTag("sidebar-size").performTouchInput { click(center) }
        compose.onNodeWithTag("sidebar-mark-toggle").performClick()
        assertEquals(listOf(0.5f), tools.current.sizeMarks.map { (it * 50).toInt() / 50f })
        compose.onNodeWithTag("sidebar-mark-toggle").performClick()  // jetzt an der Marke: entfernen
        assertTrue(tools.current.sizeMarks.isEmpty())
    }

    @Test
    fun bedienungshilfenKoennenDenWertSetzen() {
        showSidebar()
        compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(0.4f) }
        assertEquals(0.4f, tools.current.opacity)
    }

    @Test
    fun griffVerschiebtDieSeitenleiste() {
        showSidebar()
        compose.onNodeWithTag("sidebar-handle").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 120f))
            up()
        }
        assertTrue("offset $offset", offset > 60f)
    }

    @Test
    fun rueckgaengigInDerSeitenleiste() {
        showSidebar()
        compose.onNodeWithTag("history-undo").performClick()
        assertEquals(1, undos)
        compose.onNodeWithTag("history-redo").assertIsNotEnabled()
    }

    @Test
    fun rechtsSitztDieBlaseLinksVomSlider() {
        showSidebar(onRight = true)
        compose.onNodeWithTag("sidebar-size").performTouchInput { click(center) }
        val bubble = compose.onNodeWithTag("sidebar-bubble").fetchSemanticsNode().boundsInRoot
        val slider = compose.onNodeWithTag("sidebar-size").fetchSemanticsNode().boundsInRoot
        assertTrue(bubble.right <= slider.left)
    }

    @Test
    fun obereLeisteSchaltetWerkzeugeUndEbenenUndZeigtSpaetereFunktionenDeaktiviert() {
        compose.setContent {
            CanvasTopBar(tools = tools, layersOpen = layersOpen, onSelectTool = { tools = tools.select(it) },
                onToggleLayers = { layersOpen = !layersOpen })
        }
        compose.onNodeWithTag("topbar-layers").assertIsNotSelected().performClick()
        assertTrue(layersOpen)
        compose.onNodeWithTag("topbar-layers").assertIsSelected()
        compose.onNodeWithTag("tool-paint").assertIsSelected()
        compose.onNodeWithTag("tool-erase").assertIsNotSelected().performClick()
        assertEquals(Tool.Erase, tools.tool)
        compose.onNodeWithTag("tool-erase").assertIsSelected()
        compose.onNodeWithTag("tool-paint").assertIsNotSelected()
        compose.onNodeWithTag("tool-smudge").performClick()
        assertEquals(Tool.Smudge, tools.tool)
        compose.onNodeWithTag("tool-smudge").assertIsSelected()
        compose.onNodeWithContentDescription("Selection").assertIsEnabled()  // seit M2-SEL-01
        compose.onNodeWithContentDescription("Transform").assertIsEnabled()  // seit M2-SEL-02
        for (name in listOf("Adjustments")) {
            compose.onNodeWithContentDescription(name).assertIsNotEnabled()
        }
    }

    @Test
    fun haltenAufWischenUndRadierenMeldetDasWerkzeug() {
        val held = mutableListOf<Tool>()
        compose.setContent {
            CanvasTopBar(tools = tools, layersOpen = false, onSelectTool = { tools = tools.select(it) },
                onToggleLayers = {}, onHoldTool = { held += it })
        }
        compose.onNodeWithTag("tool-erase").performTouchInput { longClick() }
        compose.onNodeWithTag("tool-smudge").performTouchInput { longClick() }
        assertEquals(listOf(Tool.Erase, Tool.Smudge), held)
    }

    @Test
    fun farbknopfTippenUndHalten() {
        var taps = 0
        var holds = 0
        compose.setContent {
            CanvasTopBar(tools = tools, layersOpen = false, onSelectTool = {}, onToggleLayers = {},
                onColorTap = { taps++ }, onColorHold = { holds++ })
        }
        compose.onNodeWithTag("topbar-color").performClick()
        compose.onNodeWithTag("topbar-color").performTouchInput { longClick() }
        assertEquals(1, taps)
        assertEquals(1, holds)
    }
}
