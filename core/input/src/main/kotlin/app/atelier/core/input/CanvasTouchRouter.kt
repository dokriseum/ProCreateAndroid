package app.atelier.core.input

import android.view.MotionEvent

/**
 * Verteilt die Berührungen der Leinwand auf Malen und Gesten (Architektur §7, Spec 02 §3.2).
 *
 * - Stift und Radierer malen immer.
 * - Finger malen, bis ein zweiter Finger dazukommt ([GestureRecognizer]); dann wird ihr Strich verworfen.
 * - Handflächenerkennung: Solange der Stift die Leinwand berührt oder darüber schwebt, zählen Finger nicht.
 *   Kontakte mit einer Kontaktfläche über [palmMajorPx] gelten als Handballen; ein schon malender wird verworfen.
 *   Vom System verworfene Kontakte (`FLAG_CANCELED`, `ACTION_CANCEL`) beenden Geste und Fingerstrich ohne Wirkung; ein
 *   Stiftstrich bleibt bei `ACTION_CANCEL` stehen ([MotionEventSampler]).
 * - Schwebt der Stift, ändern zwei Finger Größe und Deckkraft ([HoverAdjust]).
 * - QuickShape (Spec 08 §2): liegt der malende Zeiger nach einer Bewegung ruhig ([ShapeHoldDetector]), wird sein
 *   Strich zur Form. Ein Finger, der danach dazukommt, macht die Form perfekt statt eine Geste zu beginnen.
 * - Gestensteuerung (Spec 02 §3.1): [fingerPainting] aus bzw. [fingerOffWithStylus] nach dem ersten Stiftkontakt –
 *   dann malt ein Finger nicht, außer [strokeFlags] macht seinen Strich zum Wischen oder Radieren. [strokeFlags]
 *   liefert die Flags für den Beginn jedes Strichs (Werkzeug und gedrückte Stifttasten).
 *
 * Nur auf dem Main-Thread benutzen.
 */
