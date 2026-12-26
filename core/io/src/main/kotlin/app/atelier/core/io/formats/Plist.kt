package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64

/** Verweis in einem NSKeyedArchiver-Archiv (`CF$UID`). */
data class PlistUid(val value: Int)

/** Datei ist keine lesbare Property-Liste. */
class PlistException(message: String) : IOException(message)

/**
 * Property-Listen (Interop-Import, Spec 09 §2): binär (`bplist00`) und XML. Werte: null, Boolean, Long, Double,
 * String, ByteArray, [PlistUid], List und Map mit String-Schlüsseln.
 */
object Plist {
    /** Schutz gegen beschädigte Dateien. */
    private const val MAX_OBJECTS = 4_000_000
    private const val MAX_DEPTH = 256

    fun parse(bytes: ByteArray): Any? = try {
        ReadGuard.run("Plist") { parseAny(bytes) }
    } catch (e: UnsupportedImageException) {
        throw PlistException(e.message.orEmpty())
    }

    private fun parseAny(bytes: ByteArray): Any? = when {
        bytes.size >= 8 && String(bytes, 0, 6, Charsets.US_ASCII) == "bplist" -> Binary(bytes).top()
        else -> Xml(String(bytes, Charsets.UTF_8)).document()
    }

    // ------------------------------------------------------------------ binär

    private class Binary(private val b: ByteArray) {
        private val offsetSize: Int
        private val refSize: Int
        private val count: Int
        private val topIndex: Int
        private val offsets: IntArray
        private val cache = HashMap<Int, Any?>()
        private val open = HashSet<Int>()

        init {
            if (b.size < 40) throw PlistException("Binäre Plist zu kurz")
            val t = b.size - 32
            offsetSize = b[t + 6].toInt() and 0xFF
            refSize = b[t + 7].toInt() and 0xFF
            val n = be(t + 8, 8)
            val top = be(t + 16, 8)
            val table = be(t + 24, 8)
            if (offsetSize !in 1..8 || refSize !in 1..8 || n <= 0 || n > MAX_OBJECTS || top !in 0 until n) {
                throw PlistException("Binäre Plist: ungültiger Anhang")
            }
            if (table < 8 || table > t || table + n * offsetSize > t) throw PlistException("Binäre Plist: Versatztabelle außerhalb")
            count = n.toInt()
            topIndex = top.toInt()
            offsets = IntArray(count) { i ->
                val o = be((table + i * offsetSize).toInt(), offsetSize)
                if (o < 8 || o >= t) throw PlistException("Binäre Plist: Objekt außerhalb")
                o.toInt()
            }
        }

        fun top(): Any? = obj(topIndex, 0)

        private fun be(at: Int, n: Int): Long {
            if (at < 0 || at + n > b.size) throw PlistException("Binäre Plist: Lesen außerhalb")
            var v = 0L
            for (i in 0 until n) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
            return v
        }

        private fun obj(index: Int, depth: Int): Any? {
            if (index !in 0 until count) throw PlistException("Binäre Plist: Verweis außerhalb")
            if (depth > MAX_DEPTH) throw PlistException("Binäre Plist zu tief verschachtelt")
            if (cache.containsKey(index)) return cache[index]
            // Verweise im Kreis: sonst vervielfachen sie sich mit jeder Stufe.
            if (!open.add(index)) throw PlistException("Binäre Plist verweist auf sich selbst")
            val v = read(offsets[index], depth)
            open.remove(index)
            cache[index] = v
            return v
        }

        private fun lengthAt(at: Int, low: Int): Pair<Int, Int> {
            if (low != 0xF) return low to at + 1
            val marker = b.getOrNull(at + 1)?.toInt()?.and(0xFF) ?: throw PlistException("Binäre Plist: Länge fehlt")
            if (marker shr 4 != 1) throw PlistException("Binäre Plist: Länge ist keine Zahl")
            val n = 1 shl (marker and 0xF)
            val len = be(at + 2, n)
            if (len < 0 || len > b.size) throw PlistException("Binäre Plist: Länge ungültig")
            return len.toInt() to at + 2 + n
        }

