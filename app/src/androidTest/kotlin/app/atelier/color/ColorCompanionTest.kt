package app.atelier.color

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.canvas.ColorDrag
import app.atelier.core.io.palette.Palette
import app.atelier.core.io.palette.PaletteColor
import app.atelier.core.io.palette.PaletteLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** SwatchDrop und Farb-Begleiter (R03 §1.1, §1.6) am Farbpanel. */
@RunWith(AndroidJUnit4::class)
class ColorCompanionTest {

    @get:Rule
    val compose = createComposeRule()

    private var colors by mutableStateOf(ColorState(primary = Hsb(0f, 1f, 1f)))
    private var palettes by mutableStateOf(
        PaletteLibrary().add(Palette.create("Test").withSlot(0, PaletteColor.of(0xFF0000FF.toInt()))),
    )
    private val drags = mutableListOf<Pair<Int, ColorDrag>>()
    private var detachedAt: Offset? = null
    private var floating by mutableStateOf(false)
    private var moved = Offset.Zero
    private var closed = false

    @Before
    fun setUp() {
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                ColorPanel(
                    colors = colors, onChange = { colors = it },
                    palettes = palettes, onPalettesChange = { palettes = it },
                    onSwatchDrag = { argb, event -> drags += argb to event },
                    floating = floating,
                    onDetach = { detachedAt = it },
                    onMoveBy = { moved += it },
                    onClose = { closed = true },
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
    }

    @Test
    fun feldSeitlichZiehenMeldetSwatchDropMitSeinerFarbe() {
        compose.onNodeWithTag("palette-default-cell-0").performTouchInput {
            swipe(center, center - Offset(400f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertTrue(drags.first().second is ColorDrag.Start)
        assertEquals(0xFF0000FF.toInt(), drags.first().first)
        assertTrue(drags.any { it.second is ColorDrag.Move })
        assertEquals(ColorDrag.End, drags.last().second)
        val start = (drags.first().second as ColorDrag.Start).position
        val end = drags.last { it.second is ColorDrag.Move }.second as ColorDrag.Move
        assertTrue("nach links gezogen", end.position.x < start.x - 200f)
        assertEquals("Farbe nicht gewählt", 0xFFFF0000.toInt(), colors.primary.argb)
    }

    @Test
    fun leeresFeldZiehtNichtTippenUndHaltenBleiben() {
        compose.onNodeWithTag("palette-default-cell-1").performTouchInput {
            swipe(center, center - Offset(400f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertTrue(drags.isEmpty())
        compose.onNodeWithTag("palette-default-cell-0").performClick()
        assertEquals(0xFF0000FF.toInt(), colors.primary.argb)
        compose.onNodeWithTag("palette-default-cell-0").performTouchInput { longClick() }
        compose.onNodeWithTag("palette-delete-swatch").performClick()
        assertTrue(palettes.default!!.filled.isEmpty())
        assertTrue(drags.isEmpty())
    }

    @Test
    fun griffWeitGezogenLoestDasPanelKurzNicht() {
        compose.onNodeWithTag("color-grip").performTouchInput {
            swipe(center, center + Offset(0f, 20f), durationMillis = 200)
        }
        compose.waitForIdle()
        assertEquals(null, detachedAt)
        compose.onNodeWithTag("color-grip").performTouchInput {
            swipe(center, center + Offset(-300f, 400f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertNotNull(detachedAt)
    }

    @Test
    fun begleiterVerschiebtUndSchliesst() {
        floating = true
        compose.waitForIdle()
        compose.onNodeWithTag("color-companion").assertExists()
        compose.onNodeWithTag("color-grip").assertDoesNotExist()
        compose.onNodeWithTag("color-companion-title").performTouchInput {
            swipe(center, center + Offset(-200f, 100f), durationMillis = 300)
        }
        compose.waitForIdle()
        assertTrue(moved.x < -100f && moved.y > 50f)
        compose.onNodeWithTag("color-companion-close").performClick()
        assertTrue(closed)
    }
}