class CanvasTouchRouter(
    private val sampler: MotionEventSampler,
    private val gestures: GestureListener,
    touchSlopPx: Float,
    /** Kontaktfläche (px), ab der ein Kontakt als Handballen gilt; unendlich = Handflächenerkennung nach Größe aus. */
    var palmMajorPx: Float,
) {
    /** Ein Finger malt (sonst nur Gesten). */
    var fingerPainting = true

    /** Nach dem ersten Stiftkontakt malt der Finger nicht mehr. */
    var fingerOffWithStylus = false

    /** Flags für den Beginn eines Strichs ([InputFlags.TOOL_SMUDGE] usw.) zu Werkzeug und `buttonState`. */
    var strokeFlags: (tool: ToolType, buttonState: Int) -> Int = { _, _ -> 0 }

    /** Ein Stift hat in dieser Sitzung die Leinwand berührt. */
    var stylusSeen = false
        private set

    private val recognizer = GestureRecognizer(touchSlopPx, gestures, onStrokeAbandoned = ::abandon)
    private val shapeHold = ShapeHoldDetector(stillRadiusPx = touchSlopPx * 0.4f, minTravelPx = touchSlopPx * 2f)

    /** Haltezeit für QuickShape in Millisekunden; 0 schaltet es aus. */
    var quickShapeDelayMs: Long
        get() = shapeHold.delayMs
        set(value) {
            shapeHold.delayMs = value
        }

    /** Der laufende Strich ist zur Form geworden (Zeiger liegt noch). */
    val shapeActive: Boolean get() = shapeHold.fired && shapeHold.pointerId >= 0

    private val hoverAdjust = HoverAdjust(touchSlopPx)
    private var stylusNear = false
    private var stylusDown = false

    /** Ende des Schwebens; setzt ein Finger auf, meldet das System es unmittelbar davor, auch wenn der Stift bleibt. */
    private var hoverExitMs = Long.MIN_VALUE / 2

    /** Zeiger des letzten Touch-Events: ein Abbruch kommt oft ohne sie an. */
    private var touching = 0
    private var eventNanos = 0L

    /** Finger, die weder malen noch zu Gesten zählen (Handballen, Finger neben dem Stift). */
    private val ignored = HashSet<Int>()

    /** Finger, deren Strich gerade auf der Leinwand entsteht. */
    private val painting = HashSet<Int>()

    init {
        sampler.pointerFilter = ::forwards
        sampler.downFlags = { event, index -> strokeFlags(toolTypeOf(event, index), event.buttonState) }
    }

    /** Halten einer Geste ([GestureRecognizer.awaitingHold]) oder eines Strichs (QuickShape) möglich: dann zur
     * [holdDeadline] [poll] aufrufen. */
    val awaitingHold: Boolean get() = recognizer.awaitingHold || shapeHold.armed
    val holdDeadline: Long
        get() = when {
            recognizer.awaitingHold && shapeHold.armed -> minOf(recognizer.holdDeadline, shapeHold.deadline)
            shapeHold.armed -> shapeHold.deadline
            else -> recognizer.holdDeadline
        }

    /** Die App übernimmt die laufende Berührung selbst (Halten = Pipette usw.): Strich und Geste verwerfen. */
    fun takeOver() {
        recognizer.cancel()
        shapeHold.reset()
        painting.clear()
        sampler.discardAll()
    }

    fun poll(timeMs: Long) {
        recognizer.poll(timeMs)
        if (shapeHold.poll(timeMs) && sampler.isStroking(shapeHold.pointerId)) {
            sampler.sendShape(shapeHold.pointerId, shapeHold.tool, perfect = false, timestampNanos = timeMs * NANOS_PER_MILLI)
        }
    }

    fun process(event: MotionEvent, predicted: MotionEvent? = null): Boolean {
        eventNanos = event.eventTime * NANOS_PER_MILLI
        var shapeNow = false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    ignored.clear()
                    painting.clear()
                    hoverAdjust.reset()
                }
                touching = event.pointerCount
                pointerDown(event, event.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) {
                val id = event.getPointerId(i)
                if (hoverAdjust.owns(id)) {
                    // Wächst der Kontakt zum Handballen, war es keine Geste.
                    if (isPalm(event, i)) hoverAdjust.reset() else hoverAdjust.move(id, event.getX(i), event.getY(i))
                }
                if (id == shapeHold.pointerId && id !in ignored &&
                    shapeHold.move(id, event.getX(i), event.getY(i), event.eventTime)
                ) {
                    shapeNow = true
                }
                if (!isFinger(event, i) || id in ignored) continue
                if (isPalm(event, i)) {
                    rejectPalm(id)
                } else {
                    recognizer.pointerMove(id, event.getX(i), event.getY(i), event.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = event.actionIndex
                touching = event.pointerCount - 1
                hoverAdjust.up(event.getPointerId(i))
                if (isStylus(event, i)) {
                    stylusNear = false
                    stylusDown = false
                } else if (isFinger(event, i) && event.getPointerId(i) !in ignored) {
                    if (event.flags and FLAG_CANCELED != 0) {
                        recognizer.cancel()
                    } else {
                        recognizer.pointerUp(event.getPointerId(i), event.eventTime)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                val fingers = if (stylusDown) 0 else touching
                recognizer.cancel()
                shapeHold.reset()
                hoverAdjust.reset()
                ignored.clear()
                painting.clear()
                // Schwebt der Stift weiter, melden das die nächsten Events; sonst blieben die Finger stumm.
                stylusNear = false
                stylusDown = false
                touching = 0
                if (fingers > 0) gestures.onSystemCancel(fingers)
            }
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> if (isStylus(event, 0)) {
                stylusNear = true
                stylusDown = false
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (stylusNear) hoverExitMs = event.eventTime
                stylusNear = false
            }
        }
        if (hoverAdjust.active) hoverAdjust.step(gestures::onHoverSize, gestures::onHoverOpacity)
        val handled = sampler.process(event, predicted)
        // Erst nach den Samples dieses Events: der Native-Kern nimmt den Strich bis hierher als Form.
        if (shapeNow && sampler.isStroking(shapeHold.pointerId)) sampler.sendShape(shapeHold.pointerId, shapeHold.tool, perfect = false, timestampNanos = eventNanos)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            val id = event.getPointerId(event.actionIndex)
            ignored -= id
            painting -= id
            if (id == shapeHold.pointerId) shapeHold.reset()
        }
        return handled
    }

    private fun pointerDown(event: MotionEvent, index: Int) {
        val id = event.getPointerId(index)
        when {
            isStylus(event, index) -> {
                stylusNear = true
                stylusDown = true
                stylusSeen = true
                hoverAdjust.reset()
                // Der Stift hat Vorrang: Fingerstriche und Gesten verwerfen (die Hand lag zuerst auf).
                recognizer.cancel()
                for (finger in painting) sampler.cancelPointer(finger, ToolType.Finger, eventNanos)
                for (i in 0 until event.pointerCount) {
                    if (isFinger(event, i)) ignored += event.getPointerId(i)
                }
                painting.clear()
                shapeHold.down(id, toolTypeOf(event, index), event.getX(index), event.getY(index), event.eventTime)
            }
            isFinger(event, index) -> {
                if (shapeActive) {
                    // Zweiter Finger während einer eingerasteten Form: perfekt machen, keine Geste.
                    ignored += id
                    sampler.sendShape(shapeHold.pointerId, shapeHold.tool, perfect = true, timestampNanos = eventNanos)
                    return
                }
                val besideStylus = stylusNear || hoverAdjust.started || event.eventTime - hoverExitMs <= HOVER_GRACE_MS
                if (besideStylus || isPalm(event, index)) {
                    ignored += id
                    if (!stylusDown && !isPalm(event, index)) {
                        hoverAdjust.down(id, event.getX(index), event.getY(index), event.eventTime)
                    }
                    return
                }
                recognizer.pointerDown(id, event.getX(index), event.getY(index), event.eventTime)
                if (!recognizer.isGesturePointer(id) && fingerPaints(event)) {
                    painting += id
                    if (painting.size == 1) {
                        shapeHold.down(id, ToolType.Finger, event.getX(index), event.getY(index), event.eventTime)
                    }
                }
            }
        }
    }

    /** Darf ein Finger hier einen Strich beginnen (Malen, oder Wischen/Radieren per Gestensteuerung)? */
    private fun fingerPaints(event: MotionEvent): Boolean {
        if (fingerPainting && !(fingerOffWithStylus && stylusSeen)) return true
        val flags = strokeFlags(ToolType.Finger, event.buttonState)
        return flags and (InputFlags.TOOL_SMUDGE or InputFlags.TOOL_ERASE) != 0
    }

    private fun rejectPalm(id: Int) {
        ignored += id
        if (id == shapeHold.pointerId) shapeHold.reset()
        if (painting.remove(id)) sampler.cancelPointer(id, ToolType.Finger, eventNanos)
        if (recognizer.isGesturePointer(id)) recognizer.cancel()
    }

    private fun abandon(pointerId: Int) {
        if (pointerId == shapeHold.pointerId) shapeHold.reset()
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

    private fun toolTypeOf(event: MotionEvent, index: Int) = MotionEventSampler.toolTypeOf(event.getToolType(index))

    private fun isPalm(event: MotionEvent, index: Int) = event.getTouchMajor(index) > palmMajorPx

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L

        /** So kurz nach dem Ende des Schwebens gilt ein Finger noch als neben dem Stift aufgesetzt. */
        const val HOVER_GRACE_MS = 50L

        /** `MotionEvent.FLAG_CANCELED` (API 33), siehe [MotionEventSampler]. */
        const val FLAG_CANCELED = 0x20
    }
}
