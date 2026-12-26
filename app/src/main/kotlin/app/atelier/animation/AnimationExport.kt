package app.atelier.animation

import app.atelier.core.io.WorkStep
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import app.atelier.core.document.Document
import app.atelier.core.document.FrameRun
import app.atelier.core.document.LayerId
import app.atelier.core.document.PlaybackMode
import app.atelier.core.document.animatedFrames
import app.atelier.core.document.frameRuns
import app.atelier.core.io.formats.ApngEncoder
import app.atelier.core.io.formats.GifEncoder
import app.atelier.engine.CanvasImage
import app.atelier.timelapse.YuvConverter
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Formate des Animationsexports (Spec 08 §6, R04 §4.4). */
enum class AnimationFormat(val extension: String, val mimeType: String, val transparency: Boolean, val loops: Boolean) {
    Gif("gif", "image/gif", transparency = true, loops = true),
    Apng("png", "image/png", transparency = true, loops = true),
    Mp4("mp4", "video/mp4", transparency = false, loops = false),
    WebM("webm", "video/webm", transparency = false, loops = false),
    Hevc("mp4", "video/mp4", transparency = false, loops = false),
    PngFrames("zip", "application/zip", transparency = true, loops = false),
}

/** Einstellungen des Exportdialogs. */
data class AnimationExportOptions(
    val format: AnimationFormat = AnimationFormat.Gif,
    val fps: Int,
    /** Web-tauglich: lange Kante höchstens [WEB_SIDE]; sonst volle Leinwandgröße (bei Videos so groß, wie der Encoder kann). */
    val webReady: Boolean = true,
    val loop: Boolean = true,
    val transparent: Boolean = false,
    val dither: Boolean = true,
    /** GIF: Deckung, ab der ein Bildpunkt sichtbar ist (0..255). */
    val alphaThreshold: Int = 128,
) {
    companion object {
        const val WEB_SIDE = 1080
    }
}

/** Welche Videoformate das Gerät kodieren kann. */
object VideoEncoders {
    private val list by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder } }

    /** Ein Encoder für [mime]; mit [hardware] nur einer mit Hardware-Beschleunigung (ab Android 10 erkennbar). */
    fun find(mime: String, hardware: Boolean = false): MediaCodecInfo? = list.firstOrNull { info ->
        info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
            (!hardware || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isHardwareAccelerated))
    }

    /** WebM: VP9, wenn möglich, sonst VP8. */
    val webmMime: String? by lazy {
        listOf(MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_VP8).firstOrNull { find(it) != null }
    }

    /** Die Formate, die sich hier exportieren lassen; HEVC nur mit Hardware-Encoder (Spec 08 §6). */
    fun available(): List<AnimationFormat> = AnimationFormat.entries.filter { format ->
        when (format) {
            AnimationFormat.Mp4 -> find(MediaFormat.MIMETYPE_VIDEO_AVC) != null
            AnimationFormat.WebM -> webmMime != null
            AnimationFormat.Hevc -> find(MediaFormat.MIMETYPE_VIDEO_HEVC, hardware = true) != null
            else -> true
        }
    }

    fun mime(format: AnimationFormat): String = when (format) {
        AnimationFormat.Mp4 -> MediaFormat.MIMETYPE_VIDEO_AVC
        AnimationFormat.Hevc -> MediaFormat.MIMETYPE_VIDEO_HEVC
        AnimationFormat.WebM -> webmMime ?: MediaFormat.MIMETYPE_VIDEO_VP8
        else -> error("$format ist kein Video")
    }
}

/** Ausgabegröße: eingepasst in [maxSide] (nie vergrößert); bei Videos gerade Kanten. */
fun animationSize(width: Int, height: Int, maxSide: Int, even: Boolean): Pair<Int, Int> {
    val scale = minOf(1f, maxSide.toFloat() / max(width, height))
    var w = (width * scale).roundToInt().coerceAtLeast(1)
    var h = (height * scale).roundToInt().coerceAtLeast(1)
    if (even) {
        w = (w / 2 * 2).coerceAtLeast(2)
        h = (h / 2 * 2).coerceAtLeast(2)
    }
    return w to h
}

