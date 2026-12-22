package app.atelier.canvas

import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Barrierefreiheit (Spec 10 §5): Auf der Leinwand und in jedem Panel der oberen Leiste hat jedes antippbare Element
 * eine Beschriftung für TalkBack und ein Berührungsziel von mindestens 48 dp.
 */
@RunWith(AndroidJUnit4::class)
class TalkBackAuditTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun SemanticsNode.label(): String {
        val c = config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.EditableText)?.text,
            c.getOrNull(SemanticsProperties.StateDescription),
        ).joinToString(" ").trim()
    }

    private fun audit(screen: String): List<String> {
        compose.waitForIdle()
        val density = compose.density.density
        val window = compose.activity.window.decorView
        return compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { node ->
            val bounds = node.touchBoundsInRoot
            if (bounds.width <= 0f || bounds.height <= 0f) return@mapNotNull null
            if (bounds.right <= 0f || bounds.bottom <= 0f || bounds.left >= window.width || bounds.top >= window.height) return@mapNotNull null
            val problems = buildList {
                if (node.label().isEmpty()) add("ohne Beschriftung")
                // Am Rand einer Liste oder eines Panels abgeschnittene Elemente zeigen nur einen Teil ihres Ziels; ihre
                // Größe zählt nur, wenn sie ganz zu sehen sind (gleichartige Einträge daneben werden geprüft).
                val visible = node.boundsInRoot
                val clipped = visible.width < node.size.width - 1 || visible.height < node.size.height - 1
                val w = bounds.width / density
                val h = bounds.height / density
                if (!clipped && (w < MIN_TARGET_DP - 0.5f || h < MIN_TARGET_DP - 0.5f)) add("Ziel %.0f×%.0f dp".format(w, h))
            }
            if (problems.isEmpty()) null
            else "$screen: ${node.config.getOrNull(SemanticsProperties.TestTag) ?: "#${node.id} „${node.label()}“"} – ${problems.joinToString()}"
        }
    }

    @Test
    fun leinwandUndPanelsSindFuerTalkBackBedienbar() {
        val findings = mutableListOf<String>()
        findings += audit("Leinwand")
        for (tag in PANELS) {
            compose.onNodeWithTag(tag).performClick()
            findings += audit(tag)
            for (tab in TABS[tag].orEmpty()) {
                compose.onNodeWithTag(tab).performClick()
                findings += audit(tab)
            }
            compose.onNodeWithTag(tag).performClick()
        }
        findings.forEach { Log.w("TalkBackAudit", it) }
        assertTrue(findings.distinct().joinToString("\n"), findings.isEmpty())
    }

    /** Animationsassistent (Spec 08 §6): Zeitleiste, Einstellungen, Frame-Optionen und Exportdialog. */
    @Test
    fun animationsassistentIstFuerTalkBackBedienbar() {
        val findings = mutableListOf<String>()
        compose.onNodeWithTag("topbar-actions").performClick()
        compose.onNodeWithTag("actions-tab-Canvas").performClick()
        // Die zuletzt bearbeitete Leinwand kann den Assistenten schon an haben.
        if (compose.onAllNodes(androidx.compose.ui.test.hasTestTag("animation-bar")).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("actions-animation-assist").performClick()
        }
        compose.onNodeWithTag("topbar-actions").performClick()
        findings += audit("Zeitleiste")
        compose.onNodeWithTag("animation-settings").performClick()
        findings += audit("Animationseinstellungen")
        compose.onNodeWithTag("animation-settings").performClick()
        compose.onNodeWithTag("topbar-actions").performClick()
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-animation-export").performClick()
        findings += audit("Animationsexport")
        compose.onNodeWithTag("animation-export-cancel").performClick()
        compose.onNodeWithTag("animation-add").performClick()
        compose.waitForIdle()
        // Der neue Frame ist der aktuelle; erneutes Tippen öffnet seine Optionen.
        compose.onAllNodes(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("animation-bar"))).onFirst().performClick()
        findings += audit("Frame-Optionen")
        findings.forEach { Log.w("TalkBackAudit", it) }
        assertTrue(findings.distinct().joinToString("\n"), findings.isEmpty())
    }

    private companion object {
        const val MIN_TARGET_DP = 48f
        val PANELS = listOf(
            "topbar-actions", "topbar-adjust", "topbar-selection", "topbar-transform",
            "tool-paint", "tool-smudge", "tool-erase", "topbar-layers", "topbar-color",
        )
        val TABS = mapOf(
            "topbar-actions" to listOf("Add", "Canvas", "Share", "Video", "Prefs", "Help").map { "actions-tab-$it" },
            "topbar-color" to listOf("disc", "classic", "harmony", "values", "palettes").map { "color-tab-$it" },
        )
    }
}
