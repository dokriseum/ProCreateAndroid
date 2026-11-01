package app.atelier.engine

import android.view.Surface
import app.atelier.core.document.Document
import app.atelier.core.input.InputSampleBatch

/**
 * Typisierte Hülle um eine Native-Engine-Instanz (eine pro geöffneter Leinwand).
 *
 * Thread-Bindung: Alle Aufrufe müssen vom Thread kommen, der die Instanz erzeugt hat
 * (in der Praxis der Main-Thread, auf dem auch die SurfaceHolder-Callbacks laufen).
 * Der Native-Kern rendert auf seinem eigenen Thread; diese Klasse steuert nur den Lebenszyklus.
 * [detachSurface] blockiert, bis der Render-Thread die Oberfläche losgelassen hat – passend zu
 * `SurfaceHolder.Callback.surfaceDestroyed`, nach dem das System die Oberfläche sofort entfernt.
 *
 * Nach [close] ist die Instanz unbrauchbar; jeder weitere Aufruf außer [close] wirft.
 */
class EngineFacade internal constructor(private val native: EngineNative) : AutoCloseable {

    constructor() : this(JniEngineNative)

    private val ownerThread: Thread = Thread.currentThread()
    private var handle: Long = native.create()

    init {
        check(handle != 0L) { "Native-Engine konnte nicht erzeugt werden" }
    }

    val isClosed: Boolean
        get() = handle == 0L

    var hasSurface: Boolean = false
        private set

    /** Bindet die Oberfläche an; eine vorher angebundene wird ersetzt. false, wenn kein Fenster erzeugt werden konnte. */
    fun attachSurface(surface: Surface): Boolean {
        checkUsable()
        hasSurface = native.attachSurface(handle, surface)
        return hasSurface
    }

    fun detachSurface() {
        checkUsable()
        if (hasSurface) {
            native.detachSurface(handle)
            hasSurface = false
        }
    }

    /** Größe der angebundenen Oberfläche in Pixeln. false ohne Oberfläche oder bei ungültiger Größe. */
    fun resize(width: Int, height: Int): Boolean {
        checkUsable()
        return native.resize(handle, width, height)
    }

    /** Fordert einen neuen Frame an; der Native-Kern zeichnet asynchron auf seinem Render-Thread. */
    fun requestRender() {
        checkUsable()
        native.requestRender(handle)
    }

    /**
     * Übergibt die Samples an den Render-Thread, ohne auf ihn zu warten. Der Stapel kann danach sofort
     * wiederverwendet werden. Gibt die Anzahl angenommener Samples zurück; weniger als [InputSampleBatch.count]
     * bedeutet, dass die Native-Warteschlange voll war.
     */
    fun pushInput(batch: InputSampleBatch): Int {
        checkUsable()
        if (batch.isEmpty) return 0
        val accepted = native.pushInput(handle, batch.buffer, batch.count)
        check(accepted >= 0) { "Native-Kern hat den Eingabepuffer abgelehnt" }
        return accepted
    }

    /**
     * Übergibt Ebenenstapel und Hintergrund des Dokuments an den Native-Kern. Nach jeder Änderung am Dokument
     * aufrufen; der Kern gleicht über die LayerIds ab und zeichnet asynchron neu (Architektur §5).
     */
    fun setDocument(document: Document) {
        checkUsable()
        val layers = document.layers
        val accepted = native.setLayers(
            handle,
            LongArray(layers.size) { layers[it].id.value },
            BooleanArray(layers.size) { layers[it].visible },
            FloatArray(layers.size) { layers[it].opacity },
            IntArray(layers.size) { layers[it].blendMode.code },
            document.activeLayerId.value,
            document.background.color,
            document.background.visible,
        )
        check(accepted) { "Native-Kern hat den Ebenenstapel abgelehnt" }
    }

    private val latencyBuffer = DoubleArray(LatencyStats.FIELD_COUNT)

    /** Aktuelle Latenzwerte für das Diagnose-Overlay (M0-QA-01). */
    fun latencyStats(): LatencyStats {
        checkUsable()
        check(native.latencyStats(handle, latencyBuffer)) { "Native-Kern hat die Latenzwerte nicht geliefert" }
        return LatencyStats.fromArray(latencyBuffer)
    }

    override fun close() {
        checkThread()
        if (isClosed) return
        if (hasSurface) {
            native.detachSurface(handle)
            hasSurface = false
        }
        native.destroy(handle)
        handle = 0L
    }

    private fun checkUsable() {
        checkThread()
        check(!isClosed) { "EngineFacade wurde bereits geschlossen" }
    }

    private fun checkThread() {
        check(Thread.currentThread() === ownerThread) {
            "EngineFacade darf nur auf dem Thread \"${ownerThread.name}\" benutzt werden, " +
                "nicht auf \"${Thread.currentThread().name}\""
        }
    }

    companion object {
        /** Versionsstring des Native-Kerns. */
        fun engineVersion(): String = JniEngineNative.version()
    }
}
