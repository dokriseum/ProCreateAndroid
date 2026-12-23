package app.atelier.engine

/** Grafik-Backend des Geräts (Architektur §4.1); Codes wie rhi::Backend. */
enum class RenderBackend(val code: Int) {
    None(0),
    Gles(1),
    Vulkan(2),
    ;

    companion object {
        fun fromCode(code: Int): RenderBackend = entries.firstOrNull { it.code == code } ?: None
    }
}

/** Kennzahlen über die letzten Messungen (gleitendes Fenster, rund 1 s) in Millisekunden. */
data class LatencySummary(
    val count: Int,
    val lastMs: Double,
    val meanMs: Double,
    val maxMs: Double,
)

/**
 * Latenz vom jüngsten gezeichneten Eingabe-Sample bis zum Bild (Spec 10 §2, M0-QA-01).
 *
 * Gemessen ab dem Zeitstempel des MotionEvents, also ohne die Latenz des Digitizers davor:
 * eine Untergrenze der mit Highspeed-Kamera gemessenen Stift-zu-Pixel-Latenz.
 */
data class LatencyStats(
    /** Bis der Frame übergeben ist (eglSwapBuffers zurückgekehrt). Immer verfügbar. */
    val toSwap: LatencySummary,
    /** Bis der Frame tatsächlich angezeigt wurde; null, wenn das Gerät keine Anzeigezeitpunkte liefert. */
    val toPresent: LatencySummary?,
    /** Das Gerät zeichnet im Front-Buffer-Betrieb (M0-RD-02). */
    val frontBuffer: Boolean,
    /** Seit Start verworfene Eingabe-Samples (volle Warteschlange). */
    val droppedSamples: Long,
    /** Backend des aktuellen Geräts (M1-RD-02); None ohne Gerät. */
    val backend: RenderBackend = RenderBackend.None,
) {
    companion object {
        const val FIELD_COUNT = 12

        /** Liest das Feld-Array des Native-Kerns; Reihenfolge wie in nativeLatencyStats (engine_jni.cpp). */
        fun fromArray(values: DoubleArray): LatencyStats {
            require(values.size >= FIELD_COUNT) { "Erwartet $FIELD_COUNT Werte, erhalten ${values.size}" }
            val swap = LatencySummary(values[0].toInt(), values[1], values[2], values[3])
            val present = LatencySummary(values[4].toInt(), values[5], values[6], values[7])
            return LatencyStats(
                toSwap = swap,
                toPresent = present.takeIf { values[8] != 0.0 },
                frontBuffer = values[9] != 0.0,
                droppedSamples = values[10].toLong(),
                backend = RenderBackend.fromCode(values[11].toInt()),
            )
        }
    }
}

/** GPU-Name und Bilder seit dem letzten Abruf; langsam = über 50 ms auf dem Render-Thread. */
data class EngineDiagnostics(val gpu: String, val frames: Long, val slowFrames: Long, val slowestMs: Double)

/** Strichmessung seit dem letzten Abruf: langsamstes Bild und längste Zeit vom Absetzen bis zum fertigen Strich. */
data class StrokeStats(
    val frames: Long,
    val slowestFrameMs: Double,
    val settleMs: Double,
    /** Es wartet noch Eingabe oder Stricharbeit. */
    val pending: Boolean,
)
