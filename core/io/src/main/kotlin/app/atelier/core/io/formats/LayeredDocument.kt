package app.atelier.core.io.formats

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerKind
import app.atelier.core.document.LayerMask
import app.atelier.core.document.TextContent

/**
 * Brücke zwischen [LayeredImage] und [Document] für den Import (PSD, TIFF-Seiten, PDF-Seiten). Die Ids sind fest:
 * Ebene i bekommt LayerId(i + 1), Masken folgen danach in Reihenfolge. So findet die Leinwand nach dem Öffnen zu
 * jeder Ebene ihre Pixel, ohne dass die Zuordnung übergeben werden muss.
 */
object LayeredDocument {

    /** Wo die Pixel einer Datei-Ebene im Dokument landen: Rasterebene und ggf. ihre Maske. */
    class Target(val index: Int, val layer: LayerId, val mask: LayerId?)

    /** [text] macht aus dem Inhalt einer Textebene eine echte (null = Schrift fehlt, die Ebene bleibt ein Bild). */
    fun toDocument(
        image: LayeredImage,
        id: DocumentId,
        text: (ImportedText) -> TextContent? = { null },
        fallbackName: (Int) -> String,
    ): Document {
        val n = image.layers.size
        var nextMask = n + 1L
        var number = 0
        val layers = image.layers.mapIndexed { i, l ->
            val parent = if (l.parent >= 0) LayerId(l.parent + 1L) else null
            if (l.group) {
                Layer(
                    LayerId(i + 1L), l.name.ifBlank { fallbackName(++number) },
                    visible = l.visible, opacity = l.opacity.coerceIn(0f, 1f), blendMode = l.blendMode,
                    kind = LayerKind.Group, parentId = parent, passThrough = l.passThrough,
                )
            } else {
                number++
                Layer(
                    LayerId(i + 1L), l.name.ifBlank { fallbackName(number) },
                    visible = l.visible, opacity = l.opacity.coerceIn(0f, 1f), blendMode = l.blendMode,
                    parentId = parent, clipping = l.clipping && hasBaseBelow(image, i),
                    mask = if (l.mask != null) LayerMask(LayerId(nextMask++), l.maskVisible) else null,
                    text = l.text?.let(text),
                )
            }
        }.toMutableList()
        if (layers.none { !it.isGroup }) layers.add(0, Layer(LayerId(nextMask++), fallbackName(1)))
        val active = layers.last { !it.isGroup }.id
        return Document(
            id, image.width, image.height, layers, active,
            nextLayerNumber = number + 1,
            nextLayerId = nextMask,
        )
    }

    /** Ziele aller Rasterebenen in derselben Zählung wie [toDocument]. */
    fun targets(image: LayeredImage): List<Target> {
        var nextMask = image.layers.size + 1L
        return image.layers.mapIndexedNotNull { i, l ->
            if (l.group) null else Target(i, LayerId(i + 1L), if (l.mask != null) LayerId(nextMask++) else null)
        }
    }

    /** Clipping braucht direkt darunter eine Rasterebene in derselben Gruppe. */
    private fun hasBaseBelow(image: LayeredImage, index: Int): Boolean {
        val below = image.layers.getOrNull(index - 1) ?: return false
        return below.parent == image.layers[index].parent && !below.group
    }

    /** Maske als Graustufe → Pixel für den Kern (deckendes Grau, Wert = Sichtbarkeit). */
    fun maskPixels(mask: ByteArray): ByteArray {
        val out = ByteArray(mask.size * 4)
        for (i in mask.indices) {
            out[i * 4] = mask[i]; out[i * 4 + 1] = mask[i]; out[i * 4 + 2] = mask[i]; out[i * 4 + 3] = 0xFF.toByte()
        }
        return out
    }

    /** Pixel einer Maske aus dem Kern → Graustufe; wie im Kern: Wert = 1 − a + Helligkeit (leer = sichtbar). */
    fun maskValues(pixels: ByteArray): ByteArray = ByteArray(pixels.size / 4) { i ->
        val r = pixels[i * 4].toInt() and 0xFF
        val g = pixels[i * 4 + 1].toInt() and 0xFF
        val b = pixels[i * 4 + 2].toInt() and 0xFF
        val a = pixels[i * 4 + 3].toInt() and 0xFF
        (255 - a + (0.3f * r + 0.59f * g + 0.11f * b)).let { Math.round(it) }.coerceIn(0, 255).toByte()
    }
}
