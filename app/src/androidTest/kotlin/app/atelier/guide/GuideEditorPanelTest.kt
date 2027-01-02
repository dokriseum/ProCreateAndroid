package app.atelier.guide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.GuideType
import app.atelier.core.document.SymmetryMode
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Segmente der Radialsymmetrie im Editor (Spec 13 §7.1). */
@RunWith(AndroidJUnit4::class)
class GuideEditorPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private var guide by mutableStateOf(DrawingGuide(enabled = true, type = GuideType.Symmetry))

    @Before
    fun setUp() = compose.setContent {
        GuideEditorPanel(guide, assisted = true, onChange = { guide = it }, onAssisted = {}, onCancel = {}, onDone = {})
    }

    private fun slide(to: Float) =
        compose.onNodeWithTag("guide-sectors").performSemanticsAction(SemanticsActions.SetProgress) { it(to) }

    @Test
    fun reglerNurBeiRadial() {
        compose.onNodeWithTag("guide-sectors").assertDoesNotExist()
        compose.onNodeWithTag("guide-symmetry-Radial").performClick()
        compose.onNodeWithTag("guide-sectors").assertIsDisplayed()
        compose.onNodeWithTag("guide-sectors-value").assertTextEquals("8")
        compose.onNodeWithTag("guide-symmetry-Quadrant").performClick()
        compose.onNodeWithTag("guide-sectors").assertDoesNotExist()
    }

    @Test
    fun gespiegeltNurGeradeGedrehtJedeZahl() {
        compose.runOnIdle { guide = guide.copy(symmetry = SymmetryMode.Radial) }
        slide(12f)
        compose.runOnIdle { assertEquals(12, guide.sectors) }
        slide(4.6f)
        compose.runOnIdle { assertEquals("rastet auf gerade Zahlen", 4, guide.sectors) }
        compose.onNodeWithTag("guide-rotational").performClick()
        slide(5f)
        compose.runOnIdle { assertEquals(5, guide.sectors) }
        compose.onNodeWithTag("guide-sectors-value").assertTextEquals("5")
        compose.onNodeWithTag("guide-rotational").performClick()
        compose.runOnIdle { assertEquals("zurück zum Spiegeln", 6, guide.sectors) }
        slide(32f)
        compose.runOnIdle { assertEquals(32, guide.sectors) }
        slide(2f)
        compose.runOnIdle { assertEquals(2, guide.sectors) }
    }
}
