package app.atelier.engine

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import app.atelier.core.input.MotionEventSampler

/**
 * Leitet Berührungs- und Hover-Events einer Leinwand-View an die Engine weiter.
 *
 * Stift-Events werden ungepuffert zugestellt (`requestUnbufferedDispatch`, Spec 10 §3), damit sie
 * nicht erst mit dem nächsten Frame gebündelt ankommen. Registrieren als OnTouchListener und OnHoverListener.
 */
class EngineInputListener(private val engine: EngineFacade) : View.OnTouchListener, View.OnHoverListener {

    private val sampler = MotionEventSampler { batch -> engine.pushInput(batch) }

    // Striche sind keine Klicks: performClick würde Bedienungshilfen bei jedem Strich einen Klick melden.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (engine.isClosed) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isStylus(event)) {
            view.requestUnbufferedDispatch(event)
        }
        return sampler.process(event)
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
