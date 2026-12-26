package app.atelier.core.input

/**
 * Beginn und Ende von Kontakten (Spec 13 §2.1); ohne Android-Abhängigkeit und ohne Allokation pro Sample.
 *
 * Manche Stifte melden die Berührung schon knapp über dem Glas mit Druck 0. Kann der Stift Druck messen, wartet der
 * Strich deshalb auf den ersten Druck. Stifte ohne Drucksensor melden immer 0 und malen mit vollem Druck.
 * Außerdem merkt sich der Tracker zu jedem offenen Strich die letzte Lage: fehlt das Abheben, endet er dort.
 */
class ContactTracker {
    enum class Decision {
        /** Sample weitergeben. */
        Pass,

        /** Als Beginn des Strichs weitergeben: jetzt ist Druck da. */
        Begin,

        /** Mit vollem Druck weitergeben (Stift ohne Drucksensor). */
        FullPressure,

        /** Nicht weitergeben. */
        Drop,
    }

    private class Contact {
        var state = CLOSED
        var tool = ToolType.Unknown
        var device = NO_DEVICE
        var downFlags = 0
        var x = 0f
        var y = 0f
        var pressure = 0f
        var tilt = 0f
        var orientation = 0f
        var timestampNanos = 0L
    }

    private val contacts = Array(MAX_POINTERS) { Contact() }

    /** Der aktuelle Stift misst Druck: laut Gerät, oder weil er schon welchen gemeldet hat. */
    var measuresPressure = false
        private set
    private var stylusDevice = NO_DEVICE

    /** Eingabegerät des laufenden Events; Stift und Finger können zwei Geräte mit denselben Zeigernummern sein. */
    var eventDevice = NO_DEVICE

    /** Vor jedem Stift-Event: bei einem anderen Eingabegerät beginnt das Wissen über den Druck neu. */
    fun useDevice(id: Int, hasPressureAxis: () -> Boolean) {
        if (id == stylusDevice) return
        stylusDevice = id
        measuresPressure = hasPressureAxis()
    }

    fun onSample(id: Int, tool: ToolType, phase: InputPhase, pressure: Float, flags: Int): Decision {
        if (id !in 0 until MAX_POINTERS || (tool != ToolType.Stylus && tool != ToolType.Eraser)) {
            if (phase == InputPhase.Down) open(id, tool, flags)
            if (phase == InputPhase.Up || phase == InputPhase.Cancel) close(id)
            return Decision.Pass
        }
        val contact = contacts[id]
        if (flags and InputFlags.PREDICTED != 0) {
            return if (contact.state == WAITING) Decision.Drop else passOrFull(pressure)
        }
        return when (phase) {
            InputPhase.Down -> {
                if (pressure > 0f) measuresPressure = true
                open(id, tool, flags)
                if (pressure > 0f || !measuresPressure) {
                    passOrFull(pressure)
                } else {
                    contact.state = WAITING
                    Decision.Drop
                }
            }
            InputPhase.Move -> when {
                pressure > 0f -> {
                    measuresPressure = true
                    if (contact.state == WAITING) {
                        contact.state = OPEN
                        Decision.Begin
                    } else {
                        Decision.Pass
                    }
                }
                contact.state == WAITING -> Decision.Drop
                else -> passOrFull(pressure)
            }
            InputPhase.Up, InputPhase.Cancel -> {
                val waiting = contact.state == WAITING
                // Ein ganzer Kontakt ohne Druck, obwohl das Gerät eine Druckachse nennt: ihr nicht mehr glauben.
                if (waiting && phase == InputPhase.Up) measuresPressure = false
                close(id)
                if (waiting) Decision.Drop else passOrFull(pressure)
            }
            else -> Decision.Pass
        }
    }

    /** Flags vom Aufsetzen, für einen Strich, der erst später beginnt. */
    fun downFlags(id: Int): Int = contacts[id].downFlags

    /** Merkt sich die letzte gemessene Lage eines offenen Strichs. */
    fun remember(id: Int, x: Float, y: Float, pressure: Float, tilt: Float, orientation: Float, timestampNanos: Long) {
        val c = contacts.getOrNull(id)?.takeIf { it.state == OPEN } ?: return
        c.x = x
        c.y = y
        c.pressure = pressure
        c.tilt = tilt
        c.orientation = orientation
        c.timestampNanos = timestampNanos
    }

    fun isOpen(id: Int): Boolean = contacts.getOrNull(id)?.state == OPEN

    val anyOpen: Boolean get() = contacts.any { it.state == OPEN }

    /**
     * Schließt noch offene Kontakte und meldet jeden begonnenen Strich an [end]: alle, oder nur die von [device] und mit
     * [stylusOnly] nur die eines Stifts. Rückgabe: Anzahl der Striche.
     */
    fun closeAll(
        device: Int = NO_DEVICE,
        stylusOnly: Boolean = false,
        end: (id: Int, tool: ToolType, x: Float, y: Float, pressure: Float, tilt: Float, orientation: Float, timestampNanos: Long) -> Unit,
    ): Int {
        var count = 0
        for (id in contacts.indices) {
            val c = contacts[id]
            if (device != NO_DEVICE && c.device != device) continue
            if (stylusOnly && c.tool != ToolType.Stylus && c.tool != ToolType.Eraser) continue
            if (c.state == OPEN) {
                count++
                c.state = CLOSED
                end(id, c.tool, c.x, c.y, c.pressure, c.tilt, c.orientation, c.timestampNanos)
            }
            c.state = CLOSED
        }
        return count
    }

    fun close(id: Int) {
        contacts.getOrNull(id)?.state = CLOSED
    }

    private fun open(id: Int, tool: ToolType, flags: Int) {
        val c = contacts.getOrNull(id) ?: return
        c.state = OPEN
        c.tool = tool
        c.device = eventDevice
        c.downFlags = flags
    }

    private fun passOrFull(pressure: Float): Decision =
        if (pressure <= 0f && !measuresPressure) Decision.FullPressure else Decision.Pass

    companion object {
        const val NO_DEVICE = Int.MIN_VALUE
        private const val MAX_POINTERS = 32
        private const val CLOSED = 0
        private const val WAITING = 1
        private const val OPEN = 2
    }
}
