package app.atelier.core.io.formats

import app.atelier.core.document.Mesh3D
import app.atelier.core.document.MeshPart
import app.atelier.core.document.UvRect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Ein 3D-Modell ließ sich nicht lesen. */
class ModelImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Beschädigte Modelle enden immer als [ModelImportException]. */
private inline fun <T> modelGuard(read: () -> T): T = try {
    ReadGuard.run("3D-Datei", read)
} catch (e: java.io.IOException) {
    throw ModelImportException(e.message ?: "3D-Datei beschädigt", e)
}

/** Material eines importierten Modells: Grundfarbe (ARGB), Textur als Bilddatei (PNG/JPEG) oder null. */
class ImportedMaterial(
    val name: String,
    val baseColor: Int = 0xFFFFFFFF.toInt(),
    val texture: ByteArray? = null,
    val metallic: Float = 0f,
    val roughness: Float = 0.5f,
)

/** Teil eines importierten Modells: Lage je Ecke (xyz), optional Normalen und UVs (0..1, oben links). */
class ImportedPart(
    val name: String,
    val material: Int,
    val positions: FloatArray,
    val normals: FloatArray?,
    val uvs: FloatArray?,
    val indices: IntArray,
)

class ImportedModel(val parts: List<ImportedPart>, val materials: List<ImportedMaterial>) {
    val triangleCount get() = parts.sumOf { it.indices.size / 3 }
}

/** Bereich eines Materials in der Leinwand, in den die App seine Textur oder Grundfarbe malt. */
class PackedCell(val rect: UvRect, val material: ImportedMaterial)

class PackedModel(val mesh: Mesh3D, val cells: List<PackedCell>)

/**
 * Legt die Materialien eines Modells nebeneinander in die Leinwand (Raster, ein Feld je Material) und bildet die
 * UVs dorthin ab. UVs außerhalb 0..1 (gekachelte Texturen) werden je Dreieck in die Kachel 0..1 verschoben und
 * begrenzt; Teile ohne UVs bekommen je Dreieck ein eigenes Feld. Fehlende Normalen werden aus den Flächen berechnet.
 */
object ModelPacker {
    /** Rand je Feld (Anteil), damit Pinsel nicht ins Nachbarmaterial laufen. */
    private const val PADDING = 0.01f

    fun pack(model: ImportedModel): PackedModel {
        if (model.parts.isEmpty() || model.triangleCount == 0) throw ModelImportException("Modell ohne Dreiecke")
        val groups = model.parts.groupBy { it.material }.entries.toList()
        val cols = ceil(sqrt(groups.size.toDouble())).toInt()
        val rows = ceil(groups.size / cols.toDouble()).toInt()
        val vertices = FloatList()
        val indices = IntList()
        val parts = ArrayList<MeshPart>()
        val cells = ArrayList<PackedCell>()
        for ((g, entry) in groups.withIndex()) {
            val material = model.materials.getOrNull(entry.key) ?: ImportedMaterial("Material ${g + 1}")
            val cell = UvRect((g % cols) / cols.toFloat(), (g / cols) / rows.toFloat(), 1f / cols, 1f / rows)
            val inner = UvRect(
                cell.x + cell.width * PADDING, cell.y + cell.height * PADDING,
                cell.width * (1 - 2 * PADDING), cell.height * (1 - 2 * PADDING),
            )
            val first = indices.size
            for (part in entry.value) appendPart(part, inner, vertices, indices)
            parts += MeshPart(
                name = material.name.ifBlank { entry.value.first().name },
                firstIndex = first,
                indexCount = indices.size - first,
                metallic = material.metallic.coerceIn(0f, 1f),
                roughness = material.roughness.coerceIn(0f, 1f),
                cell = cell,
            )
            cells += PackedCell(cell, material)
        }
        return PackedModel(Mesh3D(vertices.toArray(), indices.toArray(), parts), cells)
    }

