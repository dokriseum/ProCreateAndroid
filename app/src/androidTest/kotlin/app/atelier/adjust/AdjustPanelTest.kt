package app.atelier.adjust

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.AdjustmentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regler der Anpassungen aus Spec 13 §6.2 und das Menü. */
@RunWith(AndroidJUnit4::class)
class AdjustPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val orange = 0xFFFF8000.toInt()
    private var painting by mutableStateOf(orange)
    private var settings by mutableStateOf(AdjustSettings(AdjustmentKind.Posterize))

    private fun panel(kind: AdjustmentKind) {
        settings = AdjustSettings(kind, inkColor = orange)
        compose.setContent {
            AdjustPanel(settings, onChange = { settings = it }, onPreview = {}, onCancel = {}, onApply = {}, currentColor = painting)
        }
    }

    private fun slide(tag: String, to: Float) =
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.SetProgress) { it(to) }

    @Test
    fun menueBietetDieNeuenAnpassungenAn() {
        val chosen = mutableListOf<Pair<AdjustmentKind, AdjustMode>>()
        compose.setContent { AdjustMenu(expanded = true, onDismiss = {}, onSelect = { kind, mode -> chosen += kind to mode }) }
        compose.onNodeWithTag("adjust-mode-Pen").performClick()
        val kinds = listOf(
            AdjustmentKind.Posterize, AdjustmentKind.BlackWhite, AdjustmentKind.Temperature, AdjustmentKind.Vibrance,
            AdjustmentKind.Outline, AdjustmentKind.LineArt, AdjustmentKind.Pixelate,
        )
        for (kind in kinds) compose.onNodeWithTag("adjust-${kind.name}").performScrollTo().performClick()
        assertEquals(kinds.map { it to AdjustMode.Pen }, chosen)
    }

    @Test
    fun konturBreiteLageUndFarbe() {
        panel(AdjustmentKind.Outline)
        slide("adjust-amount", 0.5f)
        compose.onNodeWithTag("adjust-outline-Inside").performClick()
        compose.onNodeWithTag("adjust-ink-current").assertIsSelected()
        compose.onNodeWithTag("adjust-ink-white").performClick()
        compose.onNodeWithTag("adjust-ink-white").assertIsSelected()
        compose.onNodeWithTag("adjust-ink-current").assertIsNotSelected()
        compose.runOnIdle {
            assertEquals(0.5f, settings.amount, 0.01f)
            assertEquals(OutlinePosition.Inside, settings.outlinePosition)
            assertEquals(0xFFFFFFFF.toInt(), settings.inkColor)
        }
        compose.onNodeWithTag("adjust-reset").performClick()
        compose.runOnIdle {
            assertEquals(0f, settings.amount)
            assertEquals("Farbe bleibt", 0xFFFFFFFF.toInt(), settings.inkColor)
        }
    }

    @Test
    fun farbeFolgtDerMalfarbeNurWennSieGewaehltIst() {
        val green = 0xFF00C040.toInt()
        panel(AdjustmentKind.Outline)
        compose.runOnIdle { painting = green }
        compose.runOnIdle { assertEquals(green, settings.inkColor) }
        compose.onNodeWithTag("adjust-ink-white").performClick()
        compose.runOnIdle { painting = orange }
        compose.runOnIdle { assertEquals(0xFFFFFFFF.toInt(), settings.inkColor) }
    }

    @Test
    fun linienFarbwahlNurBeiEinerFarbe() {
        panel(AdjustmentKind.LineArt)
        compose.onNodeWithTag("adjust-ink-current").assertDoesNotExist()
        compose.onNodeWithTag("adjust-line-single-true").performClick()
        compose.onNodeWithTag("adjust-ink-black").assertIsDisplayed().performClick()
        slide("adjust-paper", 0.8f)
        compose.runOnIdle {
            assertTrue(settings.lineSingleColor)
            assertEquals(0xFF000000.toInt(), settings.inkColor)
            assertEquals(0.8f, settings.linePaper, 0.01f)
        }
    }

    @Test
    fun schwarzWeissMischtSechsFarben() {
        panel(AdjustmentKind.BlackWhite)
        for (mix in GrayMix.entries) compose.onNodeWithTag("adjust-mix-${mix.name}").assertIsDisplayed()
        slide("adjust-mix-Cyan", -1f)
        compose.runOnIdle {
            assertEquals(-1f, settings.grayMix[GrayMix.Cyan.ordinal], 0.01f)
            assertEquals(AdjustSettings.LUMINANCE_MIX[0], settings.grayMix[0], 0f)
        }
    }
}
