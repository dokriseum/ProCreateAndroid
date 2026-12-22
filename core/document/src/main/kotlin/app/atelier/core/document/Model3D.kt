package app.atelier.core.document

/**
 * 3D-Malen (Spec 08 §8): Netz eines Modells. Die UVs zeigen in die Leinwand (0..1, Ursprung oben links); jeder Teil
 * (Material) hat dort seinen eigenen Bereich. Die Leinwand ist so der Textursatz des Modells.
 */
class Mesh3D(
    /** Je Ecke [STRIDE] Werte: Lage xyz, Normale xyz, UV. */
    val vertices: FloatArray,
    /** Dreiecke, je drei Eckenindizes. */
    val indices: IntArray,
    val parts: List<MeshPart>,
) {
    init {
        require(vertices.size % STRIDE == 0) { "Ecken unvollständig" }
        require(indices.size % 3 == 0) { "Dreiecke unvollständig" }
        val count = vertices.size / STRIDE
        require(indices.all { it in 0 until count }) { "Index außerhalb der Ecken" }
        require(parts.all { it.firstIndex >= 0 && it.indexCount >= 0 && it.firstIndex + it.indexCount <= indices.size })
    }

    val vertexCount get() = vertices.size / STRIDE
    val triangleCount get() = indices.size / 3

    override fun equals(other: Any?) = other is Mesh3D && vertices.contentEquals(other.vertices) &&
        indices.contentEquals(other.indices) && parts == other.parts

    override fun hashCode() = 31 * (31 * vertices.contentHashCode() + indices.contentHashCode()) + parts.hashCode()

    companion object {
        const val STRIDE = 8
    }
}

/** Ein Teil des Modells mit eigenem Material; [cell] ist sein Bereich in der Leinwand (UV 0..1). */
data class MeshPart(
    val name: String,
    val firstIndex: Int,
    val indexCount: Int,
    val metallic: Float = 0f,
    val roughness: Float = 0.5f,
    val cell: UvRect = UvRect.FULL,
)

data class UvRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    companion object {
        val FULL = UvRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Gerichtetes Licht des Lichtstudios: Richtung als Azimut und Höhe (Grad), Farbe als RGB, Intensität 0..4.
 */
data class Light3D(
    val azimuth: Float = 35f,
    val elevation: Float = 40f,
    val color: Int = 0xFFFFFF,
    val intensity: Float = 1f,
) {
    companion object {
        const val MAX_INTENSITY = 4f
    }
}

/** Umgebungen (statt HDRI-Dateien): Halbkugel mit Himmel, Horizont und Boden als RGB. */
enum class Environment3D(val sky: Int, val horizon: Int, val ground: Int) {
    Studio(0x9AA3AE, 0x6E6F73, 0x2E2C2A),
    Daylight(0x8CB8F0, 0xDCE4EC, 0x6B6150),
    Sunset(0x4A5A9A, 0xF0A46A, 0x3A2A28),
    Night(0x141B33, 0x26304A, 0x0B0B10),
    Neutral(0x808080, 0x808080, 0x808080),
}

/** Kamera der 3D-Ansicht: Drehung (Bogenmaß), Zoom 1 = Modell eingepasst, Verschiebung in Modellradien. */
data class Camera3D(
    val yaw: Float = 0.6f,
    val pitch: Float = 0.3f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    companion object {
        const val MIN_ZOOM = 0.2f
        const val MAX_ZOOM = 20f
        const val MAX_PITCH = 1.5f
    }
}

/**
 * Szene einer 3D-Leinwand (Lichtstudio, Spec 08 §8): bis zu [MAX_LIGHTS] Lichter, Umgebung, Belichtung 0..5 (500 %).
 */
data class Scene3DSettings(
    val lights: List<Light3D> = DEFAULT_LIGHTS,
    val environment: Environment3D = Environment3D.Studio,
    val showEnvironment: Boolean = false,
    val exposure: Float = 1f,
    val camera: Camera3D = Camera3D(),
    /** Mit dem Finger malen statt die Ansicht zu drehen. */
    val fingerPainting: Boolean = false,
) {
    companion object {
        const val MAX_LIGHTS = 4
        const val MAX_EXPOSURE = 5f
        val DEFAULT_LIGHTS = listOf(
            Light3D(azimuth = 35f, elevation = 40f, color = 0xFFF4E8, intensity = 1.1f),
            Light3D(azimuth = -120f, elevation = 15f, color = 0xC8D8FF, intensity = 0.4f),
        )
    }
}