    private fun appendPart(part: ImportedPart, cell: UvRect, out: FloatList, indices: IntList) {
        val count = part.positions.size / 3
        val normals = part.normals?.takeIf { it.size == count * 3 } ?: smoothNormals(part.positions, part.indices)
        val uvs = part.uvs?.takeIf { it.size == count * 2 }
        val triangles = part.indices.size / 3
        if (uvs == null) {
            // Je Dreieck ein Feld: zwei Dreiecke teilen sich ein Quadrat des Rasters.
            val side = max(1, ceil(sqrt(ceil(triangles / 2.0))).toInt())
            val step = 1f / side
            val pad = step * 0.08f
            for (t in 0 until triangles) {
                val q = t / 2
                val x0 = cell.x + cell.width * ((q % side) * step + pad)
                val y0 = cell.y + cell.height * ((q / side) * step + pad)
                val w = cell.width * (step - 2 * pad)
                val h = cell.height * (step - 2 * pad)
                val corners = if (t % 2 == 0) {
                    floatArrayOf(x0, y0, x0 + w * 0.92f, y0, x0, y0 + h * 0.92f)
                } else {
                    floatArrayOf(x0 + w, y0 + h, x0 + w * 0.08f, y0 + h, x0 + w, y0 + h * 0.08f)
                }
                for (k in 0 until 3) {
                    val i = part.indices[t * 3 + k]
                    indices.add(out.size / Mesh3D.STRIDE)
                    out.addVertex(part.positions, normals, i, corners[k * 2], corners[k * 2 + 1])
                }
            }
            return
        }
        // Gekachelte UVs: je Dreieck in die Kachel seines kleinsten Werts verschieben; Ecken mit gleicher
        // Verschiebung bleiben geteilt.
        val welded = HashMap<Long, Int>()
        for (t in 0 until triangles) {
            var minU = Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            for (k in 0 until 3) {
                val i = part.indices[t * 3 + k]
                minU = min(minU, uvs[i * 2])
                minV = min(minV, uvs[i * 2 + 1])
            }
            val shiftU = floor(minU + 1e-4f).toInt()
            val shiftV = floor(minV + 1e-4f).toInt()
            for (k in 0 until 3) {
                val i = part.indices[t * 3 + k]
                val key = (i.toLong() shl 32) or (((shiftU + 32768) and 0xFFFF).toLong() shl 16) or
                    ((shiftV + 32768) and 0xFFFF).toLong()
                val index = welded.getOrPut(key) {
                    val u = (uvs[i * 2] - shiftU).coerceIn(0f, 1f)
                    val v = (uvs[i * 2 + 1] - shiftV).coerceIn(0f, 1f)
                    out.addVertex(part.positions, normals, i, cell.x + u * cell.width, cell.y + v * cell.height)
                    out.size / Mesh3D.STRIDE - 1
                }
                indices.add(index)
            }
        }
    }

    /** Flächengewichtete Normalen je Ecke. */
    internal fun smoothNormals(p: FloatArray, indices: IntArray): FloatArray {
        val n = FloatArray(p.size)
        for (t in 0 until indices.size / 3) {
            val a = indices[t * 3] * 3
            val b = indices[t * 3 + 1] * 3
            val c = indices[t * 3 + 2] * 3
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            for (v in intArrayOf(a, b, c)) {
                n[v] += nx; n[v + 1] += ny; n[v + 2] += nz
            }
        }
        for (v in 0 until n.size / 3) {
            val l = sqrt(n[v * 3] * n[v * 3] + n[v * 3 + 1] * n[v * 3 + 1] + n[v * 3 + 2] * n[v * 3 + 2])
            if (l > 0f) {
                n[v * 3] /= l; n[v * 3 + 1] /= l; n[v * 3 + 2] /= l
            } else {
                n[v * 3 + 1] = 1f
            }
        }
        return n
    }

    private fun FloatList.addVertex(p: FloatArray, n: FloatArray, i: Int, u: Float, v: Float) {
        add(p[i * 3]); add(p[i * 3 + 1]); add(p[i * 3 + 2])
        add(n[i * 3]); add(n[i * 3 + 1]); add(n[i * 3 + 2])
        add(u); add(v)
    }
}

// ------------------------------------------------------------------------------------------------ OBJ und MTL

/**
 * Wavefront OBJ mit MTL: Lage, UV (v wird nach oben links umgerechnet), Normalen, Polygone als Fächer, Teile je
 * `usemtl`. [files] liefert MTL- und Texturdateien relativ zur OBJ-Datei (null, wenn sie fehlen).
 */
object ObjParser {
    fun parse(text: String, files: (String) -> ByteArray? = { null }): ImportedModel = modelGuard { parseAll(text, files) }

