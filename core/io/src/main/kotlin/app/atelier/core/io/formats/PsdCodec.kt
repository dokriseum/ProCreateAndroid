package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import app.atelier.core.io.WorkStep
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Photoshop-Dokument (Spec 09 §2–3), eigener Codec nach der öffentlichen Formatbeschreibung.
 *
 * Schreiben: 8 Bit RGB, jede Ebene in voller Bildgröße mit Alpha (gerade, nicht premultiplied), Name auch als
 * Unicode (`luni`), Deckkraft, Sichtbarkeit, Füllmethode, Clipping, Maske (Kanal −2, abschaltbar) und Gruppen
 * als Abschnitte (`lsct`, Durchreichen als `pass`). Kanäle und das fertige Bild PackBits-komprimiert.
 *
 * Lesen: RGB, Graustufen und CMYK mit 8 oder 16 Bit (16 Bit wird auf 8 gekürzt), Kanäle roh, PackBits oder ZIP (mit
 * und ohne Vorhersage), Ebenen beliebiger Lage werden in Bildgröße gelegt. CMYK wird mit dem Druckmodell der App
 * umgerechnet ([CmykModel.Coated]), ein eingebettetes Profil bleibt unbeachtet. Textebenen kommen mit ihren gerasterten
 * Pixeln und, soweit lesbar, ihrem Inhalt ([ImageLayer.text]). Ohne Ebenen wird das fertige Bild zur einzigen Ebene. PSB (große Dokumente) und andere Farbmodi werden
 * abgelehnt.
 */
object PsdCodec {

    private const val SIGNATURE = "8BPS"
    private const val RESOURCE = "8BIM"

    private const val GRAY = 1
    private const val RGB = 3
    private const val CMYK = 4

    /** Füllmethoden ↔ Schlüssel; Schatten gibt es in Photoshop nicht, es wird zu Abdunkeln. */
    private val keys: Map<BlendMode, String> = mapOf(
        BlendMode.Normal to "norm", BlendMode.Multiply to "mul ", BlendMode.Darken to "dark", BlendMode.Shade to "dark",
        BlendMode.ColorBurn to "idiv", BlendMode.LinearBurn to "lbrn", BlendMode.DarkerColor to "dkCl",
        BlendMode.Lighten to "lite", BlendMode.Screen to "scrn", BlendMode.ColorDodge to "div ",
        BlendMode.LinearDodge to "lddg", BlendMode.LighterColor to "lgCl", BlendMode.Overlay to "over",
        BlendMode.SoftLight to "sLit", BlendMode.HardLight to "hLit", BlendMode.VividLight to "vLit",
        BlendMode.LinearLight to "lLit", BlendMode.PinLight to "pLit", BlendMode.HardMix to "hMix",
        BlendMode.Difference to "diff", BlendMode.Exclusion to "smud", BlendMode.Subtract to "fsub",
        BlendMode.Divide to "fdiv", BlendMode.Hue to "hue ", BlendMode.Saturation to "sat ", BlendMode.Color to "colr",
        BlendMode.Luminosity to "lum ",
    )
    private val modes: Map<String, BlendMode> = keys.entries.filter { it.key != BlendMode.Shade }.associate { it.value to it.key }

    fun blendKey(mode: BlendMode): String = keys.getValue(mode)
    fun blendMode(key: String): BlendMode = modes[key] ?: BlendMode.Normal

    // ---------------------------------------------------------------- Schreiben

    fun write(image: LayeredImage, step: WorkStep = WorkStep.None): ByteArray {
        val w = ByteWriter()
        w.ascii(SIGNATURE)
        w.u16(1)
        w.zeros(6)
        w.u16(3)  // fertiges Bild: RGB ohne Alpha
        w.u32(image.height)
        w.u32(image.width)
        w.u16(8)
        w.u16(3)  // RGB
        w.u32(0)  // Farbmodus-Daten
        w.u32(0)  // Bildressourcen
        val layerInfo = layerInfo(image, step)
        w.u32(4 + layerInfo.size + 4)
        w.u32(layerInfo.size)
        w.bytes(layerInfo)
        w.u32(0)  // globale Maske
        w.bytes(compositeData(image))
        return w.toByteArray()
    }

    private class Record(val layer: ImageLayer?, val sectionType: Int, val name: String)

