package app.atelier.core.input

import kotlin.math.atan2
import kotlin.math.hypot

/** Ergebnisse der Fingergesten auf der Leinwand (Spec 02 §2–3). */
interface GestureListener {
    /**
     * Schritt einer Zwei-Finger-Geste relativ zum vorigen: um [focusX]/[focusY] (Bildschirmpixel) mit [scale]
     * zoomen und um [rotation] (Bogenmaß, im Uhrzeigersinn) drehen, danach um [panX]/[panY] verschieben.
     */
    fun onTransform(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float) {}

    /** Zwei-Finger-Geste beendet; [fit] = schnelles Zusammenziehen („Flick"): Leinwand einpassen. */
    fun onTransformEnd(fit: Boolean) {}

    /** Tipp mit [fingers] Fingern (2 = Rückgängig, 3 = Wiederholen, 4 = Vollbild). */
    fun onTap(fingers: Int) {}

    /** Finger liegen ruhig auf der Leinwand: bis [onHoldEnd] wiederholt auslösen (z. B. mehrfach Rückgängig). */
    fun onHoldStart(fingers: Int) {}

    fun onHoldEnd() {}

    /** Drei oder mehr Finger nach unten gewischt (Spec 02 §6: Kopieren-&-Einfügen-Menü). */
    fun onSwipeDown(fingers: Int) {}

    /** Drei oder mehr Finger hin und her gerieben („Scrub", Spec 02 §3: Ebene leeren). */
    fun onScrub(fingers: Int) {}

    /** Der Stift schwebt und zwei Finger spreizen: Pinselgröße mal [scale] (Spec 13 §2.1). */
    fun onHoverSize(scale: Float) {}

    /** Der Stift schwebt und zwei Finger ziehen um [upPx] nach oben: Deckkraft. */
    fun onHoverOpacity(upPx: Float) {}

    /** Das System hat eine Berührung mit [fingers] Fingern an sich genommen, etwa für ein Bildschirmfoto. */
    fun onSystemCancel(fingers: Int) {}
}

/**
 * Erkennt Fingergesten aus Zeiger-Ereignissen; ohne Android-Abhängigkeit, Zeiten in Millisekunden.
 *
 * Der erste Finger malt (Spec 02 §3.2, „Malen mit Finger"). Kommt binnen [multiTouchWindowMs] ein weiterer dazu,
 * wird sein Strich über [onStrokeAbandoned] verworfen und die Berührung zur Geste. Danach gilt (Architektur §7):
 * - Bewegt sich ein Finger um mehr als [touchSlop], wird es mit zwei Fingern eine Zoom/Pan/Dreh-Geste; mit drei und
 *   mehr ein Wischen: der Schwerpunkt um [swipeDistance] nach unten (überwiegend senkrecht) = [GestureListener.onSwipeDown],
 *   waagerecht zweimal die Richtung gewechselt (je mindestens [scrubDistance]) = [GestureListener.onScrub].
 * - Heben alle Finger ohne Bewegung binnen [tapTimeoutMs] ab: Tipp mit der Höchstzahl gleichzeitiger Finger.
 * - Liegen sie [holdTimeoutMs] ruhig: Halten, bis der erste Finger abhebt. Dafür muss [poll] regelmäßig kommen.
 *
 * Nur auf einem Thread benutzen.
 */
