package app.atelier.keys

import android.view.KeyEvent
import androidx.annotation.StringRes
import app.atelier.R

/** Was ein Tastaturkürzel auslöst (R01 §5). */
enum class KeyAction {
    Settings,
    Actions,
    Undo,
    Redo,
    Cut,
    Copy,
    Paste,
    CopyAll,
    Duplicate,
    Deselect,
    Clear,
    SwapColors,

    /** Malen; liegt Malen schon an, öffnet es die Pinselbibliothek. */
    Paint,
    Erase,
    BrushSize,
    HueSaturationBrightness,
    ColorBalance,
    Select,
    Transform,
    Layers,
    Colors,

    /** Modify-Knopf □ gehalten, solange die Taste unten ist. */
    Modify,
    QuickMenu,
    Fullscreen,
    DrawingGuide,

    /** Ansichtshilfen (Spec 13 §2.2). */
    MirrorView,
    ValueView,
    TraceLayers,
    UprightView,

    /** Im Transformieren: um einen Pixel verschieben. */
    Nudge,
}

/** Ein erkanntes Kürzel; [step] ist bei [KeyAction.BrushSize] die Änderung (Anteil), [dx]/[dy] beim Verschieben. */
data class KeyCommand(val action: KeyAction, val step: Float = 0f, val dx: Int = 0, val dy: Int = 0)

/**
 * Tastaturkürzel (R01 §5, Spec 02 Ergänzungen): ⌘ wird Strg, ⌥ wird Alt. Reine Zuordnung von Taste und
 * Umschaltern zur Aktion, getrennt von der Activity testbar. Die Übersicht für das System (Meta halten bzw.
 * Meta + /) kommt aus [overview].
 */
object KeyboardShortcuts {
    const val SIZE_STEP = 0.05f
    const val SIZE_STEP_FINE = 0.01f
    const val SIZE_STEP_COARSE = 0.10f

    /** Kürzel für [keyCode]; [transforming]: Pfeiltasten verschieben. Null, wenn die Taste nichts bedeutet. */
    fun command(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, transforming: Boolean = false): KeyCommand? {
        if (transforming && !ctrl && !alt) {
            arrow(keyCode)?.let { (dx, dy) -> return KeyCommand(KeyAction.Nudge, dx = dx * (if (shift) 10 else 1), dy = dy * (if (shift) 10 else 1)) }
        }
        if (ctrl) {
            return when (keyCode) {
                KeyEvent.KEYCODE_COMMA -> KeyCommand(KeyAction.Settings)
                KeyEvent.KEYCODE_K -> KeyCommand(KeyAction.Actions)
                KeyEvent.KEYCODE_Z -> KeyCommand(if (shift) KeyAction.Redo else KeyAction.Undo)
                KeyEvent.KEYCODE_X -> KeyCommand(KeyAction.Cut)
                KeyEvent.KEYCODE_C -> KeyCommand(KeyAction.Copy)
                KeyEvent.KEYCODE_V -> KeyCommand(KeyAction.Paste)
                KeyEvent.KEYCODE_A -> KeyCommand(KeyAction.CopyAll)
                KeyEvent.KEYCODE_J -> KeyCommand(KeyAction.Duplicate)
                KeyEvent.KEYCODE_D -> KeyCommand(KeyAction.Deselect)
                KeyEvent.KEYCODE_DEL -> KeyCommand(KeyAction.Clear)
                KeyEvent.KEYCODE_U -> KeyCommand(KeyAction.HueSaturationBrightness)
                KeyEvent.KEYCODE_B -> KeyCommand(KeyAction.ColorBalance)
                KeyEvent.KEYCODE_0 -> KeyCommand(KeyAction.Fullscreen)
                KeyEvent.KEYCODE_SEMICOLON -> KeyCommand(KeyAction.DrawingGuide)
                KeyEvent.KEYCODE_LEFT_BRACKET -> KeyCommand(KeyAction.BrushSize, -SIZE_STEP_FINE)
                KeyEvent.KEYCODE_RIGHT_BRACKET -> KeyCommand(KeyAction.BrushSize, SIZE_STEP_FINE)
                else -> null
            }
        }
        if (alt) return if (keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) KeyCommand(KeyAction.Modify) else null
        val step = if (shift) SIZE_STEP_COARSE else SIZE_STEP
        return when (keyCode) {
            KeyEvent.KEYCODE_X -> KeyCommand(KeyAction.SwapColors)
            KeyEvent.KEYCODE_B -> KeyCommand(KeyAction.Paint)
            KeyEvent.KEYCODE_E -> KeyCommand(KeyAction.Erase)
            KeyEvent.KEYCODE_LEFT_BRACKET -> KeyCommand(KeyAction.BrushSize, -step)
            KeyEvent.KEYCODE_RIGHT_BRACKET -> KeyCommand(KeyAction.BrushSize, step)
            KeyEvent.KEYCODE_S -> KeyCommand(KeyAction.Select)
            KeyEvent.KEYCODE_V -> KeyCommand(KeyAction.Transform)
            KeyEvent.KEYCODE_L -> KeyCommand(KeyAction.Layers)
            KeyEvent.KEYCODE_C -> KeyCommand(KeyAction.Colors)
            KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> KeyCommand(KeyAction.Modify)
            KeyEvent.KEYCODE_SPACE -> KeyCommand(KeyAction.QuickMenu)
            KeyEvent.KEYCODE_F -> KeyCommand(KeyAction.MirrorView)
            KeyEvent.KEYCODE_G -> KeyCommand(KeyAction.ValueView)
            KeyEvent.KEYCODE_T -> KeyCommand(KeyAction.TraceLayers)
            KeyEvent.KEYCODE_R -> KeyCommand(KeyAction.UprightView)
            else -> null
        }
    }

