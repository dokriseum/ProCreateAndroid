package app.atelier.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Barrierefreiheit der Galerie (Spec 10 §5): jedes antippbare Element ist beschriftet und mindestens 48 dp groß. */
@RunWith(AndroidJUnit4::class)
class GalleryTalkBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<GalleryActivity>()

    @Test
    fun galerieIstFuerTalkBackBedienbar() {
        compose.waitForIdle()
        val density = compose.density.density
        val findings = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { node ->
            val c = node.config
            val label = listOfNotNull(
                c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
                c.getOrNull(SemanticsProperties.Text)?.joinToString(" "),
                c.getOrNull(SemanticsProperties.EditableText)?.text,
            ).joinToString(" ").trim()
            val touch = node.touchBoundsInRoot
            val visible = node.boundsInRoot
            if (visible.width <= 0f || visible.height <= 0f) return@mapNotNull null
            val clipped = visible.width < node.size.width - 1 || visible.height < node.size.height - 1
            val small = !clipped && (touch.width / density < 47.5f || touch.height / density < 47.5f)
            if (label.isEmpty() || small) "${c.getOrNull(SemanticsProperties.TestTag) ?: "#${node.id} „$label“"}: " +
                (if (label.isEmpty()) "ohne Beschriftung " else "") + (if (small) "Ziel ${touch.width / density}×${touch.height / density} dp" else "")
            else null
        }
        assertTrue(findings.joinToString("\n"), findings.isEmpty())
    }
}
