package app.atelier.paper

import android.graphics.Bitmap
import app.atelier.core.brushes.BrushImageIds
import app.atelier.core.document.Paper
import app.atelier.engine.EngineFacade

/** Gibt dem Kern das Papier der Leinwand; das Bild dazu muss hinterlegt sein, sonst wirkt es nicht. null = keins. */
fun EngineFacade.showPaper(paper: Paper?) {
    if (paper == null) return setPaper(0)
    setPaper(BrushImageIds.idOf(paper.texture), paper.scale, paper.strength, paper.tooth, paper.visibility)
}

/** Helligkeit je Pixel; durchsichtige Stellen gelten als weiß. */
fun Bitmap.luminance(): ByteArray {
    val out = ByteArray(width * height)
    val row = IntArray(width)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val c = row[x]
            val a = c ushr 24
            val gray = (299 * (c shr 16 and 0xFF) + 587 * (c shr 8 and 0xFF) + 114 * (c and 0xFF)) / 1000
            out[y * width + x] = ((gray * a + 255 * (255 - a)) / 255).toByte()
        }
    }
    return out
}