    private fun layerInfo(image: LayeredImage, step: WorkStep): ByteArray {
        // Reihenfolge von unten nach oben; vor dem Inhalt jeder Gruppe ein abschließender Abschnitt.
        val records = ArrayList<Record>()
        for (i in image.layers.indices) {
            val opening = image.layers.indices.filter { g -> image.layers[g].group && image.subtreeStart(g) == i }
                .sortedBy { g -> depth(image, g) }
            for (@Suppress("UNUSED_VARIABLE") g in opening) records += Record(null, 3, "</Layer group>")
            val l = image.layers[i]
            records += Record(l, if (l.group) 1 else 0, l.name)
        }
        val w = ByteWriter()
        w.u16(records.size)
        val channelData = ArrayList<List<ByteArray>>()
        for ((number, r) in records.withIndex()) {
            step.at(number.toFloat() / records.size)
            val l = r.layer
            val raster = l != null && !l.group
            val channels: List<Pair<Int, ByteArray>> = if (raster) {
                val straight = Alpha.straighten(l!!.pixels!!)
                buildList {
                    add(-1 to rleChannel(straight, 3, 4, image.width, image.height))
                    add(0 to rleChannel(straight, 0, 4, image.width, image.height))
                    add(1 to rleChannel(straight, 1, 4, image.width, image.height))
                    add(2 to rleChannel(straight, 2, 4, image.width, image.height))
                    l.mask?.let { add(-2 to rleChannel(it, 0, 1, image.width, image.height)) }
                }
            } else {
                listOf(-1, 0, 1, 2).map { it to byteArrayOf(0, 0) }  // leer, unkomprimiert
            }
            if (raster) {
                w.u32(0); w.u32(0); w.u32(image.height); w.u32(image.width)
            } else {
                w.u32(0); w.u32(0); w.u32(0); w.u32(0)
            }
            w.u16(channels.size)
            for ((id, data) in channels) {
                w.u16(id)
                w.u32(data.size)
            }
            w.ascii(RESOURCE)
            val passThrough = l?.group == true && l.passThrough
            w.ascii(if (l == null) "norm" else if (passThrough) "pass" else blendKey(l.blendMode))
            w.u8(((l?.opacity ?: 1f) * 255f).let { Math.round(it) }.coerceIn(0, 255))
            w.u8(if (l?.clipping == true) 1 else 0)
            var flags = 0x08
            if (l != null && !l.visible) flags = flags or 0x02
            if (r.sectionType != 0) flags = flags or 0x10
            w.u8(flags)
            w.u8(0)
            val extra = ByteWriter()
            // Maske
            if (raster && l!!.mask != null) {
                extra.u32(20)
                extra.u32(0); extra.u32(0); extra.u32(image.height); extra.u32(image.width)
                extra.u8(0)
                extra.u8(if (l.maskVisible) 0 else 0x02)
                extra.zeros(2)
            } else {
                extra.u32(0)
            }
            extra.u32(0)  // Mischbereiche
            pascal(extra, r.name)
            // Unicode-Name
            val unicode = ByteWriter()
            unicode.u32(r.name.length)
            for (ch in r.name) unicode.u16(ch.code)
            block(extra, "luni", unicode.toByteArray())
            if (r.sectionType != 0) {
                val section = ByteWriter()
                section.u32(r.sectionType)
                if (passThrough || (l != null && l.group)) {
                    section.ascii(RESOURCE)
                    section.ascii(if (passThrough) "pass" else blendKey(l!!.blendMode))
                }
                block(extra, "lsct", section.toByteArray())
            }
            val extraBytes = extra.toByteArray()
            w.u32(extraBytes.size)
            w.bytes(extraBytes)
            channelData += channels.map { it.second }
        }
        for (list in channelData) for (data in list) w.bytes(data)
        if (w.size % 2 != 0) w.u8(0)
        return w.toByteArray()
    }

    private fun depth(image: LayeredImage, index: Int): Int {
        var d = 0
        var p = image.layers[index].parent
        while (p >= 0) { d++; p = image.layers[p].parent }
        return d
    }

    private fun pascal(w: ByteWriter, name: String) {
        val bytes = name.map { if (it.code in 32..126) it.code.toByte() else '_'.code.toByte() }.take(255).toByteArray()
        w.u8(bytes.size)
        w.bytes(bytes)
        val total = 1 + bytes.size
        w.zeros((4 - total % 4) % 4)
    }

