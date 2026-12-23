package app.atelier.core.io

import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.Mesh3D
import app.atelier.core.io.formats.ModelBinary
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Eine gespeicherte Leinwand: Dokument, Farben, Name und alle Tiles. */
class LoadedCanvas(
    val document: Document,
    val name: String,
    val created: Long,
    val colors: CanvasColors?,
    val tiles: List<TileBlob>,
    /** Auflösung für Druck und Maße (Spec 01 §2). */
    val dpi: Int = CanvasManifest.DEFAULT_DPI,
    /** Zeichenhilfe (Spec 08 §1); null = nie eingerichtet. */
    val guide: DrawingGuide? = null,
    /** Zeitpunkt des letzten Speicherns. */
    val modified: Long = 0,
)

/** Was die Hover-Vorschau der Galerie abspielt (Spec 01 Ergänzungen): Animation, Drehteller oder Zeitraffer. */
enum class CanvasMotion { None, Animation, Model3D }

/** Kachel der Galerie (Spec 01): Name, Maße, Zeiten und das Vorschaubild, falls es schon eins gibt. */
data class CanvasInfo(
    val id: DocumentId,
    val name: String,
    val modified: Long,
    val width: Int = 0,
    val height: Int = 0,
    val created: Long = 0,
    val dpi: Int = CanvasManifest.DEFAULT_DPI,
    val thumbnail: File? = null,
    val motion: CanvasMotion = CanvasMotion.None,
)

/** Grund, warum eine Leinwand nicht geladen werden kann. */
class CanvasLoadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Arbeitsverzeichnisse der Leinwände (Spec 09 §1): `<root>/<id>/manifest.json` und
 * `<root>/<id>/layers/<layerId>/tiles/<x>_<y>-<revision>.lz4`.
 *
 * Speichern ist inkrementell (nur übergebene Tiles werden geschrieben) und atomar: neue Tile-Dateien bekommen die
 * nächste Revision im Namen, das Manifest wird über eine Nachbardatei ersetzt, danach werden nicht mehr
 * verwendete Dateien gelöscht. Nicht thread-sicher: Aufrufe für dieselbe Leinwand nacheinander.
 */
class CanvasStore(private val root: File, private val appVersion: String = "") {

    fun directory(id: DocumentId) = File(root, id.value)

    fun exists(id: DocumentId) = File(directory(id), MANIFEST).isFile

    /** Alle lesbaren Leinwände, zuletzt geänderte zuerst. */
    fun list(): List<CanvasInfo> =
        root.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { dir ->
            val manifest = runCatching { readManifest(File(dir, MANIFEST)) }.getOrNull() ?: return@mapNotNull null
            if (dir.name != manifest.id) return@mapNotNull null  // halbe Kopie oder fremder Ordner
            runCatching {
                CanvasInfo(
                    id = DocumentId(manifest.id),
                    name = manifest.name,
                    modified = manifest.modified,
                    width = manifest.width,
                    height = manifest.height,
                    created = manifest.created,
                    dpi = manifest.dpi,
                    thumbnail = File(dir, THUMBNAIL).takeIf { it.isFile },
                    motion = when {
                        manifest.scene3D != null && File(dir, MODEL).isFile -> CanvasMotion.Model3D
                        manifest.animationAssist && !manifest.pageAssist -> CanvasMotion.Animation
                        else -> CanvasMotion.None
                    },
                )
            }.getOrNull()
        }.sortedByDescending { it.modified }

    fun thumbnailFile(id: DocumentId) = File(directory(id), THUMBNAIL)

    /** Reste abgebrochener Kopien entfernen; nur aufrufen, solange keine Leinwand gespeichert oder kopiert wird. */
    fun cleanUp() {
        root.listFiles { f -> f.isDirectory && f.name.endsWith(TEMP_SUFFIX) }.orEmpty().forEach { it.deleteRecursively() }
    }

    /** Neue, leere Leinwand anlegen (Galerie: „+"). */
    fun create(document: Document, name: String, dpi: Int, now: Long) =
        save(document, name, colors = null, tiles = emptyList(), now = now, dpi = dpi)

    /** Nur den Namen ändern; Änderungszeit und Inhalt bleiben. */
    fun rename(id: DocumentId, name: String) {
        val manifest = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        writeManifest(directory(id), manifest.copy(name = name))
    }

