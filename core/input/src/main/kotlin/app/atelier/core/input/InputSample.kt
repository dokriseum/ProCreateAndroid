package app.atelier.core.input

/** Werkzeug eines Zeigers; [code] entspricht `atelier::ToolType` im Native-Kern. */
enum class ToolType(val code: Int) {
    Unknown(0),
    Finger(1),
    Stylus(2),

    /** Stift-Rückseite. */
    Eraser(3),
    Mouse(4),
}

/** Abschnitt eines Kontakts; [code] entspricht `atelier::InputPhase` im Native-Kern. */
enum class InputPhase(val code: Int) {
    Down(0),
    Move(1),
    Up(2),

    /** Kontakt verworfen (z. B. Handballen erkannt): Strich zurücknehmen. */
    Cancel(3),

    /** Stift über dem Display ohne Kontakt. */
    Hover(4),
    HoverExit(5),

    /** QuickShape (Spec 08 §2): Strich des Zeigers in eine Form umwandeln; Lage und Druck zählen nicht. */
    Shape(6),
}

/** Bitmaske im Feld `flags`; entspricht `atelier::InputFlags`. */
object InputFlags {
    /** Aus `getHistorical*`: zwischen zwei Events gebündelt. */
    const val HISTORICAL = 1 shl 0
    const val STYLUS_PRIMARY = 1 shl 1
    const val STYLUS_SECONDARY = 1 shl 2

    /** Vorhergesagt, nicht gemessen: nur zur Anzeige, vom nächsten echten Sample ersetzt. */
    const val PREDICTED = 1 shl 3

    /** Nur [InputPhase.Shape]: perfekte Form und Drehen in 15°-Schritten (zweiter Finger). */
    const val SHAPE_PERFECT = 1 shl 4

    /** Nur [InputPhase.Down], Gestensteuerung (Spec 02 §3.1): dieser Strich wischt, radiert bzw. zeichnet assistiert. */
    const val TOOL_SMUDGE = 1 shl 5
    const val TOOL_ERASE = 1 shl 6
    const val ASSISTED = 1 shl 7
}

/**
 * Speicherlayout eines Samples, identisch mit `atelier::InputSample` (native/engine/include/atelier/input.h).
 * Änderungen nur paarweise; der Native-Kern prüft das Layout per static_assert.
 */
object InputSampleLayout {
    const val SIZE_BYTES = 48
    const val TIMESTAMP_NANOS = 0
    const val X = 8
    const val Y = 12
    const val PRESSURE = 16
    const val TILT = 20
    const val ORIENTATION = 24
    const val POINTER_ID = 28
    const val TOOL = 32
    const val PHASE = 36
    const val FLAGS = 40
    const val BARREL_ROLL = 44
}