        private fun read(at: Int, depth: Int): Any? {
            val marker = b[at].toInt() and 0xFF
            val high = marker shr 4
            val low = marker and 0xF
            return when (high) {
                0x0 -> when (low) {
                    0x8 -> false
                    0x9 -> true
                    else -> null
                }
                0x1 -> {
                    // 8 Bytes sind vorzeichenbehaftet (be liefert das Zweierkomplement), 16 Bytes: untere 8.
                    val n = 1 shl low
                    if (n > 8) be(at + 1 + n - 8, 8) else be(at + 1, n)
                }
                0x2 -> when (1 shl low) {
                    4 -> java.lang.Float.intBitsToFloat(be(at + 1, 4).toInt()).toDouble()
                    8 -> java.lang.Double.longBitsToDouble(be(at + 1, 8))
                    else -> throw PlistException("Binäre Plist: Kommazahl mit ${1 shl low} Bytes")
                }
                0x3 -> java.lang.Double.longBitsToDouble(be(at + 1, 8))
                0x4 -> {
                    val (len, start) = lengthAt(at, low)
                    if (start + len > b.size) throw PlistException("Binäre Plist: Daten außerhalb")
                    b.copyOfRange(start, start + len)
                }
                0x5, 0x7 -> {
                    val (len, start) = lengthAt(at, low)
                    if (start + len > b.size) throw PlistException("Binäre Plist: Text außerhalb")
                    String(b, start, len, if (high == 0x5) Charsets.ISO_8859_1 else Charsets.UTF_8)
                }
                0x6 -> {
                    val (len, start) = lengthAt(at, low)
                    if (start + len * 2 > b.size) throw PlistException("Binäre Plist: Text außerhalb")
                    String(b, start, len * 2, Charsets.UTF_16BE)
                }
                0x8 -> PlistUid(be(at + 1, low + 1).toInt())
                0xA, 0xC -> {
                    val (len, start) = lengthAt(at, low)
                    List(len) { i -> obj(be(start + i * refSize, refSize).toInt(), depth + 1) }
                }
                0xD -> {
                    val (len, start) = lengthAt(at, low)
                    val map = LinkedHashMap<String, Any?>(len * 2)
                    for (i in 0 until len) {
                        val key = obj(be(start + i * refSize, refSize).toInt(), depth + 1)?.toString()
                            ?: throw PlistException("Binäre Plist: Schlüssel fehlt")
                        map[key] = obj(be(start + (len + i) * refSize, refSize).toInt(), depth + 1)
                    }
                    map
                }
                else -> throw PlistException("Binäre Plist: unbekannte Markierung 0x${marker.toString(16)}")
            }
        }
    }

    // ------------------------------------------------------------------ XML

    /** Kleiner eigener Leser: keine DTDs, keine externen Entitäten. */
    private class Xml(private val s: String) {
        private var i = 0

        fun document(): Any? {
            while (true) {
                skipMisc()
                if (i >= s.length) throw PlistException("Keine Plist")
                val tag = readTag()
                if (tag.name == "plist") {
                    if (tag.selfClosing) return null
                    skipMisc()
                    if (peekEnd("plist")) return null
                    val v = value(readTag(), 0)
                    return v
                }
                if (!tag.closing) return value(tag, 0)
            }
        }

        private class Tag(val name: String, val closing: Boolean, val selfClosing: Boolean)

        private fun skipMisc() {
            while (i < s.length) {
                when {
                    s[i].isWhitespace() -> i++
                    s.startsWith("<?", i) -> i = end("?>", i) + 2
                    s.startsWith("<!--", i) -> i = end("-->", i) + 3
                    s.startsWith("<!", i) -> i = end(">", i) + 1
                    else -> return
                }
            }
        }

        private fun end(token: String, from: Int): Int {
            val e = s.indexOf(token, from)
            if (e < 0) throw PlistException("XML-Plist unvollständig")
            return e
        }

        private fun peekEnd(name: String): Boolean = s.startsWith("</$name", i)

        private fun readTag(): Tag {
            if (i >= s.length || s[i] != '<') throw PlistException("XML-Plist: Tag erwartet")
            val close = end(">", i)
            var body = s.substring(i + 1, close).trim()
            i = close + 1
            val closing = body.startsWith("/")
            val selfClosing = body.endsWith("/")
            body = body.trim('/').trim()
            val name = body.takeWhile { !it.isWhitespace() }
            return Tag(name, closing, selfClosing)
        }

        private fun text(name: String): String {
            val e = end("</$name", i)
            val raw = s.substring(i, e)
            i = end(">", e) + 1
            return unescape(raw)
        }