    private fun parseAll(text: String, files: (String) -> ByteArray?): ImportedModel {
        val positions = FloatList()
        val uvs = FloatList()
        val normals = FloatList()
        val materials = ArrayList<ImportedMaterial>()
        val materialIndex = HashMap<String, Int>()
        val builders = LinkedHashMap<String, ObjBuilder>()
        var current = builders.getOrPut("") { ObjBuilder("") }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(WHITESPACE)
            when (parts[0]) {
                "v" -> repeat(3) { positions.add(parts.getOrNull(it + 1)?.toFloatOrNull() ?: 0f) }
                "vt" -> {
                    uvs.add(parts.getOrNull(1)?.toFloatOrNull() ?: 0f)
                    uvs.add(1f - (parts.getOrNull(2)?.toFloatOrNull() ?: 0f))
                }
                "vn" -> repeat(3) { normals.add(parts.getOrNull(it + 1)?.toFloatOrNull() ?: 0f) }
                "mtllib" -> {
                    val name = line.substringAfter(' ').trim()
                    files(name)?.let { bytes ->
                        for (m in parseMtl(bytes.decodeToString(), files)) {
                            materialIndex[m.name] = materials.size
                            materials += m
                        }
                    }
                }
                "usemtl" -> {
                    val name = line.substringAfter(' ').trim()
                    current = builders.getOrPut(name) { ObjBuilder(name) }
                }
                "f" -> {
                    val corners = parts.drop(1).map { corner ->
                        val ids = corner.split('/')
                        Triple(
                            resolve(ids[0], positions.size / 3),
                            ids.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { resolve(it, uvs.size / 2) } ?: -1,
                            ids.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let { resolve(it, normals.size / 3) } ?: -1,
                        )
                    }
                    if (corners.size < 3) continue
                    for (k in 1 until corners.size - 1) {
                        for (c in arrayOf(corners[0], corners[k], corners[k + 1])) current.corner(c, positions, uvs, normals)
                    }
                }
            }
        }
        val result = builders.values.filter { it.indices.size > 0 }.map { b ->
            val material = materialIndex[b.name] ?: run {
                materialIndex[b.name] = materials.size
                materials += ImportedMaterial(b.name.ifEmpty { "Material" })
                materials.size - 1
            }
            ImportedPart(
                b.name, material, b.positions.toArray(),
                b.normals.toArray().takeIf { b.allNormals }, b.uvs.toArray().takeIf { b.allUvs }, b.indices.toArray(),
            )
        }
        if (result.isEmpty()) throw ModelImportException("OBJ ohne Flächen")
        return ImportedModel(result, materials)
    }

    fun parseMtl(text: String, files: (String) -> ByteArray?): List<ImportedMaterial> {
        val out = ArrayList<ImportedMaterial>()
        var name: String? = null
        var color = 0xFFFFFFFF.toInt()
        var texture: ByteArray? = null
        var metallic = 0f
        var roughness: Float? = null
        var shininess: Float? = null
        fun flush() {
            val n = name ?: return
            val r = roughness ?: shininess?.let { sqrt(2f / (it + 2f)) } ?: 0.5f
            out += ImportedMaterial(n, color, texture, metallic, r)
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(WHITESPACE)
            when (parts[0]) {
                "newmtl" -> {
                    flush()
                    name = line.substringAfter(' ').trim()
                    color = 0xFFFFFFFF.toInt(); texture = null; metallic = 0f; roughness = null; shininess = null
                }
                "Kd" -> color = argb(
                    parts.getOrNull(1)?.toFloatOrNull() ?: 1f,
                    parts.getOrNull(2)?.toFloatOrNull() ?: 1f,
                    parts.getOrNull(3)?.toFloatOrNull() ?: 1f,
                )
                "map_Kd" -> texture = textureFile(parts.last(), files)
                "Pm" -> metallic = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
                "Pr" -> roughness = parts.getOrNull(1)?.toFloatOrNull()
                "Ns" -> shininess = parts.getOrNull(1)?.toFloatOrNull()
            }
        }
        flush()
        return out
    }

    private fun textureFile(path: String, files: (String) -> ByteArray?): ByteArray? {
        val clean = path.replace('\\', '/')
        return files(clean) ?: files(clean.substringAfterLast('/'))
    }

    private fun resolve(token: String, count: Int): Int {
        val i = token.toIntOrNull() ?: throw ModelImportException("Ungültiger Index: $token")
        val index = if (i < 0) count + i else i - 1
        if (index !in 0 until count) throw ModelImportException("Index außerhalb: $token")
        return index
    }

    private val WHITESPACE = Regex("\\s+")

    private class ObjBuilder(val name: String) {
        val positions = FloatList()
        val uvs = FloatList()
        val normals = FloatList()
        val indices = IntList()
        val corners = HashMap<Long, Int>()
        var allUvs = true
        var allNormals = true

        fun corner(c: Triple<Int, Int, Int>, p: FloatList, t: FloatList, n: FloatList) {
            val key = (c.first.toLong() shl 42) or ((c.second + 1).toLong() shl 21) or (c.third + 1).toLong()
            val index = corners.getOrPut(key) {
                positions.add(p[c.first * 3]); positions.add(p[c.first * 3 + 1]); positions.add(p[c.first * 3 + 2])
                if (c.second >= 0) {
                    uvs.add(t[c.second * 2]); uvs.add(t[c.second * 2 + 1])
                } else {
                    allUvs = false; uvs.add(0f); uvs.add(0f)
                }
                if (c.third >= 0) {
                    normals.add(n[c.third * 3]); normals.add(n[c.third * 3 + 1]); normals.add(n[c.third * 3 + 2])
                } else {
                    allNormals = false; normals.add(0f); normals.add(1f); normals.add(0f)
                }
                positions.size / 3 - 1
            }
            indices.add(index)
        }
    }
}

/** OBJ und MTL eines Netzes; alle Teile verweisen auf dieselbe Textur [textureName] (die Leinwand). */
object ObjWriter {
    fun write(mesh: Mesh3D, mtlName: String, textureName: String): Pair<String, String> {
        val v = mesh.vertices
        val obj = StringBuilder("# Atelier\nmtllib ").append(mtlName).append('\n')
        for (i in 0 until mesh.vertexCount) {
            val o = i * Mesh3D.STRIDE
            obj.append("v ").append(fmt(v[o])).append(' ').append(fmt(v[o + 1])).append(' ').append(fmt(v[o + 2])).append('\n')
        }
        for (i in 0 until mesh.vertexCount) {
            val o = i * Mesh3D.STRIDE
            obj.append("vt ").append(fmt(v[o + 6])).append(' ').append(fmt(1f - v[o + 7])).append('\n')
        }
        for (i in 0 until mesh.vertexCount) {
            val o = i * Mesh3D.STRIDE
            obj.append("vn ").append(fmt(v[o + 3])).append(' ').append(fmt(v[o + 4])).append(' ').append(fmt(v[o + 5])).append('\n')
        }
        val mtl = StringBuilder("# Atelier\n")
        for ((p, part) in mesh.parts.withIndex()) {
            val name = materialName(part, p)
            obj.append("o ").append(name).append("\nusemtl ").append(name).append('\n')
            for (t in part.firstIndex until part.firstIndex + part.indexCount step 3) {
                obj.append('f')
                for (k in 0 until 3) {
                    val i = mesh.indices[t + k] + 1
                    obj.append(' ').append(i).append('/').append(i).append('/').append(i)
                }
                obj.append('\n')
            }
            mtl.append("newmtl ").append(name).append("\nKd 1 1 1\nKa 0 0 0\nKs 0.04 0.04 0.04\nPm ")
                .append(fmt(part.metallic)).append("\nPr ").append(fmt(part.roughness))
                .append("\nmap_Kd ").append(textureName).append("\n\n")
        }
        return obj.toString() to mtl.toString()
    }

