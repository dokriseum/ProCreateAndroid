package app.atelier.model3d

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.io.formats.GltfParser
import app.atelier.core.io.formats.ModelPacker
import app.atelier.engine.CanvasImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 3D-Import und -Export (Spec 08 §8): OBJ mit MTL im ZIP lesen, Textur backen, GLB zurücklesen. */
@RunWith(AndroidJUnit4::class)
class Model3DImportTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val obj = """
        mtllib quad.mtl
        v 0 0 0
        v 1 0 0
        v 1 1 0
        v 0 1 0
        vt 0 0
        vt 1 0
        vt 1 1
        vt 0 1
        usemtl Rot
        f 1/1 2/2 3/3
        usemtl Blau
        f 1/1 3/3 4/4
    """.trimIndent()

    private val mtl = "newmtl Rot\nKd 1 0 0\nnewmtl Blau\nKd 0 0 1\n"

    @Test
    fun objImZipWirdGelesenGepacktUndGebacken() {
        val zip = File(context.cacheDir, "quad.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("modell/quad.obj")); out.write(obj.toByteArray()); out.closeEntry()
            out.putNextEntry(ZipEntry("modell/quad.mtl")); out.write(mtl.toByteArray()); out.closeEntry()
        }
        val uri = Uri.fromFile(zip)
        assertTrue(Model3DImport.isModel(context.contentResolver, uri))
        val packed = ModelPacker.pack(Model3DImport.read(context.contentResolver, uri))
        assertEquals(listOf("Rot", "Blau"), packed.mesh.parts.map { it.name })
        val side = Model3DImport.sideFor(packed)
        assertTrue(side in 256..Model3DImport.MAX_SIDE)
        val pixels = Model3DImport.bake(packed, side)
        assertEquals(side * side * 4, pixels.size)
        // Mitte jeder Zelle trägt die Grundfarbe ihres Materials.
        packed.mesh.parts.forEachIndexed { i, part ->
            val x = ((part.cell.x + part.cell.width / 2) * side).toInt()
            val y = ((part.cell.y + part.cell.height / 2) * side).toInt()
            val o = (y * side + x) * 4
            val r = pixels[o].toInt() and 0xFF
            val b = pixels[o + 2].toInt() and 0xFF
            if (i == 0) assertTrue("rot: $r/$b", r > 200 && b < 50) else assertTrue("blau: $r/$b", b > 200 && r < 50)
        }
        // Export als GLB und zurück: gleiche Teile und Dreiecke.
        val glb = Model3DExport.glb(packed.mesh, CanvasImage(side, side, pixels), "quad")
        val back = GltfParser.parseGlb(glb)
        assertEquals(2, back.parts.size)
        assertEquals(packed.mesh.indices.size, back.parts.sumOf { it.indices.size })
    }

    @Test
    fun bilderSindKeineModelle() {
        val png = File(context.cacheDir, "bild.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())) }
        assertTrue(!Model3DImport.isModel(context.contentResolver, Uri.fromFile(png)))
    }
}
