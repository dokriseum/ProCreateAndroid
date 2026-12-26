package app.atelier.engine

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.input.motionprediction.MotionEventPredictor
import app.atelier.core.input.CanvasTouchRouter
import app.atelier.core.input.FingerPressure
import app.atelier.core.input.GestureListener
import app.atelier.core.input.MotionEventSampler
import app.atelier.core.input.PressureShaping
import app.atelier.core.input.ShapeHoldDetector

/**
 * Leitet Berührungs- und Hover-Events einer Leinwand-View an die Engine weiter; Fingergesten gehen an
 * [gestures] (Spec 02 §2–3, Verteilung siehe [CanvasTouchRouter]).
 *
 * Stift-Events werden ungepuffert zugestellt (`requestUnbufferedDispatch`, Spec 10 §3), damit sie
 * nicht erst mit dem nächsten Frame gebündelt ankommen. Zu jedem Touch-Event wird eine Vorhersage
 * des weiteren Pfads mitgeschickt, die der Native-Kern nur anzeigt. Registrieren als OnTouchListener
 * und OnHoverListener; pro Instanz nur eine View.
 */
class EngineInputListener(
    private val engine: EngineFacade,
    private val gestures: GestureListener = object : GestureListener {},
) : View.OnTouchListener, View.OnHoverListener {

    private val sampler = MotionEventSampler { batch -> engine.pushInput(batch) }
    private var router: CanvasTouchRouter? = null
    private var predictor: MotionEventPredictor? = null
    private var pollTarget: View? = null
    private val poll = Runnable {
        val router = router ?: return@Runnable
        val now = SystemClock.uptimeMillis()
        router.poll(now)
        // Halten einer Geste und QuickShape haben eigene Fristen: die spätere noch abwarten.
        val view = pollTarget ?: return@Runnable
        if (router.awaitingHold && router.holdDeadline > now) scheduleHoldCheck(view, router)
    }

    /** Haltezeit für QuickShape (Spec 08 §2) in Millisekunden; 0 schaltet es aus. */
    var quickShapeDelayMs: Long = ShapeHoldDetector.DEFAULT_DELAY_MS
        set(value) {
            field = value
            router?.quickShapeDelayMs = value
        }

    /**
     * Gestensteuerung (Spec 02 §3.1) für den Router: Malen mit Finger, Handflächenerkennung (Kontaktfläche in mm,
     * unendlich = aus) und die Flags zu Beginn eines Strichs. Nach Änderungen [configure] aufrufen.
     */
    var fingerPainting = true
    var fingerOffWithStylus = false
    var palmMajorMm = PALM_MAJOR_MM
    var strokeFlags: (tool: app.atelier.core.input.ToolType, buttonState: Int) -> Int = { _, _ -> 0 }
    private var metricsView: View? = null

    /** Globale Druckkurve und Spitzen-Anbindung (Spec 02 §4.2), gilt ab dem nächsten Sample. */
    val pressure: PressureShaping get() = sampler.pressure

    /** Druck für Finger aus der Geschwindigkeit (Spec 13 §2.1). */
    val fingerPressure: FingerPressure get() = sampler.fingerPressure

    /** Ein Strich endete ohne Abheben (true = vom System abgebrochen, false = das Abheben fehlte). */
    var onInterrupted: (canceled: Boolean) -> Unit
        get() = sampler.onInterrupted
        set(value) {
            sampler.onInterrupted = value
        }

    /** Die App übernimmt die laufende Berührung selbst; ein begonnener Strich wird verworfen. */
    fun takeOver() {
        if (!engine.isClosed) router?.takeOver()
    }

    /** Gerade läuft ein Strich (Gesten und verworfene Berührungen zählen nicht). */
    val isStroking: Boolean get() = sampler.isStroking

    /** Ein Stift hat die Leinwand berührt (für den Kalibrierungsassistenten beim ersten Stiftkontakt). */
    val stylusSeen: Boolean get() = router?.stylusSeen == true

    /** Übernimmt die Einstellungen in einen schon bestehenden Router. */
    fun configure() {
        val router = router ?: return
        router.fingerPainting = fingerPainting
        router.fingerOffWithStylus = fingerOffWithStylus
        router.strokeFlags = strokeFlags
        router.palmMajorPx = metricsView?.let { palmPx(it) } ?: router.palmMajorPx
    }

    private fun palmPx(view: View): Float =
        if (palmMajorMm.isInfinite()) Float.POSITIVE_INFINITY
        else TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM, palmMajorMm, view.resources.displayMetrics)

    // Striche sind keine Klicks: performClick würde Bedienungshilfen bei jedem Strich einen Klick melden.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (engine.isClosed) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isStylus(event)) {
            view.requestUnbufferedDispatch(event)
        }
        val router = routerFor(view)
        val predictor = predictor ?: MotionEventPredictor.newInstance(view).also { predictor = it }
        predictor.record(event)
        val predicted = predictor.predict()
        try {
            return router.process(event, predicted)
        } finally {
            predicted?.recycle()
            scheduleHoldCheck(view, router)
        }
    }

    override fun onHover(view: View, event: MotionEvent): Boolean {
        if (engine.isClosed) return false
        return routerFor(view).process(event)
    }

    private fun routerFor(view: View): CanvasTouchRouter = router ?: run {
        metricsView = view
        sampler.fingerPressure.density = view.resources.displayMetrics.density
        CanvasTouchRouter(
            sampler,
            gestures,
            touchSlopPx = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat(),
            palmMajorPx = palmPx(view),
        ).also {
            it.quickShapeDelayMs = quickShapeDelayMs
            router = it
            configure()
        }
    }

    /** Ruhig liegende Finger melden keine Ereignisse; das Halten wird daher zur Frist nachgeprüft. */
    private fun scheduleHoldCheck(view: View, router: CanvasTouchRouter) {
        pollTarget?.removeCallbacks(poll)
        if (!router.awaitingHold) return
        pollTarget = view
        view.postDelayed(poll, (router.holdDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }

    private fun isStylus(event: MotionEvent): Boolean {
        val tool = event.getToolType(event.actionIndex)
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
    }

    companion object {
        /** Kontaktfläche, ab der eine Berührung als Handballen gilt (Fingerkuppen liegen bei 7–12 mm). */
        const val PALM_MAJOR_MM = 25f
    }
}
