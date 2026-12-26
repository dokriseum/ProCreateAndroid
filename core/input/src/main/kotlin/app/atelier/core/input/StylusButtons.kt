package app.atelier.core.input

/**
 * Drücken der Seitentasten, auch beim Schweben (Spec 13 §2.1). Je nach Hersteller kommt eine Taste im `buttonState` der
 * Stift-Events, als Tastendruck oder auf beiden Wegen; [DUPLICATE_MS] hält doppelte Meldungen auseinander.
 */
class StylusButtons(private val onPress: (button: Int) -> Unit) {
    private var held = 0
    private val lastMs = LongArray(2) { Long.MIN_VALUE / 2 }

    /** Zustand der Tasten als [InputFlags.STYLUS_PRIMARY] und [InputFlags.STYLUS_SECONDARY]. */
    fun update(flags: Int, timeMs: Long) {
        val pressed = flags and held.inv()
        held = flags
        if (pressed and InputFlags.STYLUS_PRIMARY != 0) press(InputFlags.STYLUS_PRIMARY, timeMs)
        if (pressed and InputFlags.STYLUS_SECONDARY != 0) press(InputFlags.STYLUS_SECONDARY, timeMs)
    }

    fun press(button: Int, timeMs: Long) {
        val slot = if (button == InputFlags.STYLUS_PRIMARY) 0 else 1
        if (timeMs - lastMs[slot] < DUPLICATE_MS) return
        lastMs[slot] = timeMs
        onPress(button)
    }

    private companion object {
        const val DUPLICATE_MS = 80L
    }
}
