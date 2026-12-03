package app.atelier.reference

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Referenzfenster (Spec 08 §5): Modi, Einklappen, Schließen und Pipette aus der Gesamtansicht. */
@RunWith(AndroidJUnit4::class)
class ReferenceWindowTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(ReferenceWindowState(x = 20f, y = 20f))
    private var picked: Int? = null
    private var pickImage = 0
    private var closed = false

    /** Gesamtansicht: links rot, rechts blau. */
    private val preview = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 50) for (x in 0 until 100) setPixel(x, y, if (x < 50) 0xFFFF0000.toInt() else 0xFF0000FF.toInt())
    }.asImageBitmap()

    @Before
    fun setUp() {
        compose.setContent {
            Box(Modifier.size(900.dp, 700.dp)) {
                ReferenceWindow(
                    state = state,
                    onState = { state = it },
                    canvasPreview = preview,
                    image = null,
                    imageView = ReferenceView(),
                    onImageView = {},
                    onPickImage = { pickImage++ },
                    onPickColor = { picked = it },
                    onClose = { closed = true },
                    face = {},
                )
            }
        }
    }

    @Test
    fun pipetteNimmtDieFarbeAusDerGesamtansicht() {
        compose.onNodeWithTag("reference-canvas").performTouchInput { longClick(centerLeft + androidx.compose.ui.geometry.Offset(width * 0.25f, 0f)) }
        assertEquals(0xFFFF0000.toInt(), picked)
        compose.onNodeWithTag("reference-canvas").performTouchInput { longClick(centerRight - androidx.compose.ui.geometry.Offset(width * 0.25f, 0f)) }
        assertEquals(0xFF0000FF.toInt(), picked)
    }

    @Test
    fun modusBildBietetDieAuswahlAnUndEinklappenGehtHinUndZurueck() {
        compose.onNodeWithTag("reference-mode-Image").performClick()
        assertEquals(ReferenceMode.Image, state.mode)
        compose.onNodeWithTag("reference-pick-image").performClick()
        assertEquals(1, pickImage)
        compose.onNodeWithTag("reference-minimize").performClick()
        assertTrue(state.minimized)
        compose.onNodeWithTag("reference-pick-image").assertDoesNotExist()
        compose.onNodeWithTag("reference-minimize").performClick()
        assertFalse(state.minimized)
        compose.onNodeWithTag("reference-pick-image").assertIsDisplayed()
        compose.onNodeWithTag("reference-close").performClick()
        assertTrue(closed)
    }
}
