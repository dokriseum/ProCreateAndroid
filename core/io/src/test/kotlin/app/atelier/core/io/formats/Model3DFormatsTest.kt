package app.atelier.core.io.formats

import app.atelier.core.document.Mesh3D
import app.atelier.core.document.MeshPart
import app.atelier.core.document.UvRect
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Base64
import kotlin.math.abs

class Model3DFormatsTest {

    private val quadObj = """
        # Quadrat mit zwei Materialien
        mtllib quad.mtl
        v -1 -1 0
        v 1 -1 0
        v 1 1 0
        v -1 1 0
        vt 0 0
        vt 1 0
        vt 1 1
        vt 0 1
        vn 0 0 1
        usemtl Holz
        f 1/1/1 2/2/1 3/3/1
        usemtl Metall
        f -4/-4/-1 -2/-2/-1 -1/-1/-1
    """.trimIndent()

    private val quadMtl = """
        newmtl Holz
        Kd 0.5 0.25 0
        map_Kd textures\holz.png
        Pr 0.8
        newmtl Metall
        Kd 1 1 1
        Pm 1
        Ns 98
    """.trimIndent()

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())

    private fun files(name: String): ByteArray? = when (name) {
        "quad.mtl" -> quadMtl.toByteArray()
        "holz.png" -> png
        else -> null
    }

    @Test
    fun `OBJ mit MTL ergibt Teile je Material und dreht v nach oben links`() {
        val model = ObjParser.parse(quadObj, ::files)
        assertEquals(2, model.parts.size)
        assertEquals(2, model.triangleCount)
        val holz = model.parts.first { it.name == "Holz" }
        val material = model.materials[holz.material]
        assertEquals(0xFF804000.toInt(), material.baseColor)
        assertArrayEquals(png, material.texture, "Textur über den Dateinamen gefunden")
        assertEquals(0.8f, material.roughness)
        val metall = model.materials[model.parts.first { it.name == "Metall" }.material]
        assertEquals(1f, metall.metallic)
        assertEquals(0.141f, metall.roughness, 0.001f, "Rauheit aus Ns")
        // vt 0 0 (unten links in OBJ) wird v = 1 (unten in der Leinwand).
        assertEquals(1f, holz.uvs!![1])
        assertNotNull(holz.normals)
    }

    @Test
    fun `OBJ ohne Normalen und UVs wird berechnet und abgewickelt`() {
        val model = ObjParser.parse("v 0 0 0\nv 1 0 0\nv 0 1 0\nv 1 1 0\nf 1 2 3\nf 2 4 3\n")
        val part = model.parts.single()
        assertNull(part.uvs)
        assertNull(part.normals)
        val packed = ModelPacker.pack(model)
        val v = packed.mesh.vertices
        assertEquals(6, packed.mesh.vertexCount, "je Dreieck eigene Ecken")
        for (i in 0 until packed.mesh.vertexCount) {
            assertEquals(1f, v[i * Mesh3D.STRIDE + 5], 1e-4f, "Normale zeigt nach +z")
            assertTrue(v[i * Mesh3D.STRIDE + 6] in 0f..1f && v[i * Mesh3D.STRIDE + 7] in 0f..1f)
        }
    }

    @Test
    fun `Packer legt Materialien nebeneinander und bildet UVs in ihr Feld ab`() {
        val packed = ModelPacker.pack(ObjParser.parse(quadObj, ::files))
        assertEquals(2, packed.cells.size)
        assertEquals(UvRect(0f, 0f, 0.5f, 1f), packed.cells[0].rect)
        assertEquals(UvRect(0.5f, 0f, 0.5f, 1f), packed.cells[1].rect)
        val mesh = packed.mesh
        assertEquals(2, mesh.parts.size)
        assertEquals(1f, mesh.parts[1].metallic)
        for (part in mesh.parts) {
            for (t in part.firstIndex until part.firstIndex + part.indexCount) {
                val u = mesh.vertices[mesh.indices[t] * Mesh3D.STRIDE + 6]
                assertTrue(u >= part.cell.x && u <= part.cell.x + part.cell.width, "u $u liegt im Feld von ${part.name}")
            }
        }
    }

    @Test
    fun `gekachelte UVs werden je Dreieck in die Kachel verschoben`() {
        val model = ImportedModel(
            listOf(
                ImportedPart(
                    "Kachel", 0,
                    floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                    null,
                    floatArrayOf(2.1f, 3.2f, 2.9f, 3.2f, 2.1f, 3.9f),
                    intArrayOf(0, 1, 2),
                ),
            ),
            listOf(ImportedMaterial("Kachel")),
        )
        val v = ModelPacker.pack(model).mesh.vertices
        // Feld mit 1 % Rand: u = 0,01 + 0,1·0,98.
        assertEquals(0.01f + 0.1f * 0.98f, v[6], 1e-4f)
        assertEquals(0.01f + 0.2f * 0.98f, v[7], 1e-4f)
    }

    @Test
    fun `GLB schreiben und wieder lesen`() {
        val packed = ModelPacker.pack(ObjParser.parse(quadObj, ::files))
        val glb = GlbWriter.write(packed.mesh, png)
        assertTrue(GltfParser.isGlb(glb))
        assertEquals(0, glb.size % 4)
        val read = GltfParser.parseGlb(glb)
        assertEquals(2, read.parts.size)
        assertEquals(2, read.triangleCount)
        assertArrayEquals(png, read.materials[read.parts[0].material].texture)
        assertEquals(1f, read.materials[read.parts[1].material].metallic)
        val before = packed.mesh.vertices
        val uvs = read.parts[0].uvs!!
        assertEquals(before[packed.mesh.indices[0] * Mesh3D.STRIDE + 6], uvs[read.parts[0].indices[0] * 2], 1e-6f)
    }

    @Test
    fun `glTF mit Daten-URI und Knotentransformation`() {
        val bytes = java.nio.ByteBuffer.allocate(36 + 6).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            for (f in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) putFloat(f)
            putShort(0); putShort(1); putShort(2)
        }.array()
        val uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bytes)
        val gltf = """
            {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
             "nodes":[{"children":[1],"translation":[10,0,0]},{"mesh":0,"scale":[2,2,2]}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],
             "materials":[{"name":"Rot","pbrMetallicRoughness":{"baseColorFactor":[1,0,0,1],"metallicFactor":0,"roughnessFactor":0.3}}],
             "buffers":[{"byteLength":42,"uri":"$uri"}],
             "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                          {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}]}
        """.trimIndent()
        val model = GltfParser.parseGltf(gltf)
        val part = model.parts.single()
        assertArrayEquals(intArrayOf(0, 1, 2), part.indices)
        assertEquals(12f, part.positions[3], "Kind skaliert, Eltern verschiebt")
        assertEquals(2f, part.positions[7])
        val material = model.materials[part.material]
        assertEquals("Rot", material.name)
        assertEquals(0xFFFF0000.toInt(), material.baseColor)
        assertEquals(0.3f, material.roughness, 1e-6f)
    }

    @Test
    fun `fehlerhafte Dateien werfen ModelImportException`() {
        assertThrows<ModelImportException> { ObjParser.parse("v 0 0 0\n") }
        assertThrows<ModelImportException> { ObjParser.parse("v 0 0 0\nf 1 2 3\n") }
        assertThrows<ModelImportException> { GltfParser.parseGlb(ByteArray(20)) }
        assertThrows<ModelImportException> { GltfParser.parseGltf("{nicht json") }
        assertThrows<ModelImportException> { ModelBinary.read(ByteArray(10)) }
    }

    @Test
    fun `model bin bleibt beim Speichern gleich`() {
        val mesh = ModelPacker.pack(ObjParser.parse(quadObj, ::files)).mesh
        assertEquals(mesh, ModelBinary.read(ModelBinary.write(mesh)))
        val custom = Mesh3D(
            FloatArray(24) { it.toFloat() }, intArrayOf(0, 1, 2),
            listOf(MeshPart("Ä", 0, 3, 0.2f, 0.7f, UvRect(0.1f, 0.2f, 0.3f, 0.4f))),
        )
        assertEquals(custom, ModelBinary.read(ModelBinary.write(custom)))
    }

    @Test
    fun `OBJ schreiben und wieder lesen`() {
        val mesh = ModelPacker.pack(ObjParser.parse(quadObj, ::files)).mesh
        val (obj, mtl) = ObjWriter.write(mesh, "modell.mtl", "textur.png")
        val read = ObjParser.parse(obj) { name -> if (name == "modell.mtl") mtl.toByteArray() else if (name == "textur.png") png else null }
        assertEquals(2, read.parts.size)
        assertEquals(1f, read.materials[read.parts[1].material].metallic)
        val v = mesh.vertices
        val uv = read.parts[0].uvs!!
        assertTrue(abs(uv[1] - v[mesh.indices[0] * Mesh3D.STRIDE + 7]) < 1e-5f, "v zurückgedreht")
    }
}