    private fun block(w: ByteWriter, key: String, data: ByteArray) {
        w.ascii(RESOURCE)
        w.ascii(key)
        val padded = (data.size + 1) and 1.inv()
        w.u32(padded)
        w.bytes(data)
        w.zeros(padded - data.size)
    }

    /** Ein Kanal mit Kompression 1: Zeilenlängen (je 2 Byte), dann die PackBits-Zeilen. */
    private fun rleChannel(src: ByteArray, offset: Int, stride: Int, width: Int, height: Int): ByteArray {
        val row = ByteArray(width)
        val rows = ByteArrayOutputStream()
        val lengths = IntArray(height)
        for (y in 0 until height) {
            for (x in 0 until width) row[x] = src[(y * width + x) * stride + offset]
            val before = rows.size()
            PackBits.encode(row, 0, width, rows)
            lengths[y] = rows.size() - before
        }
        val w = ByteWriter()
        w.u16(1)
        for (n in lengths) w.u16(n)
        w.bytes(rows.toByteArray())
        return w.toByteArray()
    }

    /** Fertiges Bild: Kompression 1, alle Zeilenlängen vorneweg, dann R, G, B; auf Weiß, wenn transparent. */
    private fun compositeData(image: LayeredImage): ByteArray {
        val n = image.width * image.height
        val flat = ByteArray(n * 3)
        val src = image.composite
        if (src == null) {
            java.util.Arrays.fill(flat, 0xFF.toByte())
        } else {
            for (i in 0 until n) {
                val a = src[i * 4 + 3].toInt() and 0xFF
                for (c in 0..2) flat[i * 3 + c] = ((src[i * 4 + c].toInt() and 0xFF) + (255 - a)).coerceAtMost(255).toByte()
            }
        }
        val rows = ByteArrayOutputStream()
        val lengths = IntArray(image.height * 3)
        val row = ByteArray(image.width)
        for (c in 0..2) for (y in 0 until image.height) {
            for (x in 0 until image.width) row[x] = flat[(y * image.width + x) * 3 + c]
            val before = rows.size()
            PackBits.encode(row, 0, image.width, rows)
            lengths[c * image.height + y] = rows.size() - before
        }
        val w = ByteWriter()
        w.u16(1)
        for (len in lengths) w.u16(len)
        w.bytes(rows.toByteArray())
        return w.toByteArray()
    }

    // ---------------------------------------------------------------- Lesen

    /** Nur Kopf: Breite und Höhe (für die Galerie, bevor alles gelesen wird). */
    fun size(head: ByteArray): Pair<Int, Int> {
        val r = ByteReader(head)
        if (r.ascii(4) != SIGNATURE) throw UnsupportedImageException("Kein PSD")
        val version = r.u16()
        if (version != 1) throw UnsupportedImageException("PSB wird nicht unterstützt")
        r.skip(6)
        r.u16()
        val height = r.len32()
        val width = r.len32()
        return width to height
    }

    /** [step] wird je Ebene gerufen (Fortschritt und Abbrechen). */
    fun read(data: ByteArray, step: WorkStep = WorkStep.None): LayeredImage = ReadGuard.run("PSD") { readAll(data, step) }

    private fun readAll(data: ByteArray, step: WorkStep): LayeredImage {
        val r = ByteReader(data)
        if (r.ascii(4) != SIGNATURE) throw UnsupportedImageException("Kein PSD")
        if (r.u16() != 1) throw UnsupportedImageException("PSB wird nicht unterstützt")
        r.skip(6)
        val channels = r.u16()
        val height = r.len32()
        val width = r.len32()
        val depth = r.u16()
        val mode = r.u16()
        if (depth != 8 && depth != 16) throw UnsupportedImageException("Bittiefe $depth")
        if (mode != RGB && mode != GRAY && mode != CMYK) throw UnsupportedImageException("Farbmodus $mode")
        if (width <= 0 || height <= 0 || width > 30000 || height > 30000) throw UnsupportedImageException("Größe")
        if (channels !in 1..56) throw UnsupportedImageException("$channels Kanäle")
        ReadGuard.buffers(width, height, 4)
        r.skip(r.len32())  // Farbmodus-Daten
        r.skip(r.len32())  // Bildressourcen
        val layerAndMaskLength = r.len32()
        val layerAndMaskEnd = r.pos + layerAndMaskLength
        r.require(layerAndMaskLength)
        val layers = if (layerAndMaskLength >= 4) {
            val infoLength = r.len32()
            if (infoLength > 0) readLayers(r, r.pos + infoLength, width, height, depth, mode, step) else emptyList()
        } else {
            emptyList()
        }
        r.pos = layerAndMaskEnd
        val composite = try {
            ReadGuard.run("PSD-Bild") { readComposite(r, width, height, depth, mode, channels) }
        } catch (e: java.io.IOException) {
            null  // die Ebenen genügen
        }
        val result = layers.ifEmpty {
            val pixels = composite ?: throw UnsupportedImageException("Keine Bilddaten")
            listOf(ImageLayer("1", pixels))
        }
        return LayeredImage(width, height, result, composite)
    }

