package app.atelier.core.input

import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verteilung echter MotionEvents auf Malen, Gesten und Handflächenerkennung. */
@RunWith(AndroidJUnit4::class)
class CanvasTouchRouterTest {

    private val samples = mutableListOf<Pair<Int, InputPhase>>()
    private val gestures = mutableListOf<String>()
    private val events = mutableListOf<MotionEvent>()
    private var size = 1f
    private var opacity = 0f

    private val router = CanvasTouchRouter(
        MotionEventSampler { batch ->
            for (i in 0 until batch.count) {
                if (batch.flagsAt(i) and InputFlags.PREDICTED == 0) samples += batch.pointerIdAt(i) to batch.phaseAt(i)
            }
        },
        object : GestureListener {
            override fun onTap(fingers: Int) { gestures += "tap$fingers" }
            override fun onTransform(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float) {
                if (gestures.lastOrNull() != "transform") gestures += "transform"
            }
            override fun onTransformEnd(fit: Boolean) { gestures += "end" }
            override fun onHoverSize(scale: Float) { size *= scale }
            override fun onHoverOpacity(upPx: Float) { opacity += upPx }
            override fun onSystemCancel(fingers: Int) { gestures += "cancel$fingers" }
        },
        touchSlopPx = 10f,
        palmMajorPx = 100f,
    )

    @After
    fun recycle() = events.forEach { it.recycle() }

    private data class P(val id: Int, val x: Float, val y: Float, val tool: Int = MotionEvent.TOOL_TYPE_FINGER,
                         val major: Float = 20f)

