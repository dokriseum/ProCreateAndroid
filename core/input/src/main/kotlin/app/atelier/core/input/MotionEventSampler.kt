package app.atelier.core.input

import android.os.Build
import android.view.MotionEvent

/** Empfängt volle oder abgeschlossene Stapel. Der Stapel wird danach geleert und wiederverwendet. */
fun interface InputSink {
    fun consume(batch: InputSampleBatch)
}

/**
 * Zerlegt MotionEvents in Eingabe-Samples (Spec 02 §3.2, Architektur §7).
 *
 * - Historische Samples (`getHistorical*`) werden immer übernommen, vor dem aktuellen Wert.
 * - Druck, Neigung (`AXIS_TILT`) und Azimut (`AXIS_ORIENTATION`) pro Sample, Seitentasten als Flags.
 * - Hover wird als eigene Phase gemeldet, `ACTION_CANCEL` und `FLAG_CANCELED` als [InputPhase.Cancel].
 * - Ein vorhergesagtes Event (Spec 10 §3) wird mit [InputFlags.PREDICTED] im selben Stapel angehängt.
 *
 * Klassifizierung (Stift, Finger, Handballen) und Gesten folgen in M1-IN-02; hier werden alle Zeiger
 * mit ihrem Werkzeug weitergereicht. Pro Event wird nichts allokiert. Nur auf dem Main-Thread benutzen.
 */
