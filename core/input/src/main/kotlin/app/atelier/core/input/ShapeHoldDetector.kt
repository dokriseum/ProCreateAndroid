package app.atelier.core.input

import kotlin.math.hypot

/**
 * QuickShape-Auslöser (Spec 08 §2): Der malende Zeiger hat sich ein Stück bewegt und liegt danach [delayMs] lang
 * ruhig, also innerhalb von [stillRadiusPx] um denselben Punkt. Dann gilt der Strich als „gehalten" und wird zur Form.
 *
 * Stifte melden auch in Ruhe Bewegungen (Zittern), Finger dagegen gar nichts: deshalb prüfen [move] und [poll]
 * beide die Frist. Je Strich wird höchstens einmal ausgelöst. Nur auf dem Main-Thread benutzen.
 */
class ShapeHoldDetector(
    private val stillRadiusPx: Float,
    private val minTravelPx: Float,
    /** Haltezeit; 0 oder weniger schaltet QuickShape aus. */
    var delayMs: Long = DEFAULT_DELAY_MS,
) {
    /** Zeiger des laufenden Strichs, -1 ohne. */
    var pointerId = -1
        private set
    var tool = ToolType.Unknown
        private set

    /** Ausgelöst: der Strich ist zur Form geworden, bis der Zeiger abhebt. */
    var fired = false
        private set

    private var travel = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var anchorTime = 0L

    /** true, solange ein ruhiger Zeiger ohne weitere Ereignisse noch auslösen kann: dann zur [deadline] [poll]en. */
    val armed: Boolean get() = pointerId >= 0 && !fired && delayMs > 0 && travel >= minTravelPx

    val deadline: Long get() = anchorTime + delayMs

    fun down(id: Int, tool: ToolType, x: Float, y: Float, timeMs: Long) {
        pointerId = id
        this.tool = tool
        fired = false
        travel = 0f
        lastX = x
        lastY = y
        anchorX = x
        anchorY = y
        anchorTime = timeMs
    }

    /** Neue Lage des Zeigers; true, wenn damit die Haltezeit erreicht ist (dann einmal auslösen). */
    fun move(id: Int, x: Float, y: Float, timeMs: Long): Boolean {
        if (id != pointerId || fired) return false
        travel += hypot(x - lastX, y - lastY)
        lastX = x
        lastY = y
        if (hypot(x - anchorX, y - anchorY) > stillRadiusPx) {
            anchorX = x
            anchorY = y
            anchorTime = timeMs
            return false
        }
        return poll(timeMs)
    }

    /** true, wenn der Zeiger jetzt lange genug ruhig liegt (einmal je Strich). */
    fun poll(timeMs: Long): Boolean {
        if (!armed || timeMs < deadline) return false
        fired = true
        return true
    }

    fun reset() {
        pointerId = -1
        fired = false
        travel = 0f
    }

    companion object {
        /** Standard-Haltezeit (Spec 08 §2: 0,4 s). */
        const val DEFAULT_DELAY_MS = 400L
    }
}