    private fun send(time: Long, action: Int, vararg pointers: P, flags: Int = 0) {
        val props = pointers.map { p ->
            MotionEvent.PointerProperties().apply { id = p.id; toolType = p.tool }
        }.toTypedArray()
        val coords = pointers.map { p ->
            MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 0.5f; touchMajor = p.major }
        }.toTypedArray()
        val source = if (pointers.any { it.tool == MotionEvent.TOOL_TYPE_STYLUS }) {
            InputDevice.SOURCE_STYLUS
        } else {
            InputDevice.SOURCE_TOUCHSCREEN
        }
        val event = MotionEvent.obtain(0, time, action, pointers.size, props, coords, 0, 0, 1f, 1f, 0, 0, source, flags)
        events += event
        router.process(event)
    }

    private fun pointerAction(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    @Test
    fun zweiterFingerVerwirftDenStrichUndTipptRueckgaengig() {
        val a = P(0, 100f, 100f)
        val b = P(1, 200f, 100f)
        send(0, MotionEvent.ACTION_DOWN, a)
        send(50, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), a, b)
        send(60, MotionEvent.ACTION_MOVE, a, b)
        send(120, pointerAction(MotionEvent.ACTION_POINTER_UP, 1), a, b)
        send(130, MotionEvent.ACTION_UP, a)
        assertEquals(listOf(0 to InputPhase.Down, 0 to InputPhase.Cancel), samples)
        assertEquals(listOf("tap2"), gestures)
    }

    @Test
    fun zweiFingerBewegtGebenEineAnsichtsGeste() {
        send(0, MotionEvent.ACTION_DOWN, P(0, 100f, 100f))
        send(20, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), P(0, 100f, 100f), P(1, 200f, 100f))
        send(80, MotionEvent.ACTION_MOVE, P(0, 60f, 100f), P(1, 240f, 100f))
        send(500, pointerAction(MotionEvent.ACTION_POINTER_UP, 1), P(0, 60f, 100f), P(1, 240f, 100f))
        send(510, MotionEvent.ACTION_UP, P(0, 60f, 100f))
        assertEquals(listOf("transform", "end"), gestures)
        assertEquals(listOf(0 to InputPhase.Down, 0 to InputPhase.Cancel), samples)
    }

    @Test
    fun schwebenderStiftSchaltetFingerStumm() {
        send(0, MotionEvent.ACTION_HOVER_ENTER, P(0, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS))
        samples.clear()
        send(10, MotionEvent.ACTION_DOWN, P(1, 100f, 100f))
        send(20, MotionEvent.ACTION_MOVE, P(1, 150f, 100f))
        send(30, MotionEvent.ACTION_UP, P(1, 150f, 100f))
        assertTrue(samples.isEmpty())
        // Nach dem Wegnehmen des Stifts malen Finger wieder.
        send(40, MotionEvent.ACTION_HOVER_EXIT, P(0, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS))
        samples.clear()
        send(140, MotionEvent.ACTION_DOWN, P(2, 100f, 100f))
        assertEquals(listOf(2 to InputPhase.Down), samples)
    }

    @Test
    fun zweiFingerNebenDemSchwebendenStiftAendernGroesseUndDeckkraft() {
        val up = MotionEvent.ACTION_POINTER_UP
        val down = MotionEvent.ACTION_POINTER_DOWN
        send(0, MotionEvent.ACTION_HOVER_ENTER, P(0, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS))
        samples.clear()
        // Das System beendet das Schweben, sobald ein Finger aufsetzt.
        send(10, MotionEvent.ACTION_HOVER_EXIT, P(0, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS))
        samples.clear()
        send(10, MotionEvent.ACTION_DOWN, P(1, 100f, 100f))
        send(90, pointerAction(down, 1), P(1, 100f, 100f), P(2, 200f, 100f))
        send(100, MotionEvent.ACTION_MOVE, P(1, 100f, 100f), P(2, 220f, 100f))
        send(110, MotionEvent.ACTION_MOVE, P(1, 100f, 100f), P(2, 340f, 100f))
        send(120, pointerAction(up, 1), P(1, 100f, 100f), P(2, 340f, 100f))
        send(130, MotionEvent.ACTION_UP, P(1, 100f, 100f))
        assertEquals(2f, size, 1e-3f)
        send(150, MotionEvent.ACTION_HOVER_ENTER, P(0, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS))
        samples.clear()
        send(200, MotionEvent.ACTION_DOWN, P(1, 100f, 300f))
        send(210, pointerAction(down, 1), P(1, 100f, 300f), P(2, 200f, 300f))
        send(220, MotionEvent.ACTION_MOVE, P(1, 100f, 280f), P(2, 200f, 280f))
        send(230, MotionEvent.ACTION_MOVE, P(1, 100f, 240f), P(2, 200f, 240f))
        assertEquals(40f, opacity, 1e-3f)
        assertTrue("weder Strich noch Ansichtsgeste", samples.isEmpty() && gestures.isEmpty())
    }

    @Test
    fun abbruchMeldetDieFingerUndLaesstDanachWiederMalen() {
        val a = P(0, 100f, 100f)
        val b = P(1, 200f, 100f)
        val c = P(2, 300f, 100f)
        send(0, MotionEvent.ACTION_DOWN, a)
        send(10, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), a, b)
        send(20, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2), a, b, c)
        send(30, MotionEvent.ACTION_CANCEL, P(0, 0f, 0f, MotionEvent.TOOL_TYPE_UNKNOWN))
        assertEquals(listOf("cancel3"), gestures)
        // Ein abgebrochener Stift gilt nicht weiter als nah: der Finger malt danach.
        send(100, MotionEvent.ACTION_DOWN, P(0, 10f, 10f, MotionEvent.TOOL_TYPE_STYLUS))
        send(110, MotionEvent.ACTION_CANCEL, P(0, 0f, 0f, MotionEvent.TOOL_TYPE_UNKNOWN))
        assertEquals("ein Stift ist kein Griff", 1, gestures.size)
        samples.clear()
        send(200, MotionEvent.ACTION_DOWN, P(4, 100f, 100f))
        assertEquals(listOf(4 to InputPhase.Down), samples)
        router.takeOver()
        assertEquals(4 to InputPhase.Cancel, samples.last())
    }

    @Test
    fun handballenWirdIgnoriertUndVerwirftEinenBegonnenenStrich() {
        send(0, MotionEvent.ACTION_DOWN, P(0, 100f, 100f, major = 300f))
        assertTrue(samples.isEmpty())
        send(10, MotionEvent.ACTION_UP, P(0, 100f, 100f, major = 300f))

        send(100, MotionEvent.ACTION_DOWN, P(1, 100f, 100f))
        send(110, MotionEvent.ACTION_MOVE, P(1, 120f, 100f, major = 300f))  // Kontaktfläche wächst: Handballen
        send(120, MotionEvent.ACTION_UP, P(1, 120f, 100f, major = 300f))
        assertEquals(listOf(1 to InputPhase.Down, 1 to InputPhase.Cancel), samples)
    }

    @Test
    fun stiftVerdraengtEinenMalendenFinger() {
        val finger = P(0, 100f, 100f)
        val pen = P(1, 400f, 400f, MotionEvent.TOOL_TYPE_STYLUS)
        send(0, MotionEvent.ACTION_DOWN, finger)
        send(400, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), finger, pen)
        send(410, MotionEvent.ACTION_MOVE, finger.copy(x = 130f), pen.copy(x = 420f))
        assertEquals(
            listOf(0 to InputPhase.Down, 0 to InputPhase.Cancel, 1 to InputPhase.Down, 1 to InputPhase.Move),
            samples,
        )
    }

    @Test
    fun vomSystemVerworfenerKontaktTipptNicht() {
        val a = P(0, 100f, 100f)
        val b = P(1, 200f, 100f)
        send(0, MotionEvent.ACTION_DOWN, a)
        send(30, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), a, b)
        send(60, pointerAction(MotionEvent.ACTION_POINTER_UP, 1), a, b, flags = 0x20)  // FLAG_CANCELED
        send(70, MotionEvent.ACTION_UP, a)
        assertTrue(gestures.isEmpty())
    }

    @Test
    fun ruhigerStiftMachtDenStrichZurFormUndFingerMachtSiePerfekt() {
        val pen = MotionEvent.TOOL_TYPE_STYLUS
        send(0, MotionEvent.ACTION_DOWN, P(0, 100f, 100f, pen))
        send(50, MotionEvent.ACTION_MOVE, P(0, 200f, 100f, pen))
        send(200, MotionEvent.ACTION_MOVE, P(0, 201f, 101f, pen))
        assertTrue(router.awaitingHold)
        assertEquals(450L, router.holdDeadline)
        send(460, MotionEvent.ACTION_MOVE, P(0, 200f, 100f, pen))  // Stift zittert in Ruhe weiter
        assertTrue(router.shapeActive)
        // Ein Finger kommt dazu: perfekte Form statt Geste.
        send(500, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), P(0, 200f, 100f, pen), P(1, 400f, 400f))
        send(600, pointerAction(MotionEvent.ACTION_POINTER_UP, 1), P(0, 200f, 100f, pen), P(1, 400f, 400f))
        send(700, MotionEvent.ACTION_UP, P(0, 200f, 100f, pen))
        val phases = samples.map { it.second }
        assertEquals(2, phases.count { it == InputPhase.Shape })
        assertTrue(phases.indexOf(InputPhase.Shape) < phases.indexOf(InputPhase.Up))
        assertTrue("der Finger malt nicht", samples.none { it.first == 1 })
        assertTrue(gestures.isEmpty())
        assertTrue(!router.shapeActive)
    }

    @Test
    fun ruhigerFingerLoestUeberPollAus() {
        send(0, MotionEvent.ACTION_DOWN, P(0, 100f, 100f))
        send(40, MotionEvent.ACTION_MOVE, P(0, 180f, 100f))
        assertTrue(router.awaitingHold)
        router.poll(300)
        assertTrue(samples.none { it.second == InputPhase.Shape })
        router.poll(router.holdDeadline)
        assertEquals(InputPhase.Shape, samples.last().second)
        router.quickShapeDelayMs = 0
        send(500, MotionEvent.ACTION_UP, P(0, 180f, 100f))
        send(600, MotionEvent.ACTION_DOWN, P(0, 100f, 100f))
        send(640, MotionEvent.ACTION_MOVE, P(0, 180f, 100f))
        router.poll(5000)
        assertEquals(1, samples.count { it.second == InputPhase.Shape })
    }
}
