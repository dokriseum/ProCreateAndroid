package app.atelier.keys

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class KeyboardShortcutsTest {
    private fun cmd(key: Int, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false, transforming: Boolean = false) =
        KeyboardShortcuts.command(key, ctrl, shift, alt, transforming)

    @Test
    fun `Strg-Kuerzel nach Handbuch`() {
        assertEquals(KeyAction.Undo, cmd(KeyEvent.KEYCODE_Z, ctrl = true)?.action)
        assertEquals(KeyAction.Redo, cmd(KeyEvent.KEYCODE_Z, ctrl = true, shift = true)?.action)
        assertEquals(KeyAction.Settings, cmd(KeyEvent.KEYCODE_COMMA, ctrl = true)?.action)
        assertEquals(KeyAction.Actions, cmd(KeyEvent.KEYCODE_K, ctrl = true)?.action)
        assertEquals(KeyAction.CopyAll, cmd(KeyEvent.KEYCODE_A, ctrl = true)?.action)
        assertEquals(KeyAction.Duplicate, cmd(KeyEvent.KEYCODE_J, ctrl = true)?.action)
        assertEquals(KeyAction.Clear, cmd(KeyEvent.KEYCODE_DEL, ctrl = true)?.action)
        assertEquals(KeyAction.Fullscreen, cmd(KeyEvent.KEYCODE_0, ctrl = true)?.action)
        assertEquals(KeyAction.DrawingGuide, cmd(KeyEvent.KEYCODE_SEMICOLON, ctrl = true)?.action)
        assertEquals(KeyAction.ColorBalance, cmd(KeyEvent.KEYCODE_B, ctrl = true)?.action)
    }

    @Test
    fun `Einzeltasten waehlen Werkzeuge und Panels`() {
        assertEquals(KeyAction.Paint, cmd(KeyEvent.KEYCODE_B)?.action)
        assertEquals(KeyAction.Erase, cmd(KeyEvent.KEYCODE_E)?.action)
        assertEquals(KeyAction.Select, cmd(KeyEvent.KEYCODE_S)?.action)
        assertEquals(KeyAction.Transform, cmd(KeyEvent.KEYCODE_V)?.action)
        assertEquals(KeyAction.Layers, cmd(KeyEvent.KEYCODE_L)?.action)
        assertEquals(KeyAction.Colors, cmd(KeyEvent.KEYCODE_C)?.action)
        assertEquals(KeyAction.SwapColors, cmd(KeyEvent.KEYCODE_X)?.action)
        assertEquals(KeyAction.QuickMenu, cmd(KeyEvent.KEYCODE_SPACE)?.action)
        assertEquals(KeyAction.Modify, cmd(KeyEvent.KEYCODE_M)?.action)
        assertEquals(KeyAction.Modify, cmd(KeyEvent.KEYCODE_ALT_LEFT, alt = true)?.action)
        assertEquals(KeyAction.MirrorView, cmd(KeyEvent.KEYCODE_F)?.action)
        assertEquals(KeyAction.ValueView, cmd(KeyEvent.KEYCODE_G)?.action)
        assertEquals(KeyAction.TraceLayers, cmd(KeyEvent.KEYCODE_T)?.action)
        assertEquals(KeyAction.UprightView, cmd(KeyEvent.KEYCODE_R)?.action)
        assertNull(cmd(KeyEvent.KEYCODE_Q))
        assertNull(cmd(KeyEvent.KEYCODE_Q, ctrl = true))
    }

    @Test
    fun `Pinselgroesse in drei Stufen`() {
        assertEquals(-0.05f, cmd(KeyEvent.KEYCODE_LEFT_BRACKET)!!.step, 1e-6f)
        assertEquals(0.05f, cmd(KeyEvent.KEYCODE_RIGHT_BRACKET)!!.step, 1e-6f)
        assertEquals(0.01f, cmd(KeyEvent.KEYCODE_RIGHT_BRACKET, ctrl = true)!!.step, 1e-6f)
        assertEquals(-0.10f, cmd(KeyEvent.KEYCODE_LEFT_BRACKET, shift = true)!!.step, 1e-6f)
    }

    @Test
    fun `Pfeiltasten verschieben nur beim Transformieren`() {
        assertNull(cmd(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(KeyCommand(KeyAction.Nudge, dx = -1), cmd(KeyEvent.KEYCODE_DPAD_LEFT, transforming = true))
        assertEquals(KeyCommand(KeyAction.Nudge, dy = 10), cmd(KeyEvent.KEYCODE_DPAD_DOWN, shift = true, transforming = true))
        // Auch beim Transformieren bleibt V ein Kürzel.
        assertEquals(KeyAction.Transform, cmd(KeyEvent.KEYCODE_V, transforming = true)?.action)
    }

    @Test
    fun `Uebersicht enthaelt jedes Kuerzel genau einmal`() {
        val all = KeyboardShortcuts.overview.flatMap { it.second }
        assertEquals(all.size, all.map { it.keyCode to it.modifiers }.toSet().size)
        for (e in all) {
            val ctrl = e.modifiers and KeyEvent.META_CTRL_ON != 0
            val shift = e.modifiers and KeyEvent.META_SHIFT_ON != 0
            assert(cmd(e.keyCode, ctrl = ctrl, shift = shift) != null) { "Eintrag ohne Wirkung: ${e.keyCode}" }
        }
    }
}
