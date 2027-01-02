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
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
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
    /** Es gibt einen früheren Stand ([CanvasStore.restorePrevious]). */
    val hasPrevious: Boolean = false,
)

/** Früherer Stand einer Leinwand: wann er gespeichert wurde und sein Vorschaubild. */
data class PreviousState(val modified: Long, val width: Int, val height: Int, val thumbnail: File?)

/** Ergebnis von „Galerie prüfen": geprüfte, wiederhergestellte und nicht lesbare Leinwände. */
data class GalleryCheck(val checked: Int, val repaired: Int, val unreadable: Int)

/** Grund, warum eine Leinwand nicht geladen werden kann. */
class CanvasLoadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Arbeitsverzeichnisse der Leinwände (Spec 09 §1): `<root>/<id>/manifest.json` und
 * `<root>/<id>/layers/<layerId>/tiles/<x>_<y>-<revision>.lz4`.
 *
 * Speichern ist inkrementell (nur übergebene Tiles werden geschrieben) und atomar: neue Tile-Dateien bekommen die
 * nächste Revision im Namen, das Manifest wird über eine Nachbardatei ersetzt, danach werden nicht mehr
 * verwendete Dateien gelöscht. Scheitert das Speichern (volles Gerät), bleibt der letzte Stand ganz und das schon
 * Geschriebene verschwindet wieder.
 *
 * Früherer Stand (Spec 13 §1.2): ein zweites Manifest [PREVIOUS] neben dem aktuellen. Unveränderte Tiles gehören beiden.
 * Für jede Leinwand läuft nur ein schreibender Aufruf zur Zeit, auch über mehrere Stores hinweg.
 */
