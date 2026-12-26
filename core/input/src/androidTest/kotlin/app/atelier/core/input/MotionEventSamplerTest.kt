package app.atelier.core.input

import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prüft die Zerlegung echter MotionEvents (inkl. historischer Samples) auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class MotionEventSamplerTest {

    private data class Sample(
        val timeNanos: Long,
        val x: Float,
        val y: Float,
        val pressure: Float,
        val tilt: Float,
        val orientation: Float,
        val pointerId: Int,
        val tool: ToolType,
        val phase: InputPhase,
        val flags: Int,
    )

    private val samples = mutableListOf<Sample>()
    private var batches = mutableListOf<Int>()
    private val events = mutableListOf<MotionEvent>()

    // Der Stapel wird nach consume wiederverwendet: Werte sofort kopieren.
    private fun sampler(capacity: Int = MotionEventSampler.DEFAULT_CAPACITY) = MotionEventSampler(capacity) { batch ->
        batches += batch.count
        for (i in 0 until batch.count) {
            samples += Sample(
                batch.timestampNanosAt(i), batch.xAt(i), batch.yAt(i), batch.pressureAt(i), batch.tiltAt(i),
                batch.orientationAt(i), batch.pointerIdAt(i), batch.toolAt(i), batch.phaseAt(i), batch.flagsAt(i),
            )
        }
    }

    private fun assertClose(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 1e-5f) }
    }

    @After
    fun recycle() = events.forEach { it.recycle() }

    private fun coords(x: Float, y: Float, pressure: Float = 0.5f, tilt: Float = 0f, orientation: Float = 0f) =
        MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            this.pressure = pressure
            this.orientation = orientation
            setAxisValue(MotionEvent.AXIS_TILT, tilt)
        }

    private fun props(id: Int, tool: Int = MotionEvent.TOOL_TYPE_STYLUS) = MotionEvent.PointerProperties().apply {
        this.id = id
        toolType = tool
    }

    private fun event(
        action: Int,
        timeMs: Long,
        pointers: List<Pair<MotionEvent.PointerProperties, MotionEvent.PointerCoords>>,
        buttonState: Int = 0,
        flags: Int = 0,
    ): MotionEvent = MotionEvent.obtain(
        0L, timeMs, action, pointers.size,
        pointers.map { it.first }.toTypedArray(), pointers.map { it.second }.toTypedArray(),
        0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, flags,
    ).also { events += it }

    private fun stylus(action: Int, timeMs: Long, x: Float, y: Float, pressure: Float = 0.5f, buttonState: Int = 0) =
        event(action, timeMs, listOf(props(0) to coords(x, y, pressure)), buttonState)

    @Test
    fun historischeSampleKommenVorDemAktuellenUndBehaltenAlleAchsen() {
        val move = event(MotionEvent.ACTION_MOVE, 10, listOf(props(0) to coords(1f, 1f, 0.1f, 0.2f, 0.3f)))
        move.addBatch(12, arrayOf(coords(2f, 2f, 0.4f, 0.5f, 0.6f)), 0)
        move.addBatch(14, arrayOf(coords(3f, 3f, 0.7f, 0.8f, 0.9f)), 0)

        assertTrue(sampler().process(move))

        assertEquals(listOf(1f, 2f, 3f), samples.map { it.x })
        assertEquals(listOf(10_000_000L, 12_000_000L, 14_000_000L), samples.map { it.timeNanos })
        // Android rechnet Achsen intern über Transformationen: Werte nur bis auf Rundung gleich.
        assertClose(listOf(0.1f, 0.4f, 0.7f), samples.map { it.pressure })
        assertClose(listOf(0.2f, 0.5f, 0.8f), samples.map { it.tilt })
        assertClose(listOf(0.3f, 0.6f, 0.9f), samples.map { it.orientation })
        assertEquals(listOf(true, true, false), samples.map { it.flags and InputFlags.HISTORICAL != 0 })
        assertTrue(samples.all { it.phase == InputPhase.Move && it.tool == ToolType.Stylus })
        assertEquals(listOf(3), batches)  // ein JNI-Aufruf pro Event
    }

    @Test
    fun strichMitDownMoveUp() {
        val s = sampler()
        s.process(stylus(MotionEvent.ACTION_DOWN, 0, 5f, 5f))
        s.process(stylus(MotionEvent.ACTION_MOVE, 4, 6f, 6f))
        s.process(stylus(MotionEvent.ACTION_UP, 8, 7f, 7f))
        assertEquals(listOf(InputPhase.Down, InputPhase.Move, InputPhase.Up), samples.map { it.phase })
        assertEquals(listOf(5f, 6f, 7f), samples.map { it.x })
    }

    @Test
    fun zweiterZeigerMeldetNurSeinDownUndUp() {
        val first = props(0, MotionEvent.TOOL_TYPE_FINGER) to coords(1f, 1f)
        val second = props(3, MotionEvent.TOOL_TYPE_FINGER) to coords(9f, 9f)
        val pointerDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val pointerUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

        val s = sampler()
        s.process(event(pointerDown, 0, listOf(first, second)))
        s.process(event(pointerUp, 5, listOf(first, second)))

        assertEquals(listOf(3, 3), samples.map { it.pointerId })
        assertEquals(listOf(InputPhase.Down, InputPhase.Up), samples.map { it.phase })
        assertTrue(samples.all { it.tool == ToolType.Finger })
    }

    private val finger = MotionEvent.TOOL_TYPE_FINGER
    private val interrupted = mutableListOf<Boolean>()

    /** So reicht Compose einen Abbruch weiter: ein Zeiger bei 0/0 ohne Werkzeug. */
    private fun bareCancel(timeMs: Long) =
        MotionEvent.obtain(timeMs, timeMs, MotionEvent.ACTION_CANCEL, 0f, 0f, 0).also { events += it }

    @Test
    fun abbruchVerwirftFingerstricheUndBehaeltStiftstriche() {
        val s = sampler().apply { onInterrupted = { interrupted += it } }
        s.process(event(MotionEvent.ACTION_DOWN, 0, listOf(props(2, finger) to coords(1f, 1f))))
        s.process(bareCancel(5))
        assertEquals(listOf(2 to InputPhase.Down, 2 to InputPhase.Cancel), samples.map { it.pointerId to it.phase })
        samples.clear()

        s.process(stylus(MotionEvent.ACTION_DOWN, 10, 5f, 5f))
        s.process(stylus(MotionEvent.ACTION_MOVE, 14, 8f, 9f, pressure = 0.7f))
        s.process(bareCancel(20))
        assertEquals(InputPhase.Up, samples.last().phase)
        assertEquals(listOf(8f, 9f), listOf(samples.last().x, samples.last().y))
        assertEquals(0.7f, samples.last().pressure, 1e-5f)
        assertEquals(listOf(true, true), interrupted)
        s.process(bareCancel(30))
        assertEquals("ohne offenen Strich nichts zu melden", 2, interrupted.size)
    }

    @Test
    fun fehltDasAbhebenEndetDerStrichVorDemNaechsten() {
        val s = sampler().apply { onInterrupted = { interrupted += it } }
        s.process(stylus(MotionEvent.ACTION_DOWN, 0, 1f, 1f))
        s.process(stylus(MotionEvent.ACTION_MOVE, 4, 2f, 2f))
        s.process(stylus(MotionEvent.ACTION_DOWN, 50, 9f, 9f))
        assertEquals(listOf(InputPhase.Down, InputPhase.Move, InputPhase.Up, InputPhase.Down), samples.map { it.phase })
        assertEquals(2f, samples[2].x, 0f)
        s.process(stylus(MotionEvent.ACTION_HOVER_MOVE, 60, 9f, 9f, pressure = 0f))
        assertEquals(listOf(InputPhase.Up, InputPhase.Hover), samples.takeLast(2).map { it.phase })
        assertEquals(listOf(false, false), interrupted)
    }

    @Test
    fun strichBeginntErstMitDruck() {
        val s = sampler()
        s.downFlags = { _, _ -> InputFlags.TOOL_ERASE }
        s.process(stylus(MotionEvent.ACTION_DOWN, 0, 1f, 1f, pressure = 0.4f))  // dieser Stift misst Druck
        s.process(stylus(MotionEvent.ACTION_UP, 4, 1f, 1f, pressure = 0f))
        samples.clear()
        s.process(stylus(MotionEvent.ACTION_DOWN, 100, 1f, 1f, pressure = 0f), stylus(MotionEvent.ACTION_MOVE, 110, 3f, 3f))
        assertTrue("über dem Glas kein Strich", samples.isEmpty())
        val move = stylus(MotionEvent.ACTION_MOVE, 104, 2f, 2f, pressure = 0f)
        move.addBatch(108, arrayOf(coords(3f, 3f, 0.2f)), 0)
        move.addBatch(112, arrayOf(coords(4f, 4f, 0.5f)), 0)
        s.process(move)
        assertEquals(listOf(InputPhase.Down, InputPhase.Move), samples.map { it.phase })
        assertEquals(listOf(3f, 4f), samples.map { it.x })
        assertTrue(samples.first().flags and InputFlags.TOOL_ERASE != 0)
        // Nur gestreift, ohne je Druck: kein Strich.
        s.process(stylus(MotionEvent.ACTION_UP, 116, 4f, 4f, pressure = 0f))
        samples.clear()
        s.process(stylus(MotionEvent.ACTION_DOWN, 200, 1f, 1f, pressure = 0f))
        s.process(stylus(MotionEvent.ACTION_UP, 210, 1f, 1f, pressure = 0f))
        assertTrue(samples.isEmpty())
    }

    @Test
    fun fingerDruckMitAuslaufUndOhneAuslaufNachEinerForm() {
        val s = sampler()
        s.fingerPressure.enabled = true
        fun swipe(t0: Long, shape: Boolean) {
            samples.clear()
            fun send(action: Int, t: Long, x: Float) = s.process(event(action, t0 + t, listOf(props(0, finger) to coords(x, 0f, 1f))))
            send(MotionEvent.ACTION_DOWN, 0, 0f)
            for (i in 1..20) send(MotionEvent.ACTION_MOVE, i * 8L, i * 20f)
            if (shape) s.sendShape(0, ToolType.Finger, perfect = false, timestampNanos = 0)
            send(MotionEvent.ACTION_UP, 168, 400f)
        }
        swipe(0, shape = false)
        assertEquals(1, samples.count { it.phase == InputPhase.Up })
        assertEquals(InputPhase.Up, samples.last().phase)
        assertTrue(samples.last().x > 400f)
        assertEquals(0f, samples.last().pressure, 0f)
        assertTrue("schnell malt leichter", samples[20].pressure < 0.8f)
        swipe(1000, shape = true)
        assertEquals(400f, samples.last().x, 0f)
    }

    @Test
    fun pointerUpMitFlagCanceledWirdZuCancel() {
        val flagCanceled = 0x20  // MotionEvent.FLAG_CANCELED ab API 33
        val pointerUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        sampler().process(
            event(pointerUp, 0, listOf(props(0) to coords(1f, 1f), props(1) to coords(2f, 2f)), flags = flagCanceled),
        )
        assertEquals(listOf(InputPhase.Cancel), samples.map { it.phase })
        assertEquals(1, samples.single().pointerId)
    }

    @Test
    fun hoverUndHoverExit() {
        val s = sampler()
        s.process(stylus(MotionEvent.ACTION_HOVER_ENTER, 0, 1f, 1f, pressure = 0f))
        s.process(stylus(MotionEvent.ACTION_HOVER_MOVE, 4, 2f, 2f, pressure = 0f))
        s.process(stylus(MotionEvent.ACTION_HOVER_EXIT, 8, 3f, 3f, pressure = 0f))
        assertEquals(listOf(InputPhase.Hover, InputPhase.Hover, InputPhase.HoverExit), samples.map { it.phase })
    }

    @Test
    fun seitentasteWirdAlsFlagMitgegeben() {
        sampler().process(stylus(MotionEvent.ACTION_DOWN, 0, 1f, 1f, buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY))
        assertEquals(InputFlags.STYLUS_PRIMARY, samples.single().flags)
    }

    @Test
    fun vollerStapelWirdZwischendurchUebergeben() {
        val move = event(MotionEvent.ACTION_MOVE, 0, listOf(props(0) to coords(0f, 0f)))
        for (i in 1..8) move.addBatch(i.toLong(), arrayOf(coords(i.toFloat(), 0f)), 0)

        sampler(capacity = 4).process(move)

        assertEquals(listOf(4, 4, 1), batches)
        assertEquals((0..8).map { it.toFloat() }, samples.map { it.x })
    }

    @Test
    fun unbekannteAktionWirdIgnoriert() {
        assertFalse(sampler().process(stylus(MotionEvent.ACTION_SCROLL, 0, 1f, 1f)))
        assertTrue(samples.isEmpty())
    }

    @Test
    fun vorhersageWirdNachDenEchtenSamplesImSelbenStapelAngehaengt() {
        val move = stylus(MotionEvent.ACTION_MOVE, 10, 5f, 5f)
        move.addBatch(12, arrayOf(coords(6f, 6f)), 0)
        val prediction = stylus(MotionEvent.ACTION_MOVE, 30, 9f, 9f)

        sampler().process(move, prediction)

        assertEquals(listOf(3), batches)  // weiterhin ein Aufruf pro Event
        assertEquals(listOf(5f, 6f, 9f), samples.map { it.x })
        assertEquals(listOf(false, false, true), samples.map { it.flags and InputFlags.PREDICTED != 0 })
        assertEquals(InputPhase.Move, samples.last().phase)
    }

    @Test
    fun vorhersageNurBeiDownUndMove() {
        val s = sampler()
        val prediction = stylus(MotionEvent.ACTION_MOVE, 30, 9f, 9f)
        s.process(stylus(MotionEvent.ACTION_DOWN, 0, 1f, 1f), prediction)
        s.process(stylus(MotionEvent.ACTION_UP, 8, 2f, 2f), prediction)
        s.process(stylus(MotionEvent.ACTION_HOVER_MOVE, 9, 3f, 3f), prediction)
        assertEquals(
            listOf(InputPhase.Down to false, InputPhase.Move to true, InputPhase.Up to false, InputPhase.Hover to false),
            samples.map { it.phase to (it.flags and InputFlags.PREDICTED != 0) },
        )
    }
}
