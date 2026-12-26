package app.atelier.timelapse

import kotlin.coroutines.cancellation.CancellationException
import app.atelier.core.io.WorkStep
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import app.atelier.core.io.timelapse.TimelapseMeta
import app.atelier.core.io.timelapse.TimelapseQuality
import app.atelier.core.io.timelapse.TimelapseSegment
import app.atelier.core.io.timelapse.TimelapseStore
import app.atelier.engine.EngineFacade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Zeitraffer-Aufnahme einer Leinwand (Spec 08 §7). [onChange] fordert nach jeder Änderung ein Bild beim Kern an (auf
 * dem Main-Thread nur ein Aufruf ohne Warten); ein eigener Thread holt die Bilder ab, kodiert sie und schließt je 300
 * Bilder ein Stück ab. Die Bilder kommen aus dem Dokument, nie vom Bildschirm.
 */
class TimelapseRecorder(
    val store: TimelapseStore,
    private val engine: EngineFacade,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val onFramesChanged: (Int) -> Unit = {},
) {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "Zeitraffer").apply { priority = Thread.MIN_PRIORITY } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private var pump: Job? = null

    @Volatile
    var meta: TimelapseMeta = store.load()
        private set

    private var writer: SegmentWriter? = null
    private var writerFile: File? = null
    private var pendingFrames = 0

    /** Bilder insgesamt (abgeschlossen und im laufenden Stück). */
    val frames: Int get() = meta.frames + pendingFrames

    /** Zeitraffer für alle Leinwände aus (Erweiterte Einstellungen): es entstehen keine Bilder. */
    @Volatile
    var globallyDisabled = false

    /** Das Gerät ist voll: keine neuen Bilder, bis wieder ein Speichern gelingt. Das laufende Stück wird noch abgeschlossen. */
    @Volatile
    var paused = false
        set(value) {
            if (value && !field) scope.launch { closeSegment() }
            field = value
        }

    /** Main-Thread: nach einer Änderung (Strich übernommen, Rückgängig …) ein Bild anfordern. */
    fun onChange() {
        if (!meta.enabled || globallyDisabled || paused || engine.isClosed) return
        val (w, h) = videoSize()
        engine.requestFrameCapture(maxOf(w, h))
        if (pump?.isActive != true) pump = scope.launch { pumpFrames() }
    }

    fun videoSize(): Pair<Int, Int> =
        if (meta.width > 0) meta.width to meta.height else TimelapseStore.videoSize(canvasWidth, canvasHeight, meta.quality)

    /** Bilder abholen, solange welche kommen (eine Anforderung liefert ihr Bild nach dem nächsten Frame). */
    private suspend fun pumpFrames() {
        var idle = 0
        while (scope.isActive && idle < IDLE_POLLS) {
            val frame = if (engine.isClosed) null else engine.takeFrameCapture()
            if (frame == null) {
                idle++
                delay(POLL_MS)
                continue
            }
            idle = 0
            encode(frame)
        }
    }

    private fun encode(frame: EngineFacade.FrameCapture) {
        val bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        try {
            if (paused && writer == null) return
            bitmap.copyPixelsFromBuffer(frame.pixels)
            val w = writer ?: openSegment() ?: return
            w.write(bitmap)
            pendingFrames = w.frames
            if (w.frames >= TimelapseStore.SEGMENT_FRAMES) closeSegment()
            onFramesChanged(frames)
        } catch (e: RuntimeException) {
            // Encoder-Fehler: dieses Stück verwerfen, beim nächsten Bild neu beginnen.
            writer?.abandon()
            writer = null
            pendingFrames = 0
        } finally {
            bitmap.recycle()
        }
    }

    private fun openSegment(): SegmentWriter? {
        val (w, h) = videoSize()
        val file = store.nextSegmentFile(meta)
        // Den letzten Platz der Leinwand lassen: ein Video darf ihr das Speichern nicht nehmen.
        if (file.parentFile?.let { it.usableSpace < MIN_FREE } == true) return null
        return try {
            SegmentWriter(file, w, h).also {
                writer = it
                writerFile = file
                if (meta.width == 0) meta = meta.copy(width = w, height = h)
            }
        } catch (e: RuntimeException) {
            null
        } catch (e: IOException) {
            null
        }
    }

    private fun closeSegment() {
        val w = writer ?: return
        val file = writerFile ?: return
        writer = null
        writerFile = null
        val count = w.frames
        try {
            w.finish()
        } catch (e: RuntimeException) {
            file.delete()
            pendingFrames = 0
            return
        }
        pendingFrames = 0
        if (count > 0 && file.isFile) {
            meta = meta.copy(segments = meta.segments + TimelapseSegment(file.name, count))
            try {
                store.save(meta)
            } catch (e: IOException) {
                // nächster Versuch beim nächsten Stück
            }
        }
    }

    /** Laufendes Stück abschließen (App geht in den Hintergrund); wartet darauf. */
    suspend fun flush() = withContext(dispatcher) {
        pump?.cancel()
        // Was noch in der Schlange des Kerns liegt, mitnehmen.
        while (!engine.isClosed) {
            val frame = engine.takeFrameCapture() ?: break
            encode(frame)
        }
        closeSegment()
    }

    suspend fun setEnabled(on: Boolean) = withContext(dispatcher) {
        meta = meta.copy(enabled = on)
        store.save(meta)
    }

    /** Andere Auflösung: nur ohne Aufnahme (sonst passten die Stücke nicht zusammen). */
    suspend fun setQuality(quality: TimelapseQuality) = withContext(dispatcher) {
        if (meta.frames > 0 || writer != null) return@withContext
        meta = meta.copy(quality = quality, width = 0, height = 0)
        store.save(meta)
    }

    /** Alles abschließen und den Thread beenden; danach nicht mehr benutzen. */
    suspend fun close() {
        flush()
        executor.shutdown()
    }

    private companion object {
        const val POLL_MS = 40L
        const val MIN_FREE = 64L * 1024 * 1024
        const val IDLE_POLLS = 25
    }
}

