package app.atelier.share

import app.atelier.core.document.DocumentId
import app.atelier.core.io.formats.LayeredImage

/**
 * Übergabe eines gelesenen Ebenenbilds von der Galerie an die Leinwand im selben Prozess, damit die Datei nicht
 * zweimal gelesen wird. Ist der Prozess inzwischen neu gestartet, liest die Leinwand die Datei selbst.
 */
object PendingImports {
    private val images = HashMap<DocumentId, LayeredImage>()

    @Synchronized
    fun put(id: DocumentId, image: LayeredImage) {
        images.clear()  // nur die jüngste Übergabe zählt
        images[id] = image
    }

    @Synchronized
    fun take(id: DocumentId): LayeredImage? = images.remove(id)
}
