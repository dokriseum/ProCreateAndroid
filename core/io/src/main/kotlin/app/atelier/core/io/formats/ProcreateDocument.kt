package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import app.atelier.core.io.WorkStep
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/** ZIP mit Pfaden (Interop-Dateien haben gleichnamige Dateien in verschiedenen Ordnern). */
object ZipEntries {
    fun read(bytes: ByteArray, maxEntryBytes: Long = 256L shl 20, maxTotalBytes: Long = 2048L shl 20, maxEntries: Int = 200_000): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        val most = minOf(maxTotalBytes, ReadGuard.limit())
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (out.size >= maxEntries) throw IOException("Zu viele Einträge im ZIP")
                    val buffer = ByteArrayOutputStream()
                    var size = 0L
                    while (true) {
                        val n = zip.read(chunk)
                        if (n < 0) break
                        size += n
                        total += n
                        if (size > maxEntryBytes || total > most) throw TooLargeException("ZIP zu groß")
                        buffer.write(chunk, 0, n)
                    }
                    out[normalize(entry.name)] = buffer.toByteArray()
                }
            }
        } catch (e: ZipException) {
            throw IOException("Kein gültiges ZIP", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Kein gültiges ZIP", e)  // unlesbarer Eintragsname
        }
        return out
    }

    /** Pfad mit Schrägstrich (manche Packer unter Windows schreiben Backslashes), ohne führenden. */
    fun normalize(name: String): String = name.replace('\\', '/').trimStart('/')

    /** Nur die Namen (ohne Inhalt zu behalten). */
    fun names(bytes: ByteArray, max: Int = 200_000): List<String> = try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val names = ArrayList<String>()
            while (names.size < max) {
                val e = zip.nextEntry ?: break
                names.add(normalize(e.name))
            }
            names
        }
    } catch (e: IOException) {
        emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }
}

/** RGBA8 premultiplied, Zeile 0 oben. */
class RgbaImage(val width: Int, val height: Int, val rgba: ByteArray)

/**
 * `.procreate` lesen (Interop-Import, Spec 09 §2): ZIP mit `Document.archive` (NSKeyedArchiver, `SilicaDocument`) und je
 * Ebene einem Ordner `<UUID>/` mit Kacheln `<Spalte>~<Zeile>.chunk` (LZO1X, RGBA8 premultiplied, Randkacheln kleiner);
 * dazu `QuickLook/Thumbnail.png`.
 *
 * Lage der Kacheln, Zeilenrichtung in der Kachel, Ausrichtung der Leinwand und Reihenfolge der Ebenen sind nicht
 * öffentlich beschrieben. Liegt ein Vorschaubild bei ([decodePng]), werden die Kandidaten verkleinert
 * zusammengesetzt und der dem Vorschaubild ähnlichste genommen; sonst gelten die Annahmen „Kachelzeile 0 oben,
 * oberste Ebene zuerst".
 */
object ProcreateDocument {
    const val ARCHIVE = "Document.archive"
    private const val THUMBNAIL = "QuickLook/Thumbnail.png"
    private const val MAX_SIDE = 16384
    private const val MAX_LAYERS = 1000

    /** Lange Kante der verkleinerten Vergleichsbilder. */
    private const val MATCH_SIDE = 48
    private const val MATCH_SAMPLES = 3

    private val CHUNK = Regex("""(?:^|/)(\d+)~(\d+)(?:\.[A-Za-z0-9]+)?$""")

    /** Sieht der Inhalt (Namen der ZIP-Einträge) wie eine `.procreate`-Datei aus? */
    fun isProcreate(names: Collection<String>): Boolean = names.any { it == ARCHIVE }

    /** Leinwandgröße aus dem Archiv (wie gespeichert, vor einer Drehung). */
    fun size(archive: ByteArray): Pair<Int, Int> = ReadGuard.run("Procreate") {
        val a = KeyedArchive(Plist.parse(archive))
        val doc = a.root() ?: throw UnsupportedImageException("Procreate: Archiv ohne Dokument")
        parseSize(a.string(doc["size"])) ?: throw UnsupportedImageException("Procreate: Größe fehlt")
    }