/** Zusammenfügen und Kürzen (Spec 08 §7). Alles blockierend; im Hintergrund aufrufen. */
object TimelapseExporter {
    /** Alle Stücke ohne Neukodieren in eine Datei; false ohne Bilder. Bei Fehler oder Abbruch ([step]) bleibt keine Datei. */
    fun merge(store: TimelapseStore, meta: TimelapseMeta, out: File, step: WorkStep = WorkStep.None): Boolean {
        var ok = false
        try {
            ok = mergeAll(store, meta, out, step)
            return ok
        } finally {
            if (!ok) out.delete()
        }
    }

    private fun mergeAll(store: TimelapseStore, meta: TimelapseMeta, out: File, step: WorkStep): Boolean {
        if (meta.segments.isEmpty()) return false
        out.delete()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var offsetUs = 0L
        val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE)
        val info = MediaCodec.BufferInfo()
        var done = 0
        var complete = false
        try {
            for (segment in meta.segments) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(store.file(segment).path)
                    if (extractor.trackCount == 0) continue
                    extractor.selectTrack(0)
                    if (track < 0) {
                        track = muxer.addTrack(extractor.getTrackFormat(0))
                        muxer.start()
                    }
                    while (true) {
                        info.size = extractor.readSampleData(buffer, 0)
                        if (info.size < 0) break
                        info.offset = 0
                        info.presentationTimeUs = offsetUs + extractor.sampleTime
                        info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        muxer.writeSampleData(track, buffer, info)
                        if (done++ % 32 == 0) step.at(done.toFloat() / meta.frames.coerceAtLeast(1))
                        extractor.advance()
                    }
                } finally {
                    extractor.release()
                }
                offsetUs += segment.frames * TimelapseStore.FRAME_US
            }
            if (track >= 0) muxer.stop()
            complete = true
        } finally {
            // Mitten im Schreiben beendet der Muxer die Datei nicht mehr; der eigentliche Fehler zählt.
            if (complete) muxer.release() else runCatching { muxer.release() }
        }
        return track >= 0
    }

    /**
     * Gekürzt auf höchstens 30 Sekunden: gleichmäßig ausgewählte Bilder neu kodiert. [step] zählt die Bilder.
     * Mit höchstens 900 Bildern entspricht das dem Zusammenfügen. Bei Fehler oder Abbruch bleibt keine Datei.
     */
    fun short(store: TimelapseStore, meta: TimelapseMeta, out: File, step: WorkStep = WorkStep.None): Boolean {
        val total = meta.frames
        if (total == 0) return false
        if (total <= TimelapseStore.SHORT_FRAMES) return merge(store, meta, out, step)
        val picked = TimelapseStore.sampleIndices(total)
        out.delete()
        val writer = SegmentWriter(out, meta.width, meta.height)
        val retrievers = HashMap<Int, MediaMetadataRetriever>()
        try {
            for ((n, index) in picked.withIndex()) {
                val (segment, local) = TimelapseStore.locate(meta.segments, index)
                val retriever = retrievers.getOrPut(segment) {
                    MediaMetadataRetriever().apply { setDataSource(store.file(meta.segments[segment]).path) }
                }
                val bitmap = retriever.getFrameAtIndex(local) ?: continue
                writer.write(bitmap)
                bitmap.recycle()
                // Ältere Stücke freigeben, sobald sie durch sind.
                retrievers.keys.filter { it < segment }.forEach { retrievers.remove(it)?.release() }
                step.at((n + 1f) / picked.size)
            }
            writer.finish()
        } catch (e: CancellationException) {
            writer.abandon()
            throw e
        } catch (e: RuntimeException) {
            writer.abandon()
            return false
        } finally {
            retrievers.values.forEach { it.release() }
        }
        return out.isFile
    }

    private const val MAX_SAMPLE = 8 * 1024 * 1024
}