/**
 * Exportiert die Animation eines Dokuments (Spec 08 §6) in eine Datei. [render] liefert das fertige Bild eines Frames
 * (mit Hinter- und Vordergrund, ohne Zwiebelhaut) in Leinwandgröße; es wird je Frame der Bildfolge einmal gerufen,
 * gehaltene Frames werden nicht neu gezeichnet. Blockiert bis auf [render]: nicht auf dem Main-Thread.
 */
class AnimationExporter(private val document: Document, private val options: AnimationExportOptions) {
    /** Bildfolge: bei „Einmal" nur hin, bei Ping-Pong hin und zurück. */
    val runs: List<FrameRun> = document.frameRuns(document.animation.playback)
    val frameCount: Int get() = runs.sumOf { it.count }

    /** Größe der Ausgabe. */
    val size: Pair<Int, Int> = run {
        val video = options.format in VIDEO
        val limit = if (options.webReady) AnimationExportOptions.WEB_SIDE else if (video) videoLimit() else MAX_IMAGE_SIDE
        val fitted = animationSize(document.width, document.height, limit, even = video)
        if (video && !videoSupports(fitted.first, fitted.second)) {
            // Manche Encoder wollen Vielfache von 16; die leichte Verzerrung fällt nicht auf.
            ((fitted.first / 16 * 16).coerceAtLeast(16)) to ((fitted.second / 16 * 16).coerceAtLeast(16))
        } else {
            fitted
        }
    }

    private fun videoSupports(w: Int, h: Int): Boolean {
        val mime = VideoEncoders.mime(options.format)
        val info = VideoEncoders.find(mime) ?: return true
        return info.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(w, h)
    }

    private fun videoLimit(): Int {
        val info = VideoEncoders.find(VideoEncoders.mime(options.format)) ?: return 1920
        val caps = info.getCapabilitiesForType(VideoEncoders.mime(options.format)).videoCapabilities
        return minOf(caps.supportedWidths.upper, caps.supportedHeights.upper)
    }

    /** false, wenn ein Bild fehlte; dann und bei Fehler oder Abbruch bleibt keine Datei zurück. [step] zählt die Bilder. */
    suspend fun export(file: File, step: WorkStep = WorkStep.None, render: suspend (LayerId) -> CanvasImage?): Boolean {
        var ok = false
        try {
            ok = write(file, step, render)
            return ok
        } finally {
            if (!ok) file.delete()
        }
    }