class CanvasStore(
    private val root: File,
    private val appVersion: String = "",
    /** Vor jedem Schritt, der etwas auf dem Datenträger ändert; Tests lassen ihn dort scheitern. */
    private val beforeStep: () -> Unit = {},
) {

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
                    hasPrevious = File(dir, PREVIOUS).isFile,
                )
            }.getOrNull()
        }.sortedByDescending { it.modified }

    /** War das Gerät voll? Nicht jeder Schreibweg nennt den Grund, deshalb zählt auch der freie Platz. */
    fun isFull(error: IOException): Boolean =
        generateSequence<Throwable>(error) { it.cause }.any { e -> FULL.any { it in e.message.orEmpty() } } ||
            root.usableSpace in 0 until MIN_FREE

    fun thumbnailFile(id: DocumentId) = File(directory(id), THUMBNAIL)

    /** Reste abgebrochener Kopien entfernen; nur aufrufen, solange keine Leinwand gespeichert oder kopiert wird. */
    fun cleanUp() {
        root.listFiles { f -> f.isDirectory && f.name.endsWith(TEMP_SUFFIX) }.orEmpty().forEach { it.deleteRecursively() }
    }

    /** Neue, leere Leinwand anlegen (Galerie: „+"). */
    fun create(document: Document, name: String, dpi: Int, now: Long) =
        save(document, name, colors = null, tiles = emptyList(), now = now, dpi = dpi)

    /** Nur den Namen ändern; Änderungszeit und Inhalt bleiben. */
    fun rename(id: DocumentId, name: String): Unit = locked(id) {
        val manifest = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        writeManifest(directory(id), manifest.copy(name = name))
    }

    /**
     * Unabhängige Kopie unter [newId] mit Namen [name] (Spec 01 §3: Duplizieren). Erst in einen Nachbarordner kopiert
     * und dann umbenannt: eine halbe Kopie taucht nie in der Liste auf.
     */
    fun duplicate(id: DocumentId, newId: DocumentId, name: String, now: Long): Unit = locked(id) {
        settle(directory(id))
        val manifest = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        val temp = File(root, newId.value + TEMP_SUFFIX)
        temp.deleteRecursively()
        try {
            directory(id).copyRecursively(temp, overwrite = true)
            // Der frühere Stand gehört zum Original.
            listOf(PREVIOUS, PREVIOUS_THUMBNAIL, MANIFEST + TEMP_SUFFIX).forEach { File(temp, it).delete() }
            File(temp, PREVIOUS_SELECTIONS).deleteRecursively()
            val copy = manifest.copy(id = newId.value, name = name, created = now, modified = now)
            writeManifest(temp, copy)
            removeUnreferenced(temp, copy)
            if (!temp.renameTo(directory(newId))) throw IOException("Kopie konnte nicht abgelegt werden: $newId")
        } catch (e: IOException) {
            temp.deleteRecursively()
            throw e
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
     *
     * Mit [keepPrevious] bleibt der bisherige Stand als früherer erhalten und ersetzt dessen Vorgänger. Rückgabe: true,
     * wenn das erledigt ist – false, solange sich am Bild nichts geändert hat (dann beim nächsten Speichern wieder
     * anfordern). Ein leerer bisheriger Stand ersetzt keinen früheren.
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
        keepPrevious: Boolean = false,
        /** Ebenen, deren Tiles vollständig übergeben sind: was in [tiles] fehlt, ist leer. */
        completeLayers: Collection<LayerId> = emptyList(),
    ): Boolean = locked(document.id) {
        val dir = directory(document.id)
        dir.mkdirs()
        settle(dir)
        val previous = storedManifest(document.id)
        val revision = (previous?.revision ?: 0) + 1
        val columns = TileBlob.columns(document.width)
        val maps = if (replaceAll) mutableMapOf() else previous?.layers?.flatMap { layer ->
            listOfNotNull(layer.id to layer.tiles.toMutableMap(), layer.mask?.let { it.id to it.tiles.toMutableMap() })
        }?.toMap().orEmpty().toMutableMap()
        completeLayers.forEach { maps[it.value] = mutableMapOf() }
        val pixelIds = document.pixelLayerIds.toSet()

        val blobs = mutableListOf<Pair<File, ByteArray>>()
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
            blobs += File(tilesDir(dir, layerId), fileName) to blob.data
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
                    tiles = if (layer.hasPixels) sortedTiles(maps[layer.id.value]) else emptyMap(),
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
                    tag = layer.tag?.key,
                    filter = layer.filter?.let { ManifestFilter(it.type, it.values) },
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
            paper = document.paper?.let(ManifestPaper::of),
        )
        val changed = previous != null && picture(previous) != picture(manifest)
        val keep = keepPrevious && changed && pixelTiles(previous).any { it.second.isNotEmpty() }
        try {
            for ((file, data) in blobs) write(file, data)
            // Erst beide Manifeste fertig schreiben, dann tauschen: der Tausch braucht keinen Platz mehr.
            prepare(File(dir, MANIFEST), encode(manifest))
            if (keep) {
                prepare(File(dir, PREVIOUS), encode(previous))
                commit(File(dir, PREVIOUS))
            }
            commit(File(dir, MANIFEST))
        } catch (e: IOException) {
            // Die Revision ist neu: diese Dateien gehören zu keinem Stand.
            blobs.forEach { (file, _) -> file.delete() }
            deleteTemps(dir)
            throw e
        }
        remember(dir, manifest)

        // Ab hier gilt der neue Stand. Vorschaubild und Aufräumen dürfen scheitern.
        try {
            if (keep) {
                File(dir, PREVIOUS_THUMBNAIL).delete()
                if (File(dir, THUMBNAIL).isFile) File(dir, THUMBNAIL).copyTo(File(dir, PREVIOUS_THUMBNAIL), overwrite = true)
            }
            if (thumbnail != null) write(File(dir, THUMBNAIL), thumbnail) else if (replaceAll) File(dir, THUMBNAIL).delete()
        } catch (e: IOException) {
            deleteTemps(dir)
        }
        if (replaceAll) {
            if (keep) {
                File(dir, PREVIOUS_SELECTIONS).deleteRecursively()
                File(dir, SELECTIONS).renameTo(File(dir, PREVIOUS_SELECTIONS))
            }
            File(dir, SELECTIONS).deleteRecursively()
        } else if (keep) {
            File(dir, PREVIOUS_SELECTIONS).deleteRecursively()
        }
        removeUnreferenced(dir, manifest)
        changed || previous == null
    }

    /** Früherer Stand der Leinwand; null, wenn es keinen lesbaren gibt. */
    fun previousState(id: DocumentId): PreviousState? = locked(id) {
        val dir = directory(id)
        settle(dir)
        readOrNull(File(dir, PREVIOUS))?.let {
            PreviousState(it.modified, it.width, it.height, File(dir, PREVIOUS_THUMBNAIL).takeIf(File::isFile))
        }
    }

    /**
     * Tauscht den aktuellen mit dem früheren Stand; ein zweiter Aufruf nimmt das zurück. Name und Zeitraffer bleiben.
     * Bricht es mittendrin ab, gilt entweder noch der alte Stand, oder [settle] bringt den Tausch zu Ende.
     */
    fun restorePrevious(id: DocumentId, now: Long): Unit = locked(id) {
        val dir = directory(id)
        settle(dir)
        val current = storedManifest(id) ?: throw CanvasLoadException("Leinwand fehlt: $id")
        val earlier = readOrNull(File(dir, PREVIOUS)) ?: throw CanvasLoadException("Kein früherer Stand: $id")
        val next = earlier.copy(name = current.name, modified = now, revision = maxOf(current.revision, earlier.revision) + 1)
        try {
            write(File(dir, SWAP), encode(current))
            writeManifest(dir, next)
        } catch (e: IOException) {
            File(dir, SWAP).delete()
            deleteTemps(dir)
            throw e
        }
        settle(dir)
        swap(dir, THUMBNAIL, PREVIOUS_THUMBNAIL)
        // Auswahlen gelten nur in ihrer Leinwandgröße.
        if (current.width != earlier.width || current.height != earlier.height) swap(dir, SELECTIONS, PREVIOUS_SELECTIONS)
    }

    /**
     * „Galerie prüfen" (Spec 13 §1.2): sucht Leinwände ohne lesbares Manifest und stellt her, was sich lesen lässt – aus
     * einem fertigen, noch nicht getauschten Manifest, aus dem früheren Stand oder nur aus den Tiles (Ebenen heißen dann
     * nach [layerName]). Das beschädigte Manifest bleibt daneben liegen. Neuere Formate rührt es nicht an.
     */
    fun checkAll(now: Long, except: Set<DocumentId> = emptySet(), layerName: (Int) -> String): GalleryCheck {
        var checked = 0
        var repaired = 0
        var unreadable = 0
        for (dir in root.listFiles { f -> f.isDirectory && !f.name.endsWith(TEMP_SUFFIX) }.orEmpty()) {
            val id = runCatching { DocumentId(dir.name) }.getOrNull() ?: continue
            if (id in except || listOf(MANIFEST, MANIFEST + TEMP_SUFFIX, PREVIOUS, "layers").none { File(dir, it).exists() }) continue
            val fixed = locked(id) {
                if (isReadable(readOrNull(File(dir, MANIFEST)), id)) {
                    null
                } else {
                    // MANIFEST selbst: lesbar, aber unter falscher ID (von Hand umbenannter Ordner).
                    val stored = listOf(MANIFEST, MANIFEST + TEMP_SUFFIX, SWAP, PREVIOUS).firstNotNullOfOrNull { name ->
                        readOrNull(File(dir, name))?.copy(id = id.value)?.takeIf { it.version <= CanvasManifest.VERSION && isReadable(it, id) }
                    }
                    val rebuilt = rebuild(dir, id, now, layerName)
                    val found = stored ?: rebuilt
                    if (found != null) {
                        val broken = File(dir, MANIFEST)
                        if (broken.isFile) broken.copyTo(File(dir, BROKEN), overwrite = true)
                        // Über allen Revisionen im Ordner, damit neue Tiles nie eine vorhandene Datei überschreiben.
                        writeManifest(dir, found.copy(revision = maxOf(found.revision, highestRevision(dir)) + 1))
                        File(dir, SWAP).delete()
                        // Neuere Tiles, die der gefundene Stand nicht kennt, bleiben als früherer Stand erreichbar.
                        val known = stored?.let(::pixelTiles)?.flatMap { it.second.values }.orEmpty().toSet()
                        if (stored != null && rebuilt != null && pixelTiles(rebuilt).any { (_, t) -> t.values.any { it !in known } }) {
                            write(File(dir, PREVIOUS), encode(rebuilt))
                        }
                    }
                    found != null
                }
            }
            checked++
            if (fixed == true) repaired++ else if (fixed == false) unreadable++
        }
        return GalleryCheck(checked, repaired, unreadable)
    }

    private fun isReadable(manifest: CanvasManifest?, id: DocumentId): Boolean = manifest != null &&
        (manifest.version > CanvasManifest.VERSION || (manifest.id == id.value && runCatching { manifest.toDocument() }.isSuccess))

    /** Manifest aus den Tiles eines Ordners; Größe aus dem äußersten Tile (die echte Leinwand kann größer gewesen sein). */
    private fun rebuild(dir: File, id: DocumentId, now: Long, layerName: (Int) -> String): CanvasManifest? {
        var width = 0
        var height = 0
        var deep = false
        val layers = File(dir, "layers").listFiles().orEmpty().mapNotNull { it.name.toLongOrNull() }.filter { it > 0 }.sorted()
            .mapNotNull { layerId ->
                val newest = mutableMapOf<String, Pair<Long, String>>()
                for (file in tilesDir(dir, layerId).listFiles().orEmpty()) {
                    val (x, y, revision) = TILE_NAME.matchEntire(file.name)?.destructured ?: continue
                    val header = TileHeader.read(file) ?: continue
                    width = maxOf(width, x.toInt() * TileBlob.SIZE + header.width)
                    height = maxOf(height, y.toInt() * TileBlob.SIZE + header.height)
                    deep = deep || header.deep
                    val key = "${x}_$y"
                    if (revision.toLong() >= (newest[key]?.first ?: -1)) newest[key] = revision.toLong() to file.name
                }
                newest.takeIf { it.isNotEmpty() }?.let { layerId to sortedTiles(it.mapValues { (_, v) -> v.second }) }
            }
        if (layers.isEmpty()) return null
        return CanvasManifest(
            app = appVersion,
            id = id.value,
            created = now,
            modified = now,
            width = width,
            height = height,
            layers = layers.mapIndexed { i, (layerId, tiles) -> ManifestLayer(id = layerId, name = layerName(i + 1), tiles = tiles) },
            activeLayer = layers.last().first,
            nextLayerNumber = layers.size + 1,
            nextLayerId = layers.last().first + 1,
            bitDepth = if (deep) 16 else 8,
        )
    }

    private fun highestRevision(dir: File): Long = File(dir, "layers").walkTopDown()
        .mapNotNull { TILE_NAME.matchEntire(it.name)?.groupValues?.get(3)?.toLongOrNull() }.maxOrNull() ?: 0

    /** Nur was das Bild ausmacht: Farben, Hilfe, Name und Auswahl der Ebene allein ergeben keinen neuen Stand. */
    private fun picture(manifest: CanvasManifest) = manifest.copy(
        app = "", name = "", modified = 0, revision = 0, colors = null, guide = null, activeLayer = 0, maskSelected = false,
        nextLayerNumber = 0, nextLayerId = 0,
    )

    /** Bringt ein unterbrochenes [restorePrevious] zu Ende oder verwirft es, je nachdem, welches Manifest schon gilt. */
    private fun settle(dir: File) {
        val swap = File(dir, SWAP)
        if (!swap.isFile) return
        val current = readOrNull(File(dir, MANIFEST)) ?: return  // Sache von checkAll
        val replaced = readOrNull(swap)
        if (replaced != null && current.revision > replaced.revision) {
            beforeStep()
            // Nicht renameTo: das ersetzt eine vorhandene Datei nur auf manchen Systemen.
            Files.move(swap.toPath(), File(dir, PREVIOUS).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            swap.delete()
        }
    }

    private fun swap(dir: File, a: String, b: String) {
        val temp = File(dir, a + TEMP_SUFFIX)
        temp.deleteRecursively()
        File(dir, a).renameTo(temp)
        File(dir, b).renameTo(File(dir, a))
        temp.renameTo(File(dir, b))
    }

    /** Lädt eine Leinwand vollständig, mit allen Tiles auf einmal im Speicher. */
    fun load(id: DocumentId): LoadedCanvas {
        val tiles = mutableListOf<TileBlob>()
        val canvas = open(id)
        loadTiles(id) { tiles += it }
        return with(canvas) { LoadedCanvas(document, name, created, colors, tiles, dpi, guide, modified) }
    }

    /** Wie [load], aber ohne Tiles; die liefert [loadTiles] je Ebene. */
    fun open(id: DocumentId): LoadedCanvas = locked(id) {
        settle(directory(id))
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
        remember(directory(id), manifest)
        LoadedCanvas(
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

    fun delete(id: DocumentId): Unit = locked(id) {
        directory(id).deleteRecursively()
        cache.remove(id)
    }

    /** Zuletzt gelesenes Manifest samt Zeit und Länge der Datei: ein anderer Store kann sie inzwischen ersetzt haben. */
    private class Cached(val manifest: CanvasManifest, val modified: Long, val length: Long)

    private val cache = ConcurrentHashMap<DocumentId, Cached>()

    private fun storedManifest(id: DocumentId): CanvasManifest? {
        val file = File(directory(id), MANIFEST)
        cache[id]?.takeIf { it.modified == file.lastModified() && it.length == file.length() }?.let { return it.manifest }
        return readOrNull(file)?.also { remember(directory(id), it) }
    }

    private fun remember(dir: File, manifest: CanvasManifest) {
        val id = DocumentId(manifest.id)
        if (dir != directory(id)) return
        val file = File(dir, MANIFEST)
        cache[id] = Cached(manifest, file.lastModified(), file.length())
    }

    private fun writeManifest(dir: File, manifest: CanvasManifest) {
        write(File(dir, MANIFEST), encode(manifest))
        remember(dir, manifest)
    }

    private fun write(file: File, bytes: ByteArray) {
        prepare(file, bytes)
        commit(file)
    }

    private fun prepare(file: File, bytes: ByteArray) = prepareFile(file, bytes, beforeStep)

    private fun commit(file: File) {
        beforeStep()
        commitFile(file)
    }

    private fun deleteTemps(dir: File) {
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(TEMP_SUFFIX) }.toList().forEach { it.delete() }
    }

    private fun encode(manifest: CanvasManifest) = json.encodeToString(CanvasManifest.serializer(), manifest).toByteArray()

    private fun readOrNull(file: File): CanvasManifest? = if (file.isFile) runCatching { readManifest(file) }.getOrNull() else null

    private fun <T> locked(id: DocumentId, block: () -> T): T =
        synchronized(locks.getOrPut(directory(id).absolutePath) { Any() }, block)

    private fun readManifest(file: File): CanvasManifest = json.decodeFromString(CanvasManifest.serializer(), file.readText())

    private fun tilesDir(dir: File, layerId: Long) = File(dir, "layers/$layerId/tiles")

    private fun sortedTiles(tiles: Map<String, String>?): Map<String, String> =
        tiles.orEmpty().toSortedMap(compareBy({ it.length }, { it }))

    /** Tile-Zuordnungen aller Pixel-Ebenen (Rasterebenen und Masken) nach Id. */
    private fun pixelTiles(manifest: CanvasManifest): List<Pair<Long, Map<String, String>>> =
        manifest.layers.flatMap { layer ->
            listOfNotNull(layer.id to layer.tiles, layer.mask?.let { it.id to it.tiles })
        }

    /** Tile-Dateien und Ebenen-Ordner entfernen, die weder [manifest] noch der frühere Stand verwendet. */
    private fun removeUnreferenced(dir: File, manifest: CanvasManifest) {
        val previousFile = File(dir, PREVIOUS)
        // Unlesbarer früherer Stand: lieber nichts löschen, „Galerie prüfen" kann seine Tiles noch brauchen.
        val previous = if (previousFile.isFile) readOrNull(previousFile) ?: return else null
        beforeStep()
        val keep = mutableMapOf<String, MutableSet<String>>()
        for ((layerId, tiles) in listOfNotNull(manifest, previous).flatMap(::pixelTiles)) {
            keep.getOrPut(layerId.toString()) { mutableSetOf() } += tiles.values
        }
        File(dir, "layers").listFiles().orEmpty().forEach { layerDir ->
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

        /** Früherer Stand: Manifest, Vorschaubild und (nach einer Größenänderung) Auswahlen. */
        const val PREVIOUS = "previous.json"
        private const val PREVIOUS_THUMBNAIL = "previous.webp"
        private const val PREVIOUS_SELECTIONS = "previous-selections"

        /** Während [restorePrevious]: der abgelöste Stand, bis er zum früheren wird. */
        private const val SWAP = "previous.swap.json"

        /** Beschädigtes Manifest, das [checkAll] ersetzt hat. */
        const val BROKEN = "manifest.broken.json"

        private val FULL = listOf("ENOSPC", "EDQUOT", "No space left")

        /** Darunter gilt das Gerät als voll. */
        private const val MIN_FREE = 4L * 1024 * 1024

        private val TILE_NAME = Regex("""(\d{1,4})_(\d{1,4})-(\d{1,18})\.lz4""")
        private val locks = ConcurrentHashMap<String, Any>()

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
            prepareFile(file, bytes) {}
            commitFile(file)
        }

        /** Nachbardatei vollständig schreiben; scheitert das, bleibt nichts von ihr übrig. */
        private fun prepareFile(file: File, bytes: ByteArray, beforeStep: () -> Unit) {
            beforeStep()
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + TEMP_SUFFIX)
            try {
                FileOutputStream(temp).use { out ->
                    val half = bytes.size / 2
                    out.write(bytes, 0, half)
                    beforeStep()
                    out.write(bytes, half, bytes.size - half)
                    out.fd.sync()
                }
            } catch (e: IOException) {
                temp.delete()
                throw e
            }
        }

        private fun commitFile(file: File) {
            val temp = File(file.parentFile, file.name + TEMP_SUFFIX)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) throw IOException("Datei konnte nicht ersetzt werden: $file")
            }
        }
    }
}

/** Kopf einer Tile-Datei (tile_codec.h): „ATT1", Breite, Höhe (u16), Format (u32: 0 = RGBA8, 1 = RGBA16F). */
private class TileHeader(val width: Int, val height: Int, val deep: Boolean) {
    companion object {
        private const val SIZE = 16

        fun read(file: File): TileHeader? {
            val b = ByteArray(SIZE)
            val complete = runCatching { DataInputStream(file.inputStream()).use { it.readFully(b) } }.isSuccess
            if (!complete || String(b, 0, 4, Charsets.US_ASCII) != "ATT1") return null
            fun u16(at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
            val width = u16(4)
            val height = u16(6)
            if (width !in 1..TileBlob.SIZE || height !in 1..TileBlob.SIZE) return null
            return TileHeader(width, height, deep = b[8].toInt() == 1)
        }
    }
}
