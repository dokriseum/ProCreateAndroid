package app.atelier.core.io.formats

import kotlin.random.Random

/**
 * Beschädigte Dateien für die Leser (Spec 13 §1.5): abgeschnitten, einzelne Bytes verändert, Zahlen auf Grenzwerte
 * gesetzt, Stücke gelöscht oder verdoppelt. Fester Startwert, damit ein Fund wiederkehrt.
 */
object Fuzz {
    private val extremes = intArrayOf(0, 1, -1, Int.MAX_VALUE, Int.MIN_VALUE, 0xFFFF, 0x10000, 30000, 0x7FFF0000)

    fun check(name: String, seeds: List<ByteArray>, rounds: Int = 1200, allowed: (Throwable) -> Boolean, read: (ByteArray) -> Unit) {
        for (s in seeds) read(s)  // die heile Datei muss sich lesen lassen
        val random = Random(name.hashCode())
        val slow = ArrayList<String>()
        for (round in 0 until rounds) {
            val data = damage(seeds[round % seeds.size], random)
            val start = System.nanoTime()
            try {
                read(data)
            } catch (e: Throwable) {
                if (!allowed(e)) throw AssertionError("$name, Runde $round (${data.size} Bytes): $e", e)
            }
            val ms = (System.nanoTime() - start) / 1_000_000
            if (ms > MAX_MS) slow += "Runde $round: $ms ms"
        }
        if (slow.size > 1) throw AssertionError("$name zu langsam: ${slow.take(5)}")  // einer kann die Speicherbereinigung sein
    }

    private fun damage(seed: ByteArray, r: Random): ByteArray {
        if (r.nextInt(4) == 0) return seed.copyOf(r.nextInt(seed.size))
        var out = seed.copyOf()
        repeat(1 + r.nextInt(4)) {
            if (out.size < 8) return out
            // Köpfe entscheiden über Größen: die Hälfte der Treffer liegt am Anfang.
            val at = r.nextInt(if (r.nextBoolean()) minOf(out.size, 256) else out.size)
            when (r.nextInt(5)) {
                0 -> out[at] = r.nextInt().toByte()
                1 -> out[at] = (out[at].toInt() xor (1 shl r.nextInt(8))).toByte()
                2 -> {
                    val v = extremes[r.nextInt(extremes.size)]
                    val little = r.nextBoolean()
                    for (i in 0..3) if (at + i < out.size) out[at + i] = (v ushr (if (little) i * 8 else 24 - i * 8)).toByte()
                }
                3 -> out = out.copyOfRange(0, at) + out.copyOfRange(minOf(out.size, at + 1 + r.nextInt(16)), out.size)
                else -> out = out.copyOfRange(0, minOf(out.size, at + 1 + r.nextInt(64))) + out.copyOfRange(at, out.size)
            }
        }
        return out
    }

    private const val MAX_MS = 3000
}
