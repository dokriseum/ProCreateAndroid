package app.atelier.core.input

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wiederverwendbarer Stapel von Eingabe-Samples in einem Direct-ByteBuffer.
 *
 * Der Puffer wird einmal angelegt und per JNI ohne Kopie an den Native-Kern übergeben; [add] schreibt
 * mit absoluten Indizes und allokiert nichts (Spec 10 §3: kein GC-Druck im Malpfad).
 * Nicht thread-sicher: gehört dem Main-Thread.
 */
class InputSampleBatch(val capacity: Int) {

    init {
        require(capacity > 0) { "capacity muss positiv sein, war $capacity" }
    }

    /** Native Bytereihenfolge, damit der Native-Kern die Samples direkt als Struktur lesen kann. */
    val buffer: ByteBuffer = ByteBuffer.allocateDirect(capacity * InputSampleLayout.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())

    var count: Int = 0
        private set

    val isFull: Boolean
        get() = count == capacity

    val isEmpty: Boolean
        get() = count == 0

    /** Hängt ein Sample an. false, wenn der Stapel voll ist (dann vorher leeren). */
    fun add(
        timestampNanos: Long,
        x: Float,
        y: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        pointerId: Int,
        tool: ToolType,
        phase: InputPhase,
        flags: Int,
    ): Boolean {
        if (isFull) return false
        val base = count * InputSampleLayout.SIZE_BYTES
        buffer.putLong(base + InputSampleLayout.TIMESTAMP_NANOS, timestampNanos)
        buffer.putFloat(base + InputSampleLayout.X, x)
        buffer.putFloat(base + InputSampleLayout.Y, y)
        buffer.putFloat(base + InputSampleLayout.PRESSURE, pressure)
        buffer.putFloat(base + InputSampleLayout.TILT, tilt)
        buffer.putFloat(base + InputSampleLayout.ORIENTATION, orientation)
        buffer.putInt(base + InputSampleLayout.POINTER_ID, pointerId)
        buffer.putInt(base + InputSampleLayout.TOOL, tool.code)
        buffer.putInt(base + InputSampleLayout.PHASE, phase.code)
        buffer.putInt(base + InputSampleLayout.FLAGS, flags)
        buffer.putFloat(base + InputSampleLayout.BARREL_ROLL, 0f)  // Android meldet keine Drehung um die Stiftachse
        count++
        return true
    }

    fun clear() {
        count = 0
    }

    // Lesezugriffe für Tests und Diagnose.
    fun timestampNanosAt(index: Int): Long = buffer.getLong(offset(index) + InputSampleLayout.TIMESTAMP_NANOS)
    fun xAt(index: Int): Float = buffer.getFloat(offset(index) + InputSampleLayout.X)
    fun yAt(index: Int): Float = buffer.getFloat(offset(index) + InputSampleLayout.Y)
    fun pressureAt(index: Int): Float = buffer.getFloat(offset(index) + InputSampleLayout.PRESSURE)
    fun tiltAt(index: Int): Float = buffer.getFloat(offset(index) + InputSampleLayout.TILT)
    fun orientationAt(index: Int): Float = buffer.getFloat(offset(index) + InputSampleLayout.ORIENTATION)
    fun pointerIdAt(index: Int): Int = buffer.getInt(offset(index) + InputSampleLayout.POINTER_ID)
    fun toolAt(index: Int): ToolType = codeOf(ToolType.entries, buffer.getInt(offset(index) + InputSampleLayout.TOOL)) { it.code }
    fun phaseAt(index: Int): InputPhase = codeOf(InputPhase.entries, buffer.getInt(offset(index) + InputSampleLayout.PHASE)) { it.code }
    fun flagsAt(index: Int): Int = buffer.getInt(offset(index) + InputSampleLayout.FLAGS)

    private fun offset(index: Int): Int {
        if (index !in 0 until count) throw IndexOutOfBoundsException("Index $index, Anzahl $count")
        return index * InputSampleLayout.SIZE_BYTES
    }

    private inline fun <T> codeOf(entries: List<T>, code: Int, codeOf: (T) -> Int): T =
        entries.first { codeOf(it) == code }
}
