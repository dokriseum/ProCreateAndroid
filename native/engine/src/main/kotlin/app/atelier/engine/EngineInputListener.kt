package app.atelier.engine

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor
import app.atelier.core.input.MotionEventSampler

/**
 * Leitet Berührungs- und Hover-Events einer Leinwand-View an die Engine weiter.
 *
 * Stift-Events werden ungepuffert zugestellt (`requestUnbufferedDispatch`, Spec 10 §3), damit sie
 * nicht erst mit dem nächsten Frame gebündelt ankommen. Zu jedem Touch-Event wird eine Vorhersage
 * des weiteren Pfads mitgeschickt, die der Native-Kern nur anzeigt. Registrieren als OnTouchListener
 * und OnHoverListener; pro Instanz nur eine View.
 */
class EngineInputListener(private val engine: EngineFacade) : View.OnTouchListener, View.OnHoverListener {

    private val sampler = MotionEventSampler { batch -> engine.pushInput(batch) }
    private var predictor: MotionEventPredictor? = null

    // Striche sind keine Klicks: performClick würde Bedienungshilfen bei jedem Strich einen Klick melden.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (engine.isClosed) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isStylus(event)) {
            view.requestUnbufferedDispatch(event)
        }
        val predictor = predictor ?: MotionEventPredictor.newInstance(view).also { predictor = it }
        predictor.record(event)
        val predicted = predictor.predict()
        try {
            return sampler.process(event, predicted)
        } finally {
            predicted?.recycle()
        }
    }

    override fun onHover(view: View, event: MotionEvent): Boolean {
        if (engine.isClosed) return false
        return sampler.process(event)
    }

    private fun isStylus(event: MotionEvent): Boolean {
        val tool = event.getToolType(event.actionIndex)
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
    }
}