    /**
     * Unabhängige Kopie unter [newId] mit Namen [name] (Spec 01 §3: Duplizieren). Erst in einen Nachbarordner kopiert
     * und dann umbenannt: eine halbe Kopie taucht nie in der Liste auf.
     */
    fun duplicate(id: DocumentId, newId: DocumentId, name: String, now: Long) {
        val manifest = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        val temp = File(root, newId.value + TEMP_SUFFIX)
        temp.deleteRecursively()
        if (!directory(id).copyRecursively(temp, overwrite = true)) throw IOException("Kopieren fehlgeschlagen: $id")
        File(temp, MANIFEST + TEMP_SUFFIX).delete()
        writeManifest(temp, manifest.copy(id = newId.value, name = name, created = now, modified = now))
        if (!temp.renameTo(directory(newId))) {
            temp.deleteRecursively()
            throw IOException("Kopie konnte nicht abgelegt werden: $newId")
        }
    }

    /** Ebenen des Dokuments, für die noch keine Tiles gespeichert sind: die müssen vollständig übergeben werden. */
    fun layersWithoutTiles(document: Document): List<LayerId> {
        val stored = storedManifest(document.id)?.layers?.flatMap { listOfNotNull(it.id, it.mask?.id) }?.toSet() ?: emptySet()
        return document.pixelLayerIds.filter { it.value !in stored }
    }

    /**
     * Speichert Dokument, Name und Farben samt der geänderten [tiles] (leer = Tile entfernen). Ebenen, die das
     * Dokument nicht mehr hat, verschwinden aus der Datei.
     */
    fun save(
        document: Document,
        name: String,
        colors: CanvasColors?,
        tiles: List<TileBlob>,
        now: Long,
        created: Long = now,
        /** Vorschaubild (fertig kodiert); null = das bisherige behalten. */
        thumbnail: ByteArray? = null,
        dpi: Int? = null,
        /** Zeichenhilfe; null = die bisherige behalten. */
        guide: DrawingGuide? = null,
        /**
         * Alle Tiles ersetzen (Zuschneiden & Größe ändern, Spec 06 §4): [tiles] ist der vollständige neue Inhalt; bisherige
         * Tiles, Vorschaubild und gespeicherte Auswahlen (andere Größe) entfallen.
         */
        replaceAll: Boolean = false,
    ) {
        val dir = directory(document.id)
        dir.mkdirs()
        val previous = storedManifest(document.id)
        val revision = (previous?.revision ?: 0) + 1
        val columns = TileBlob.columns(document.width)
        val maps = if (replaceAll) mutableMapOf() else previous?.layers?.flatMap { layer ->
            listOfNotNull(layer.id to layer.tiles.toMutableMap(), layer.mask?.let { it.id to it.tiles.toMutableMap() })
        }?.toMap().orEmpty().toMutableMap()
        val pixelIds = document.pixelLayerIds.toSet()

        for (blob in tiles) {
            val layerId = blob.layer.value
            if (blob.layer !in pixelIds) continue
            val key = "${blob.tile % columns}_${blob.tile / columns}"
            val map = maps.getOrPut(layerId) { mutableMapOf() }
            if (blob.empty) {
                map.remove(key)
                continue
            }
            val fileName = "$key-$revision.lz4"
            writeAtomically(File(tilesDir(dir, layerId), fileName), blob.data)
            map[key] = fileName
        }

        val manifest = CanvasManifest(
            app = appVersion,
            id = document.id.value,
            name = name,
            created = previous?.created ?: created,
            modified = now,
            revision = revision,
            width = document.width,
            height = document.height,
            dpi = dpi ?: previous?.dpi ?: CanvasManifest.DEFAULT_DPI,
            background = ManifestBackground(document.background.color, document.background.visible),
            layers = document.layers.map { layer ->
                ManifestLayer(
                    id = layer.id.value,
                    name = layer.name,
                    visible = layer.visible,
                    opacity = layer.opacity,
                    blendMode = layer.blendMode.code,
                    locked = layer.locked,
                    tiles = if (layer.isGroup) emptyMap() else sortedTiles(maps[layer.id.value]),
                    group = layer.isGroup,
                    parent = layer.parentId?.value ?: 0,
                    alphaLock = layer.alphaLock,
                    clipping = layer.clipping,
                    reference = layer.reference,
                    collapsed = layer.collapsed,
                    passThrough = layer.passThrough,
                    assisted = layer.assisted,
                    text = layer.text?.let(ManifestText::of),
                    privateLayer = layer.isPrivate,
                    hold = layer.hold,
                    mask = layer.mask?.let { ManifestMask(it.id.value, it.visible, sortedTiles(maps[it.id.value])) },
                )
            },
            activeLayer = document.activeLayerId.value,
            maskSelected = document.maskSelected,
            nextLayerNumber = document.nextLayerNumber,
            nextLayerId = document.nextLayerId,
            colors = colors,
            guide = guide?.let(ManifestGuide::of) ?: previous?.guide,
            pageAssist = document.pageAssist,
            backgroundPage = document.backgroundPageId?.value ?: 0,
            animationAssist = document.animationAssist,
            animation = document.animation.takeIf { it != AnimationSettings() }?.let(ManifestAnimation::of),
            foregroundFrame = document.foregroundFrameId?.value ?: 0,
            scene3D = document.scene3D?.let(ManifestScene3D::of),
            colorProfile = document.colorProfile.code,
            bitDepth = if (document.deepColor) 16 else 8,
        )
        if (thumbnail != null) writeAtomically(File(dir, THUMBNAIL), thumbnail)
        if (replaceAll) {
            if (thumbnail == null) File(dir, THUMBNAIL).delete()
            File(dir, SELECTIONS).deleteRecursively()
        }
        writeManifest(dir, manifest)
        removeUnreferenced(dir, manifest)
    }