    /**
     * Liest Ebenen, Gruppen, Masken, Füllmethoden, Deckkraft, Sichtbarkeit, Clipping und die Hintergrundfarbe (als
     * unterste Ebene [backgroundName], wenn sie nicht ausgeblendet ist).
     */
    fun read(
        entries: Map<String, ByteArray>,
        decodePng: ((ByteArray) -> RgbaImage?)?,
        backgroundName: String,
        step: WorkStep = WorkStep.None,
    ): LayeredImage = ReadGuard.run("Procreate") { readAll(entries, decodePng, backgroundName, step) }

    private fun readAll(
        entries: Map<String, ByteArray>,
        decodePng: ((ByteArray) -> RgbaImage?)?,
        backgroundName: String,
        step: WorkStep,
    ): LayeredImage {
        val archiveBytes = entries[ARCHIVE] ?: throw UnsupportedImageException("Keine Procreate-Datei")
        val a = try {
            KeyedArchive(Plist.parse(archiveBytes))
        } catch (e: PlistException) {
            throw UnsupportedImageException("Procreate: Archiv unlesbar (${e.message})")
        }
        val doc = a.root() ?: throw UnsupportedImageException("Procreate: Archiv ohne Dokument")
        val (width, height) = parseSize(a.string(doc["size"])) ?: throw UnsupportedImageException("Procreate: Größe fehlt")
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) throw UnsupportedImageException("Procreate: Größe ${width}x$height")
        val tileSize = a.number(doc["tileSize"])?.toInt()?.takeIf { it in 16..4096 } ?: 256

        val tilesByFolder = HashMap<String, MutableMap<Pair<Int, Int>, ByteArray>>()
        for ((name, data) in entries) {
            val m = CHUNK.find(name) ?: continue
            val folder = name.substringBeforeLast('/', "")
            if (folder.isEmpty()) continue
            tilesByFolder.getOrPut(folder.substringAfterLast('/')) { HashMap() }[(m.groupValues[1].toIntOrNull() ?: continue) to (m.groupValues[2].toIntOrNull() ?: continue)] = data
        }
        val grid = Grid(width, height, tileSize)

        // Ebenenbaum (oberste zuerst, wie im Archiv angenommen).
        val nodes = a.list(doc["layers"]).mapNotNull { node(a, it as? Map<*, *>, tilesByFolder, grid, 0) }
        if (nodes.isEmpty()) throw UnsupportedImageException("Procreate: keine Ebenen")
        if (count(nodes) > MAX_LAYERS) throw UnsupportedImageException("Procreate: zu viele Ebenen")
        ReadGuard.buffers(width, height, 4, buffers(nodes))

        val background = if (a.bool(doc["backgroundHidden"]) == true) null else backgroundColor(a.data(doc["backgroundColor"]))

