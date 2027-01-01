package app.atelier.core.io.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Gestensteuerung (Spec 02 §3.1) und QuickMenu-Sets (§5). */
class GestureSettingsTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `Standardbelegung ohne Konflikte, QuickMenu aus`() {
        val s = GestureSettings()
        assertTrue(s.conflicts.isEmpty())
        assertEquals(GestureFunction.Eyedropper, s.functionFor(GestureTrigger.ModifyTap))
        assertEquals(GestureFunction.Eyedropper, s.functionFor(GestureTrigger.TouchHold))
        assertEquals(GestureFunction.QuickShape, s.functionFor(GestureTrigger.DrawHold))
        assertEquals(GestureFunction.Fullscreen, s.functionFor(GestureTrigger.FourFingerTap))
        assertEquals(GestureFunction.ClearLayer, s.functionFor(GestureTrigger.ThreeFingerScrub))
        assertEquals(GestureFunction.CopyPaste, s.functionFor(GestureTrigger.ThreeFingerSwipe))
        assertEquals(GestureFunction.Erase, s.functionFor(GestureTrigger.StylusPrimary))
        assertNull(s.functionFor(GestureTrigger.Touch), "Finger malt")
        assertTrue(s.binding(GestureFunction.QuickMenu).triggers.isEmpty())
        assertEquals(500, s.delayMs(GestureFunction.Eyedropper))
        assertEquals(400, s.delayMs(GestureFunction.QuickShape))
    }

    @Test
    fun `ein Ausloeser bei zwei Funktionen ist ein Konflikt, die erste gewinnt`() {
        val s = GestureSettings().toggled(GestureFunction.QuickMenu, GestureTrigger.TouchHold, true)
        assertEquals(setOf(GestureTrigger.TouchHold), s.conflicts)
        assertEquals(GestureFunction.Eyedropper, s.functionFor(GestureTrigger.TouchHold))
        val resolved = s.toggled(GestureFunction.Eyedropper, GestureTrigger.TouchHold, false)
        assertTrue(resolved.conflicts.isEmpty())
        assertEquals(GestureFunction.QuickMenu, resolved.functionFor(GestureTrigger.TouchHold))
        assertTrue(resolved.isBound(GestureFunction.QuickMenu, GestureTrigger.TouchHold))
        // Eine Funktion darf mehrere Auslöser haben; unbekannte Auslöser werden nicht übernommen.
        val two = GestureSettings().toggled(GestureFunction.Smudge, GestureTrigger.Touch, true)
            .toggled(GestureFunction.Smudge, GestureTrigger.ModifyStylus, true)
        assertEquals(GestureFunction.Smudge, two.functionFor(GestureTrigger.Touch))
        assertEquals(setOf(GestureTrigger.ModifyStylus), two.conflicts, "□ + Stift hat auch die Pipette")
        assertEquals(GestureSettings(), GestureSettings().toggled(GestureFunction.ClearLayer, GestureTrigger.Touch, true))
    }

    @Test
    fun `QuickShape laesst sich auf Stifttaste und Modify legen`() {
        val s = GestureSettings().toggled(GestureFunction.QuickShape, GestureTrigger.StylusSecondary, true)
        assertEquals(GestureFunction.QuickShape, s.functionFor(GestureTrigger.StylusSecondary))
        assertTrue(s.isBound(GestureFunction.QuickShape, GestureTrigger.DrawHold), "Zeichnen und halten bleibt")
        assertTrue(s.conflicts.isEmpty())
        val tap = GestureSettings().toggled(GestureFunction.QuickShape, GestureTrigger.ModifyTap, true)
        assertEquals(setOf(GestureTrigger.ModifyTap), tap.conflicts, "□ tippen hat im Standard die Pipette")
        assertEquals(
            GestureFunction.QuickShape,
            tap.toggled(GestureFunction.Eyedropper, GestureTrigger.ModifyTap, false).functionFor(GestureTrigger.ModifyTap),
        )
    }

    @Test
    fun `Seitentasten mit Rueckgaengig und vorherigem Pinsel`() {
        assertTrue(GestureFunction.entries.filter { it.onPress }.all { GestureSettings().binding(it).triggers.isEmpty() }, "Standard aus")
        val s = GestureSettings().toggled(GestureFunction.Undo, GestureTrigger.StylusSecondary, true)
        assertEquals(GestureFunction.Undo, s.functionFor(GestureTrigger.StylusSecondary))
        val both = s.toggled(GestureFunction.PreviousBrush, GestureTrigger.StylusPrimary, true)
        assertEquals(setOf(GestureTrigger.StylusPrimary), both.conflicts, "Seitentaste 1 radiert im Standard")
        assertEquals(s, s.toggled(GestureFunction.Undo, GestureTrigger.Touch, true), "nur Seitentasten")
    }

    @Test
    fun `Haltezeit in Grenzen`() {
        val s = GestureSettings().withDelay(GestureFunction.Eyedropper, 10).withDelay(GestureFunction.QuickMenu, 9000)
        assertEquals(GestureSettings.MIN_DELAY_MS, s.delayMs(GestureFunction.Eyedropper))
        assertEquals(GestureSettings.MAX_DELAY_MS, s.delayMs(GestureFunction.QuickMenu))
    }

    @Test
    fun `QuickMenu-Sets hinzufuegen, belegen, loeschen`() {
        var s = GestureSettings()
        assertEquals(QuickAction.NewLayer, s.quickMenu.slots[0])
        s = s.addQuickMenu("Zwei")
        assertEquals(1, s.activeQuickMenu)
        assertEquals("Zwei", s.quickMenu.name)
        assertEquals(QuickAction.None, s.quickMenu.slots[5])
        s = s.withQuickMenu(1, s.quickMenu.withSlot(5, QuickAction.Transform))
        assertEquals(QuickAction.Transform, s.quickMenu.slots[5])
        assertEquals(QuickAction.FlipVertical, s.quickMenus[0].slots[5])
        s = s.deleteQuickMenu(1)
        assertEquals(1, s.quickMenus.size)
        assertEquals(0, s.activeQuickMenu)
        assertEquals(s, s.deleteQuickMenu(0), "das letzte bleibt")
        assertThrows(IllegalArgumentException::class.java) { QuickMenuSet("x", listOf(QuickAction.Undo)) }
    }

    @Test
    fun `Neue Profile sind leer, Umbenennen, Katalog nach Gruppen`() {
        var s = GestureSettings().addQuickMenu("Leer")
        assertTrue(s.quickMenu.slots.all { it == QuickAction.None }, "neues Profil: alle Felder leer")
        s = s.renameQuickMenu(1, "  Skizze  ")
        assertEquals("Skizze", s.quickMenu.name)
        assertEquals(s, s.renameQuickMenu(1, "   "), "leerer Name bleibt beim alten")
        assertEquals(s, s.renameQuickMenu(5, "x"))
        assertEquals(GestureSettings.MAX_NAME, s.renameQuickMenu(0, "x".repeat(80)).quickMenus[0].name.length)
        // Jede Aktion gehört zu genau einer Gruppe; nur "Leer" steht allein.
        assertEquals(listOf(QuickAction.None), QuickAction.entries.filter { it.category == QuickActionCategory.None })
        assertTrue(QuickAction.entries.size >= 50)
        assertEquals(QuickActionCategory.View, QuickAction.ProjectCanvas.category)
        assertEquals(QuickActionCategory.Guides, QuickAction.QuickShapeStroke.category)
        assertEquals(QuickActionCategory.Layers, QuickAction.LayerOpacity.category)
        assertEquals(QuickActionCategory.BrushColor, QuickAction.LassoFill.category)
        assertEquals(QuickActionCategory.View, QuickAction.ValueView.category)
    }

    @Test
    fun `Speichern und Laden, unlesbare Datei wird beiseitegelegt`() {
        val file = File(dir, "gestures.json")
        val store = GestureStore(file)
        assertEquals(GestureSettings(), store.load(), "ohne Datei: Standard")
        val s = GestureSettings(fingerPainting = false, palmRejection = PalmRejection.Fine)
            .toggled(GestureFunction.Smudge, GestureTrigger.Touch, true)
            .withDelay(GestureFunction.QuickShape, 800)
            .addQuickMenu("Mein Set")
        store.save(s)
        assertEquals(s, store.load())
        file.writeText("{ kaputt")
        assertEquals(GestureSettings(), store.load())
        assertTrue(File(dir, "gestures.json.unlesbar").exists())
        assertFalse(file.exists())
    }

    @Test
    fun `Ebenenauswahl ist standardmaessig aus und laesst sich belegen`() {
        val s = GestureSettings()
        assertTrue(s.binding(GestureFunction.LayerSelect).triggers.isEmpty())
        assertEquals(500, s.delayMs(GestureFunction.LayerSelect))
        val on = s.toggled(GestureFunction.Eyedropper, GestureTrigger.ModifyTouch, false)
            .toggled(GestureFunction.LayerSelect, GestureTrigger.ModifyTouch, true)
        assertEquals(GestureFunction.LayerSelect, on.functionFor(GestureTrigger.ModifyTouch))
        assertTrue(on.conflicts.isEmpty())
        // Gespeicherte Einstellungen ohne die neue Funktion: Standard (aus).
        assertEquals(GestureBinding(delayMs = 500), GestureSettings(bindings = emptyMap()).binding(GestureFunction.LayerSelect))
    }
}