    /** Lädt eine Leinwand vollständig, mit allen Tiles auf einmal im Speicher. */
    fun load(id: DocumentId): LoadedCanvas {
        val tiles = mutableListOf<TileBlob>()
        val canvas = open(id)
        loadTiles(id) { tiles += it }
        return with(canvas) { LoadedCanvas(document, name, created, colors, tiles, dpi, guide, modified) }
    }

    /** Wie [load], aber ohne Tiles; die liefert [loadTiles] je Ebene. */
    fun open(id: DocumentId): LoadedCanvas {
        val manifest = try {
            readManifest(File(directory(id), MANIFEST))
        } catch (e: SerializationException) {
            throw CanvasLoadException("Manifest unlesbar: $id", e)
        } catch (e: IllegalArgumentException) {
            throw CanvasLoadException("Manifest ungültig: $id", e)
        }
        if (manifest.format != CanvasManifest.FORMAT) throw CanvasLoadException("Kein Leinwandformat: ${manifest.format}")
        if (manifest.version > CanvasManifest.VERSION) {
            throw CanvasLoadException("Leinwand aus einer neueren Version (Format ${manifest.version})")
        }
        val document = try {
            manifest.toDocument()
        } catch (e: IllegalArgumentException) {
            throw CanvasLoadException("Leinwand ungültig: ${e.message}", e)
        }
        cache[id] = manifest
        return LoadedCanvas(
            document, manifest.name, manifest.created, manifest.colors, emptyList(), manifest.dpi, manifest.guide?.toGuide(), manifest.modified,
        )
    }

    /** Übergibt die Tiles einer Leinwand Ebene für Ebene: so liegt nie mehr als eine im Speicher. */
    fun loadTiles(id: DocumentId, onLayer: (List<TileBlob>) -> Unit) {
        val manifest = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        val columns = TileBlob.columns(manifest.width)
        for ((layerId, layerTiles) in pixelTiles(manifest)) {
            val tiles = layerTiles.mapNotNull { (key, fileName) ->
                val (x, y) = key.split('_').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                val file = File(tilesDir(directory(id), layerId), fileName)
                if (!file.isFile) return@mapNotNull null  // fehlende Datei: Tile bleibt leer
                TileBlob(LayerId(layerId), y * columns + x, file.readBytes())
            }
            if (tiles.isNotEmpty()) onLayer(tiles)
        }
    }

    fun delete(id: DocumentId) {
        directory(id).deleteRecursively()
        cache.remove(id)
    }

    private val cache = mutableMapOf<DocumentId, CanvasManifest>()

    private fun storedManifest(id: DocumentId): CanvasManifest? =
        cache[id] ?: runCatching { readManifest(File(directory(id), MANIFEST)) }.getOrNull()?.also { cache[id] = it }

    private fun writeManifest(dir: File, manifest: CanvasManifest) {
        writeAtomically(File(dir, MANIFEST), json.encodeToString(CanvasManifest.serializer(), manifest).toByteArray())
        if (dir == directory(DocumentId(manifest.id))) cache[DocumentId(manifest.id)] = manifest
    }

    private fun readManifest(file: File): CanvasManifest = json.decodeFromString(CanvasManifest.serializer(), file.readText())

    private fun tilesDir(dir: File, layerId: Long) = File(dir, "layers/$layerId/tiles")

    private fun sortedTiles(tiles: Map<String, String>?): Map<String, String> =
        tiles.orEmpty().toSortedMap(compareBy({ it.length }, { it }))

