package app.atelier.core.input

import kotlin.math.exp
import kotlin.math.hypot

/**
 * Druck für Finger (Spec 13 §2.1): langsam = kräftig, schnell = leicht. [influence] 0..1 bestimmt, wie weit der Druck
 * bei schnellen Strichen sinkt. Der Strich läuft über [RAMP_NANOS] ein und nach dem Abheben in der Bewegungsrichtung
 * aus ([tail]). Ein Zeiger zur Zeit; pro Sample wird nichts allokiert.
 */
class FingerPressure {
    var enabled = false
    var influence = DEFAULT_INFLUENCE

    /** Pixel je dp: die Geschwindigkeit zählt unabhängig von der Pixeldichte. */
    var density = 1f

    private var pointer = -1
    private var startNanos = 0L
    private var lastNanos = 0L
    private var lastX = 0f
    private var lastY = 0f

    // Geglättete Geschwindigkeit in Pixeln pro Sekunde.
    private var vx = 0f
    private var vy = 0f

    var pressure = 1f
        private set

    fun shape(id: Int, phase: InputPhase, x: Float, y: Float, timestampNanos: Long): Float {
        if (phase == InputPhase.Down) {
            pointer = id
            startNanos = timestampNanos
            vx = 0f
            vy = 0f
        } else if (id == pointer) {
            val dt = (timestampNanos - lastNanos) / 1e9f
            // Beim Abheben ruht der Finger rechnerisch: die Geschwindigkeit der letzten Bewegung zählt weiter.
            if (dt > 0f && phase == InputPhase.Move) {
                val k = 1f - exp(-dt / SMOOTHING_SECONDS)
                vx += ((x - lastX) / dt - vx) * k
                vy += ((y - lastY) / dt - vy) * k
            }
        } else {
            return 1f
        }
        lastNanos = timestampNanos
        lastX = x
        lastY = y
        val speed = hypot(vx, vy) / density
        val fast = ((speed - SLOW_DP) / (FAST_DP - SLOW_DP)).coerceIn(0f, 1f)
        val ramp = ((timestampNanos - startNanos).toFloat() / RAMP_NANOS).coerceIn(0f, 1f)
        pressure = ((1f - influence.coerceIn(0f, 1f) * fast) * (RAMP_START + (1f - RAMP_START) * ramp)).coerceIn(MIN_PRESSURE, 1f)
        return pressure
    }

    /**
     * Auslauf: Punkte hinter dem Abheben, je weiter, je schneller der Finger war. Ein langsam beendeter Strich hat keinen.
     * [emit] bekommt Lage, Druck und Zeit; der letzte Punkt hat Druck 0.
     */
    fun tail(id: Int, emit: (x: Float, y: Float, pressure: Float, timestampNanos: Long) -> Unit) {
        if (id != pointer) return
        pointer = -1
        val speed = hypot(vx, vy)
        val length = (speed * TAIL_SECONDS).coerceAtMost(MAX_TAIL_DP * density)
        if (length < MIN_TAIL_DP * density) return
        for (i in 1..TAIL_POINTS) {
            val t = i / TAIL_POINTS.toFloat()
            emit(
                lastX + vx / speed * length * t,
                lastY + vy / speed * length * t,
                pressure * (1f - t),
                lastNanos + (TAIL_SECONDS * 1e9f * t).toLong(),
            )
        }
    }

    companion object {
        const val DEFAULT_INFLUENCE = 0.7f
        const val RAMP_NANOS = 60_000_000L
        const val RAMP_START = 0.3f
        const val TAIL_POINTS = 4
        const val MAX_TAIL_DP = 24f
        private const val MIN_TAIL_DP = 2f
        private const val TAIL_SECONDS = 0.016f
        private const val SMOOTHING_SECONDS = 0.05f
        private const val MIN_PRESSURE = 0.02f

        /** Bis hier zählt eine Bewegung als langsam, ab [FAST_DP] als ganz schnell (dp pro Sekunde). */
        private const val SLOW_DP = 100f
        private const val FAST_DP = 1800f
    }
}