        // Kandidaten am Vorschaubild prüfen.
        val thumbnail = entries[THUMBNAIL]?.let { png -> runCatching { decodePng?.invoke(png) }.getOrNull() }
        val choice = thumbnail?.let { choose(it, nodes, grid, background) } ?: Layout()
        val (outW, outH) = if (choice.transform >= 4) height to width else width to height
        val layers = ArrayList<ImageLayer>()
        background?.let { c ->
            val px = ByteArray(outW * outH * 4)
            for (i in px.indices step 4) { px[i] = c[0]; px[i + 1] = c[1]; px[i + 2] = c[2]; px[i + 3] = c[3] }
            layers.add(ImageLayer(backgroundName, px))
        }
        val total = count(nodes)
        var done = 0
        emit(nodes, -1, layers, grid, choice, choice.bottomFirst) { step.at(done++.toFloat() / total) }
        val composite = a.obj(doc["composite"])?.let { c ->
            a.string(c["UUID"])?.let(tilesByFolder::get)?.let { assemble(it, grid, choice) }
        }
        return LayeredImage(outW, outH, layers, composite)
    }

    // ------------------------------------------------------------------ Modell

    private class Node(
        val name: String,
        val tiles: Map<Pair<Int, Int>, ByteArray>?,
        val children: List<Node>?,
        val visible: Boolean,
        val opacity: Float,
        val blend: BlendMode,
        val clipping: Boolean,
        val mask: Map<Pair<Int, Int>, ByteArray>?,
    ) {
        val group get() = children != null
    }

    private class Grid(val width: Int, val height: Int, val tile: Int) {
        val columns = (width + tile - 1) / tile
        val rows = (height + tile - 1) / tile
        fun tileWidth(col: Int) = if (col == columns - 1) width - col * tile else tile
        fun tileHeight(row: Int) = if (row == rows - 1) height - row * tile else tile
    }

    /**
     * Unbekannte Anordnung: [bottomRows] Kachelzeile 0 unten, [flipTiles] Zeilen in der Kachel von unten nach oben,
     * [transform] eine der 8 Drehungen/Spiegelungen (≥ 4 tauscht Breite und Höhe), [bottomFirst] Ebenenliste von unten.
     */
    private data class Layout(
        val bottomRows: Boolean = false,
        val flipTiles: Boolean = false,
        val transform: Int = 0,
        val bottomFirst: Boolean = false,
    )

    private fun count(nodes: List<Node>): Int = nodes.sumOf { 1 + (it.children?.let(::count) ?: 0) }

    /** Bilder in Leinwandgröße, die das Lesen braucht: Ebenen und Masken. */
    private fun buffers(nodes: List<Node>): Int =
        nodes.sumOf { n -> n.children?.let(::buffers) ?: (if (n.mask == null) 1 else 2) }

    private fun node(
        a: KeyedArchive,
        o: Map<*, *>?,
        tiles: Map<String, Map<Pair<Int, Int>, ByteArray>>,
        grid: Grid,
        depth: Int,
    ): Node? {
        if (o == null || depth > 32) return null
        val cls = a.className(o).orEmpty()
        val name = a.string(o["name"]).orEmpty()
        val visible = a.bool(o["hidden"])?.not() ?: true
        val opacity = (a.number(o["opacity"]) ?: 1.0).toFloat().coerceIn(0f, 1f)
        val blendCode = (a.number(o["extendedBlend"]) ?: a.number(o["blend"]) ?: 0.0).toInt()
        val blend = blendMode(blendCode)
        val childList = o["children"]?.let { a.list(it) }
        if (cls.contains("Group", ignoreCase = true) || childList != null && o["UUID"] == null) {
            val children = childList.orEmpty().mapNotNull { node(a, it as? Map<*, *>, tiles, grid, depth + 1) }
            return Node(name, null, children, visible, opacity, blend, clipping = false, mask = null)
        }
        val uuid = a.string(o["UUID"]) ?: return null
        val mask = a.obj(o["mask"])?.let { m -> a.string(m["UUID"])?.let(tiles::get) }
        return Node(
            name, tiles[uuid].orEmpty(), null, visible, opacity, blend,
            clipping = a.bool(o["clipped"]) == true, mask = mask,
        )
    }

    /** Ebenen von unten nach oben anfügen; Gruppen über ihrem Inhalt. */
    private fun emit(nodes: List<Node>, parent: Int, out: MutableList<ImageLayer>, grid: Grid, layout: Layout, bottomFirst: Boolean, each: () -> Unit) {
        val ordered = if (bottomFirst) nodes else nodes.asReversed()
        for (n in ordered) {
            each()
            if (n.group) {
                val start = out.size
                emit(n.children.orEmpty(), -2, out, grid, layout, bottomFirst, each)
                val index = out.size
                // Kinder zeigen vorerst auf -2: jetzt auf die Gruppe (nur die direkten, tiefere haben ihre eigene).
                for (i in start until index) if (out[i].parent == -2) out[i] = out[i].withParent(index)
                out.add(ImageLayer(n.name, null, group = true, parent = parent, visible = n.visible, opacity = n.opacity,
                    blendMode = n.blend, passThrough = n.blend == BlendMode.Normal))
            } else {
                val pixels = assemble(n.tiles.orEmpty(), grid, layout)
                val mask = n.mask?.let { m -> maskValues(assemble(m, grid, layout)) }
                out.add(ImageLayer(n.name, pixels, parent = parent, visible = n.visible, opacity = n.opacity,
                    blendMode = n.blend, clipping = n.clipping, mask = mask))
            }
        }
    }

    private fun ImageLayer.withParent(p: Int) =
        ImageLayer(name, pixels, group, p, visible, opacity, blendMode, passThrough, clipping, mask, maskVisible)

    // ------------------------------------------------------------------ Kacheln

    /** Kachel entpacken: LZ4-Rahmen, sonst LZO1X; unkomprimiert, wenn die Länge schon passt. */
    private fun tilePixels(data: ByteArray, w: Int, h: Int, full: Int): Pair<Int, ByteArray>? {
        val exact = w * h * 4
        val whole = full * full * 4
        if (data.size == exact) return w to data
        if (data.size == whole) return full to data
        val raw = runCatching {
            if (Lz4.isFrame(data)) Lz4.decompressFrame(data, whole) else Lzo1x.decompress(data, whole)
        }.recoverCatching { Lz4.decompressBlock(data, whole) }.getOrNull() ?: return null
        return when (raw.size) {
            exact -> w to raw
            whole -> full to raw
            else -> null
        }
    }

    /** Ganze Ebene (Bildgröße nach [layout]) aus den Kacheln. */
    private fun assemble(tiles: Map<Pair<Int, Int>, ByteArray>, grid: Grid, layout: Layout): ByteArray {
        val w = grid.width
        val h = grid.height
        val canvas = ByteArray(w * h * 4)
        for ((key, data) in tiles) {
            val (col, row) = key
            if (col !in 0 until grid.columns || row !in 0 until grid.rows) continue
            val tw = grid.tileWidth(col)
            val th = grid.tileHeight(row)
            val (stride, px) = tilePixels(data, tw, th, grid.tile) ?: continue
            val x0 = col * grid.tile
            for (ly in 0 until th) {
                val srcRow = if (layout.flipTiles) th - 1 - ly else ly
                val y = if (layout.bottomRows) h - 1 - (row * grid.tile + (th - 1 - ly)) else row * grid.tile + ly
                if (y !in 0 until h) continue
                System.arraycopy(px, srcRow * stride * 4, canvas, (y * w + x0) * 4, tw * 4)
            }
        }
        return if (layout.transform == 0) canvas else transform(canvas, w, h, layout.transform)
    }

    /** Eine der 8 Symmetrien des Rechtecks: Zielpunkt (x, y) → Quelle über [source]. */
    private fun transform(src: ByteArray, w: Int, h: Int, t: Int): ByteArray {
        val (ow, oh) = if (t >= 4) h to w else w to h
        val out = ByteArray(src.size)
        val s = IntArray(2)
        for (y in 0 until oh) for (x in 0 until ow) {
            source(t, x, y, ow, oh, s)
            System.arraycopy(src, (s[1] * w + s[0]) * 4, out, (y * ow + x) * 4, 4)
        }
        return out
    }

    private fun source(t: Int, x: Int, y: Int, ow: Int, oh: Int, out: IntArray) {
        val fx = ow - 1 - x
        val fy = oh - 1 - y
        when (t) {
            0 -> { out[0] = x; out[1] = y }
            1 -> { out[0] = fx; out[1] = y }
            2 -> { out[0] = x; out[1] = fy }
            3 -> { out[0] = fx; out[1] = fy }
            4 -> { out[0] = y; out[1] = x }
            5 -> { out[0] = y; out[1] = fx }
            6 -> { out[0] = fy; out[1] = x }
            else -> { out[0] = fy; out[1] = fx }
        }
    }

    // ------------------------------------------------------------------ Abgleich mit dem Vorschaubild

    private fun choose(thumb: RgbaImage, nodes: List<Node>, grid: Grid, background: ByteArray?): Layout? {
        if (thumb.width <= 0 || thumb.height <= 0 || thumb.rgba.size < thumb.width * thumb.height * 4) return null
        val target = shrink(thumb)
        val thumbAspect = thumb.width.toFloat() / thumb.height
        val flat = flatten(nodes)
        if (flat.isEmpty()) return null
        var best: Layout? = null
        var bestError = Double.MAX_VALUE
        for (bottomRows in listOf(false, true)) for (flipTiles in listOf(false, true)) for (t in 0 until 8) {
            val (ow, oh) = if (t >= 4) grid.height to grid.width else grid.width to grid.height
            val aspect = ow.toFloat() / oh
            if (kotlin.math.abs(aspect - thumbAspect) / thumbAspect > 0.08f) continue
            for (bottomFirst in listOf(false, true)) {
                val layout = Layout(bottomRows, flipTiles, t, bottomFirst)
                val err = error(target, render(flat, grid, layout, target.width, target.height, background))
                if (err < bestError - 1e-9) {
                    bestError = err
                    best = layout
                }
            }
        }
        return best
    }

    /** Sichtbare Rasterebenen mit wirksamer Deckkraft, oberste zuerst wie im Archiv. */
    private fun flatten(nodes: List<Node>, opacity: Float = 1f, visible: Boolean = true): List<Pair<Map<Pair<Int, Int>, ByteArray>, Float>> =
        nodes.flatMap { n ->
            val v = visible && n.visible
            val o = opacity * n.opacity
            when {
                n.group -> flatten(n.children.orEmpty(), o, v)
                v && o > 0f -> listOf(n.tiles.orEmpty() to o)
                else -> emptyList()
            }
        }

    private fun shrink(img: RgbaImage): RgbaImage {
        val scale = MATCH_SIDE.toFloat() / maxOf(img.width, img.height)
        val w = (img.width * scale).roundToInt().coerceAtLeast(1)
        val h = (img.height * scale).roundToInt().coerceAtLeast(1)
        val out = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = x * img.width / w
            val x1 = maxOf(x0 + 1, (x + 1) * img.width / w)
            val y0 = y * img.height / h
            val y1 = maxOf(y0 + 1, (y + 1) * img.height / h)
            val sum = IntArray(4)
            for (yy in y0 until y1) for (xx in x0 until x1) for (c in 0..3) sum[c] += img.rgba[(yy * img.width + xx) * 4 + c].toInt() and 0xFF
            val n = (x1 - x0) * (y1 - y0)
            for (c in 0..3) out[(y * w + x) * 4 + c] = (sum[c] / n).toByte()
        }
        return RgbaImage(w, h, out)
    }

    /** Verkleinertes Gesamtbild unter [layout] (Normal-Mischung, Gruppen ignoriert). */
    private fun render(
        layers: List<Pair<Map<Pair<Int, Int>, ByteArray>, Float>>,
        grid: Grid,
        layout: Layout,
        w: Int,
        h: Int,
        background: ByteArray?,
    ): FloatArray {
        val out = FloatArray(w * h * 4)
        if (background != null) for (i in out.indices) out[i] = (background[i % 4].toInt() and 0xFF) / 255f
        val (ow, oh) = if (layout.transform >= 4) grid.height to grid.width else grid.width to grid.height
        val ordered = if (layout.bottomFirst) layers else layers.asReversed()
        val src = IntArray(2)
        val buf = IntArray(4)
        val cache = HashMap<Pair<Int, Int>, Pair<Int, ByteArray>?>()
        for ((tiles, opacity) in ordered) {
            cache.clear()
            for (y in 0 until h) for (x in 0 until w) {
                var r = 0f; var g = 0f; var b = 0f; var al = 0f
                for (sy in 0 until MATCH_SAMPLES) for (sx in 0 until MATCH_SAMPLES) {
                    val px = (((x + (sx + 0.5f) / MATCH_SAMPLES) / w) * ow).toInt().coerceIn(0, ow - 1)
                    val py = (((y + (sy + 0.5f) / MATCH_SAMPLES) / h) * oh).toInt().coerceIn(0, oh - 1)
                    source(layout.transform, px, py, ow, oh, src)
                    val o = sample(tiles, grid, layout, src[0], src[1], cache, buf) ?: continue
                    r += o[0]; g += o[1]; b += o[2]; al += o[3]
                }
                val n = (MATCH_SAMPLES * MATCH_SAMPLES * 255f) / opacity
                val i = (y * w + x) * 4
                val a = al / n
                out[i] = r / n + out[i] * (1 - a)
                out[i + 1] = g / n + out[i + 1] * (1 - a)
                out[i + 2] = b / n + out[i + 2] * (1 - a)
                out[i + 3] = a + out[i + 3] * (1 - a)
            }
        }
        return out
    }

    /** Pixel (x, y) der zusammengesetzten Ebene vor der Drehung; null = leer. */
    private fun sample(
        tiles: Map<Pair<Int, Int>, ByteArray>,
        grid: Grid,
        layout: Layout,
        x: Int,
        y: Int,
        cache: MutableMap<Pair<Int, Int>, Pair<Int, ByteArray>?>,
        out: IntArray,
    ): IntArray? {
        val col = x / grid.tile
        val row = if (layout.bottomRows) (grid.height - 1 - y) / grid.tile else y / grid.tile
        val th = grid.tileHeight(row)
        val local = if (layout.bottomRows) th - 1 - ((grid.height - 1 - y) - row * grid.tile) else y - row * grid.tile
        val ly = if (layout.flipTiles) th - 1 - local else local
        val key = col to row
        val tile = cache.getOrPut(key) { tiles[key]?.let { tilePixels(it, grid.tileWidth(col), th, grid.tile) } } ?: return null
        val (stride, px) = tile
        val lx = x - col * grid.tile
        if (ly !in 0 until th || lx !in 0 until stride) return null
        val o = (ly * stride + lx) * 4
        if (o + 3 >= px.size) return null
        for (c in 0..3) out[c] = px[o + c].toInt() and 0xFF
        return out
    }

    private fun error(target: RgbaImage, candidate: FloatArray): Double {
        var e = 0.0
        for (i in candidate.indices) {
            val d = candidate[i] - (target.rgba[i].toInt() and 0xFF) / 255f
            e += d * d
        }
        return e
    }

    // ------------------------------------------------------------------ Werte

    private fun parseSize(s: String?): Pair<Int, Int>? {
        val n = Regex("""-?\d+(?:\.\d+)?""").findAll(s ?: return null).map { it.value.toDouble().roundToInt() }.toList()
        return if (n.size >= 2) n[0] to n[1] else null
    }

    /** 4 Kommazahlen RGBA (float32, Little Endian, 0..1) → premultiplied RGBA8; deckend. */
    private fun backgroundColor(data: ByteArray?): ByteArray {
        val c = FloatArray(4) { 1f }
        if (data != null && data.size >= 16) {
            val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0..3) c[i] = bb.getFloat(i * 4).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        }
        return byteArrayOf((c[0] * 255).roundToInt().toByte(), (c[1] * 255).roundToInt().toByte(), (c[2] * 255).roundToInt().toByte(), 0xFF.toByte())
    }

    /** Maske aus RGBA: Helligkeit, wenn die Kacheln deckend sind, sonst Alpha (weiß bzw. deckend = sichtbar). */
    private fun maskValues(rgba: ByteArray): ByteArray {
        var opaque = true
        for (i in 3 until rgba.size step 4) if (rgba[i] != 0xFF.toByte()) { opaque = false; break }
        return ByteArray(rgba.size / 4) { i -> if (opaque) rgba[i * 4] else rgba[i * 4 + 3] }
    }

    /** Füllmethoden-Nummern nach öffentlicher Beschreibung des Formats; Unbekanntes wird Normal. */
    fun blendMode(code: Int): BlendMode = when (code) {
        1 -> BlendMode.Multiply
        2 -> BlendMode.Screen
        3 -> BlendMode.LinearDodge
        4 -> BlendMode.Lighten
        5 -> BlendMode.Exclusion
        6 -> BlendMode.Difference
        7 -> BlendMode.Subtract
        8 -> BlendMode.LinearBurn
        9 -> BlendMode.ColorDodge
        10 -> BlendMode.ColorBurn
        11 -> BlendMode.Overlay
        12 -> BlendMode.HardLight
        13 -> BlendMode.Color
        14 -> BlendMode.Luminosity
        15 -> BlendMode.Hue
        16 -> BlendMode.Saturation
        17 -> BlendMode.SoftLight
        19 -> BlendMode.Darken
        20 -> BlendMode.HardMix
        21 -> BlendMode.VividLight
        22 -> BlendMode.LinearLight
        23 -> BlendMode.PinLight
        24 -> BlendMode.LighterColor
        25 -> BlendMode.DarkerColor
        26 -> BlendMode.Divide
        else -> BlendMode.Normal
    }
}
