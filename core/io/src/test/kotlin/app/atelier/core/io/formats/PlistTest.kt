package app.atelier.core.io.formats

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PlistTest {

    @Test
    fun binaerHinUndZurueck() {
        val value = mapOf(
            "name" to "Ebene ä€",
            "neg" to -5L,
            "big" to (1L shl 40),
            "pi" to 3.25,
            "ja" to true,
            "nein" to false,
            "nichts" to null,
            "daten" to byteArrayOf(1, 2, 3),
            "uid" to PlistUid(7),
            "liste" to listOf(1L, "zwei", listOf(3.0)),
            "lang" to "x".repeat(40),
        )
        val back = Plist.parse(Plist.writeBinary(value)) as Map<*, *>
        assertEquals("Ebene ä€", back["name"])
        assertEquals(-5L, back["neg"])
        assertEquals(1L shl 40, back["big"])
        assertEquals(3.25, back["pi"])
        assertEquals(true, back["ja"])
        assertEquals(false, back["nein"])
        assertNull(back["nichts"])
        assertArrayEquals(byteArrayOf(1, 2, 3), back["daten"] as ByteArray)
        assertEquals(PlistUid(7), back["uid"])
        assertEquals(listOf(1L, "zwei", listOf(3.0)), back["liste"])
        assertEquals("x".repeat(40), back["lang"])
    }

    @Test
    fun xmlMitVerweisenUndEntitaeten() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <dict>
                <key>name</key><string>Tinte &amp; Wasser &#228;</string>
                <key>brushes</key><array><string>A</string><string>B</string></array>
                <key>ref</key><dict><key>CF${'$'}UID</key><integer>3</integer></dict>
                <key>wert</key><real>0.5</real>
                <key>an</key><true/>
                <key>leer</key><string/>
                <key>daten</key><data>AQID</data>
            </dict>
            </plist>
        """.trimIndent()
        val p = Plist.parse(xml.toByteArray()) as Map<*, *>
        assertEquals("Tinte & Wasser ä", p["name"])
        assertEquals(listOf("A", "B"), p["brushes"])
        assertEquals(PlistUid(3), p["ref"])
        assertEquals(0.5, p["wert"])
        assertEquals(true, p["an"])
        assertEquals("", p["leer"])
        assertArrayEquals(byteArrayOf(1, 2, 3), p["daten"] as ByteArray)
    }

    @Test
    fun keyedArchiveLoestVerweiseAuf() {
        val a = TestArchive()
        val name = a.string("Skizze")
        val list = a.array(listOf(a.string("x"), a.string("y")))
        val data = a.obj("NSMutableData", mapOf("NS.data" to byteArrayOf(9)))
        val nsString = a.obj("NSString", mapOf("NS.string" to "verpackt"))
        val root = a.obj("SilicaDocument", mapOf("name" to name, "items" to list, "blob" to data, "nested" to nsString, "nothing" to PlistUid(0), "n" to 4L))
        val k = KeyedArchive(Plist.parse(Plist.writeBinary(a.build(root))))
        val doc = k.root()!!
        assertEquals("SilicaDocument", k.className(doc))
        assertEquals("Skizze", k.string(doc["name"]))
        assertEquals(listOf("x", "y"), k.list(doc["items"]))
        assertArrayEquals(byteArrayOf(9), k.data(doc["blob"]))
        assertEquals("verpackt", k.string(doc["nested"]))
        assertNull(k.resolve(doc["nothing"]))
        assertEquals(4.0, k.number(doc["n"]))
    }

    @Test
    fun beschaedigteDateienWerfen() {
        val good = Plist.writeBinary(mapOf("a" to listOf(1L, 2L)))
        assertThrows<PlistException> { Plist.parse(good.copyOf(good.size - 10)) }
        assertThrows<PlistException> { Plist.parse("<plist><dict><key>a</key>".toByteArray()) }
        // Verweis außerhalb der Objekttabelle.
        val broken = good.copyOf().also { it[it.size - 32 + 7] = 1 }
        assertThrows<PlistException> { Plist.parse(broken) }
    }
}
