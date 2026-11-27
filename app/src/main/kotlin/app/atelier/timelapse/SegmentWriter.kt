package app.atelier.timelapse

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import app.atelier.core.io.timelapse.TimelapseStore
import java.io.File
import kotlin.math.min

/**
 * Schreibt Bilder als H.264-Video mit 30 Bildern/s in eine MP4-Datei (Spec 08 §7). Eingabe über YUV-Puffer mit
 * eigenen Zeitstempeln (Bild n = n/30 s), ohne B-Frames: so sind Stücke ohne Neukodieren aneinanderhängbar. Bilder
 * anderer Größe werden mittig eingepasst (schwarzer Rand). Nur von einem Thread aus benutzen.
 */
class SegmentWriter(private val file: File, val width: Int, val height: Int) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MIME)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxing = false
    private var input = 0L
    private var output = 0L
    private val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(frame)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val argb = IntArray(width * height)

    /** Geschriebene Bilder. */
    val frames: Int get() = input.toInt()

    init {
        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate(width, height))
            setInteger(MediaFormat.KEY_FRAME_RATE, TimelapseStore.FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: RuntimeException) {
            codec.release()
            muxer.release()
            file.delete()
            throw e
        }
    }

    /** Ein Bild anhängen (RGBA8 premultiplied wie vom Kern bzw. eine Bitmap). */
    fun write(source: Bitmap) {
        canvas.drawColor(Color.BLACK)
        val scale = min(width.toFloat() / source.width, height.toFloat() / source.height)
        val w = source.width * scale
        val h = source.height * scale
        val dst = RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), dst, paint)
        frame.getPixels(argb, 0, width, 0, 0, width, height)
        val index = codec.dequeueInputBuffer(TIMEOUT_US * 50)
        if (index < 0) throw IllegalStateException("Encoder nimmt keine Bilder an")
        val image = codec.getInputImage(index) ?: throw IllegalStateException("Kein Eingabebild")
        YuvConverter.write(argb, width, height, image)
        codec.queueInputBuffer(index, 0, width * height * 3 / 2, input * TimelapseStore.FRAME_US, 0)
        input++
        drain(endOfStream = false)
    }

    /** Abschließen: restliche Bilder ausgeben, Datei fertig schreiben. */
    fun finish() {
        try {
            val index = codec.dequeueInputBuffer(TIMEOUT_US * 50)
            if (index >= 0) codec.queueInputBuffer(index, 0, 0, input * TimelapseStore.FRAME_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(endOfStream = true)
        } finally {
            release()
        }
    }

    /** Ohne fertige Datei abbrechen. */
    fun abandon() {
        release()
        file.delete()
    }

    private fun release() {
        try {
            codec.stop()
        } catch (e: IllegalStateException) {
            // schon gestoppt
        }
        codec.release()
        try {
            if (muxing) muxer.stop()
        } catch (e: IllegalStateException) {
            file.delete()  // ohne Bilder lässt sich keine Datei schließen
        }
        muxer.release()
        frame.recycle()
    }

    private fun drain(endOfStream: Boolean) {
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    if (++idle > MAX_IDLE) return  // Encoder hängt: lieber unvollständig als blockiert
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxing = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buffer != null && info.size > 0 && !config && muxing) {
                        // Zeitstempel nach Reihenfolge: ohne B-Frames kommen die Bilder in Eingabereihenfolge.
                        info.presentationTimeUs = output * TimelapseStore.FRAME_US
                        output++
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    companion object {
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val TIMEOUT_US = 10_000L
        private const val MAX_IDLE = 300

        /** Etwa 4 Bit je Bildpunkt und Sekunde bei 30 Bildern/s – Zeitraffer ändern sich von Bild zu Bild wenig. */
        fun bitrate(width: Int, height: Int): Int = (width.toLong() * height * 4).coerceIn(1_000_000L, 40_000_000L).toInt()
    }
}

/** ARGB → YUV 4:2:0 (BT.601, eingeschränkter Bereich) in ein Eingabebild des Encoders, beliebige Ebenen-Schrittweiten. */
object YuvConverter {
    fun write(argb: IntArray, width: Int, height: Int, image: android.media.Image) {
        val y = image.planes[0]
        val u = image.planes[1]
        val v = image.planes[2]
        val yBuf = y.buffer
        val uBuf = u.buffer
        val vBuf = v.buffer
        for (row in 0 until height) {
            val base = row * y.rowStride
            for (col in 0 until width) {
                yBuf.put(base + col * y.pixelStride, luma(argb[row * width + col]).toByte())
            }
        }
        for (row in 0 until height / 2) {
            for (col in 0 until width / 2) {
                // Mittel aus 2×2 Bildpunkten.
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = argb[(row * 2 + dy) * width + col * 2 + dx]
                    r += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                }
                r /= 4
                g /= 4
                b /= 4
                uBuf.put(row * u.rowStride + col * u.pixelStride, chromaU(r, g, b).toByte())
                vBuf.put(row * v.rowStride + col * v.pixelStride, chromaV(r, g, b).toByte())
            }
        }
    }

    fun luma(p: Int): Int {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
    }

    fun chromaU(r: Int, g: Int, b: Int) = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128

    fun chromaV(r: Int, g: Int, b: Int) = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
}