class GestureRecognizer(
    private val touchSlop: Float,
    private val listener: GestureListener,
    private val onStrokeAbandoned: (pointerId: Int) -> Unit = {},
    private val multiTouchWindowMs: Long = 300,
    private val tapTimeoutMs: Long = 300,
    private val holdTimeoutMs: Long = 450,
    private val swipeDistance: Float = touchSlop * 6,
    private val scrubDistance: Float = touchSlop * 2,
) {
    private enum class Mode { Idle, Single, Pending, Transform, Hold, Swipe, Done }

    private class Finger(val startX: Float, val startY: Float) {
        var x = startX
        var y = startY
    }

    private var mode = Mode.Idle
    private val fingers = LinkedHashMap<Int, Finger>()
    private var startTime = 0L
    private var maxFingers = 0

    // Zwei-Finger-Geste: Zustand des vorigen Schritts und Summe des Zooms für den Flick.
    private var lastFocusX = 0f
    private var lastFocusY = 0f
    private var lastSpan = 0f
    private var lastAngle = 0f
    private var totalScale = 1f

    // Wischen mit drei und mehr Fingern: Schwerpunkt am Anfang, waagerechte Umkehrpunkte.
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var scrubExtreme = 0f
    private var scrubDirection = 0
    private var scrubTurns = 0

    /** true, solange noch ein Tipp oder Halten möglich ist: dann [poll] zur Haltezeit aufrufen. */
    val awaitingHold: Boolean get() = mode == Mode.Pending

    /** Zeitpunkt, zu dem [poll] das Halten erkennen kann. */
    val holdDeadline: Long get() = startTime + holdTimeoutMs

    /** Der Zeiger gehört zu einer Geste und darf nicht malen. */
    fun isGesturePointer(id: Int): Boolean = mode != Mode.Idle && mode != Mode.Single && fingers.containsKey(id)

    fun pointerDown(id: Int, x: Float, y: Float, timeMs: Long) {
        when (mode) {
            Mode.Idle -> {
                fingers.clear()
                fingers[id] = Finger(x, y)
                startTime = timeMs
                maxFingers = 1
                mode = Mode.Single
            }
            Mode.Single -> {
                if (timeMs - startTime > multiTouchWindowMs) return  // Strich läuft schon: Finger ignorieren
                fingers.keys.firstOrNull()?.let(onStrokeAbandoned)
                fingers[id] = Finger(x, y)
                maxFingers = fingers.size
                startTime = timeMs
                mode = Mode.Pending
            }
            Mode.Pending -> {
                if (timeMs - startTime > multiTouchWindowMs) return
                fingers[id] = Finger(x, y)
                maxFingers = maxOf(maxFingers, fingers.size)
            }
            else -> Unit  // während Geste/Halten kommen keine weiteren Finger dazu
        }
    }

    fun pointerMove(id: Int, x: Float, y: Float, @Suppress("UNUSED_PARAMETER") timeMs: Long) {
        val finger = fingers[id] ?: return
        finger.x = x
        finger.y = y
        when (mode) {
            Mode.Pending -> if (hypot(x - finger.startX, y - finger.startY) > touchSlop) {
                when {
                    fingers.size == 2 -> beginTransform()
                    fingers.size >= 3 -> beginSwipe()
                    else -> mode = Mode.Done
                }
            }
            Mode.Transform -> stepTransform()
            Mode.Swipe -> stepSwipe()
            Mode.Hold -> if (hypot(x - finger.startX, y - finger.startY) > touchSlop * 2) endHold()
            else -> Unit
        }
    }

    fun pointerUp(id: Int, timeMs: Long) {
        if (fingers.remove(id) == null) return
        when (mode) {
            Mode.Single -> mode = Mode.Idle
            Mode.Pending -> if (fingers.isEmpty()) {
                if (timeMs - startTime <= tapTimeoutMs) listener.onTap(maxFingers)
            } else {
                mode = Mode.Done.takeIf { timeMs - startTime > tapTimeoutMs } ?: Mode.Pending
            }
            Mode.Transform -> if (fingers.size < 2) {
                val quick = timeMs - startTime <= FLICK_MS && totalScale <= FLICK_SCALE
                listener.onTransformEnd(fit = quick)
                mode = Mode.Done
            }
            Mode.Hold -> endHold()
            else -> Unit
        }
        if (fingers.isEmpty()) mode = Mode.Idle
    }

    /** Verworfener Kontakt (Handballen, ACTION_CANCEL): laufende Geste ohne Tipp beenden. */
    fun cancel() {
        when (mode) {
            Mode.Transform -> listener.onTransformEnd(fit = false)
            Mode.Hold -> listener.onHoldEnd()
            else -> Unit
        }
        fingers.clear()
        mode = Mode.Idle
    }

    /** Prüft das Halten; ohne Bewegung kommen keine Ereignisse, daher von außen zur [holdDeadline] aufrufen. */
    fun poll(timeMs: Long) {
        if (mode == Mode.Pending && timeMs - startTime >= holdTimeoutMs && fingers.size == maxFingers) {
            mode = Mode.Hold
            listener.onHoldStart(maxFingers)
        }
    }

    private fun centroid(): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        for (f in fingers.values) {
            x += f.x - f.startX
            y += f.y - f.startY
        }
        return x / fingers.size to y / fingers.size
    }

    private fun beginSwipe() {
        mode = Mode.Swipe
        swipeStartX = 0f
        swipeStartY = 0f
        scrubExtreme = 0f
        scrubDirection = 0
        scrubTurns = 0
        stepSwipe()
    }

    /** Schwerpunkt als Mittel der Verschiebungen: ein später aufgesetzter Finger verfälscht ihn nicht. */
    private fun stepSwipe() {
        val (dx, dy) = centroid()
        if (dy - swipeStartY > swipeDistance && dy - swipeStartY > 2 * kotlin.math.abs(dx - swipeStartX)) {
            mode = Mode.Done
            listener.onSwipeDown(maxFingers)
            return
        }
        when {
            scrubDirection == 0 -> if (kotlin.math.abs(dx) > scrubDistance) {
                scrubDirection = if (dx > 0) 1 else -1
                scrubExtreme = dx
            }
            (dx - scrubExtreme) * scrubDirection > 0 -> scrubExtreme = dx  // weiter in derselben Richtung
            (scrubExtreme - dx) * scrubDirection > scrubDistance -> {
                scrubTurns++
                scrubDirection = -scrubDirection
                scrubExtreme = dx
                if (scrubTurns >= SCRUB_TURNS) {
                    mode = Mode.Done
                    listener.onScrub(maxFingers)
                }
            }
        }
    }

    private fun endHold() {
        listener.onHoldEnd()
        mode = Mode.Done
    }

    private fun beginTransform() {
        mode = Mode.Transform
        totalScale = 1f
        val (a, b) = pair()
        lastFocusX = (a.x + b.x) / 2
        lastFocusY = (a.y + b.y) / 2
        lastSpan = hypot(b.x - a.x, b.y - a.y)
        lastAngle = atan2(b.y - a.y, b.x - a.x)
        // Bewegung bis zum Überschreiten der Schwelle gehört schon zur Geste.
        val startA = fingers.values.first()
        val startB = fingers.values.elementAt(1)
        val startFocusX = (startA.startX + startB.startX) / 2
        val startFocusY = (startA.startY + startB.startY) / 2
        val startSpan = hypot(startB.startX - startA.startX, startB.startY - startA.startY)
        val startAngle = atan2(startB.startY - startA.startY, startB.startX - startA.startX)
        val scale = if (startSpan > MIN_SPAN) lastSpan / startSpan else 1f
        totalScale = scale
        listener.onTransform(startFocusX, startFocusY, lastFocusX - startFocusX, lastFocusY - startFocusY, scale,
            wrap(lastAngle - startAngle))
    }

    private fun stepTransform() {
        val (a, b) = pair()
        val focusX = (a.x + b.x) / 2
        val focusY = (a.y + b.y) / 2
        val span = hypot(b.x - a.x, b.y - a.y)
        val angle = atan2(b.y - a.y, b.x - a.x)
        val scale = if (lastSpan > MIN_SPAN && span > MIN_SPAN) span / lastSpan else 1f
        totalScale *= scale
        listener.onTransform(lastFocusX, lastFocusY, focusX - lastFocusX, focusY - lastFocusY, scale,
            wrap(angle - lastAngle))
        lastFocusX = focusX
        lastFocusY = focusY
        lastSpan = span
        lastAngle = angle
    }

    private fun pair(): Pair<Finger, Finger> {
        val it = fingers.values.iterator()
        return it.next() to it.next()
    }

    private fun wrap(angle: Float): Float {
        var a = angle
        while (a > PI) a -= 2 * PI
        while (a < -PI) a += 2 * PI
        return a
    }

    private companion object {
        const val PI = Math.PI.toFloat()

        /** Unter diesem Fingerabstand (px) ist der Zoomfaktor unzuverlässig. */
        const val MIN_SPAN = 8f

        /** Flick: schnell (≤ 350 ms) auf höchstens 60 % zusammengezogen. */
        const val FLICK_MS = 350L
        const val FLICK_SCALE = 0.6f

        /** Scrub: so oft die Richtung wechseln (hin, her, hin). */
        const val SCRUB_TURNS = 2
    }
}