    private suspend fun write(file: File, step: WorkStep, render: suspend (LayerId) -> CanvasImage?): Boolean {
        val (w, h) = size
        return when (options.format) {
            AnimationFormat.Gif -> {
                val gif = GifEncoder(w, h, loop = options.loop && document.animation.playback != PlaybackMode.Once,
                    transparent = options.transparent, alphaThreshold = options.alphaThreshold, dither = options.dither)
                val delays = GifEncoder.delays(runs.map { it.count }, options.fps)
                for ((i, run) in runs.withIndex()) {
                    step.at(i.toFloat() / runs.size)
                    gif.addFrame(scaled(render(run.frame) ?: return false, w, h), delays[i])
                }
                file.writeBytes(gif.finish())
                true
            }
            AnimationFormat.Apng -> {
                val apng = ApngEncoder(w, h, runs.size, loop = options.loop && document.animation.playback != PlaybackMode.Once,
                    transparent = options.transparent)
                for ((i, run) in runs.withIndex()) {
                    step.at(i.toFloat() / runs.size)
                    apng.addFrame(scaled(render(run.frame) ?: return false, w, h), run.count, options.fps)
                }
                file.writeBytes(apng.finish())
                true
            }
            AnimationFormat.PngFrames -> {
                // Jeder Frame einmal, in der Reihenfolge der Zeitleiste.
                val frames = document.animatedFrames
                ZipOutputStream(FileOutputStream(file)).use { zip ->
                    for ((i, frame) in frames.withIndex()) {
                        step.at(i.toFloat() / frames.size)
                        val image = render(frame.id) ?: return false
                        val pixels = scaled(image, w, h)
                        val bytes = ApngEncoder(w, h, 1, transparent = options.transparent).apply { addFrame(pixels, 1, 1) }.finish()
                        zip.putNextEntry(ZipEntry("Frame %03d.png".format(java.util.Locale.ROOT, i + 1)))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
                true
            }
            else -> {
                val writer = AnimationVideoWriter(file, w, h, VideoEncoders.mime(options.format), options.fps,
                    if (options.format == AnimationFormat.WebM) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                    else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    for ((i, run) in runs.withIndex()) {
                        step.at(i.toFloat() / runs.size)
                        val image = render(run.frame) ?: run { writer.abandon(); return false }
                        writer.write(scaled(image, w, h), run.count)
                    }
                    writer.finish()
                } catch (e: Throwable) {  // auch Abbrechen
                    writer.abandon()
                    throw e
                }
                true
            }
        }
    }

    /** RGBA8 premultiplied in [w] × [h] (geglättet verkleinert). */
    private fun scaled(image: CanvasImage, w: Int, h: Int): ByteArray {
        if (image.width == w && image.height == h) return image.rgba
        val source = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        source.copyPixelsFromBuffer(ByteBuffer.wrap(image.rgba))
        val target = Bitmap.createScaledBitmap(source, w, h, true)
        source.recycle()
        val out = ByteArray(w * h * 4)
        target.copyPixelsToBuffer(ByteBuffer.wrap(out))
        target.recycle()
        return out
    }

    companion object {
        val VIDEO = setOf(AnimationFormat.Mp4, AnimationFormat.WebM, AnimationFormat.Hevc)
        private const val MAX_IMAGE_SIDE = 8192
    }
}

/**
 * Video mit fester Bildrate (MP4 mit H.264 oder HEVC, WebM mit VP8/VP9): ein gehaltener Frame wird wiederholt, so
 * stimmen Länge und Takt in jedem Abspielprogramm. Eingabe RGBA8 premultiplied über Schwarz (der Export hat einen
 * deckenden Hintergrund). Nur von einem Thread aus benutzen.
 */
class AnimationVideoWriter(
    private val file: File,
    val width: Int,
    val height: Int,
    mime: String,
    private val fps: Int,
    container: Int,
) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(mime)
    private val muxer = MediaMuxer(file.path, container)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxing = false
    private var input = 0L
    private val argb = IntArray(width * height)

    init {
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (width.toLong() * height * fps / 3).coerceIn(500_000L, 40_000_000L).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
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

    /** Ein Bild [repeat]-mal hintereinander. */
    fun write(rgba: ByteArray, repeat: Int) {
        for (i in 0 until width * height) {
            val o = i * 4
            argb[i] = (0xFF shl 24) or ((rgba[o].toInt() and 0xFF) shl 16) or ((rgba[o + 1].toInt() and 0xFF) shl 8) or
                (rgba[o + 2].toInt() and 0xFF)
        }
        repeat(repeat) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US * 50)
            if (index < 0) throw IllegalStateException("Encoder nimmt keine Bilder an")
            val image = codec.getInputImage(index) ?: throw IllegalStateException("Kein Eingabebild")
            YuvConverter.write(argb, width, height, image)
            codec.queueInputBuffer(index, 0, width * height * 3 / 2, input * 1_000_000L / fps, 0)
            input++
            drain(endOfStream = false)
        }
    }

    fun finish() {
        try {
            val index = codec.dequeueInputBuffer(TIMEOUT_US * 50)
            if (index >= 0) codec.queueInputBuffer(index, 0, 0, input * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(endOfStream = true)
        } finally {
            release()
        }
    }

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
            file.delete()
        }
        muxer.release()
    }

    private fun drain(endOfStream: Boolean) {
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    if (++idle > MAX_IDLE) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxing = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buffer != null && info.size > 0 && !config && muxing) muxer.writeSampleData(track, buffer, info)
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
        const val MAX_IDLE = 300
    }
}
