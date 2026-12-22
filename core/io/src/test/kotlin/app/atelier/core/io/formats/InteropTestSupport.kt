package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Baut NSKeyedArchiver-Archive für Tests. */
class TestArchive {
    private val objects = mutableListOf<Any?>("\$null")
    private val classes = HashMap<String, PlistUid>()

    fun add(v: Any?): PlistUid {
        objects.add(v)
        return PlistUid(objects.size - 1)
    }

    private fun cls(name: String) = classes.getOrPut(name) { add(mapOf("\$classname" to name, "\$classes" to listOf(name, "NSObject"))) }

    fun obj(className: String, fields: Map<String, Any?>): PlistUid {
        val uid = add(null)
        objects[uid.value] = fields + ("\$class" to cls(className))
        return uid
    }

    fun string(s: String) = add(s)

    fun array(items: List<PlistUid>) = obj("NSArray", mapOf("NS.objects" to items))

    fun build(root: PlistUid): Map<String, Any?> = mapOf(
        "\$version" to 100000L,
        "\$archiver" to "NSKeyedArchiver",
        "\$top" to mapOf("root" to root),
        "\$objects" to objects.toList(),
    )
}

/** Gieriger LZO1X-Packer nur für Tests: Literalläufe und M3-Treffer (Abstand ≤ 64), Endmarke M4. */
object TestLzo {
    fun compress(data: ByteArray, matches: Boolean = true): ByteArray {
        class Token(val literals: IntRange, val distance: Int, val length: Int)
        val tokens = ArrayList<Token>()
        var litStart = 0
        var i = 0
        while (i < data.size) {
            var bestLen = 0
            var bestDist = 0
            if (matches && i > 0) {
                for (d in 1..minOf(64, i)) {
                    var l = 0
                    while (i + l < data.size && l < 300 && data[i + l] == data[i - d + l]) l++
                    if (l > bestLen) { bestLen = l; bestDist = d }
                }
            }
            if (bestLen >= 3 && i > litStart || bestLen >= 3 && tokens.isNotEmpty()) {
                tokens.add(Token(litStart until i, bestDist, bestLen))
                i += bestLen
                litStart = i
            } else {
                i++
            }
        }
        val tail = litStart until data.size
        val out = ByteArrayOutputStream()
        fun literalRun(r: IntRange, first: Boolean) {
            val n = r.last - r.first + 1
            if (n <= 0) return
            if (first && n <= 3) {
                out.write(17 + n)
            } else if (n <= 3) {
                // nur als Nachlauf eines Treffers erlaubt (siehe unten)
            } else if (n - 3 <= 15) {
                out.write(n - 3)
            } else {
                out.write(0)
                var rest = n - 3 - 15
                val zeros = (rest - 1) / 255
                repeat(zeros) { out.write(0) }
                rest -= zeros * 255
                out.write(rest)
            }
            out.write(data, r.first, n)
        }
        fun len(r: IntRange) = r.last - r.first + 1
        if (tokens.isEmpty()) {
            literalRun(tail, first = true)
        } else {
            literalRun(tokens[0].literals, first = true)
            tokens.forEachIndexed { k, t ->
                val next = if (k + 1 < tokens.size) tokens[k + 1].literals else tail
                val trailing = len(next).takeIf { it in 1..3 } ?: 0
                val l = t.length - 2
                if (l <= 31) out.write(32 or l) else {
                    out.write(32)
                    var rest = l - 31
                    val zeros = (rest - 1) / 255
                    repeat(zeros) { out.write(0) }
                    rest -= zeros * 255
                    out.write(rest)
                }
                val v = ((t.distance - 1) shl 2) or trailing
                out.write(v and 0xFF)
                out.write(v ushr 8)
                if (trailing > 0) out.write(data, next.first, trailing) else literalRun(next, first = false)
            }
        }
        out.write(0x11); out.write(0); out.write(0)
        return out.toByteArray()
    }
}

fun zipOf(entries: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
        for ((name, data) in entries) {
            z.putNextEntry(ZipEntry(name))
            z.write(data)
            z.closeEntry()
        }
    }
    return out.toByteArray()
}