    private fun materialName(part: MeshPart, index: Int) =
        part.name.replace(Regex("\\s+"), "_").ifBlank { "Material_${index + 1}" }

    private fun fmt(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else "%.6f".format(java.util.Locale.ROOT, f).trimEnd('0')
}

// ------------------------------------------------------------------------------------------------ glTF und GLB

/**
 * glTF 2.0 (JSON mit eingebetteten Daten oder Nachbardateien) und GLB: Netze aller Knoten der Szene samt
 * Transformation, Materialien mit Grundfarbe, Textur, Metallisch und Rauheit. Dreiecke, Streifen und Fächer.
 */
object GltfParser {
    private const val GLB_MAGIC = 0x46546C67

    /** Knoten samt Wiederholungen; schützt vor Szenen, die auf sich selbst verweisen. */
    private const val MAX_NODES = 100_000
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942

    fun isGlb(bytes: ByteArray) = bytes.size >= 12 &&
        ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int == GLB_MAGIC

    fun parseGlb(bytes: ByteArray, files: (String) -> ByteArray? = { null }): ImportedModel = modelGuard { readGlb(bytes, files) }

    private fun readGlb(bytes: ByteArray, files: (String) -> ByteArray?): ImportedModel {
        if (!isGlb(bytes)) throw ModelImportException("Keine GLB-Datei")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getInt(4) != 2) throw ModelImportException("Nur glTF 2.0")
        var pos = 12
        var json: String? = null
        var bin: ByteArray? = null
        while (pos + 8 <= bytes.size) {
            val length = buf.getInt(pos)
            val type = buf.getInt(pos + 4)
            if (length < 0 || length > bytes.size - pos - 8) throw ModelImportException("GLB beschädigt")
            when (type) {
                CHUNK_JSON -> json = String(bytes, pos + 8, length, Charsets.UTF_8)
                CHUNK_BIN -> bin = bytes.copyOfRange(pos + 8, pos + 8 + length)
            }
            pos += 8 + length
        }
        return parseJson(json ?: throw ModelImportException("GLB ohne JSON"), bin, files)
    }

    fun parseGltf(text: String, files: (String) -> ByteArray? = { null }) = modelGuard { parseJson(text, null, files) }

    private fun parseJson(text: String, glbBin: ByteArray?, files: (String) -> ByteArray?): ImportedModel {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse {
            throw ModelImportException("glTF-JSON ungültig")
        }
        val buffers = root.array("buffers").mapIndexed { i, b ->
            val uri = b.jsonObject.string("uri")
            when {
                uri == null && i == 0 && glbBin != null -> glbBin
                uri != null -> loadUri(uri, files)
                else -> throw ModelImportException("Puffer $i fehlt")
            }
        }
        val reader = Accessors(root, buffers)
        val materials = root.array("materials").mapIndexed { i, m -> material(m.jsonObject, i, root, reader, files) }
            .toMutableList()
        val meshes = root.array("meshes")
        val nodes = root.array("nodes")
        val parts = ArrayList<ImportedPart>()
        var defaultMaterial = -1

        var visited = 0
        fun visit(nodeIndex: Int, parent: FloatArray, depth: Int) {
            if (depth > 64) return
            if (++visited > MAX_NODES) throw ModelImportException("Zu viele Knoten")
            val node = nodes.getOrNull(nodeIndex)?.jsonObject ?: return
            val world = multiply(parent, localMatrix(node))
            node.int("mesh")?.let { meshIndex ->
                val mesh = meshes.getOrNull(meshIndex)?.jsonObject ?: return@let
                val name = mesh.string("name") ?: "Netz ${meshIndex + 1}"
                for (prim in mesh.array("primitives")) {
                    val p = prim.jsonObject
                    val mode = p.int("mode") ?: 4
                    if (mode !in 4..6) continue
                    val attributes = p.obj("attributes") ?: continue
                    val positionAccessor = attributes.int("POSITION") ?: continue
                    val positions = reader.floats(positionAccessor)
                    val count = positions.size / 3
                    val normals = attributes.int("NORMAL")?.let(reader::floats)?.takeIf { it.size == count * 3 }
                    val uvs = attributes.int("TEXCOORD_0")?.let(reader::floats)?.takeIf { it.size == count * 2 }
                    val raw = p.int("indices")?.let(reader::ints) ?: IntArray(count) { it }
                    val indices = triangles(raw, mode)
                    if (indices.isEmpty() || indices.any { it !in 0 until count }) continue
                    transformPositions(positions, world)
                    normals?.let { transformNormals(it, world) }
                    val material = p.int("material")?.takeIf { it in materials.indices } ?: run {
                        if (defaultMaterial < 0) {
                            defaultMaterial = materials.size
                            materials += ImportedMaterial("Material")
                        }
                        defaultMaterial
                    }
                    parts += ImportedPart(name, material, positions, normals, uvs, indices)
                }
            }
            node.array("children").forEach { child -> child.jsonPrimitive.intOrNull?.let { visit(it, world, depth + 1) } }
        }

        val scenes = root.array("scenes")
        val sceneIndex = root.int("scene") ?: 0
        val roots = scenes.getOrNull(sceneIndex)?.jsonObject?.array("nodes")?.mapNotNull { it.jsonPrimitive.intOrNull }
            ?: run {
                // Ohne Szene: alle Knoten, die kein Kind eines anderen sind.
                val children = nodes.flatMap { n -> n.jsonObject.array("children").mapNotNull { it.jsonPrimitive.intOrNull } }.toSet()
                nodes.indices.filter { it !in children }
            }
        for (r in roots) visit(r, IDENTITY, 0)
        if (parts.isEmpty()) throw ModelImportException("glTF ohne Dreiecke")
        return ImportedModel(parts, materials)
    }

