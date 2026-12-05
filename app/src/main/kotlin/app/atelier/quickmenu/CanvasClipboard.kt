package app.atelier.quickmenu

/**
 * Pixelarbeit der Zwischenablage (Spec 02 §6) auf RGBA8 premultiplied in Leinwandgröße, ohne Android-Abhängigkeit.
 * Die App behält kopierte Pixel in voller Leinwandgröße (Einfügen an derselben Stelle) und legt zusätzlich ein auf den
 * Inhalt zugeschnittenes PNG in die System-Zwischenablage.
 */
object CanvasClipboard {

    /** Pixel mit der Auswahl [mask] (1 Byte je Pixel) gewichten; ohne Maske unverändert. */
    fun masked(rgba: ByteArray, mask: ByteArray?): ByteArray {
        if (mask == null) return rgba
        require(mask.size * 4 == rgba.size) { "Maske passt nicht zur Leinwand" }
        val out = ByteArray(rgba.size)
        for (i in mask.indices) {
            val m = mask[i].toInt() and 0xFF
            if (m == 0) continue
            val o = i * 4
            if (m == 255) {
                System.arraycopy(rgba, o, out, o, 4)
            } else {
                for (c in 0 until 4) out[o + c] = (((rgba[o + c].toInt() and 0xFF) * m + 127) / 255).toByte()
            }
        }
        return out
    }

    /** Keine Pixel mit Deckung (dann gibt es nichts zu kopieren). */
    fun isEmpty(rgba: ByteArray): Boolean {
        for (i in 3 until rgba.size step 4) if (rgba[i].toInt() != 0) return false
        return true
    }

    /** Rechteck (x, y, Breite, Höhe) um alle Pixel mit Deckung; null, wenn keins. */
    fun bounds(rgba: ByteArray, width: Int, height: Int): IntArray? {
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width * 4
            for (x in 0 until width) {
                if (rgba[row + x * 4 + 3].toInt() == 0) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return if (maxX < 0) null else intArrayOf(minX, minY, maxX - minX + 1, maxY - minY + 1)
    }

    /** Ausschnitt [rect] (aus [bounds]) als eigenes RGBA-Feld. */
    fun crop(rgba: ByteArray, width: Int, rect: IntArray): ByteArray {
        val (x, y, w, h) = rect
        val out = ByteArray(w * h * 4)
        for (row in 0 until h) System.arraycopy(rgba, ((y + row) * width + x) * 4, out, row * w * 4, w * 4)
        return out
    }
}
