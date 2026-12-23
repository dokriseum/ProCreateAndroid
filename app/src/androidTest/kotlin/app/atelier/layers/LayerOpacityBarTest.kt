package app.atelier.layers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Ebenendeckkraft über das QuickMenu (R01 §7). */
class LayerOpacityBarTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun reglerAendertDieDeckkraftUndFertigSchliesst() {
        var layer by mutableStateOf(Layer(LayerId(1), "Ebene 1"))
        var done = false
        compose.setContent {
            LayerOpacityBar(layer, onOpacity = { layer = layer.copy(opacity = it) }, onDone = { done = true })
        }
        compose.onNodeWithTag("layer-opacity-bar").assertIsDisplayed()
        compose.onNodeWithTag("layer-opacity-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.4f) }
        assertEquals(0.4f, layer.opacity, 0.01f)
        compose.onNodeWithTag("layer-opacity-done").performClick()
        assertTrue(done)
    }
}
