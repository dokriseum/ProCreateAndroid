package app.atelier.core.brushes

import app.atelier.core.io.formats.ReadGuard
import app.atelier.core.io.formats.TooLargeException
import app.atelier.engine.BrushImage
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Eigene Pinseldateien (Spec 09 §4):
 * - `.atbrush`: ZIP mit `brush.json` (Pinsel wie in der Bibliothek, Format `atelier-brush`), dazu die Bilder als PNG
 *   (`shape.png`, `grain.png`, beim Dual Brush `dual-shape.png`, `dual-grain.png`) und optional `preview.png`.
 * - `.atbrushset`: ZIP mit `set.json` (Name und Reihenfolge) und den einzelnen `.atbrush`-Dateien.
 *
 * Beim Lesen werden Bilder an Namen gebunden ([resolve]): ein PNG, das einem eingebauten Bild gleichen Namens
 * gleicht, nutzt dieses; jedes andere wird ein eigenes Bild ([BrushImageStore]).
 */
object BrushArchive {
    const val BRUSH_EXTENSION = "atbrush"
    const val SET_EXTENSION = "atbrushset"
    const val BRUSH_FORMAT = "atelier-brush"
    const val SET_FORMAT = "atelier-brush-set"
    const val VERSION = 1

    /** Grenzen gegen beschädigte oder bösartige Dateien. */
    private const val MAX_ENTRY_BYTES = 32L shl 20
    private const val MAX_TOTAL_BYTES = 256L shl 20
    private const val MAX_ENTRIES = 20_000

    private const val BRUSH_JSON = "brush.json"
    private const val SET_JSON = "set.json"
    private const val PREVIEW = "preview.png"

    /** Bildplätze eines Pinsels: Dateiname im Archiv und Form oder Körnung. */
    enum class Slot(val file: String, val shape: Boolean) {
        Shape("shape.png", true),
        Grain("grain.png", false),
        DualShape("dual-shape.png", true),
        DualGrain("dual-grain.png", false),
        ;

        fun name(brush: Brush): String? = when (this) {
            Shape -> brush.shape
            Grain -> brush.grain
            DualShape -> brush.dual?.shape
            DualGrain -> brush.dual?.grain
        }

        fun with(brush: Brush, name: String?): Brush = when (this) {
            Shape -> brush.copy(shape = name)
            Grain -> brush.copy(grain = name)
            DualShape -> brush.dual?.let { brush.copy(dual = it.copy(shape = name)) } ?: brush
            DualGrain -> brush.dual?.let { brush.copy(dual = it.copy(grain = name)) } ?: brush
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    private data class BrushFile(
        @EncodeDefault val format: String = BRUSH_FORMAT,
        @EncodeDefault val version: Int = VERSION,
        val brush: Brush,
    )

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    private data class SetFile(
        @EncodeDefault val format: String = SET_FORMAT,
        @EncodeDefault val version: Int = VERSION,
        val name: String,
        val brushes: List<String>,
    )

    private val json = Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    /** Ein gelesener Pinsel: Werte wie in der Datei (Bildnamen noch ungebunden) und die mitgelieferten Bilder. */
    class Entry(val brush: Brush, val images: Map<Slot, BrushImage>)

    /** Inhalt einer Datei: ein Pinsel ([setName] null) oder ein Set. */
    class Contents(val setName: String?, val brushes: List<Entry>)

    // --- Schreiben ---

    /** `.atbrush` mit allen Bildern, die [image] liefert, und optional der Vorschau (PNG). */
    fun writeBrush(brush: Brush, image: (String) -> BrushImage?, preview: ByteArray? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.entry(BRUSH_JSON, json.encodeToString(BrushFile.serializer(), BrushFile(brush = brush.forFile())).toByteArray())
            for (slot in Slot.entries) {
                val img = slot.name(brush)?.let(image) ?: continue
                zip.entry(slot.file, GrayPng.encode(img))
            }
            if (preview != null) zip.entry(PREVIEW, preview)
        }
        return out.toByteArray()
    }

    /** `.atbrushset`: die Pinsel als einzelne `.atbrush` in Reihenfolge, dazu `set.json`. */
    fun writeSet(
        name: String,
        brushes: List<Brush>,
        image: (String) -> BrushImage?,
        preview: (Brush) -> ByteArray? = { null },
    ): ByteArray {
        val files = brushes.mapIndexed { i, b -> "%03d-%s.%s".format(i + 1, fileStem(b.name), BRUSH_EXTENSION) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.entry(SET_JSON, json.encodeToString(SetFile.serializer(), SetFile(name = name, brushes = files)).toByteArray())
            brushes.forEachIndexed { i, b -> zip.entry(files[i], writeBrush(b, image, preview(b))) }
        }
        return out.toByteArray()
    }

    /** Dateiname ohne Endung: unzulässige Zeichen werden „_", kein Punkt am Anfang; leer = „Pinsel". */
    fun fileStem(name: String): String =
        name.trim().replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trimStart('.').take(BrushNames.MAX_LENGTH).trim()
            .ifEmpty { "Pinsel" }