    private fun material(
        m: JsonObject, index: Int, root: JsonObject, reader: Accessors, files: (String) -> ByteArray?,
    ): ImportedMaterial {
        val pbr = m.obj("pbrMetallicRoughness")
        val factor = pbr?.array("baseColorFactor")?.mapNotNull { it.jsonPrimitive.doubleOrNull?.toFloat() }
            ?.takeIf { it.size == 4 } ?: listOf(1f, 1f, 1f, 1f)
        // Faktoren sind linear, die Leinwand zeigt sRGB.
        val color = argb(toSrgb(factor[0]), toSrgb(factor[1]), toSrgb(factor[2]), factor[3])
        val texture = pbr?.obj("baseColorTexture")?.int("index")?.let { t ->
            val source = root.array("textures").getOrNull(t)?.jsonObject?.int("source") ?: return@let null
            val image = root.array("images").getOrNull(source)?.jsonObject ?: return@let null
            runCatching {
                image.string("uri")?.let { loadUri(it, files) } ?: image.int("bufferView")?.let(reader::view)
            }.getOrNull()
        }
        return ImportedMaterial(
            name = m.string("name") ?: "Material ${index + 1}",
            baseColor = color,
            texture = texture,
            metallic = pbr?.float("metallicFactor") ?: 1f,
            roughness = pbr?.float("roughnessFactor") ?: 1f,
        )
    }

    private fun toSrgb(linear: Float) = linear.coerceIn(0f, 1f).toDouble().pow(1 / 2.2).toFloat()