        private fun value(tag: Tag, depth: Int): Any? {
            if (depth > MAX_DEPTH) throw PlistException("XML-Plist zu tief verschachtelt")
            if (tag.closing) throw PlistException("XML-Plist: unerwartetes </${tag.name}>")
            return when (tag.name) {
                "true" -> { if (!tag.selfClosing) text("true"); true }
                "false" -> { if (!tag.selfClosing) text("false"); false }
                "string" -> if (tag.selfClosing) "" else text("string")
                "integer" -> if (tag.selfClosing) 0L else text("integer").trim().let { t ->
                    t.toLongOrNull() ?: t.toBigIntegerOrNull()?.toLong() ?: throw PlistException("XML-Plist: Zahl „$t“")
                }
                "real" -> if (tag.selfClosing) 0.0 else text("real").trim().toDoubleOrNull()
                    ?: throw PlistException("XML-Plist: Kommazahl")
                "date" -> if (tag.selfClosing) "" else text("date").trim()
                "data" -> if (tag.selfClosing) ByteArray(0) else runCatching {
                    Base64.getMimeDecoder().decode(text("data").filterNot { it.isWhitespace() })
                }.getOrElse { throw PlistException("XML-Plist: Base64") }
                "array" -> {
                    val out = ArrayList<Any?>()
                    if (!tag.selfClosing) {
                        while (true) {
                            skipMisc()
                            val t = readTag()
                            if (t.closing && t.name == "array") break
                            out.add(value(t, depth + 1))
                        }
                    }
                    out
                }
                "dict" -> {
                    val map = LinkedHashMap<String, Any?>()
                    if (!tag.selfClosing) {
                        while (true) {
                            skipMisc()
                            val t = readTag()
                            if (t.closing && t.name == "dict") break
                            if (t.name != "key") throw PlistException("XML-Plist: <key> erwartet")
                            val key = if (t.selfClosing) "" else text("key")
                            skipMisc()
                            map[key] = value(readTag(), depth + 1)
                        }
                    }
                    // Verweise eines NSKeyedArchiver in XML: <dict><key>CF$UID</key><integer>n</integer></dict>.
                    val uid = map["CF\$UID"]
                    if (map.size == 1 && uid is Long) PlistUid(uid.toInt()) else map
                }
                else -> throw PlistException("XML-Plist: unbekanntes <${tag.name}>")
            }
        }

        private fun unescape(t: String): String {
            if ('&' !in t) return t
            val out = StringBuilder(t.length)
            var k = 0
            while (k < t.length) {
                val c = t[k]
                if (c != '&') { out.append(c); k++; continue }
                val semi = t.indexOf(';', k)
                if (semi < 0) { out.append(c); k++; continue }
                when (val e = t.substring(k + 1, semi)) {
                    "lt" -> out.append('<')
                    "gt" -> out.append('>')
                    "amp" -> out.append('&')
                    "quot" -> out.append('"')
                    "apos" -> out.append('\'')
                    else -> {
                        val code = when {
                            e.startsWith("#x") -> e.substring(2).toIntOrNull(16)
                            e.startsWith("#") -> e.substring(1).toIntOrNull()
                            else -> null
                        }
                        if (code != null) out.appendCodePoint(code) else out.append('&').append(e).append(';')
                    }
                }
                k = semi + 1
            }
            return out.toString()
        }
    }

    // ------------------------------------------------------------------ binär schreiben

