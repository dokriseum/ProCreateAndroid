package app.atelier.core.io

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Eine gespeicherte Leinwand: Dokument, Farben, Name und alle Tiles. */
class LoadedCanvas(
    val document: Document,
    val name: String,
    val created: Long,
    val colors: CanvasColors?,
    val tiles: List<TileBlob>,
)

/** Kurzinfo für die Auswahl der zuletzt bearbeiteten Leinwand (Galerie folgt mit M1-IO-02). */
data class CanvasInfo(val id: DocumentId, val name: String, val modified: Long)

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
            runCatching { CanvasInfo(DocumentId(manifest.id), manifest.name, manifest.modified) }.getOrNull()
        }.sortedByDescending { it.modified }

    /** Ebenen des Dokuments, für die noch keine Tiles gespeichert sind: die müssen vollständig übergeben werden. */
    fun layersWithoutTiles(document: Document): List<LayerId> {
        val stored = storedManifest(document.id)?.layers?.map { it.id }?.toSet() ?: emptySet()
        return document.layers.map { it.id }.filter { it.value !in stored }
    }

    /**
     * Speichert Dokument, Name und Farben samt der geänderten [tiles] (leer = Tile entfernen). Ebenen, die das
     * Dokument nicht mehr hat, verschwinden aus der Datei.
     */
    fun save(document: Document, name: String, colors: CanvasColors?, tiles: List<TileBlob>, now: Long, created: Long = now) {
        val dir = directory(document.id)
        dir.mkdirs()
        val previous = storedManifest(document.id)
        val revision = (previous?.revision ?: 0) + 1
        val columns = TileBlob.columns(document.width)
        val maps = previous?.layers?.associate { it.id to it.tiles.toMutableMap() }.orEmpty().toMutableMap()

        for (blob in tiles) {
            val layerId = blob.layer.value
            if (document.layer(blob.layer) == null) continue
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
            background = ManifestBackground(document.background.color, document.background.visible),
            layers = document.layers.map { layer ->
                ManifestLayer(
                    id = layer.id.value,
                    name = layer.name,
                    visible = layer.visible,
                    opacity = layer.opacity,
                    blendMode = layer.blendMode.code,
                    locked = layer.locked,
                    tiles = maps[layer.id.value].orEmpty().toSortedMap(compareBy({ it.length }, { it })),
                )
            },
            activeLayer = document.activeLayerId.value,
            nextLayerNumber = document.nextLayerNumber,
            nextLayerId = document.nextLayerId,
            colors = colors,
        )
        writeAtomically(File(dir, MANIFEST), json.encodeToString(CanvasManifest.serializer(), manifest).toByteArray())
        cache[document.id] = manifest
        removeUnreferenced(dir, manifest)
    }

    /** Lädt eine Leinwand vollständig. */
    fun load(id: DocumentId): LoadedCanvas {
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
        val columns = TileBlob.columns(document.width)
        val tiles = manifest.layers.flatMap { layer ->
            layer.tiles.mapNotNull { (key, fileName) ->
                val (x, y) = key.split('_').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                val file = File(tilesDir(directory(id), layer.id), fileName)
                if (!file.isFile) return@mapNotNull null  // fehlende Datei: Tile bleibt leer
                TileBlob(LayerId(layer.id), y * columns + x, file.readBytes())
            }
        }
        cache[id] = manifest
        return LoadedCanvas(document, manifest.name, manifest.created, manifest.colors, tiles)
    }

    fun delete(id: DocumentId) {
        directory(id).deleteRecursively()
        cache.remove(id)
    }

    private val cache = mutableMapOf<DocumentId, CanvasManifest>()

    private fun storedManifest(id: DocumentId): CanvasManifest? =
        cache[id] ?: runCatching { readManifest(File(directory(id), MANIFEST)) }.getOrNull()?.also { cache[id] = it }

    private fun readManifest(file: File): CanvasManifest = json.decodeFromString(CanvasManifest.serializer(), file.readText())

    private fun tilesDir(dir: File, layerId: Long) = File(dir, "layers/$layerId/tiles")

    /** Nicht mehr verwendete Tile-Dateien und Ebenen-Ordner entfernen (nach dem Tausch des Manifests). */
    private fun removeUnreferenced(dir: File, manifest: CanvasManifest) {
        val layersDir = File(dir, "layers")
        val keep = manifest.layers.associate { it.id.toString() to it.tiles.values.toSet() }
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

    companion object {
        const val MANIFEST = "manifest.json"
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
