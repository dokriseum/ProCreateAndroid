package app.atelier.brushstudio

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.R
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.StarterBrushes
import app.atelier.engine.GrainMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Bedienung des Pinselstudios (Spec 03 §3); das Testpad ist hier ein Platzhalter ohne Engine. */
@RunWith(AndroidJUnit4::class)
class BrushStudioTest {

    @get:Rule
    val compose = createComposeRule()

    private var done: Brush? = null
    private var cancelled = false
    private var latest: Brush? = null

    /** Stand, den das Testpad zuletzt bekam – nach dem Neuzeichnen. */
    private val shown: Brush?
        get() {
            compose.waitForIdle()
            return latest
        }

    private fun open(brush: Brush, original: Brush? = null) {
        compose.setContent {
            BrushStudio(
                initial = brush,
                original = original,
                colorArgb = 0xFF000000.toInt(),
                images = null,
                thumbnail = { null },
                onDone = { done = it },
                onCancel = { cancelled = true },
                now = { 5000L },
                testpad = { b, m ->
                    latest = b
                    Box(m.testTag("fake-testpad"))
                },
            )
        }
    }

    private fun slide(tag: String, value: Float) {
        val node = compose.onNodeWithTag("studio-$tag")
        // Die Regler im Dialog liegen nicht in einer scrollbaren Spalte.
        if (!tag.startsWith("mod-")) node.performScrollTo()
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    }

    private fun category(name: String) = compose.onNodeWithTag("studio-category-$name").performClick()

    private val starter = StarterBrushes.brushes.values.first { it.grain != null }

    @Test
    fun aenderungenGeltenSofortImTestpadUndMitFertig() {
        open(starter)
        slide("fall-off", 0.5f)
        assertEquals(0.5f, shown!!.style.fallOff, 1e-3f)
        category("Grain")
        compose.onNodeWithTag("studio-grain-mode-0").performScrollTo().performClick()
        assertEquals(GrainMode.Moving, shown!!.style.grainMode)
        category("Shape")
        slide("count", 4f)
        category("Properties")
        slide("max-size", 0.5f)
        compose.onNodeWithTag("studio-lasso-fill").performScrollTo().performClick()
        assertTrue(shown!!.style.lassoFill)
        compose.onNodeWithTag("studio-paper").performScrollTo().performClick()
        assertTrue(shown!!.style.ignorePaper)
        compose.onNodeWithTag("studio-done").performClick()
        assertNotNull(done)
        assertTrue(done!!.style.lassoFill)
        val result = done!!
        assertEquals(0.5f, result.style.fallOff, 1e-3f)
        assertEquals(GrainMode.Moving, result.style.grainMode)
        assertEquals(4, result.style.count)
        assertEquals(0.5f, result.limits.maxSize, 1e-3f)
        assertEquals(starter.id, result.id)
    }

    @Test
    fun aenderungenVerwerfenStelltDenAnfangWiederHer() {
        open(starter)
        compose.onNodeWithTag("studio-revert").assertIsNotEnabled()
        slide("jitter-lateral", 0.7f)
        compose.onNodeWithTag("studio-revert").performClick()
        assertEquals(starter, shown)
        compose.onNodeWithTag("studio-pad-color-0").assertDoesNotExist()  // Platzhalter-Testpad ohne Farben
    }

    @Test
    fun abbrechenVerwirft() {
        open(starter)
        slide("spacing-jitter", 0.8f)
        compose.onNodeWithTag("studio-cancel").performClick()
        assertTrue(cancelled)
        assertNull(done)
    }

    @Test
    fun tippAufDenWertKoppeltAnDenDruck() {
        open(starter.copy(style = starter.style.copy(dynamics = starter.style.dynamics.copy(flow = app.atelier.engine.Modulation()))))
        category("Rendering")
        compose.onNodeWithTag("studio-flow-value").performScrollTo().performClick()
        compose.onNodeWithTag("studio-modulation").assertExists()
        slide("mod-pressure", 0.6f)
        slide("mod-tilt", -0.5f)
        compose.onNodeWithTag("studio-modulation-done").performClick()
        compose.onNodeWithTag("studio-flow-value").assertTextContains("✎", substring = true)
        assertEquals(0.6f, shown!!.style.dynamics.flow.pressure, 1e-3f)
        assertEquals(-0.5f, shown!!.style.dynamics.flow.tilt, 1e-3f)
        // Stift-Eigenschaften fassen die Kopplungen zusammen.
        category("Pencil")
        compose.onNodeWithTag("studio-coupling-Flow").assertTextContains("60 %", substring = true)
    }

