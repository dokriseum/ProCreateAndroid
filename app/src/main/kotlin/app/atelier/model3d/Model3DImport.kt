package app.atelier.model3d

import app.atelier.core.io.formats.TooLargeException
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import app.atelier.core.io.formats.GltfParser
import app.atelier.core.io.formats.ImportedModel
import app.atelier.core.io.formats.ModelImportException
import app.atelier.core.io.formats.ModelPacker
import app.atelier.core.io.formats.ObjParser
import app.atelier.core.io.formats.PackedModel
import app.atelier.share.ImageCodec
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * 3D-Modelle importieren (Spec 08 §8): OBJ (mit MTL und Texturen im ZIP), GLB und glTF mit eingebetteten Daten bzw.
 * im ZIP mit Nachbardateien. Die Texturen der Materialien landen nebeneinander in einer quadratischen Leinwand.
 * Blockiert – nur im Hintergrund aufrufen.
 */
object Model3DImport {
    /** Seitenlänge der Leinwand eines importierten Modells (ohne größere Texturen). */
    const val SIDE = 2048

    /** Größte Seitenlänge, auch wenn die Texturen größer sind. */
    const val MAX_SIDE = 4096

    /** Höchstens so viele Bytes werden gelesen. */
    private const val MAX_FILE_BYTES = 256L * 1024 * 1024

    private val EXTENSIONS = setOf("obj", "glb", "gltf")

    /** Ist die Datei (nach Name oder ersten Bytes) ein 3D-Modell bzw. ein ZIP mit einem? */
    fun isModel(resolver: ContentResolver, uri: Uri): Boolean {
        val name = fileName(resolver, uri)?.lowercase().orEmpty()
        val ext = name.substringAfterLast('.', "")
        if (ext in EXTENSIONS) return true
        val head = ByteArray(4)
        val n = runCatching { resolver.openInputStream(uri)?.use { it.read(head) } ?: 0 }.getOrDefault(0)
        if (n == 4 && GltfParser.isGlb(head + ByteArray(8))) return true
        if (ext == "zip" || (n == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte())) {
            return runCatching { zipEntries(resolver, uri, namesOnly = true).keys.any { it.substringAfterLast('.').lowercase() in EXTENSIONS } }
                .getOrDefault(false)
        }
        return false
    }

    fun fileName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    /** Liest das Modell; wirft [ModelImportException] bei unlesbaren Dateien. */
    fun read(resolver: ContentResolver, uri: Uri): ImportedModel {
        val bytes = readAll(resolver, uri)
        val name = fileName(resolver, uri)?.lowercase().orEmpty()
        if (GltfParser.isGlb(bytes)) return GltfParser.parseGlb(bytes)
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val files = unzip(bytes)
            val lookup = lookupIn(files)
            val main = files.keys.firstOrNull { it.lowercase().endsWith(".glb") }
                ?: files.keys.firstOrNull { it.lowercase().endsWith(".gltf") }
                ?: files.keys.firstOrNull { it.lowercase().endsWith(".obj") }
                ?: throw ModelImportException("ZIP ohne Modell")
            val dir = main.substringBeforeLast('/', "")
            val relative: (String) -> ByteArray? = { path -> lookup(if (dir.isEmpty()) path else "$dir/$path") ?: lookup(path) }
            val data = files.getValue(main)
            return when {
                main.lowercase().endsWith(".glb") -> GltfParser.parseGlb(data, relative)
                main.lowercase().endsWith(".gltf") -> GltfParser.parseGltf(data.decodeToString(), relative)
                else -> ObjParser.parse(data.decodeToString(), relative)
            }
        }
        val text = bytes.decodeToString()
        return if (name.endsWith(".gltf") || text.trimStart().startsWith("{")) GltfParser.parseGltf(text)
        else ObjParser.parse(text)
    }

    /** Leinwandgröße: [SIDE], größer, wenn eine Textur es braucht (Raster der Materialien), höchstens [MAX_SIDE]. */
    fun sideFor(packed: PackedModel): Int {
        var side = SIDE
        for (cell in packed.cells) {
            val texture = cell.material.texture ?: continue
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(texture, 0, texture.size, bounds)
            if (bounds.outWidth <= 0) continue
            val need = maxOf(bounds.outWidth / cell.rect.width, bounds.outHeight / cell.rect.height)
            while (side < need && side < MAX_SIDE) side *= 2
        }
        return side
    }

    /**
     * Malt die Texturen (bzw. Grundfarben) der Materialien in ihre Felder: Pixel in Leinwandgröße, RGBA8
     * premultiplied. Eine Grundfarbe ungleich Weiß färbt die Textur ein (wie glTF).
     */
    fun bake(packed: PackedModel, side: Int): ByteArray {
        val bitmap = createBitmap(side, side)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        for (cell in packed.cells) {
            val r = cell.rect
            val rect = RectF(r.x * side, r.y * side, (r.x + r.width) * side, (r.y + r.height) * side)
            val material = cell.material
            val texture = material.texture?.let { decodeTexture(it, rect.width().toInt(), rect.height().toInt()) }
            if (texture == null) {
                paint.colorFilter = null
                paint.color = material.baseColor
                canvas.drawRect(rect, paint)
                continue
            }
            paint.color = 0xFFFFFFFF.toInt()
            paint.colorFilter = if (material.baseColor or 0xFF000000.toInt() != 0xFFFFFFFF.toInt()) {
                PorterDuffColorFilter(material.baseColor or 0xFF000000.toInt(), PorterDuff.Mode.MULTIPLY)
            } else {
                null
            }
            canvas.drawBitmap(texture, null, rect, paint)
            texture.recycle()
        }
        return ImageCodec.canvasPixels(bitmap, side, side).also { bitmap.recycle() }
    }

    private fun decodeTexture(bytes: ByteArray, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun readAll(resolver: ContentResolver, uri: Uri): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw ModelImportException("Datei nicht lesbar")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_FILE_BYTES) throw ModelImportException("Datei zu groß", TooLargeException("Datei"))
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    }

    private fun zipEntries(resolver: ContentResolver, uri: Uri, namesOnly: Boolean): Map<String, ByteArray> {
        val input = resolver.openInputStream(uri) ?: return emptyMap()
        return ZipInputStream(input).use { readZip(it, namesOnly) }
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = ZipInputStream(bytes.inputStream()).use { readZip(it, false) }

    private fun readZip(zip: ZipInputStream, namesOnly: Boolean): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val name = entry.name.replace('\\', '/')
            if (name.startsWith("__MACOSX/") || name.contains("../")) continue
            if (namesOnly) {
                out[name] = ByteArray(0)
                continue
            }
            val data = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = zip.read(chunk)
                if (n < 0) break
                total += n
                if (total > MAX_FILE_BYTES) throw ModelImportException("ZIP zu groß", TooLargeException("ZIP"))
                data.write(chunk, 0, n)
            }
            out[name] = data.toByteArray()
        }
        return out
    }

    /** Dateien im ZIP nach Pfad, sonst nach Namen ohne Groß-/Kleinschreibung. */
    private fun lookupIn(files: Map<String, ByteArray>): (String) -> ByteArray? {
        val byLower = files.mapKeys { it.key.lowercase() }
        val byName = files.entries.associate { it.key.substringAfterLast('/').lowercase() to it.value }
        return { path ->
            val clean = path.replace('\\', '/').removePrefix("./")
            files[clean] ?: byLower[clean.lowercase()] ?: byName[clean.substringAfterLast('/').lowercase()]
        }
    }
}
