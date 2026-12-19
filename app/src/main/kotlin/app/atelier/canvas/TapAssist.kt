package app.atelier.canvas

import android.view.MotionEvent

/**
 * Tipp-Assistenz (R01 §3, „Erste Berührung"): Solange der erste Finger bzw. Stift liegt, zählen weitere Berührungen
 * nicht – gedacht bei Zittern, wenn die Hand die Leinwand zusätzlich streift. Weitere Zeiger werden aus den
 * Ereignissen entfernt, samt Mehrfingergesten. Hebt der erste ab, endet die Berührung, bis alle abgehoben haben.
 */
class TapAssist {
    private var firstId = INVALID
    private var ended = true

    /**
     * Das weiterzugebende Ereignis: [event] selbst, ein neues mit nur dem ersten Zeiger (der Aufrufer gibt es mit
     * [MotionEvent.recycle] frei, wenn es nicht [event] ist) oder null, wenn es nichts weiterzugeben gibt.
     */
    fun filter(event: MotionEvent): MotionEvent? {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                firstId = event.getPointerId(0)
                ended = false
                return event
            }
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT -> return event
        }
        if (ended || firstId == INVALID || event.findPointerIndex(firstId) < 0) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) reset()
            return null
        }
        return when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> null
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) != firstId) return null
                ended = true
                single(event, MotionEvent.ACTION_UP)
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) event else single(event, MotionEvent.ACTION_MOVE)
            MotionEvent.ACTION_UP -> {
                reset()
                event
            }
            MotionEvent.ACTION_CANCEL -> {
                reset()
                if (event.pointerCount == 1) event else single(event, MotionEvent.ACTION_CANCEL)
            }
            else -> if (event.pointerCount == 1) event else null
        }
    }

    private fun reset() {
        firstId = INVALID
        ended = true
    }

    /** Neues Ereignis nur mit dem ersten Zeiger, samt der historischen Samples. */
    private fun single(event: MotionEvent, action: Int): MotionEvent {
        val index = event.findPointerIndex(firstId)
        val props = arrayOf(MotionEvent.PointerProperties().also { event.getPointerProperties(index, it) })
        val history = if (action == MotionEvent.ACTION_MOVE) event.historySize else 0
        fun coordsAt(h: Int) = MotionEvent.PointerCoords().also {
            if (h < history) event.getHistoricalPointerCoords(index, h, it) else event.getPointerCoords(index, it)
        }
        val firstTime = if (history > 0) event.getHistoricalEventTime(0) else event.eventTime
        val out = MotionEvent.obtain(
            event.downTime, firstTime, action, 1, props, arrayOf(coordsAt(0)), event.metaState, event.buttonState,
            event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags,
        )
        for (h in 1..history) {
            val time = if (h < history) event.getHistoricalEventTime(h) else event.eventTime
            out.addBatch(time, arrayOf(coordsAt(h)), event.metaState)
        }
        return out
    }

    private companion object {
        const val INVALID = -1
    }
}
