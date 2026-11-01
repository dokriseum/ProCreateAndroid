package app.atelier.engine

import android.view.Surface
import java.nio.ByteBuffer

/**
 * Rohe Native-Aufrufe. Getrennt von [EngineFacade], damit deren Logik
 * (Lebenszyklus, Thread-Bindung) ohne geladene .so getestet werden kann.
 */
internal interface EngineNative {
    fun version(): String
    fun create(): Long
    fun destroy(handle: Long)
    fun attachSurface(handle: Long, surface: Surface): Boolean
    fun detachSurface(handle: Long)
    fun resize(handle: Long, width: Int, height: Int): Boolean
    fun requestRender(handle: Long)

    /** buffer: Direct-ByteBuffer mit count Samples im Layout von InputSampleLayout. -1 bei ungültigem Puffer. */
    fun pushInput(handle: Long, buffer: ByteBuffer, count: Int): Int

    /** Füllt out mit [LatencyStats.FIELD_COUNT] Werten (Reihenfolge siehe [LatencyStats.fromArray]). */
    fun latencyStats(handle: Long, out: DoubleArray): Boolean

    /** Ebenenstapel von unten nach oben als parallele Arrays; false bei ungültigen Längen. */
    fun setLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
    ): Boolean
}

internal object JniEngineNative : EngineNative {

    init {
        System.loadLibrary("atelier_engine")
    }

    override fun version(): String = nativeVersion()
    override fun create(): Long = nativeCreate()
    override fun destroy(handle: Long) = nativeDestroy(handle)
    override fun attachSurface(handle: Long, surface: Surface): Boolean = nativeAttachSurface(handle, surface)
    override fun detachSurface(handle: Long) = nativeDetachSurface(handle)
    override fun resize(handle: Long, width: Int, height: Int): Boolean = nativeResize(handle, width, height)
    override fun requestRender(handle: Long) = nativeRequestRender(handle)
    override fun pushInput(handle: Long, buffer: ByteBuffer, count: Int): Int = nativePushInput(handle, buffer, count)
    override fun latencyStats(handle: Long, out: DoubleArray): Boolean = nativeLatencyStats(handle, out)
    override fun setLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
    ): Boolean = nativeSetLayers(handle, ids, visible, opacity, blendModes, activeId, backgroundArgb, backgroundVisible)

    private external fun nativeVersion(): String
    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeAttachSurface(handle: Long, surface: Surface): Boolean
    private external fun nativeDetachSurface(handle: Long)
    private external fun nativeResize(handle: Long, width: Int, height: Int): Boolean
    private external fun nativeRequestRender(handle: Long)
    private external fun nativePushInput(handle: Long, buffer: ByteBuffer, count: Int): Int
    private external fun nativeLatencyStats(handle: Long, out: DoubleArray): Boolean
    private external fun nativeSetLayers(
        handle: Long,
        ids: LongArray,
        visible: BooleanArray,
        opacity: FloatArray,
        blendModes: IntArray,
        activeId: Long,
        backgroundArgb: Int,
        backgroundVisible: Boolean,
    ): Boolean
}
