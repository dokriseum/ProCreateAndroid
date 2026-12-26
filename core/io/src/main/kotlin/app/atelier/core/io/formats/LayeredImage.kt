package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import java.io.IOException

/**
 * Bild mit Ebenen für Import und Export (Spec 09 §2–3: PSD, mehrseitiges TIFF, PDF-Seiten). Ebenen von unten nach
 * oben wie im Dokument: eine Gruppe steht über ihrem Inhalt, [ImageLayer.parent] ist der Index der Gruppe in
 * [layers] (-1 = oberste Stufe). Pixel immer in Bildgröße, RGBA8 premultiplied, Zeile 0 oben.
 */
class LayeredImage(
    val width: Int,
    val height: Int,
    val layers: List<ImageLayer>,
    /** Fertiges Bild (RGBA8 premultiplied); beim Lesen nur, wenn die Datei eines enthält. */
    val composite: ByteArray? = null,
) {
    init {
        require(width > 0 && height > 0) { "Bildgröße muss positiv sein: ${width}x$height" }
        layers.forEachIndexed { i, l ->
            require(l.parent < 0 || (l.parent > i && l.parent < layers.size)) { "Gruppe muss über ihrem Inhalt stehen: Ebene $i, Gruppe ${l.parent}" }
            require(l.parent < 0 || layers[l.parent].group) { "Ebene $i liegt in keiner Gruppe" }
            require(l.group || l.pixels == null || l.pixels.size == width * height * 4) { "Pixel von Ebene $i passen nicht" }
            require(l.mask == null || l.mask.size == width * height) { "Maske von Ebene $i passt nicht" }
        }
    }

    /** Erster Index im zusammenhängenden Abschnitt der Gruppe [index] (ihre Nachkommen); ohne Inhalt sie selbst. */
    fun subtreeStart(index: Int): Int {
        var start = index
        for (i in index - 1 downTo 0) {
            if (isInside(i, index)) start = i else break
        }
        return start
    }

    fun isInside(index: Int, ancestor: Int): Boolean {
        var p = layers[index].parent
        while (p >= 0) {
            if (p == ancestor) return true
            p = layers[p].parent
        }
        return false
    }

    val rasterCount: Int get() = layers.count { !it.group }
}

/** Ebene eines [LayeredImage]. Gruppen haben keine Pixel. */
class ImageLayer(
    val name: String,
    val pixels: ByteArray?,
    val group: Boolean = false,
    val parent: Int = -1,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.Normal,
    /** Nur Gruppen: „Durchreichen". */
    val passThrough: Boolean = false,
    val clipping: Boolean = false,
    /** Maske in Bildgröße, 1 Byte je Pixel (255 = sichtbar). */
    val mask: ByteArray? = null,
    val maskVisible: Boolean = true,
    /** Textebene (PSD): Inhalt zu den gerasterten [pixels]. */
    val text: ImportedText? = null,
)

/** Datei lässt sich nicht lesen (unbekannte Variante, beschädigt). */
open class UnsupportedImageException(message: String) : IOException(message)

/** Datei oder Bild passt nicht in den Speicher oder über die erlaubte Größe. */
class TooLargeException(message: String) : UnsupportedImageException(message)

/** Dateiart aus den ersten Bytes. */
enum class ImageFileKind {
    /** [Procreate] (ZIP mit `Document.archive`) erkennt nur der Leser des ZIP-Inhalts, nicht [of]. */
    Psd, Tiff, Pdf, Procreate, Other;

    companion object {
        fun of(head: ByteArray): ImageFileKind = when {
            head.startsWith(byteArrayOf('8'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(), 'S'.code.toByte())) -> Psd
            head.startsWith(byteArrayOf(0x49, 0x49, 0x2A, 0x00)) || head.startsWith(byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)) -> Tiff
            head.startsWith("%PDF".toByteArray()) -> Pdf
            else -> Other
        }

        private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
    }
}

/** Umrechnung zwischen premultiplied (Kern) und geradem Alpha (Dateiformate). */
object Alpha {
    fun straighten(premultiplied: ByteArray): ByteArray {
        val out = premultiplied.copyOf()
        for (i in out.indices step 4) {
            val a = out[i + 3].toInt() and 0xFF
            if (a == 0 || a == 255) {
                if (a == 0) { out[i] = 0; out[i + 1] = 0; out[i + 2] = 0 }
                continue
            }
            for (c in 0..2) out[i + c] = ((out[i + c].toInt() and 0xFF) * 255 + a / 2).div(a).coerceAtMost(255).toByte()
        }
        return out
    }

    fun premultiply(straight: ByteArray): ByteArray {
        val out = straight.copyOf()
        for (i in out.indices step 4) {
            val a = out[i + 3].toInt() and 0xFF
            if (a == 255) continue
            for (c in 0..2) out[i + c] = (((out[i + c].toInt() and 0xFF) * a + 127) / 255).toByte()
        }
        return out
    }
}

/** Dateinamen für „Ebenen als PNG-Dateien" (Spec 09 Ergänzungen): Name-1, Name-2 … von unten nach oben. */
fun layerFileNames(baseName: String, count: Int, extension: String): List<String> {
    val safe = baseName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Ebene" }
    return List(count) { "$safe-${it + 1}.$extension" }
}
