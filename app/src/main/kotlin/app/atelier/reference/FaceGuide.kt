package app.atelier.reference

import androidx.compose.ui.geometry.Offset
import com.google.ar.core.ArCoreApk
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Ob die AR-Gesichtsmalerei auf diesem Gerät läuft (R01 §10). */
enum class FaceSupport {
    /** ARCore prüft noch (erste Abfrage nach dem Start kann dauern). */
    Checking,

    /** ARCore installiert und aktuell. */
    Ready,

    /** Gerät kann es, „Google Play-Dienste für AR" fehlen oder sind zu alt. */
    NeedsInstall,

    /** Gerät kann es nicht (oder ohne Netz unbekannt): Gesicht zeigt nur die Kamera. */
    Unsupported,
    ;

    companion object {
        fun of(availability: ArCoreApk.Availability): FaceSupport = when (availability) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> Ready
            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED,
            -> NeedsInstall
            ArCoreApk.Availability.UNKNOWN_CHECKING -> Checking
            else -> Unsupported
        }
    }
}

/**
 * Hilfslinien für Augen, Brauen, Nase, Mund und Gesichtsumriss auf der Leinwand (R01 §10). Die Leinwand liegt als
 * Textur auf dem Gesichtsnetz von ARCore (468 Punkte); die Linien verbinden die Texturkoordinaten ausgewählter
 * Punkte. Die Nummern folgen dem kanonischen Gesichtsnetz (gleiche Topologie wie das quelloffene Face-Mesh-Modell).
 * Die Texturkoordinaten kommen vom Gerät, sobald einmal ein Gesicht erkannt wurde, und werden gemerkt ([FaceUvStore]).
 */
object FaceGuide {
    const val VERTICES = 468

    /** Geschlossene Umrisse. */
    val LOOPS: List<IntArray> = listOf(
        // Gesichtsumriss
        intArrayOf(
            10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176,
            149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109,
        ),
        // Auge (Bildseite rechts) und Auge (links)
        intArrayOf(362, 382, 381, 380, 374, 373, 390, 249, 263, 466, 388, 387, 386, 385, 384, 398),
        intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246),
        // Lippen außen
        intArrayOf(61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 409, 270, 269, 267, 0, 37, 39, 40, 185),
    )

    /** Offene Linien: Brauen, Nasenrücken, Nasenflügel. */
    val LINES: List<IntArray> = listOf(
        intArrayOf(336, 296, 334, 293, 300),
        intArrayOf(70, 63, 105, 66, 107),
        intArrayOf(168, 6, 197, 195, 5, 4, 1),
        intArrayOf(98, 97, 2, 326, 327),
    )

    /**
     * Linienzüge in Leinwandpixeln aus den Texturkoordinaten [uv] (u, v je Punkt; v = 0 oben wie im Bild) für eine
     * Leinwand [width] × [height]. Umrisse sind geschlossen (erster Punkt am Ende wiederholt). Leer, wenn [uv] nicht
     * zum Gesichtsnetz passt.
     */
    fun polylines(uv: FloatArray, width: Int, height: Int): List<List<Offset>> {
        if (uv.size < VERTICES * 2 || width <= 0 || height <= 0) return emptyList()
        fun point(i: Int) = Offset(uv[2 * i] * width, uv[2 * i + 1] * height)
        return LOOPS.map { loop -> (loop + loop[0]).map(::point) } + LINES.map { line -> line.map(::point) }
    }
}

/** Texturkoordinaten des Gesichtsnetzes, einmal vom Gerät gelesen, als kleine Datei gemerkt (für die Hilfslinien). */
class FaceUvStore(private val file: File) {

    fun load(): FloatArray? = runCatching {
        val bytes = file.readBytes()
        if (bytes.size != FaceGuide.VERTICES * 2 * 4) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        FloatArray(buffer.remaining()).also(buffer::get).takeIf { uv -> uv.all { it.isFinite() } }
    }.getOrNull()

    /** Speichert [uv], wenn es zum Gesichtsnetz passt; true bei Erfolg. */
    fun save(uv: FloatArray): Boolean {
        if (uv.size != FaceGuide.VERTICES * 2) return false
        val buffer = ByteBuffer.allocate(uv.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(uv)
        return runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(buffer.array())
            tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
        }.getOrDefault(false)
    }
}