class MotionEventSampler(
    capacity: Int = DEFAULT_CAPACITY,
    private val sink: InputSink,
) {
    private val batch = InputSampleBatch(capacity)

    /** Nur Zeiger, für die das true liefert, werden weitergegeben (z. B. keine Gesten-Finger, keine Handballen). */
    var pointerFilter: (event: MotionEvent, index: Int) -> Boolean = { _, _ -> true }

    /** Zusätzliche Flags für den Beginn eines Strichs (Gestensteuerung: [InputFlags.TOOL_SMUDGE] usw.). */
    var downFlags: (event: MotionEvent, index: Int) -> Int = { _, _ -> 0 }

    /** Globale Druckkurve und Spitzen-Anbindung (Spec 02 §4.2); wirkt nur auf Stift-Samples. */
    val pressure = PressureShaping()

    /** Verwirft den Strich eines Zeigers, etwa wenn seine Berührung zur Geste wird oder ein Handballen ist. */
    fun cancelPointer(pointerId: Int, tool: ToolType, timestampNanos: Long) {
        batch.add(timestampNanos, 0f, 0f, 0f, 0f, 0f, pointerId, tool, InputPhase.Cancel, 0)
        flush()
    }

    /** QuickShape (Spec 08 §2): Strich des Zeigers zur Form machen bzw. mit [perfect] die Form perfekt machen. */
    fun sendShape(pointerId: Int, tool: ToolType, perfect: Boolean, timestampNanos: Long) {
        val flags = if (perfect) InputFlags.SHAPE_PERFECT else 0
        batch.add(timestampNanos, 0f, 0f, 0f, 0f, 0f, pointerId, tool, InputPhase.Shape, flags)
        flush()
    }

    /**
     * Verarbeitet ein Event und gibt alle entstandenen Samples an den [sink] weiter. false = Event ignoriert.
     * [predicted] (z. B. von MotionEventPredictor) wird nur bei Down und Move übernommen; danach ist es frei.
     */
    fun process(event: MotionEvent, predicted: MotionEvent? = null): Boolean {
        val buttons = buttonFlags(event.buttonState)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                addCurrent(event, event.actionIndex, InputPhase.Down, buttons or downFlags(event, event.actionIndex))

            MotionEvent.ACTION_MOVE -> addAllWithHistory(event, InputPhase.Move, buttons)

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val canceled = event.flags and FLAG_CANCELED != 0
                addCurrent(event, event.actionIndex, if (canceled) InputPhase.Cancel else InputPhase.Up, buttons)
            }

            MotionEvent.ACTION_CANCEL ->
                for (i in 0 until event.pointerCount) addCurrent(event, i, InputPhase.Cancel, buttons)

            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE ->
                addAllWithHistory(event, InputPhase.Hover, buttons)

            MotionEvent.ACTION_HOVER_EXIT -> addCurrent(event, 0, InputPhase.HoverExit, buttons)

            else -> return false
        }
        if (predicted != null && event.actionMasked.let { it == MotionEvent.ACTION_DOWN || it == MotionEvent.ACTION_MOVE }) {
            addPredicted(predicted, buttons)
        }
        flush()
        return true
    }

    /** Nur der jüngste Punkt jedes Zeigers: die Vorhersage ersetzt sich bei jedem Event vollständig. */
    private fun addPredicted(predicted: MotionEvent, buttons: Int) {
        for (i in 0 until predicted.pointerCount) {
            addCurrent(predicted, i, InputPhase.Move, buttons or InputFlags.PREDICTED)
        }
    }

    private fun addAllWithHistory(event: MotionEvent, phase: InputPhase, buttons: Int) {
        for (h in 0 until event.historySize) {
            val time = historicalTimeNanos(event, h)
            for (i in 0 until event.pointerCount) {
                add(
                    timestampNanos = time,
                    x = event.getHistoricalX(i, h),
                    y = event.getHistoricalY(i, h),
                    pressure = event.getHistoricalPressure(i, h),
                    tilt = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h),
                    orientation = event.getHistoricalOrientation(i, h),
                    event = event,
                    index = i,
                    phase = phase,
                    flags = buttons or InputFlags.HISTORICAL,
                )
            }
        }
        for (i in 0 until event.pointerCount) addCurrent(event, i, phase, buttons)
    }

    private fun addCurrent(event: MotionEvent, index: Int, phase: InputPhase, buttons: Int) {
        add(
            timestampNanos = timeNanos(event),
            x = event.getX(index),
            y = event.getY(index),
            pressure = event.getPressure(index),
            tilt = event.getAxisValue(MotionEvent.AXIS_TILT, index),
            orientation = event.getOrientation(index),
            event = event,
            index = index,
            phase = phase,
            flags = buttons,
        )
    }

    private fun add(
        timestampNanos: Long,
        x: Float,
        y: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        event: MotionEvent,
        index: Int,
        phase: InputPhase,
        flags: Int,
    ) {
        if (!pointerFilter(event, index)) return
        if (batch.isFull) flush()
        val id = event.getPointerId(index)
        val tool = toolTypeOf(event.getToolType(index))
        val shaped = if (flags and InputFlags.PREDICTED != 0) this.pressure.curve.map(pressure)
            else this.pressure.shape(id, tool, phase, pressure, timestampNanos)
        batch.add(timestampNanos, x, y, shaped, tilt, orientation, id, tool, phase, flags)
    }

    private fun flush() {
        if (batch.isEmpty) return
        sink.consume(batch)
        batch.clear()
    }

    // Nanosekunden-Zeitstempel gibt es öffentlich erst ab API 34, davor nur Millisekunden.
    private fun timeNanos(event: MotionEvent): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            event.eventTimeNanos
        } else {
            event.eventTime * NANOS_PER_MILLI
        }

    private fun historicalTimeNanos(event: MotionEvent, pos: Int): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            event.getHistoricalEventTimeNanos(pos)
        } else {
            event.getHistoricalEventTime(pos) * NANOS_PER_MILLI
        }

    companion object {
        /** Reicht für ein Event mit typischer Bündelung (bis ~20 historische Samples × mehrere Zeiger). */
        const val DEFAULT_CAPACITY = 128

        /** `MotionEvent.FLAG_CANCELED` (API 33): ACTION_POINTER_UP eines verworfenen Kontakts, z. B. Handballen. */
        private const val FLAG_CANCELED = 0x20
        private const val NANOS_PER_MILLI = 1_000_000L

        fun toolTypeOf(androidToolType: Int): ToolType = when (androidToolType) {
            MotionEvent.TOOL_TYPE_FINGER -> ToolType.Finger
            MotionEvent.TOOL_TYPE_STYLUS -> ToolType.Stylus
            MotionEvent.TOOL_TYPE_ERASER -> ToolType.Eraser
            MotionEvent.TOOL_TYPE_MOUSE -> ToolType.Mouse
            else -> ToolType.Unknown
        }

        fun buttonFlags(buttonState: Int): Int {
            var flags = 0
            if (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0) flags = flags or InputFlags.STYLUS_PRIMARY
            if (buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY != 0) flags = flags or InputFlags.STYLUS_SECONDARY
            return flags
        }
    }
}