    private fun loadUri(uri: String, files: (String) -> ByteArray?): ByteArray {
        if (uri.startsWith("data:")) {
            val comma = uri.indexOf(',')
            if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) throw ModelImportException("Daten-URI ohne base64")
            return Base64.getDecoder().decode(uri.substring(comma + 1))
        }
        val path = java.net.URLDecoder.decode(uri, "UTF-8")
        return files(path) ?: files(path.substringAfterLast('/')) ?: throw ModelImportException("Datei fehlt: $path")
    }

    private fun triangles(raw: IntArray, mode: Int): IntArray = when (mode) {
        4 -> raw.copyOf(raw.size / 3 * 3)
        5 -> IntList().also { out ->
            for (i in 0 until raw.size - 2) {
                if (i % 2 == 0) { out.add(raw[i]); out.add(raw[i + 1]); out.add(raw[i + 2]) }
                else { out.add(raw[i + 1]); out.add(raw[i]); out.add(raw[i + 2]) }
            }
        }.toArray()
        else -> IntList().also { out ->
            for (i in 1 until raw.size - 1) { out.add(raw[0]); out.add(raw[i]); out.add(raw[i + 1]) }
        }.toArray()
    }

    private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    private fun localMatrix(node: JsonObject): FloatArray {
        node.array("matrix").mapNotNull { it.jsonPrimitive.doubleOrNull?.toFloat() }.takeIf { it.size == 16 }?.let {
            return it.toFloatArray()
        }
        val t = node.array("translation").mapNotNull { it.jsonPrimitive.doubleOrNull?.toFloat() }.takeIf { it.size == 3 }
            ?: listOf(0f, 0f, 0f)
        val r = node.array("rotation").mapNotNull { it.jsonPrimitive.doubleOrNull?.toFloat() }.takeIf { it.size == 4 }
            ?: listOf(0f, 0f, 0f, 1f)
        val s = node.array("scale").mapNotNull { it.jsonPrimitive.doubleOrNull?.toFloat() }.takeIf { it.size == 3 }
            ?: listOf(1f, 1f, 1f)
        val (x, y, z, w) = r
        // Spaltenweise: R·S, dann Verschiebung.
        return floatArrayOf(
            (1 - 2 * (y * y + z * z)) * s[0], (2 * (x * y + z * w)) * s[0], (2 * (x * z - y * w)) * s[0], 0f,
            (2 * (x * y - z * w)) * s[1], (1 - 2 * (x * x + z * z)) * s[1], (2 * (y * z + x * w)) * s[1], 0f,
            (2 * (x * z + y * w)) * s[2], (2 * (y * z - x * w)) * s[2], (1 - 2 * (x * x + y * y)) * s[2], 0f,
            t[0], t[1], t[2], 1f,
        )
    }

    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) {
            var sum = 0f
            for (k in 0 until 4) sum += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = sum
        }
        return out
    }

    private fun transformPositions(p: FloatArray, m: FloatArray) {
        for (i in 0 until p.size / 3) {
            val x = p[i * 3]; val y = p[i * 3 + 1]; val z = p[i * 3 + 2]
            p[i * 3] = m[0] * x + m[4] * y + m[8] * z + m[12]
            p[i * 3 + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
            p[i * 3 + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
        }
    }

    /** Normalen mit der Kofaktormatrix (richtig auch bei ungleichmäßiger Skalierung). */
    private fun transformNormals(n: FloatArray, m: FloatArray) {
        val c = floatArrayOf(
            m[5] * m[10] - m[6] * m[9], m[6] * m[8] - m[4] * m[10], m[4] * m[9] - m[5] * m[8],
            m[2] * m[9] - m[1] * m[10], m[0] * m[10] - m[2] * m[8], m[1] * m[8] - m[0] * m[9],
            m[1] * m[6] - m[2] * m[5], m[2] * m[4] - m[0] * m[6], m[0] * m[5] - m[1] * m[4],
        )
        for (i in 0 until n.size / 3) {
            val x = n[i * 3]; val y = n[i * 3 + 1]; val z = n[i * 3 + 2]
            // c[j*3+k] = Kofaktor von Zeile k, Spalte j: neue Normale = C · n
            val nx = c[0] * x + c[3] * y + c[6] * z
            val ny = c[1] * x + c[4] * y + c[7] * z
            val nz = c[2] * x + c[5] * y + c[8] * z
            val l = sqrt(nx * nx + ny * ny + nz * nz).takeIf { it > 0f } ?: 1f
            n[i * 3] = nx / l; n[i * 3 + 1] = ny / l; n[i * 3 + 2] = nz / l
        }
    }

    /** Liest Accessoren (auch normalisierte Ganzzahlen und Bufferviews mit Schrittweite). */
    private class Accessors(private val root: JsonObject, private val buffers: List<ByteArray>) {
        private val views = root.array("bufferViews")
        private val accessors = root.array("accessors")

        fun view(index: Int): ByteArray {
            val v = views.getOrNull(index)?.jsonObject ?: throw ModelImportException("Bufferview $index fehlt")
            val buffer = buffers.getOrNull(v.int("buffer") ?: 0) ?: throw ModelImportException("Puffer fehlt")
            val offset = v.int("byteOffset") ?: 0
            val length = v.int("byteLength") ?: 0
            if (offset < 0 || length < 0 || offset.toLong() + length > buffer.size) throw ModelImportException("Bufferview zu lang")
            return buffer.copyOfRange(offset, offset + length)
        }

        fun floats(index: Int): FloatArray = read(index) { buf, pos, type, normalized ->
            when (type) {
                5126 -> buf.getFloat(pos)
                5121 -> (buf.get(pos).toInt() and 0xFF).let { if (normalized) it / 255f else it.toFloat() }
                5120 -> buf.get(pos).toInt().let { if (normalized) max(it / 127f, -1f) else it.toFloat() }
                5123 -> (buf.getShort(pos).toInt() and 0xFFFF).let { if (normalized) it / 65535f else it.toFloat() }
                5122 -> buf.getShort(pos).toInt().let { if (normalized) max(it / 32767f, -1f) else it.toFloat() }
                5125 -> (buf.getInt(pos).toLong() and 0xFFFFFFFFL).toFloat()
                else -> throw ModelImportException("Komponententyp $type")
            }
        }

        fun ints(index: Int): IntArray {
            val a = accessors.getOrNull(index)?.jsonObject ?: throw ModelImportException("Accessor $index fehlt")
            val type = a.int("componentType") ?: 0
            val size = when (type) {
                5121 -> 1; 5123 -> 2; 5125 -> 4
                else -> throw ModelImportException("Indextyp $type")
            }
            val count = a.int("count") ?: 0
            val v = views.getOrNull(a.int("bufferView") ?: -1)?.jsonObject ?: throw ModelImportException("Bufferview fehlt")
            val buffer = buffers.getOrNull(v.int("buffer") ?: 0) ?: throw ModelImportException("Puffer fehlt")
            val stride = v.int("byteStride") ?: size
            val base = (v.int("byteOffset") ?: 0) + (a.int("byteOffset") ?: 0)
            if (count < 0 || stride < size || base < 0 || (count > 0 && base + (count - 1L) * stride + size > buffer.size)) {
                throw ModelImportException("Accessor zu lang")
            }
            val buf = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
            return IntArray(count) {
                val pos = base + it * stride
                when (type) {
                    5121 -> buf.get(pos).toInt() and 0xFF
                    5123 -> buf.getShort(pos).toInt() and 0xFFFF
                    else -> buf.getInt(pos)
                }
            }
        }

        private fun read(index: Int, get: (ByteBuffer, Int, Int, Boolean) -> Float): FloatArray {
            val a = accessors.getOrNull(index)?.jsonObject ?: throw ModelImportException("Accessor $index fehlt")
            val count = a.int("count") ?: 0
            val components = when (a.string("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16
                else -> throw ModelImportException("Accessor-Typ")
            }
            val type = a.int("componentType") ?: 0
            val size = when (type) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
            val normalized = a.bool("normalized")
            if (count < 0) throw ModelImportException("Accessor zu lang")
            ReadGuard.bytes(count * components * 4L)
            val viewIndex = a.int("bufferView") ?: return FloatArray(count * components)  // nur Sparse: Nullen
            val v = views.getOrNull(viewIndex)?.jsonObject ?: throw ModelImportException("Bufferview fehlt")
            val buffer = buffers.getOrNull(v.int("buffer") ?: 0) ?: throw ModelImportException("Puffer fehlt")
            val stride = v.int("byteStride") ?: (size * components)
            val base = (v.int("byteOffset") ?: 0) + (a.int("byteOffset") ?: 0)
            val last = base + (count - 1L).coerceAtLeast(0) * stride + size * components
            if (base < 0 || stride < size || (count > 0 && last > buffer.size)) throw ModelImportException("Accessor zu lang")
            val buf = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
            val out = FloatArray(count * components)
            for (i in 0 until count) for (c in 0 until components) {
                out[i * components + c] = get(buf, base + i * stride + c * size, type, normalized)
            }
            return out
        }
    }
}

/**
 * GLB eines Netzes: ein Netz mit einem Primitiv je Teil, gemeinsame Lage/Normale/UV, alle Materialien mit derselben
 * Textur [texturePng] (die Leinwand) und den Metallisch/Rauheit-Werten des Teils.
 */
object GlbWriter {
    fun write(mesh: Mesh3D, texturePng: ByteArray, name: String = "Atelier"): ByteArray {
        val n = mesh.vertexCount
        val v = mesh.vertices
        val bin = ByteBuffer.allocate(align(n * 12) * 2 + align(n * 8) + align(mesh.indices.size * 4) + align(texturePng.size))
            .order(ByteOrder.LITTLE_ENDIAN)
        val min = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val max = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until n) for (c in 0 until 3) {
            val f = v[i * Mesh3D.STRIDE + c]
            bin.putFloat(f)
            min[c] = min(min[c], f); max[c] = max(max[c], f)
        }
        pad(bin)
        val normalsAt = bin.position()
        for (i in 0 until n) for (c in 3 until 6) bin.putFloat(v[i * Mesh3D.STRIDE + c])
        pad(bin)
        val uvsAt = bin.position()
        for (i in 0 until n) for (c in 6 until 8) bin.putFloat(v[i * Mesh3D.STRIDE + c])
        pad(bin)
        val indicesAt = bin.position()
        for (i in mesh.indices) bin.putInt(i)
        pad(bin)
        val imageAt = bin.position()
        bin.put(texturePng)
        pad(bin)
        val binBytes = bin.array().copyOf(bin.position())

        val json = buildJsonObject {
            putJsonObject("asset") { put("version", "2.0"); put("generator", "Atelier") }
            put("scene", 0)
            putJsonArray("scenes") { addJsonObject { putJsonArray("nodes") { add(0) } } }
            putJsonArray("nodes") { addJsonObject { put("mesh", 0); put("name", name) } }
            putJsonArray("buffers") { addJsonObject { put("byteLength", binBytes.size) } }
            putJsonArray("bufferViews") {
                addJsonObject { put("buffer", 0); put("byteOffset", 0); put("byteLength", n * 12); put("target", 34962) }
                addJsonObject { put("buffer", 0); put("byteOffset", normalsAt); put("byteLength", n * 12); put("target", 34962) }
                addJsonObject { put("buffer", 0); put("byteOffset", uvsAt); put("byteLength", n * 8); put("target", 34962) }
                addJsonObject { put("buffer", 0); put("byteOffset", indicesAt); put("byteLength", mesh.indices.size * 4); put("target", 34963) }
                addJsonObject { put("buffer", 0); put("byteOffset", imageAt); put("byteLength", texturePng.size) }
            }
            putJsonArray("accessors") {
                addJsonObject {
                    put("bufferView", 0); put("componentType", 5126); put("count", n); put("type", "VEC3")
                    put("min", buildJsonArray { min.forEach { add(it) } })
                    put("max", buildJsonArray { max.forEach { add(it) } })
                }
                addJsonObject { put("bufferView", 1); put("componentType", 5126); put("count", n); put("type", "VEC3") }
                addJsonObject { put("bufferView", 2); put("componentType", 5126); put("count", n); put("type", "VEC2") }
                for (part in mesh.parts) addJsonObject {
                    put("bufferView", 3); put("byteOffset", part.firstIndex * 4); put("componentType", 5125)
                    put("count", part.indexCount); put("type", "SCALAR")
                }
            }
            putJsonArray("images") { addJsonObject { put("bufferView", 4); put("mimeType", "image/png") } }
            putJsonArray("samplers") { addJsonObject { put("magFilter", 9729); put("minFilter", 9729) } }
            putJsonArray("textures") { addJsonObject { put("source", 0); put("sampler", 0) } }
            putJsonArray("materials") {
                for (part in mesh.parts) addJsonObject {
                    put("name", part.name)
                    putJsonObject("pbrMetallicRoughness") {
                        putJsonObject("baseColorTexture") { put("index", 0) }
                        put("metallicFactor", part.metallic)
                        put("roughnessFactor", part.roughness)
                    }
                    put("doubleSided", true)
                }
            }
            putJsonArray("meshes") {
                addJsonObject {
                    put("name", name)
                    putJsonArray("primitives") {
                        for ((i, _) in mesh.parts.withIndex()) addJsonObject {
                            putJsonObject("attributes") { put("POSITION", 0); put("NORMAL", 1); put("TEXCOORD_0", 2) }
                            put("indices", 3 + i)
                            put("material", i)
                        }
                    }
                }
            }
        }
        var jsonBytes = json.toString().toByteArray(Charsets.UTF_8)
        if (jsonBytes.size % 4 != 0) jsonBytes += ByteArray(4 - jsonBytes.size % 4) { ' '.code.toByte() }
        val total = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67).putInt(2).putInt(total)
        out.putInt(jsonBytes.size).putInt(0x4E4F534A).put(jsonBytes)
        out.putInt(binBytes.size).putInt(0x004E4942).put(binBytes)
        return out.array()
    }

    private fun align(n: Int) = (n + 3) / 4 * 4
    private fun pad(b: ByteBuffer) { while (b.position() % 4 != 0) b.put(0) }
}