    /**
     * Schreibt eine binäre Plist (für Tests und eigene Interop-Dateien). Jeder Wert wird ein eigenes Objekt, Verweise
     * und Versätze mit 4 Bytes.
     */
    fun writeBinary(value: Any?): ByteArray {
        val objects = ArrayList<ByteArray>()
        fun add(v: Any?): Int {
            val index = objects.size
            objects.add(ByteArray(0))
            val o = ByteArrayOutputStream()
            fun header(high: Int, len: Int) {
                if (len < 15) o.write((high shl 4) or len) else {
                    o.write((high shl 4) or 0xF)
                    o.write(0x12)
                    for (s in 24 downTo 0 step 8) o.write(len ushr s)
                }
            }
            fun ref(r: Int) { for (s in 24 downTo 0 step 8) o.write(r ushr s) }
            when (v) {
                null -> o.write(0x00)
                is Boolean -> o.write(if (v) 0x09 else 0x08)
                is Int, is Long -> {
                    val l = (v as Number).toLong()
                    o.write(0x13)
                    for (s in 56 downTo 0 step 8) o.write((l ushr s).toInt())
                }
                is Float, is Double -> {
                    val bits = java.lang.Double.doubleToLongBits((v as Number).toDouble())
                    o.write(0x23)
                    for (s in 56 downTo 0 step 8) o.write((bits ushr s).toInt())
                }
                is String -> {
                    val utf16 = v.toByteArray(Charsets.UTF_16BE)
                    header(0x6, v.length)
                    o.write(utf16)
                }
                is ByteArray -> { header(0x4, v.size); o.write(v) }
                is PlistUid -> {
                    o.write(0x83)
                    for (s in 24 downTo 0 step 8) o.write(v.value ushr s)
                }
                is List<*> -> {
                    val refs = v.map { add(it) }
                    header(0xA, refs.size)
                    refs.forEach(::ref)
                }
                is Map<*, *> -> {
                    val keys = v.keys.map { add(it.toString()) }
                    val values = v.values.map { add(it) }
                    header(0xD, keys.size)
                    keys.forEach(::ref)
                    values.forEach(::ref)
                }
                else -> throw IllegalArgumentException("Nicht als Plist darstellbar: ${v::class}")
            }
            objects[index] = o.toByteArray()
            return index
        }
        add(value)
        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray(Charsets.US_ASCII))
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { i, bytes -> offsets[i] = out.size(); out.write(bytes) }
        val table = out.size()
        for (o in offsets) for (s in 24 downTo 0 step 8) out.write(o ushr s)
        repeat(6) { out.write(0) }
        out.write(4)
        out.write(4)
        fun long(v: Long) { for (s in 56 downTo 0 step 8) out.write((v ushr s).toInt()) }
        long(objects.size.toLong())
        long(0)
        long(table.toLong())
        return out.toByteArray()
    }
}

/**
 * NSKeyedArchiver-Archiv (`$objects`, `$top`): löst Verweise auf und liest die üblichen Foundation-Typen (NSString,
 * NSArray, NSData, NSNumber). Fehlende oder unpassende Werte ergeben null bzw. den Ersatzwert.
 */
class KeyedArchive(root: Any?) {
    private val objects: List<Any?>
    private val top: Map<*, *>

    init {
        val map = root as? Map<*, *> ?: throw PlistException("Kein NSKeyedArchiver-Archiv")
        objects = map["\$objects"] as? List<*> ?: throw PlistException("Archiv ohne \$objects")
        top = map["\$top"] as? Map<*, *> ?: throw PlistException("Archiv ohne \$top")
    }

    /** Wurzelobjekt (`root`, sonst der erste Eintrag in `$top`). */
    fun root(): Map<*, *>? = obj(top["root"] ?: top.values.firstOrNull())

    fun resolve(v: Any?): Any? {
        val r = if (v is PlistUid) objects.getOrNull(v.value) else v
        return if (r == "\$null") null else r
    }

    fun obj(v: Any?): Map<*, *>? = resolve(v) as? Map<*, *>

    fun className(o: Map<*, *>?): String? = obj(o?.get("\$class"))?.get("\$classname") as? String

    fun string(v: Any?): String? = when (val r = resolve(v)) {
        is String -> r
        is Map<*, *> -> (resolve(r["NS.string"]) as? String) ?: (resolve(r["NS.bytes"]) as? ByteArray)?.toString(Charsets.UTF_8)
        else -> null
    }

    fun list(v: Any?): List<Any?> = when (val r = resolve(v)) {
        is List<*> -> r.map(::resolve)
        is Map<*, *> -> (r["NS.objects"] as? List<*>)?.map(::resolve).orEmpty()
        else -> emptyList()
    }

    fun data(v: Any?): ByteArray? = when (val r = resolve(v)) {
        is ByteArray -> r
        is Map<*, *> -> resolve(r["NS.data"]) as? ByteArray
        else -> null
    }

    fun number(v: Any?): Double? = when (val r = resolve(v)) {
        is Number -> r.toDouble()
        is Boolean -> if (r) 1.0 else 0.0
        is String -> r.trim().toDoubleOrNull()
        else -> null
    }

    fun bool(v: Any?): Boolean? = when (val r = resolve(v)) {
        is Boolean -> r
        is Number -> r.toDouble() != 0.0
        else -> null
    }
}