    /** Tile-Zuordnungen aller Pixel-Ebenen (Rasterebenen und Masken) nach Id. */
    private fun pixelTiles(manifest: CanvasManifest): List<Pair<Long, Map<String, String>>> =
        manifest.layers.flatMap { layer ->
            listOfNotNull(layer.id to layer.tiles, layer.mask?.let { it.id to it.tiles })
        }

    /** Nicht mehr verwendete Tile-Dateien und Ebenen-Ordner entfernen (nach dem Tausch des Manifests). */
    private fun removeUnreferenced(dir: File, manifest: CanvasManifest) {
        val layersDir = File(dir, "layers")
        val keep = pixelTiles(manifest).associate { (layerId, tiles) -> layerId.toString() to tiles.values.toSet() }
        layersDir.listFiles().orEmpty().forEach { layerDir ->
            val files = keep[layerDir.name]
            if (files == null) {
                layerDir.deleteRecursively()
            } else {
                File(layerDir, "tiles").listFiles().orEmpty().forEach { if (it.name !in files) it.delete() }
            }
        }
        dir.listFiles { f -> f.name.endsWith(TEMP_SUFFIX) }.orEmpty().forEach { it.delete() }
    }

    /**
     * Gespeicherte Auswahlen (Spec 06 §1): Masken in Leinwandgröße mit 1 Byte je Pixel, komprimiert unter
     * `selections/<n>.sel` in ihrer Reihenfolge. Überzählige ältere Dateien werden entfernt.
     */
    /** Netz einer 3D-Leinwand ablegen (vor dem ersten [save], damit die Leinwand nie ohne Netz erscheint). */
    fun saveModel(id: DocumentId, mesh: Mesh3D) {
        val dir = directory(id)
        dir.mkdirs()
        writeAtomically(File(dir, MODEL), ModelBinary.write(mesh))
    }

    /** Netz der Leinwand; null ohne oder bei beschädigter Datei. */
    fun loadModel(id: DocumentId): Mesh3D? {
        val file = File(directory(id), MODEL)
        if (!file.isFile) return null
        return runCatching { ModelBinary.read(file.readBytes()) }.getOrNull()
    }

    fun saveSelections(id: DocumentId, masks: List<ByteArray>) {
        val dir = File(directory(id), SELECTIONS)
        dir.mkdirs()
        masks.forEachIndexed { i, mask -> writeAtomically(File(dir, "$i.sel"), deflate(mask)) }
        dir.listFiles().orEmpty().forEach { file ->
            val index = file.name.removeSuffix(".sel").toIntOrNull()
            if (index == null || index >= masks.size) file.delete()
        }
    }

    /** Gespeicherte Auswahlen der Leinwand; Dateien, die nicht genau [size] Bytes ergeben, werden übergangen. */
    fun loadSelections(id: DocumentId, size: Int): List<ByteArray> {
        val dir = File(directory(id), SELECTIONS)
        return generateSequence(0) { it + 1 }
            .map { File(dir, "$it.sel") }
            .takeWhile { it.isFile }
            .mapNotNull { file -> runCatching { inflate(file.readBytes(), size) }.getOrNull() }
            .toList()
    }

    companion object {
        const val MANIFEST = "manifest.json"
        /** Netz einer 3D-Leinwand (Spec 08 §8), siehe [app.atelier.core.io.formats.ModelBinary]. */
        const val MODEL = "model.bin"
        const val SELECTIONS = "selections"

        private fun deflate(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_SPEED)
            deflater.setInput(data)
            deflater.finish()
            val out = java.io.ByteArrayOutputStream(data.size / 8 + 64)
            val buffer = ByteArray(64 * 1024)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            deflater.end()
            return out.toByteArray()
        }

        private fun inflate(data: ByteArray, size: Int): ByteArray? {
            val inflater = Inflater()
            inflater.setInput(data)
            val out = ByteArray(size)
            var read = 0
            while (read < size && !inflater.finished()) {
                val n = inflater.inflate(out, read, size - read)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                read += n
            }
            val complete = read == size && inflater.finished()
            inflater.end()
            return out.takeIf { complete }
        }
        const val THUMBNAIL = "thumbnail.webp"
        private const val TEMP_SUFFIX = ".neu"

        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = false
        }

        /** Schreibt erst in eine Nachbardatei, synchronisiert sie auf den Datenträger und ersetzt dann. */
        internal fun writeAtomically(file: File, bytes: ByteArray) {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + TEMP_SUFFIX)
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) throw IOException("Datei konnte nicht ersetzt werden: $file")
            }
        }
    }
}