    private fun arrow(keyCode: Int): Pair<Int, Int>? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> -1 to 0
        KeyEvent.KEYCODE_DPAD_RIGHT -> 1 to 0
        KeyEvent.KEYCODE_DPAD_UP -> 0 to -1
        KeyEvent.KEYCODE_DPAD_DOWN -> 0 to 1
        else -> null
    }

    /** Eintrag der Übersicht: Beschriftung, Taste und Umschalter (KeyEvent.META_*). */
    data class Entry(@StringRes val label: Int, val keyCode: Int, val modifiers: Int = 0)

    /** Übersicht, gruppiert wie im Handbuch: Allgemein, Bearbeiten, Werkzeuge. */
    val overview: List<Pair<Int, List<Entry>>> = listOf(
        R.string.keys_group_general to listOf(
            Entry(R.string.keys_settings, KeyEvent.KEYCODE_COMMA, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_actions, KeyEvent.KEYCODE_K, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_fullscreen, KeyEvent.KEYCODE_0, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_drawing_guide, KeyEvent.KEYCODE_SEMICOLON, KeyEvent.META_CTRL_ON),
            Entry(R.string.view_mirror, KeyEvent.KEYCODE_F),
            Entry(R.string.view_values, KeyEvent.KEYCODE_G),
            Entry(R.string.view_trace, KeyEvent.KEYCODE_T),
            Entry(R.string.view_upright, KeyEvent.KEYCODE_R),
            Entry(R.string.keys_layers, KeyEvent.KEYCODE_L),
            Entry(R.string.keys_colors, KeyEvent.KEYCODE_C),
            Entry(R.string.keys_quick_menu, KeyEvent.KEYCODE_SPACE),
        ),
        R.string.keys_group_edit to listOf(
            Entry(R.string.keys_undo, KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_redo, KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON),
            Entry(R.string.keys_cut, KeyEvent.KEYCODE_X, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_copy, KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_paste, KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_copy_all, KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_duplicate, KeyEvent.KEYCODE_J, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_deselect, KeyEvent.KEYCODE_D, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_clear, KeyEvent.KEYCODE_DEL, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_hsb, KeyEvent.KEYCODE_U, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_color_balance, KeyEvent.KEYCODE_B, KeyEvent.META_CTRL_ON),
        ),
        R.string.keys_group_tools to listOf(
            Entry(R.string.keys_paint, KeyEvent.KEYCODE_B),
            Entry(R.string.keys_erase, KeyEvent.KEYCODE_E),
            Entry(R.string.keys_select, KeyEvent.KEYCODE_S),
            Entry(R.string.keys_transform, KeyEvent.KEYCODE_V),
            Entry(R.string.keys_swap_colors, KeyEvent.KEYCODE_X),
            Entry(R.string.keys_size_down, KeyEvent.KEYCODE_LEFT_BRACKET),
            Entry(R.string.keys_size_up, KeyEvent.KEYCODE_RIGHT_BRACKET),
            Entry(R.string.keys_size_down_fine, KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_size_up_fine, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.META_CTRL_ON),
            Entry(R.string.keys_size_down_coarse, KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.META_SHIFT_ON),
            Entry(R.string.keys_size_up_coarse, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.META_SHIFT_ON),
            Entry(R.string.keys_modify, KeyEvent.KEYCODE_M),
        ),
    )
}
