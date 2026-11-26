package app.atelier.engine

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.input.motionprediction.MotionEventPredictor
import app.atelier.core.input.CanvasTouchRouter
import app.atelier.core.input.GestureListener
import app.atelier.core.input.MotionEventSampler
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
        val metrics = view.resources.displayMetrics
        CanvasTouchRouter(
            sampler,
            gestures,
            touchSlopPx = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat(),
            palmMajorPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM, PALM_MAJOR_MM, metrics),
        ).also {
            it.quickShapeDelayMs = quickShapeDelayMs
            router = it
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

    private companion object {
        /** Kontaktfläche, ab der eine Berührung als Handballen gilt (Fingerkuppen liegen bei 7–12 mm). */
        const val PALM_MAJOR_MM = 25f
    }
}