    private class RawRecord(
        val top: Int, val left: Int, val bottom: Int, val right: Int,
        val channels: List<Pair<Int, Int>>,
        val blend: String, val opacity: Int, val clipping: Int, val flags: Int,
        val maskRect: IntArray?, val maskDefault: Int, val maskFlags: Int,
        val name: String, val section: Int, val sectionBlend: String?, val text: ImportedText?,
    ) {
        val width get() = right - left
        val height get() = bottom - top
    }

    private fun readLayers(r: ByteReader, end: Int, width: Int, height: Int, depth: Int, mode: Int, step: WorkStep): List<ImageLayer> {
        val count = kotlin.math.abs(r.s16())
        val records = ArrayList<RawRecord>(count)
        repeat(count) {
            val top = r.s32(); val left = r.s32(); val bottom = r.s32(); val right = r.s32()
            val n = r.u16()
            val channels = List(n) { r.s16() to r.len32() }
            if (r.ascii(4) != RESOURCE) throw UnsupportedImageException("Ebenen-Signatur")
            val blend = r.ascii(4)
            val opacity = r.u8()
            val clipping = r.u8()
            val flags = r.u8()
            r.u8()
            val extraLength = r.len32()
            val extraEnd = r.pos + extraLength
            r.require(extraLength)
            val maskLength = r.len32()
            var maskRect: IntArray? = null
            var maskDefault = 0
            var maskFlags = 0
            if (maskLength >= 20) {
                val maskEnd = r.pos + maskLength
                maskRect = intArrayOf(r.s32(), r.s32(), r.s32(), r.s32())
                maskDefault = r.u8()
                maskFlags = r.u8()
                r.pos = maskEnd
            } else {
                r.skip(maskLength)
            }
            r.skip(r.len32())  // Mischbereiche
            val nameLength = r.u8()
            var name = String(r.bytes(nameLength), Charsets.ISO_8859_1)
            r.skip((4 - (1 + nameLength) % 4) % 4)
            var section = 0
            var sectionBlend: String? = null
            var text: ImportedText? = null
            while (r.pos + 12 <= extraEnd) {
                val sig = r.ascii(4)
                if (sig != RESOURCE && sig != "8B64") break
                val key = r.ascii(4)
                val len = r.len32()
                val blockEnd = r.pos + len
                if (blockEnd > extraEnd) break
                when (key) {
                    "luni" -> {
                        val chars = r.len32()
                        if (chars * 2 <= len - 4) name = String(CharArray(chars) { r.u16().toChar() }).trimEnd('\u0000')
                    }
                    "TySh" -> text = PsdText.read(r, blockEnd, left, top, mode == CMYK)
                    "lsct", "lsdk" -> {
                        section = r.s32()
                        if (len >= 12) {
                            r.skip(4)
                            sectionBlend = r.ascii(4)
                        }
                    }
                }
                r.pos = blockEnd
            }
            r.pos = extraEnd
            records += RawRecord(top, left, bottom, right, channels, blend, opacity, clipping, flags,
                maskRect, maskDefault, maskFlags, name, section, sectionBlend, text)
        }
        // Erst prüfen, ob alles zusammen in den Speicher passt, dann entpacken.
        val rasters = records.count { it.section !in 1..3 }
        ReadGuard.buffers(width, height, 4, rasters)
        for (rec in records) {
            if (rec.width > 0 && rec.height > 0) ReadGuard.buffers(rec.width, rec.height, depth / 8, rec.channels.size)
            rec.maskRect?.let { if (it[3] > it[1] && it[2] > it[0]) ReadGuard.buffers(it[3] - it[1], it[2] - it[0], depth / 8) }
        }
        // Kanaldaten in derselben Reihenfolge
        val out = ArrayList<ImageLayer>()
        val openGroups = ArrayList<MutableList<Int>>()  // Indizes der Ebenen je offener Gruppe
        for ((number, rec) in records.withIndex()) {
            step.at(number.toFloat() / records.size)
            val planes = HashMap<Int, ByteArray>()
            for ((id, length) in rec.channels) {
                val start = r.pos
                r.require(length)
                val w = if (id == -2 || id == -3) rec.maskRect?.let { it[3] - it[1] } ?: 0 else rec.right - rec.left
                val h = if (id == -2 || id == -3) rec.maskRect?.let { it[2] - it[0] } ?: 0 else rec.bottom - rec.top
                if (w > 0 && h > 0 && length >= 2) planes[id] = readChannel(r.data, start, length, w, h, depth)
                r.pos = start + length
            }
            when (rec.section) {
                3 -> openGroups.add(ArrayList())
                1, 2 -> {
                    val members = openGroups.removeLastOrNull() ?: ArrayList()
                    val index = out.size
                    val pass = rec.sectionBlend == "pass" || rec.blend == "pass"
                    out += ImageLayer(
                        name = rec.name, pixels = null, group = true,
                        visible = rec.flags and 0x02 == 0, opacity = rec.opacity / 255f,
                        blendMode = blendMode(rec.sectionBlend ?: rec.blend), passThrough = pass,
                    )
                    // Inhalt der Gruppe zeigt nun auf sie (nur die noch keiner inneren Gruppe gehören).
                    for (m in members) out[m] = out[m].withParent(index)
                    openGroups.lastOrNull()?.add(index)
                }
                else -> {
                    val pixels = place(planes, rec, width, height, mode)
                    val mask = rec.maskRect?.let { rect -> planes[-2]?.let { placeMask(it, rect, rec.maskDefault, width, height) } }
                    val index = out.size
                    out += ImageLayer(
                        name = rec.name, pixels = pixels,
                        visible = rec.flags and 0x02 == 0, opacity = rec.opacity / 255f,
                        blendMode = blendMode(rec.blend), clipping = rec.clipping != 0,
                        mask = mask, maskVisible = rec.maskFlags and 0x02 == 0, text = rec.text,
                    )
                    openGroups.lastOrNull()?.add(index)
                }
            }
        }
        r.pos = end
        return out
    }

