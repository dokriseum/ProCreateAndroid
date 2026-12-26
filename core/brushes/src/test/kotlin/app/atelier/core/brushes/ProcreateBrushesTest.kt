package app.atelier.core.brushes

import app.atelier.core.io.formats.Plist
import app.atelier.core.io.formats.PlistUid
import app.atelier.engine.BrushImage
import app.atelier.engine.GrainMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Interop-Import `.brush` / `.brushset` (Spec 09 §2). */
class ProcreateBrushesTest {

    /** Brush.archive als NSKeyedArchiver mit den Werten [fields]. */
    internal fun archive(fields: Map<String, Any?>): ByteArray {
        val objects = mutableListOf<Any?>("\$null")
        val cls = mapOf("\$classname" to "SilicaBrush", "\$classes" to listOf("SilicaBrush", "NSObject"))
        objects.add(cls)
        val values = fields.mapValues { (_, v) ->
            if (v is String) { objects.add(v); PlistUid(objects.size - 1) } else v
        }
        objects.add(values + ("\$class" to PlistUid(1)))
        val root = PlistUid(objects.size - 1)
        return Plist.writeBinary(mapOf("\$top" to mapOf("root" to root), "\$objects" to objects, "\$archiver" to "NSKeyedArchiver"))
    }

    internal fun zip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
        return out.toByteArray()
    }

    private val shape = BrushImage(8, 8, ByteArray(64) { if (it % 9 == 0) 255.toByte() else 0 })

    @Test
    fun einzelnerPinselMitFormUndWerten() {
        val bytes = zip(mapOf(
            "Brush.archive" to archive(mapOf(
                "name" to "Kohle", "plotSpacing" to 0.25, "plotJitter" to 0.4, "plotSmoothing" to 0.3,
                "shapeRotation" to 1.0, "shapeScatter" to 0.2, "shapeCount" to 3L, "shapeRandomise" to true,
                "textureMovement" to 0.7, "textureScale" to 0.5, "paintSize" to 0.35, "paintOpacity" to 0.8,
                "minSize" to 0.1, "maxSize" to 0.6, "dynamicsPressureSize" to 0.5, "taperStartLength" to 0.2,
                "unbekannt" to "egal",
            )),
            "Shape.png" to GrayPng.encode(shape),
        ))
        val contents = BrushArchive.read(bytes)
        assertNull(contents.setName)
        val entry = contents.brushes.single()
        val b = entry.brush
        assertEquals("Kohle", b.name)
        assertEquals(0.25f, b.style.spacing, 1e-5f)
        assertEquals(0.4f, b.style.jitterLateral, 1e-5f)
        assertEquals(0.3f, b.style.streamLine, 1e-5f)
        assertEquals(1f, b.style.rotation)
        assertEquals(3, b.style.count)
        assertTrue(b.style.randomized)
        assertEquals(GrainMode.Moving, b.style.grainMode)
        assertEquals(1f, b.style.grainScale, 1e-5f)
        assertEquals(0.35f, b.size, 1e-5f)
        assertEquals(0.8f, b.opacity, 1e-5f)
        assertEquals(0.1f, b.limits.minSize, 1e-5f)
        assertEquals(0.6f, b.limits.maxSize, 1e-5f)
        assertEquals(0.5f, b.style.dynamics.size.pressure, 1e-5f)
        assertEquals(0.2f, b.style.pressureTaper.start, 1e-5f)
        assertEquals(0.2f, b.style.touchTaper.start, 1e-5f)
        assertEquals(shape.gray.toList(), entry.images.getValue(BrushArchive.Slot.Shape).gray.toList())
        assertNull(entry.images[BrushArchive.Slot.Grain])
        // Eigene Bilder werden beim Binden gespeichert, sonst bleibt der Pinsel rund.
        val stored = mutableListOf<Boolean>()
        val resolved = BrushArchive.resolve(entry, builtIn = { null }) { _, isShape -> stored += isShape; "custom:1" }
        assertEquals("custom:1", resolved.shape)
        assertNull(resolved.grain)
        assertEquals(listOf(true), stored)
    }

    @Test
    fun setMitReihenfolgeAusBrushsetPlist() {
        val plist = """
            <?xml version="1.0" encoding="UTF-8"?>
            <plist version="1.0"><dict>
              <key>name</key><string>Aquarell &amp; Tinte</string>
              <key>brushes</key><array><string>B-2</string><string>A-1</string></array>
            </dict></plist>
        """.trimIndent().toByteArray()
        val bytes = zip(mapOf(
            "brushset.plist" to plist,
            "A-1/Brush.archive" to archive(mapOf("name" to "Erster")),
            "A-1/Grain.png" to GrayPng.encode(shape),
            "B-2/Brush.archive" to archive(mapOf("name" to "Zweiter")),
            "C-3/Brush.archive" to archive(mapOf("name" to "Dritter")),
        ))
        val contents = BrushArchive.read(bytes)
        assertEquals("Aquarell & Tinte", contents.setName)
        assertEquals(listOf("Zweiter", "Erster", "Dritter"), contents.brushes.map { it.brush.name })
        assertTrue(contents.brushes[1].images.containsKey(BrushArchive.Slot.Grain))
    }

    @Test
    fun ohneLesbarenPinselFehler() {
        assertThrows<IOException> { BrushArchive.read(zip(mapOf("Brush.archive" to "kaputt".toByteArray()))) }
        assertThrows<IOException> { ProcreateBrushes.read(zip(mapOf("readme.txt" to ByteArray(3)))) }
    }
}
