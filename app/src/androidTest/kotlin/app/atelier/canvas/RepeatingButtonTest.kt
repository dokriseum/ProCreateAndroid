package app.atelier.canvas

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Rückgängig-Pfeil: Tippen = ein Schritt, Halten = beschleunigt wiederholen (Spec 02 §1.3). */
@RunWith(AndroidJUnit4::class)
class RepeatingButtonTest {

    @get:Rule
    val compose = createComposeRule()

    private var count = 0

    private fun show(enabled: Boolean = true) = compose.setContent {
        RepeatingButton("↶", "Rückgängig", enabled, { count++ }, Modifier.testTag("button"))
    }

    @Test
    fun tippenLoestEinmalAus() {
        show()
        compose.onNodeWithTag("button").performClick()
        assertEquals(1, count)
    }

    @Test
    fun haltenWiederholtBeschleunigt() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("button").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag("button").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        // Sofort einmal, nach 400 ms Verzögerung in kürzer werdenden Abständen: in 1,5 s deutlich mehr als 5.
        assertTrue("nur $count Auslösungen", count > 5)
        val afterRelease = count
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(afterRelease, count)  // nach dem Loslassen Schluss
    }

    @Test
    fun deaktiviertLoestNichtsAus() {
        show(enabled = false)
        compose.onNodeWithTag("button").performTouchInput {
            down(center)
            up()
        }
        assertEquals(0, count)
    }
}
