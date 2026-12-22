#pragma once

// 3D-Malen (Spec 08 §8): Netz eines Modells, Kamera und Licht der 3D-Ansicht, Strahltest für das Malen.
// Die UVs liegen im Textursatz = Leinwand (Ursprung oben links, 0..1); jeder Teil (Material) hat dort seinen
// eigenen Bereich, die App hat sie entsprechend umgelegt.

#include <array>
#include <cstdint>
#include <optional>
#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier {

struct Vec3 {
    float x = 0.0f, y = 0.0f, z = 0.0f;

    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
    float dot(const Vec3& o) const { return x * o.x + y * o.y + z * o.z; }
    Vec3 cross(const Vec3& o) const { return {y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x}; }
    float length() const;
    Vec3 normalized() const;
};

/// Netz mit Teilen (je Material ein Indexbereich) und Hüllkörper-Baum für den Strahltest.
class Model3D {
public:
    struct Part {
        uint32_t firstIndex = 0;
        uint32_t indexCount = 0;
        float metallic = 0.0f;
        float roughness = 0.5f;
    };
    struct Hit {
        float t = 0.0f;        ///< Abstand entlang des (normierten) Strahls
        float u = 0.0f;        ///< UV des Treffers (Leinwand 0..1)
        float v = 0.0f;
        uint32_t triangle = 0;
        int part = -1;
    };

    /// Übernimmt die Daten und baut den Baum; false bei ungültigen Indizes oder ohne Dreiecke.
    bool assign(std::vector<rhi::MeshVertex> vertices, std::vector<uint32_t> indices, std::vector<Part> parts);

    const std::vector<rhi::MeshVertex>& vertices() const { return vertices_; }
    const std::vector<uint32_t>& indices() const { return indices_; }
    const std::vector<Part>& parts() const { return parts_; }
    Vec3 center() const { return center_; }
    float radius() const { return radius_; }

    /// Nächster Treffer des Strahls (dir normiert); onlyPart ≥ 0: Treffer auf anderen Teilen zählen als verfehlt
    /// (sie verdecken aber, was dahinter liegt).
    std::optional<Hit> raycast(Vec3 origin, Vec3 dir, int onlyPart = -1) const;
    int partOf(uint32_t triangle) const;

private:
    struct Node {
        float min[3];
        float max[3];
        uint32_t first = 0;  ///< Blatt: erstes Dreieck in order_; sonst rechtes Kind
        uint32_t count = 0;  ///< 0 = innerer Knoten (linkes Kind folgt direkt)
    };
    uint32_t build(uint32_t first, uint32_t count, int depth);

    std::vector<rhi::MeshVertex> vertices_;
    std::vector<uint32_t> indices_;
    std::vector<Part> parts_;
    std::vector<Node> nodes_;
    std::vector<uint32_t> order_;  ///< Dreiecke in Baumreihenfolge
    std::vector<Vec3> centroids_;
    Vec3 center_;
    float radius_ = 1.0f;
};

/// Gerichtetes Licht: Richtung zum Licht als Azimut/Höhe (Bogenmaß), Farbe linear, Intensität 0..4.
struct Light3D {
    float azimuth = 0.0f;
    float elevation = 0.6f;
    float color[3] = {1.0f, 1.0f, 1.0f};
    float intensity = 1.0f;

    Vec3 direction() const;
};

/// Ansicht und Licht der 3D-Ansicht. Kamera relativ zum Modell: Drehung um das Drehzentrum (Modellmitte +
/// Verschiebung in Radien), Zoom 1 = Modell füllt die Ansicht.
struct Scene3D {
    bool active = false;  ///< 3D-Ansicht statt flacher Leinwand (Malen über den Strahltest)
    float yaw = 0.6f;
    float pitch = 0.3f;
    float zoom = 1.0f;
    float panX = 0.0f;
    float panY = 0.0f;
    float fovY = 0.7f;
    std::array<Light3D, 4> lights{};
    int lightCount = 2;
    float sky[3] = {0.55f, 0.6f, 0.68f};
    float horizon[3] = {0.4f, 0.4f, 0.42f};
    float ground[3] = {0.18f, 0.17f, 0.16f};
    float exposure = 1.0f;
    bool showEnvironment = false;  ///< Hintergrund = Umgebung statt neutralem Dunkel
    bool transparent = false;      ///< Hintergrund durchsichtig (Bild-Export)
    int selectedPart = -1;         ///< Malen nur auf diesem Teil; −1 = alle
    float highlight = 0.0f;        ///< Blinken des gewählten Teils 0..1

    bool operator==(const Scene3D&) const;
};

/// Kamera für eine Zielgröße, abgeleitet aus Szene und Modell.
struct Camera3D {
    Vec3 eye;
    Vec3 forward;
    Vec3 right;
    Vec3 up;
    float tanHalfY = 0.0f;
    float aspect = 1.0f;
    std::array<float, 16> viewProjection{};  ///< spaltenweise, OpenGL-Konvention

    static Camera3D of(const Scene3D& scene, const Model3D& model, float width, float height);
    /// Strahl durch den Bildpunkt (Pixel, Ursprung oben links) einer Ansicht width × height.
    Vec3 rayThrough(float x, float y, float width, float height) const;
};

}  // namespace atelier