    private fun ImageLayer.withParent(p: Int) = ImageLayer(name, pixels, group, if (parent < 0) p else parent, visible,
        opacity, blendMode, passThrough, clipping, mask, maskVisible, text)

    /** Kanal entpacken auf w × h Bytes (16 Bit: höherwertiges Byte). */
    private fun readChannel(data: ByteArray, start: Int, length: Int, w: Int, h: Int, depth: Int): ByteArray {
        val r = ByteReader(data, start)
        val compression = r.u16()
        val bpp = depth / 8
        val rowBytes = w * bpp
        val raw = ByteArray(rowBytes * h)
        when (compression) {
            0 -> System.arraycopy(data, r.pos, raw, 0, minOf(raw.size, length - 2))
            1 -> {
                val lengths = IntArray(h) { r.u16() }
                var p = r.pos
                for (y in 0 until h) {
                    PackBits.decode(data, p, minOf(p + lengths[y], data.size), raw, y * rowBytes, rowBytes)
                    p += lengths[y]
                }
            }
            2, 3 -> {
                val inflater = Inflater()
                try {
                    inflater.setInput(data, r.pos, length - 2)
                    inflater.inflate(raw)
                } finally {
                    inflater.end()
                }
                if (compression == 3) {
                    for (y in 0 until h) {
                        if (bpp == 1) {
                            for (x in 1 until w) raw[y * rowBytes + x] = (raw[y * rowBytes + x] + raw[y * rowBytes + x - 1]).toByte()
                        } else {
                            var prev = 0
                            for (x in 0 until w) {
                                val i = y * rowBytes + x * 2
                                val v = (((raw[i].toInt() and 0xFF) shl 8) or (raw[i + 1].toInt() and 0xFF)) + prev and 0xFFFF
                                raw[i] = (v shr 8).toByte(); raw[i + 1] = v.toByte()
                                prev = v
                            }
                        }
                    }
                }
            }
            else -> throw UnsupportedImageException("Kompression $compression")
        }
        if (bpp == 1) return raw
        return ByteArray(w * h) { raw[it * 2] }
    }