// ------------------------------------------------------------------------------------------------ model.bin

/** Netz einer 3D-Leinwand als Binärdatei (Little-Endian): Kopf, Teile, Ecken, Indizes. */
object ModelBinary {
    private const val MAGIC = 0x334D5441  // "ATM3"
    private const val VERSION = 1

    fun write(mesh: Mesh3D): ByteArray {
        val names = mesh.parts.map { it.name.toByteArray(Charsets.UTF_8) }
        val size = 16 + names.sumOf { 4 + it.size + 4 * 8 } + mesh.vertices.size * 4 + mesh.indices.size * 4 + 8
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(MAGIC).putInt(VERSION).putInt(mesh.parts.size).putInt(0)
        for ((i, p) in mesh.parts.withIndex()) {
            b.putInt(names[i].size).put(names[i])
            b.putInt(p.firstIndex).putInt(p.indexCount).putFloat(p.metallic).putFloat(p.roughness)
            b.putFloat(p.cell.x).putFloat(p.cell.y).putFloat(p.cell.width).putFloat(p.cell.height)
        }
        b.putInt(mesh.vertices.size)
        for (f in mesh.vertices) b.putFloat(f)
        b.putInt(mesh.indices.size)
        for (i in mesh.indices) b.putInt(i)
        return b.array()
    }

