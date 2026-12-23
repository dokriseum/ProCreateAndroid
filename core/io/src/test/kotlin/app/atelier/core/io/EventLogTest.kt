package app.atelier.core.io

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class EventLogTest {

    @TempDir
    lateinit var root: File

    @Test
    fun `behaelt nur die letzten Zeilen, auch nach einem Neustart`() {
        val file = File(root, "log/protokoll.txt")
        val log = EventLog(file, maxLines = 8)
        repeat(30) { log.add("Zeile $it") }
        val again = EventLog(file, maxLines = 8)
        again.add("mit\nUmbruch")
        assertEquals((23..29).map { "Zeile $it" } + "mit Umbruch", again.read().lines())
        assertTrue(file.readLines().size <= 10)
        again.clear()
        assertEquals("", again.read())
    }

    @Test
    fun `Schreibfehler stoeren nicht`() {
        val blocked = File(root, "blockiert").apply { writeText("x") }
        val log = EventLog(File(blocked, "protokoll.txt"))
        log.add("geht nicht")
        assertEquals("", log.read())
    }

    @Test
    fun `Abstuerze stehen ohne Meldungstext darin`() {
        val text = EventLog.describe(IllegalStateException("Mein Bild.png", IOException("/data/Geheim.psd")))
        assertTrue("IllegalStateException" in text && "IOException" in text && "EventLogTest" in text)
        assertFalse("Mein Bild" in text || "Geheim" in text)
    }
}