    private fun place(planes: Map<Int, ByteArray>, rec: RawRecord, width: Int, height: Int, mode: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val lw = rec.right - rec.left
        val lh = rec.bottom - rec.top
        if (lw <= 0 || lh <= 0) return out
        val red = planes[0]
        val key = planes[3]
        val green = if (mode == 1) red else planes[1]
        val blue = if (mode == 1) red else planes[2]
        val alpha = planes[-1]
        for (y in 0 until lh) {
            val cy = rec.top + y
            if (cy !in 0 until height) continue
            for (x in 0 until lw) {
                val cx = rec.left + x
                if (cx !in 0 until width) continue
                val s = y * lw + x
                val o = (cy * width + cx) * 4
                out[o] = red?.get(s) ?: 0
                out[o + 1] = green?.get(s) ?: 0
                out[o + 2] = blue?.get(s) ?: 0
                out[o + 3] = alpha?.get(s) ?: 0xFF.toByte()
                if (mode == CMYK) putCmyk(out, o, red?.get(s), green?.get(s), blue?.get(s), key?.get(s))
            }
        }
        return Alpha.premultiply(out)
    }

    /** CMYK steht in PSD umgekehrt (255 = keine Farbe). */
    private fun putCmyk(out: ByteArray, at: Int, c: Byte?, m: Byte?, y: Byte?, k: Byte?) {
        fun ink(v: Byte?) = if (v == null) 0 else 255 - (v.toInt() and 0xFF)
        val rgb = CmykModel.Coated.print8(ink(c), ink(m), ink(y), ink(k))
        out[at] = (rgb shr 16).toByte()
        out[at + 1] = (rgb shr 8).toByte()
        out[at + 2] = rgb.toByte()
    }

    private fun placeMask(plane: ByteArray, rect: IntArray, default: Int, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height) { default.toByte() }
        val mw = rect[3] - rect[1]
        val mh = rect[2] - rect[0]
        for (y in 0 until mh) {
            val cy = rect[0] + y
            if (cy !in 0 until height) continue
            for (x in 0 until mw) {
                val cx = rect[1] + x
                if (cx in 0 until width) out[cy * width + cx] = plane[y * mw + x]
            }
        }
        return out
    }

    private fun readComposite(r: ByteReader, width: Int, height: Int, depth: Int, mode: Int, channels: Int): ByteArray {
        val compression = r.u16()
        val bpp = depth / 8
        val rowBytes = width * bpp
        val colorPlanes = when (mode) { GRAY -> 1; CMYK -> 4; else -> 3 }
        if (channels < colorPlanes) throw UnsupportedImageException("$channels Kanäle")
        val planeCount = channels
        ReadGuard.buffers(rowBytes, height, 1, planeCount)
        val planes = Array(planeCount) { ByteArray(rowBytes * height) }
        when (compression) {
            0 -> for (c in 0 until planeCount) {
                val n = minOf(rowBytes * height, r.remaining)
                System.arraycopy(r.data, r.pos, planes[c], 0, n)
                r.pos += n
            }
            1 -> {
                val lengths = IntArray(planeCount * height) { r.u16() }
                var p = r.pos
                for (c in 0 until planeCount) for (y in 0 until height) {
                    val len = lengths[c * height + y]
                    PackBits.decode(r.data, p, minOf(p + len, r.data.size), planes[c], y * rowBytes, rowBytes)
                    p += len
                }
            }
            else -> throw UnsupportedImageException("Kompression $compression")
        }
        val out = ByteArray(width * height * 4)
        fun v(c: Int, i: Int): Byte = planes[c][i * bpp]
        for (i in 0 until width * height) {
            out[i * 4] = v(0, i)
            out[i * 4 + 1] = if (colorPlanes == 1) v(0, i) else v(1, i)
            out[i * 4 + 2] = if (colorPlanes == 1) v(0, i) else v(2, i)
            if (mode == CMYK) putCmyk(out, i * 4, v(0, i), v(1, i), v(2, i), v(3, i))
            out[i * 4 + 3] = if (planeCount > colorPlanes) v(colorPlanes, i) else 0xFF.toByte()
        }
        return Alpha.premultiply(out)
    }
}