    @Test
    fun zuruecksetzpunktUndUrsprung() {
        open(starter, original = starter)
        category("About")
        compose.onNodeWithTag("studio-reset-new").performScrollTo().performClick()
        assertEquals(5000L, shown!!.resetPoint!!.created)
        category("StrokePath")
        slide("fall-off", 0.9f)
        category("About")
        compose.onNodeWithTag("studio-reset-point").performScrollTo().performClick()
        compose.onNodeWithTag("studio-reset-confirm").performClick()
        assertEquals(starter.style.fallOff, shown!!.style.fallOff, 1e-6f)
        assertNotNull("der Punkt bleibt", shown!!.resetPoint)
        compose.onNodeWithTag("studio-reset-original").performScrollTo().assertExists()
    }

    @Test
    fun ungueltigerNameSperrtFertig() {
        open(starter)
        category("About")
        compose.onNodeWithTag("studio-name").performTextReplacement("  ")
        compose.onNodeWithTag("studio-done").assertIsNotEnabled()
        compose.onNodeWithTag("studio-name").performTextReplacement("Kohle 2")
        compose.onNodeWithTag("studio-author").performTextReplacement("Dustin")
        compose.onNodeWithTag("studio-done").performClick()
        assertEquals("Kohle 2", done!!.name)
        assertEquals("Dustin", done!!.author)
    }

    @Test
    fun nochFehlendeKategorienSagenEs() {
        open(starter)
        category("Materials")
        val text = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.studio_later)
        compose.onNodeWithText(text).assertExists()
    }

    @Test
    fun nassmischungFarbdynamikUndDynamik() {
        open(starter)
        category("WetMix")
        slide("wet-pull", 0.6f)
        slide("wet-attack", 0.5f)
        category("ColorDynamics")
        slide("color-stamp-hue", 0.4f)
        slide("color-pressure-hue", -0.5f)
        category("Dynamics")
        slide("speed-size", -0.3f)
        slide("jitter-opacity", 0.2f)
        val b = shown!!.style
        assertEquals(0.6f, b.wetMix.pull, 1e-3f)
        assertEquals(0.5f, b.wetMix.attack, 1e-3f)
        assertEquals(0.4f, b.colorDynamics.stamp.hue, 1e-3f)
        assertEquals(-0.5f, b.colorDynamics.pressure.hue, 1e-3f)
        assertEquals(-0.3f, b.speedDynamics.size, 1e-3f)
        assertEquals(0.2f, b.speedDynamics.jitterOpacity, 1e-3f)
        // Deckkraft und Angriff sind koppelbar.
        category("Pencil")
        compose.onNodeWithTag("studio-coupling-Opacity").performScrollTo().performClick()
        slide("mod-pressure", 0.7f)
        compose.onNodeWithTag("studio-modulation-done").performClick()
        assertEquals(0.7f, shown!!.style.dynamics.opacity.pressure, 1e-3f)
    }

    @Test
    fun dualBrushBearbeitetDenGewaehltenTeil() {
        val library = app.atelier.core.brushes.StarterBrushes.library()
        val set = library.sets.first()
        val (combined, id) = library.combine(set.brushIds[0], set.brushIds[1])!!
        val dual = combined.brush(id)!!
        open(dual)
        compose.onNodeWithTag("studio-dual").assertExists()
        compose.onNodeWithTag("studio-part-1").performClick()
        category("Shape")
        slide("count", 5f)
        assertEquals(5, shown!!.dual!!.style.count)
        assertEquals(dual.style.count, shown!!.style.count)
        compose.onNodeWithTag("studio-part-0").performClick()
        slide("count", 3f)
        assertEquals(3, shown!!.style.count)
        assertEquals(5, shown!!.dual!!.style.count)
        compose.onNodeWithTag("studio-dual-mode").performClick()
        compose.onNodeWithTag("studio-dual-mode-1").performClick()
        assertEquals(1, shown!!.dual!!.combineMode)
    }

}
