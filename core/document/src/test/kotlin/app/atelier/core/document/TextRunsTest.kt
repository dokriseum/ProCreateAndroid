package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.random.Random

/** Stile je Zeichenbereich (Spec 13 §7.4). */
class TextRunsTest {
    private val red = 0xFFFF0000.toInt()
    private val base = TextContent(text = "Hallo Welt")
    private fun TextContent.red(start: Int, end: Int) = restyled(start, end) { it.copy(color = red) }
    private fun TextContent.reds() = text.indices.filter { styleAt(it).color == red }

    @Test
    fun `Bereich bekommt einen Stil, der Rest bleibt`() {
        val t = base.red(6, 10)
        assertEquals(listOf(TextRun(6, 10, base.style.copy(color = red))), t.runs)
        assertEquals(base.style, t.styleAt(5))
        // Überlappend: jedes Zeichen behält, was die neue Wahl nicht anfasst.
        val u = t.restyled(3, 8) { it.copy(weight = 700) }
        assertEquals(listOf(3 to 6, 6 to 8, 8 to 10), u.runs.map { it.start to it.end })
        assertTrue(u.styleAt(7).let { it.bold && it.color == red })
        assertEquals(base, t.restyled(6, 10) { it.copy(color = base.color) }, "zurück ist wie nie geändert")
        assertEquals(base, base.red(4, 4))
    }

    @Test
    fun `Ein Stil fuer alles wird Grundstil`() {
        val t = base.red(6, 10).red(0, 6)
        assertEquals(base.copy(color = red), t)
        assertEquals(red, TextContent(text = "").red(0, 0).color, "leerer Text nimmt die Wahl an")
    }

    @Test
    fun `Schreiben und Loeschen verschiebt die Bereiche`() {
        val t = base.red(6, 10)
        assertEquals((7..10).toList(), t.edited("Hallo! Welt", 6).reds())
        assertEquals((6..10).toList(), t.edited("Hallo Welt!", 11).reds(), "angehängt: wie das Zeichen davor")
        assertEquals((5..8).toList(), t.edited("Halo Welt", 2).reds())
        assertEquals((6..7).toList(), t.edited("Hallo We", 8).reds())
        assertEquals((6..12).toList(), t.edited("Hallo Freunde", 13).reds(), "ersetzt: wie das Ersetzte")
        val bold = base.style.copy(weight = 700)
        assertEquals(listOf(TextRun(5, 6, bold)), base.edited("Hallo! Welt", 6, bold).runs)
        assertEquals(red, t.red(0, 6).edited("", 0).edited("Neu", 3).color)
    }

    @Test
    fun `Schreibmarke entscheidet zwischen gleichen Zeichen`() {
        val t = TextContent(text = "aaa").red(0, 1)
        assertEquals(listOf(0), t.edited("aaaa", 3).reds(), "hinter dem zweiten a")
        assertEquals(listOf(0), t.edited("aa", 1).reds(), "das zweite gelöscht")
    }

    @Test
    fun `Kerning gehoert zum Paar und wird nicht weitergeschrieben`() {
        val t = TextContent(text = "AV").restyled(0, 1) { it.copy(kerning = -0.1f) }
        assertEquals(listOf(-0.1f, 0f, 0f), t.edited("AVA", 3).let { c -> c.text.indices.map { c.styleAt(it).kerning } })
        assertEquals(0f, t.typingStyle(1).kerning)
    }

    @Test
    fun `Grossbuchstaben je Bereich, auch laengere`() {
        val t = TextContent(text = "maß x").restyled(0, 3) { it.copy(uppercase = true) }
        val shown = t.shown()
        assertEquals("MASS x", shown.text)
        assertEquals(listOf(0 to 4, 4 to 6), shown.runs.map { it.start to it.end })
        assertEquals("maß x", t.text)
    }

    @Test
    fun `Zufaellige Bearbeitung haelt die Bereiche in Ordnung`() {
        val random = Random(7)
        var t = base
        repeat(3000) {
            val a = random.nextInt(t.text.length + 1)
            val b = random.nextInt(a, t.text.length + 1)
            val rest = t.text.length - b
            val before = t
            t = if (random.nextBoolean()) {
                t.restyled(a, b) { it.copy(color = random.nextInt(3), weight = 400) }
            } else {
                val insert = "ab\n".take(random.nextInt(4))
                t.edited(t.text.substring(0, a) + insert + t.text.substring(b), a + insert.length)
            }
            // Hinter der Änderung bleibt jeder Stil am Zeichen; init prüft Ordnung und Grenzen.
            for (i in 1..rest) assertEquals(before.styleAt(before.text.length - i), t.styleAt(t.text.length - i))
            assertTrue(t.runs.none { it.style == t.style })
            assertTrue(t.runs.zipWithNext().none { (x, y) -> x.end == y.start && x.style == y.style })
        }
    }

    @Test
    fun `Bereiche aus Dateien werden bereinigt`() {
        val s = base.style.copy(color = red)
        val runs = listOf(TextRun(8, 99, s), TextRun(-3, 2, s), TextRun(1, 4, s), TextRun(5, 5, s), TextRun(6, 7, base.style))
        assertEquals(listOf(0 to 2, 2 to 4, 8 to 10), TextContent.cleanRuns(10, base.style, runs).map { it.start to it.end })
        assertThrows<IllegalArgumentException> { base.copy(runs = listOf(TextRun(0, 99, s))) }
    }
}
