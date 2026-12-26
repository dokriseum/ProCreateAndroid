package app.atelier.model3d

import app.atelier.core.io.WorkStep
import app.atelier.animation.AnimationVideoWriter
import app.atelier.animation.VideoEncoders
import app.atelier.animation.AnimationFormat
import app.atelier.core.document.Mesh3D
import app.atelier.core.io.formats.GifEncoder
import app.atelier.core.io.formats.GlbWriter
import app.atelier.core.io.formats.ObjWriter
import app.atelier.engine.CanvasImage
import app.atelier.share.ExportFormat
import app.atelier.share.ImageCodec
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI

/** Teilen einer 3D-Leinwand (Spec 08 §8, Spec 09 §3). */
enum class Share3D(val extension: String, val mimeType: String) {
    /** Modell mit der Leinwand als Textur (glTF-Binärdatei). */
    Glb("glb", "model/gltf-binary"),

    /** OBJ, MTL und Textur als ZIP. */
    Obj("zip", "application/zip"),

    /** Bild der aktuellen Ansicht. */
    Image("png", "image/png"),

    /** Rundumansicht: eine Umdrehung als GIF. */
    TurntableGif("gif", "image/gif"),

    /** Rundumansicht als MP4. */
    TurntableVideo("mp4", "video/mp4"),

    /** Die Textur (die Leinwand) als PNG. */
    Texture("png", "image/png"),
}

object Model3DExport {
    /** Bilder einer Umdrehung (bei [TURNTABLE_FPS] Bilder je Sekunde: vier Sekunden). */
    const val TURNTABLE_FRAMES = 96
    const val TURNTABLE_FPS = 24

    /** Lange Kante der Rundumansicht. */
    const val TURNTABLE_SIDE = 720

    fun png(image: CanvasImage): ByteArray = ImageCodec.encode(image, ExportFormat.Png, 100)

    fun glb(mesh: Mesh3D, texture: CanvasImage, name: String): ByteArray = GlbWriter.write(mesh, png(texture), name)

    /** ZIP mit `<name>.obj`, `<name>.mtl` und `<name>.png`. */
    fun objZip(mesh: Mesh3D, texture: CanvasImage, name: String): ByteArray {
        val safe = name.replace(Regex("[^A-Za-z0-9_-]+"), "_").ifBlank { "modell" }
        val (obj, mtl) = ObjWriter.write(mesh, "$safe.mtl", "$safe.png")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(entry: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("$safe.obj", obj.toByteArray())
            put("$safe.mtl", mtl.toByteArray())
            put("$safe.png", png(texture))
        }
        return out.toByteArray()
    }

    /** Größe der Rundumansicht im Seitenverhältnis der Ansicht, gerade Kanten (Video). */
    fun turntableSize(viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
        val w = viewWidth.coerceAtLeast(1)
        val h = viewHeight.coerceAtLeast(1)
        val scale = TURNTABLE_SIDE.toFloat() / maxOf(w, h)
        fun even(v: Float) = (v.toInt() / 2 * 2).coerceAtLeast(2)
        return even(w * scale) to even(h * scale)
    }

    /** Drehwinkel (Bogenmaß) des Bilds [index] einer Umdrehung ab [startYaw]. */
    fun turntableYaw(startYaw: Float, index: Int): Float = startYaw + (2 * PI * index / TURNTABLE_FRAMES).toFloat()

    /**
     * Rundumansicht schreiben: [render] liefert das Bild zum Drehwinkel. Ohne Video-Encoder für MP4 null; Fehler des
     * Encoders laufen weiter.
     */
    suspend fun turntable(
        kind: Share3D, width: Int, height: Int, startYaw: Float, cacheDir: File, step: WorkStep = WorkStep.None,
        render: suspend (Float) -> CanvasImage?,
    ): ByteArray? {
        when (kind) {
            Share3D.TurntableGif -> {
                val gif = GifEncoder(width, height, loop = true)
                for (i in 0 until TURNTABLE_FRAMES) {
                    step.at(i.toFloat() / TURNTABLE_FRAMES)
                    val image = render(turntableYaw(startYaw, i)) ?: return null
                    gif.addFrame(image.rgba, 100 / TURNTABLE_FPS)
                }
                return gif.finish()
            }
            Share3D.TurntableVideo -> {
                val mime = VideoEncoders.mime(AnimationFormat.Mp4)
                if (VideoEncoders.find(mime) == null) return null
                val file = File(cacheDir, "rundum.mp4")
                val writer = AnimationVideoWriter(file, width, height, mime, TURNTABLE_FPS, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    for (i in 0 until TURNTABLE_FRAMES) {
                        step.at(i.toFloat() / TURNTABLE_FRAMES)
                        val image = render(turntableYaw(startYaw, i))
                        if (image == null) {
                            writer.abandon()
                            return null
                        }
                        writer.write(image.rgba, 1)
                    }
                    writer.finish()
                } catch (e: Throwable) {  // auch Abbrechen
                    writer.abandon()
                    throw e
                }
                return try {
                    file.readBytes()
                } finally {
                    file.delete()
                }
            }
            else -> return null
        }
    }
}
