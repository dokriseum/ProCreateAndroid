package app.atelier.core.io.timelapse

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import kotlin.math.floor
import kotlin.math.min

/** Videoauflösung des Zeitraffers (Spec 08 §7): lange und kurze Kante des Rahmens, in den die Leinwand passt. */
enum class TimelapseQuality(val long: Int, val short: Int) {
    P1080(1920, 1080),
    K2(2560, 1440),
    K4(3840, 2160),
}

/** Ein abgeschlossenes Stück des Zeitraffers (je höchstens [TimelapseStore.SEGMENT_FRAMES] Bilder). */
@Serializable
data class TimelapseSegment(val file: String, val frames: Int)

/** `timelapse/meta.json` einer Leinwand. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TimelapseMeta(
    @EncodeDefault val version: Int = 1,
    val enabled: Boolean = true,
    val quality: TimelapseQuality = TimelapseQuality.P1080,
    /** Videogröße, festgelegt mit dem ersten Bild (0 = noch keine). */
    val width: Int = 0,
    val height: Int = 0,
    val segments: List<TimelapseSegment> = emptyList(),
) {
    val frames: Int get() = segments.sumOf { it.frames }
}

/**
 * Ablage des Zeitraffers einer Leinwand (Spec 08 §7): abgeschlossene MP4-Stücke und ihre Beschreibung. Ein Stück, das
 * nicht in der Beschreibung steht, wurde nie fertig (App beendet) und wird beim Laden entfernt.
 */
class TimelapseStore(val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val metaFile get() = File(dir, META)

    fun load(): TimelapseMeta {
        val meta = try {
            if (metaFile.isFile) json.decodeFromString<TimelapseMeta>(metaFile.readText()) else TimelapseMeta()
        } catch (e: SerializationException) {
            TimelapseMeta()
        } catch (e: IllegalArgumentException) {
            TimelapseMeta()
        }
        // Nur Stücke behalten, deren Datei es gibt; unvollständige Dateien entfernen.
        val present = meta.segments.filter { File(dir, it.file).isFile && it.frames > 0 }
        val known = present.map { it.file }.toSet()
        dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".mp4") && it.name !in known }.forEach { it.delete() }
        return meta.copy(segments = present)
    }

    fun save(meta: TimelapseMeta) {
        dir.mkdirs()
        val temp = File(dir, "$META.tmp")
        temp.writeText(json.encodeToString(TimelapseMeta.serializer(), meta))
        if (!temp.renameTo(metaFile)) {
            metaFile.delete()
            if (!temp.renameTo(metaFile)) throw IOException("meta.json nicht geschrieben")
        }
    }

    /** Datei für das nächste Stück (fortlaufend nummeriert). */
    fun nextSegmentFile(meta: TimelapseMeta): File {
        val next = (meta.segments.mapNotNull { it.file.removePrefix(PREFIX).removeSuffix(".mp4").toIntOrNull() }.maxOrNull() ?: 0) + 1
        dir.mkdirs()
        return File(dir, PREFIX + next.toString().padStart(4, '0') + ".mp4")
    }

    /** Alles löschen (neue Aufnahme, z. B. mit anderer Auflösung). */
    fun clear(meta: TimelapseMeta): TimelapseMeta {
        dir.listFiles().orEmpty().filter { it.name.endsWith(".mp4") }.forEach { it.delete() }
        val cleared = meta.copy(width = 0, height = 0, segments = emptyList())
        save(cleared)
        return cleared
    }

    fun file(segment: TimelapseSegment) = File(dir, segment.file)

    /**
     * Fertige Stücke in Reihenfolge, nur lesend (Hover-Vorschau der Galerie): anders als [load] räumt das nichts auf,
     * denn die Leinwand kann gleichzeitig in einem anderen Fenster aufnehmen.
     */
    fun segmentFiles(): List<File> {
        val meta = runCatching {
            if (metaFile.isFile) json.decodeFromString<TimelapseMeta>(metaFile.readText()) else null
        }.getOrNull() ?: return emptyList()
        return meta.segments.filter { it.frames > 0 }.map { File(dir, it.file) }.filter { it.isFile && it.length() > 0 }
    }

    companion object {
        const val META = "meta.json"
        const val PREFIX = "segment_"

        /** Spec 08 §7: je 300 Bilder ein Stück. */
        const val SEGMENT_FRAMES = 300
        const val FPS = 30
        const val FRAME_US = 1_000_000L / FPS

        /** Kürzung auf 30 Sekunden (Spec 08 §7). */
        const val SHORT_FRAMES = 30 * FPS

        /**
         * Videogröße: die Leinwand eingepasst in den Rahmen der Auflösung (Hoch- oder Querformat), beide Kanten auf
         * Vielfache von 16 abgerundet (Anforderung der H.264-Encoder). Kleine Leinwände werden vergrößert.
         */
        fun videoSize(canvasWidth: Int, canvasHeight: Int, quality: TimelapseQuality): Pair<Int, Int> {
            val landscape = canvasWidth >= canvasHeight
            val boxW = if (landscape) quality.long else quality.short
            val boxH = if (landscape) quality.short else quality.long
            val scale = min(boxW.toDouble() / canvasWidth, boxH.toDouble() / canvasHeight)
            fun even(v: Double) = (floor(v / 16.0).toInt() * 16).coerceAtLeast(16)
            return even(canvasWidth * scale) to even(canvasHeight * scale)
        }

        /** Gleichmäßig ausgewählte Bilder für eine Kürzung auf [target] Bilder (alle, wenn es nicht mehr sind). */
        fun sampleIndices(total: Int, target: Int = SHORT_FRAMES): List<Int> =
            if (total <= target) {
                (0 until total).toList()
            } else {
                // Erstes und letztes Bild immer dabei.
                List(target) { k -> ((k.toLong() * (total - 1)) / (target - 1)).toInt() }
            }

        /** Stück und Bild darin zu einem Bild des ganzen Zeitraffers. */
        fun locate(segments: List<TimelapseSegment>, index: Int): Pair<Int, Int> {
            var rest = index
            for ((i, s) in segments.withIndex()) {
                if (rest < s.frames) return i to rest
                rest -= s.frames
            }
            throw IndexOutOfBoundsException("Bild $index, vorhanden ${segments.sumOf { it.frames }}")
        }
    }
}