    // Ohne Zurücksetzpunkt (gehört zur eigenen Bibliothek) und ohne Bild-Ids.
    private fun Brush.forFile() = copy(resetPoint = null)

    private fun ZipOutputStream.entry(name: String, data: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(data)
        closeEntry()
    }

    // --- Lesen ---

    /**
     * Eigene Pinseldatei, `.brush`/`.brushset` oder `.abr`.
     * @param fileName Dateiname ohne Endung; Set-Name für `.abr` mit mehreren Spitzen.
     * @throws IOException wenn es keine lesbare Pinseldatei ist.
     */
    fun read(bytes: ByteArray, fileName: String? = null): Contents = ReadGuard.run("Pinseldatei") { readAll(bytes, fileName) }

    private fun readAll(bytes: ByteArray, fileName: String?): Contents {
        // Interop (Spec 09 §2): .abr hat keinen ZIP-Kopf, .brush / .brushset sind ZIP mit Brush.archive.
        if (AbrBrushes.looksLike(bytes)) return AbrBrushes.read(bytes, fileName)
        if (ProcreateBrushes.looksLike(bytes)) return ProcreateBrushes.read(bytes)
        val entries = unzip(bytes)
        val budget = ImageBudget()
        entries[SET_JSON]?.let { setJson ->
            val set = parse(setJson, SetFile.serializer())
            if (set.format != SET_FORMAT || set.version > VERSION) throw IOException("Unbekanntes Set-Format ${set.format} ${set.version}")
            val brushes = set.brushes.map { file ->
                val data = entries[file] ?: throw IOException("Pinsel fehlt im Set: $file")
                readBrush(unzip(data), budget)
            }
            if (brushes.isEmpty()) throw IOException("Leeres Set")
            return Contents(set.name, brushes)
        }
        return Contents(null, listOf(readBrush(entries, budget)))
    }

    private fun readBrush(entries: Map<String, ByteArray>, budget: ImageBudget): Entry {
        val data = entries[BRUSH_JSON] ?: throw IOException("Keine Pinseldatei (brush.json fehlt)")
        val file = parse(data, BrushFile.serializer())
        if (file.format != BRUSH_FORMAT || file.version > VERSION) throw IOException("Unbekanntes Pinselformat ${file.format} ${file.version}")
        val images = Slot.entries.mapNotNull { slot -> entries[slot.file]?.let { slot to budget.decode(it) } }.toMap()
        return Entry(file.brush, images)
    }

    /** Alle Bilder einer Datei liegen bis zum Ablegen im Speicher; zusammen dürfen sie ihn nicht füllen. */
    internal class ImageBudget {
        private var used = 0L

        fun decode(png: ByteArray): BrushImage = GrayPng.decode(png).also {
            used += it.gray.size
            ReadGuard.bytes(used * 2)
        }
    }

    private fun <T> parse(data: ByteArray, serializer: kotlinx.serialization.KSerializer<T>): T = try {
        json.decodeFromString(serializer, data.toString(Charsets.UTF_8))
    } catch (e: SerializationException) {
        throw IOException("Pinseldatei unlesbar: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("Pinseldatei ungültig: ${e.message}", e)
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (out.size >= MAX_ENTRIES) throw IOException("Zu viele Einträge")
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var size = 0L
                    while (true) {
                        val n = zip.read(chunk)
                        if (n < 0) break
                        size += n
                        total += n
                        if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) throw TooLargeException("Pinseldatei zu groß")
                        buffer.write(chunk, 0, n)
                    }
                    out[entry.name.substringAfterLast('/')] = buffer.toByteArray()
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("Kein gültiges ZIP", e)
        }
        if (out.isEmpty()) throw IOException("Keine Pinseldatei")
        return out
    }

    /**
     * Bindet die Bilder eines gelesenen Pinsels: [builtIn] liefert eingebaute Bilder zum Namen (null = unbekannt),
     * [store] legt eigene ab und gibt ihren Namen. Ein Platz ohne PNG behält nur eingebaute Namen.
     */
    fun resolve(entry: Entry, builtIn: (String) -> BrushImage?, store: (BrushImage, Boolean) -> String): Brush {
        var brush = entry.brush
        for (slot in Slot.entries) {
            val hint = slot.name(entry.brush)
            val png = entry.images[slot]
            val name = when {
                png == null -> hint?.takeIf { builtIn(it) != null && kindMatches(it, slot) }
                hint != null && kindMatches(hint, slot) && builtIn(hint)?.sameAs(png) == true -> hint
                else -> store(png, slot.shape)
            }
            brush = slot.with(brush, name)
        }
        return brush
    }

    private fun kindMatches(name: String, slot: Slot) = if (slot.shape) BrushTextures.isShape(name) else BrushTextures.isGrain(name)

    private fun BrushImage.sameAs(other: BrushImage) = width == other.width && height == other.height && gray.contentEquals(other.gray)
}
