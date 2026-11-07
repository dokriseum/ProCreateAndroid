package app.atelier.color

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Farbpanel (Spec 05 §1) auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class ColorPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private var colors by mutableStateOf(ColorState(primary = Hsb(0f, 1f, 1f)))

    @Before
    fun setUp() {
        compose.setContent {
            Box { ColorPanel(colors = colors, onChange = { colors = it }) }
        }
    }

    @Test
    fun sekundaerfarbeTauschtUndVerlaufWaehlt() {
        compose.onNodeWithTag("color-secondary").performClick()
        assertEquals(Hsb.White, colors.primary)
        assertEquals(Hsb(0f, 1f, 1f), colors.secondary)

        colors = colors.used(0xFF00FF00.toInt()).used(0xFF0000FF.toInt())
        compose.onNodeWithTag("color-history-1").performClick()
        assertEquals(0xFF00FF00.toInt(), colors.primary.argb)
    }

    @Test
    fun scheibeRingUndDoppeltipp() {
        // Mitte der Scheibe: halbe Sättigung, halbe Helligkeit; Farbton bleibt.
        compose.onNodeWithTag("color-disc").performTouchInput { click(center) }
        assertEquals(0f, colors.primary.h)
        assertEquals(0.5f, colors.primary.s, 0.03f)
        assertEquals(0.5f, colors.primary.b, 0.03f)

        // Ring unten (90° im Uhrzeigersinn ab rechts): Farbton um 90.
        compose.onNodeWithTag("color-disc").performTouchInput {
            click(Offset(centerX, centerY + width * 0.46f))
        }
        assertEquals(90f, colors.primary.h, 3f)

        // Ziehen in der Scheibe nach oben rechts: hell und gesättigt; die vorige ist die vom Zugbeginn.
        val before = colors.primary
        compose.onNodeWithTag("color-disc").performTouchInput {
            swipe(center, Offset(centerX + width * 0.27f, centerY - width * 0.27f), 300)
        }
        assertTrue(colors.primary.s > 0.8f && colors.primary.b > 0.8f)
        assertEquals(before, colors.previous)

        compose.onNodeWithTag("color-disc").performTouchInput {
            doubleClick(Offset(centerX + width * 0.05f, centerY - width * 0.05f))
        }
        assertTrue(colors.primary.s in listOf(0f, 0.5f, 1f) && colors.primary.b in listOf(0f, 0.5f, 1f))
    }

    @Test
    fun klassischUndWerte() {
        compose.onNodeWithTag("color-tab-classic").performClick()
        // Nicht genau in die Ecken: die gerundete Kante nimmt dort keine Berührung an.
        compose.onNodeWithTag("color-classic-square").performTouchInput { click(Offset(width * 0.25f, height * 0.75f)) }
        assertEquals(0.25f, colors.primary.s, 0.02f)
        assertEquals(0.25f, colors.primary.b, 0.02f)
        compose.onNodeWithTag("color-classic-square").performTouchInput { click(Offset(width * 0.97f, height * 0.97f)) }
        assertTrue(abs(colors.primary.s - 0.97f) < 0.02f && colors.primary.b < 0.05f)

        compose.onNodeWithTag("color-tab-values").performClick()
        compose.onNodeWithTag("color-value-hex").performTextReplacement("#3366cc")
        assertEquals(0xFF3366CC.toInt(), colors.primary.argb)
        compose.onNodeWithTag("color-value-r-field").performTextReplacement("255")
        assertEquals(0xFFFF66CC.toInt(), colors.primary.argb)
        compose.onNodeWithTag("color-value-h-field").performTextReplacement("120")
        assertEquals(120f, colors.primary.h, 0.5f)
    }
}
