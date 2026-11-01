package app.atelier.core.input

import android.view.MotionEvent

/**
 * Verteilt die Berührungen der Leinwand auf Malen und Gesten (Architektur §7, Spec 02 §3.2).
 *
 * - Stift und Radierer malen immer.
 * - Finger malen, bis ein zweiter Finger dazukommt ([GestureRecognizer]); dann wird ihr Strich verworfen.
 * - Handflächenerkennung: Solange der Stift die Leinwand berührt oder darüber schwebt, zählen Finger nicht.
 *   Kontakte mit einer Kontaktfläche über [palmMajorPx] gelten als Handballen; ein schon malender wird verworfen.
 *   Vom System verworfene Kontakte (`FLAG_CANCELED`, `ACTION_CANCEL`) beenden Strich und Geste ohne Wirkung.
 *
 * Nur auf dem Main-Thread benutzen.
 */
class CanvasTouchRouter(
    private val sampler: MotionEventSampler,
    gestures: GestureListener,
    touchSlopPx: Float,
    private val palmMajorPx: Float,
) {
    private val recognizer = GestureRecognizer(touchSlopPx, gestures, onStrokeAbandoned = ::abandon)

    private var stylusNear = false
    private var eventNanos = 0L

    /** Finger, die weder malen noch zu Gesten zählen (Handballen, Finger neben dem Stift). */
    private val ignored = HashSet<Int>()

    /** Finger, deren Strich gerade auf der Leinwand entsteht. */
    private val painting = HashSet<Int>()

    init {
        sampler.pointerFilter = ::forwards
    }

    /** Siehe [GestureRecognizer.awaitingHold]: dann zur [holdDeadline] [poll] aufrufen. */
    val awaitingHold: Boolean get() = recognizer.awaitingHold
    val holdDeadline: Long get() = recognizer.holdDeadline

    fun poll(timeMs: Long) = recognizer.poll(timeMs)

    fun process(event: MotionEvent, predicted: MotionEvent? = null): Boolean {
        eventNanos = event.eventTime * NANOS_PER_MILLI
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    ignored.clear()
                    painting.clear()
                }
                pointerDown(event, event.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) {
                val id = event.getPointerId(i)
                if (!isFinger(event, i) || id in ignored) continue
                if (isPalm(event, i)) {
                    rejectPalm(id)
                } else {
                    recognizer.pointerMove(id, event.getX(i), event.getY(i), event.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = event.actionIndex
                if (isStylus(event, i)) {
                    stylusNear = false
                } else if (isFinger(event, i) && event.getPointerId(i) !in ignored) {
                    if (event.flags and FLAG_CANCELED != 0) {
                        recognizer.cancel()
                    } else {
                        recognizer.pointerUp(event.getPointerId(i), event.eventTime)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> recognizer.cancel()
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> if (isStylus(event, 0)) stylusNear = true
            MotionEvent.ACTION_HOVER_EXIT -> stylusNear = false
        }
        val handled = sampler.process(event, predicted)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            val id = event.getPointerId(event.actionIndex)
            ignored -= id
            painting -= id
        }
        return handled
    }

    private fun pointerDown(event: MotionEvent, index: Int) {
        val id = event.getPointerId(index)
        when {
            isStylus(event, index) -> {
                stylusNear = true
                // Der Stift hat Vorrang: Fingerstriche und Gesten verwerfen (die Hand lag zuerst auf).
                recognizer.cancel()
                for (finger in painting) sampler.cancelPointer(finger, ToolType.Finger, eventNanos)
                for (i in 0 until event.pointerCount) {
                    if (isFinger(event, i)) ignored += event.getPointerId(i)
                }
                painting.clear()
            }
            isFinger(event, index) -> {
                if (stylusNear || isPalm(event, index)) {
                    ignored += id
                    return
                }
                recognizer.pointerDown(id, event.getX(index), event.getY(index), event.eventTime)
                if (!recognizer.isGesturePointer(id)) painting += id
            }
        }
    }

    private fun rejectPalm(id: Int) {
        ignored += id
        if (painting.remove(id)) sampler.cancelPointer(id, ToolType.Finger, eventNanos)
        if (recognizer.isGesturePointer(id)) recognizer.cancel()
    }

    private fun abandon(pointerId: Int) {
        if (painting.remove(pointerId)) sampler.cancelPointer(pointerId, ToolType.Finger, eventNanos)
    }

    private fun forwards(event: MotionEvent, index: Int): Boolean {
        if (!isFinger(event, index)) return true
        val id = event.getPointerId(index)
        return id !in ignored && !recognizer.isGesturePointer(id) &&
            // Ein Finger, der nicht malt (z. B. später dazugekommen), bleibt stumm.
            (id in painting || event.actionMasked == MotionEvent.ACTION_HOVER_MOVE)
    }

    private fun isFinger(event: MotionEvent, index: Int) = event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER

    private fun isStylus(event: MotionEvent, index: Int) = event.getToolType(index).let {
        it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun isPalm(event: MotionEvent, index: Int) = event.getTouchMajor(index) > palmMajorPx

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L

        /** `MotionEvent.FLAG_CANCELED` (API 33), siehe [MotionEventSampler]. */
        const val FLAG_CANCELED = 0x20
    }
}