    fun read(bytes: ByteArray): Mesh3D {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        try {
            if (b.int != MAGIC) throw ModelImportException("Kein Atelier-Modell")
            if (b.int != VERSION) throw ModelImportException("Unbekannte Modellversion")
            val partCount = b.int
            b.int
            if (partCount !in 0..65536) throw ModelImportException("Modell beschädigt")
            val parts = List(partCount) {
                val length = b.int
                if (length !in 0..4096) throw ModelImportException("Modell beschädigt")
                val name = ByteArray(length).also(b::get).decodeToString()
                MeshPart(name, b.int, b.int, b.float, b.float, UvRect(b.float, b.float, b.float, b.float))
            }
            val vertexFloats = b.int
            if (vertexFloats < 0 || vertexFloats * 4L > b.remaining()) throw ModelImportException("Modell beschädigt")
            val vertices = FloatArray(vertexFloats) { b.float }
            val indexCount = b.int
            if (indexCount < 0 || indexCount * 4L > b.remaining()) throw ModelImportException("Modell beschädigt")
            val indices = IntArray(indexCount) { b.int }
            return Mesh3D(vertices, indices, parts)
        } catch (e: java.nio.BufferUnderflowException) {
            throw ModelImportException("Modell beschädigt")
        } catch (e: IllegalArgumentException) {
            throw ModelImportException("Modell beschädigt")
        }
    }
}

// ------------------------------------------------------------------------------------------------ Hilfen

private fun argb(r: Float, g: Float, b: Float, a: Float = 1f): Int {
    fun c(f: Float) = (f.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (c(a) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}

private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray) ?: emptyList()
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.doubleOrNull?.toFloat()
private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.content == "true"
private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Wachsende Arrays ohne Boxing. */
internal class FloatList {
    private var data = FloatArray(64)
    var size = 0
        private set

    fun add(f: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = f
    }

    operator fun get(i: Int) = data[i]
    fun toArray() = data.copyOf(size)
}

internal class IntList {
    private var data = IntArray(64)
    var size = 0
        private set

    fun add(i: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = i
    }

    operator fun get(i: Int) = data[i]
    fun toArray() = data.copyOf(size)
}
