package app.atelier.core.brushes

import app.atelier.engine.BrushImage
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Eigene Form- und Körnungsbilder (aus importierten Pinseln, Spec 09 §4) als PNG im App-Speicher. Der Name ergibt
 * sich aus dem Inhalt („form-…" bzw. „korn-…" + Prüfsumme): gleiche Bilder werden nur einmal abgelegt, und Pinsel
 * verweisen über den Namen darauf wie auf die eingebauten Bilder aus [BrushTextures].
 */
class BrushImageStore(private val dir: File) {

    /** Legt das Bild ab (falls neu) und liefert seinen Namen. */
    fun save(image: BrushImage, shape: Boolean): String {
        val name = nameOf(image, shape)
        val file = File(dir, "$name.png")
        if (!file.exists()) {
            dir.mkdirs()
            val temp = File(dir, "$name.png.neu")
            temp.writeBytes(GrayPng.encode(image))
            if (!temp.renameTo(file)) throw IOException("Bild konnte nicht gespeichert werden: $file")
        }
        return name
    }

    /** Das Bild zum Namen; null, wenn es fehlt, unlesbar ist oder kein eigenes Bild bezeichnet. */
    fun load(name: String): BrushImage? {
        if (!BrushTextures.isCustom(name)) return null
        val file = File(dir, "$name.png")
        return try {
            if (file.exists()) GrayPng.decode(file.readBytes()) else null
        } catch (e: IOException) {
            null
        }
    }

    /** Entfernt das Bild (z. B. nach einem abgebrochenen Import). */
    fun delete(name: String) {
        if (BrushTextures.isCustom(name)) File(dir, "$name.png").delete()
    }

    /** Alle abgelegten eigenen Bilder. */
    fun names(): List<String> =
        dir.listFiles { f -> f.name.endsWith(".png") }.orEmpty()
            .map { it.name.removeSuffix(".png") }
            .filter(BrushTextures::isCustom)
            .sorted()

    companion object {
        fun nameOf(image: BrushImage, shape: Boolean): String {
            val digest = MessageDigest.getInstance("SHA-256").apply {
                update("${image.width}x${image.height}".toByteArray())
                update(image.gray)
            }.digest()
            val hex = digest.take(8).joinToString("") { "%02x".format(it) }
            return (if (shape) BrushTextures.CUSTOM_SHAPE else BrushTextures.CUSTOM_GRAIN) + hex
        }
    }
}
