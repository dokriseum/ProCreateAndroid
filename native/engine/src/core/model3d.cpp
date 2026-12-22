#include "atelier/model3d.h"

#include <algorithm>
#include <cmath>
#include <limits>

namespace atelier {

namespace {

constexpr uint32_t kLeafTriangles = 4;
constexpr int kMaxDepth = 40;

Vec3 vertexAt(const std::vector<rhi::MeshVertex>& v, uint32_t i) { return {v[i].x, v[i].y, v[i].z}; }

/// Möller–Trumbore; liefert t und baryzentrische (b1, b2) bei Treffer vor dem Ursprung.
bool intersect(Vec3 o, Vec3 d, Vec3 a, Vec3 b, Vec3 c, float& t, float& b1, float& b2) {
    const Vec3 e1 = b - a;
    const Vec3 e2 = c - a;
    const Vec3 p = d.cross(e2);
    const float det = e1.dot(p);
    if (std::fabs(det) < 1e-12f) return false;
    const float inv = 1.0f / det;
    const Vec3 s = o - a;
    b1 = s.dot(p) * inv;
    if (b1 < 0.0f || b1 > 1.0f) return false;
    const Vec3 q = s.cross(e1);
    b2 = d.dot(q) * inv;
    if (b2 < 0.0f || b1 + b2 > 1.0f) return false;
    t = e2.dot(q) * inv;
    return t > 0.0f;
}

bool hitsBox(const float min[3], const float max[3], Vec3 o, Vec3 inv, float limit) {
    float t0 = 0.0f;
    float t1 = limit;
    const float origin[3] = {o.x, o.y, o.z};
    const float invDir[3] = {inv.x, inv.y, inv.z};
    for (int axis = 0; axis < 3; ++axis) {
        float near = (min[axis] - origin[axis]) * invDir[axis];
        float far = (max[axis] - origin[axis]) * invDir[axis];
        if (near > far) std::swap(near, far);
        t0 = std::max(t0, near);
        t1 = std::min(t1, far);
        if (t0 > t1) return false;
    }
    return true;
}

void multiply(const float a[16], const float b[16], float out[16]) {
    for (int c = 0; c < 4; ++c) {
        for (int r = 0; r < 4; ++r) {
            float sum = 0.0f;
            for (int k = 0; k < 4; ++k) sum += a[k * 4 + r] * b[c * 4 + k];
            out[c * 4 + r] = sum;
        }
    }
}

}  // namespace

float Vec3::length() const { return std::sqrt(dot(*this)); }

Vec3 Vec3::normalized() const {
    const float l = length();
    return l > 0.0f ? *this * (1.0f / l) : Vec3{0.0f, 0.0f, 0.0f};
}

bool Model3D::assign(std::vector<rhi::MeshVertex> vertices, std::vector<uint32_t> indices, std::vector<Part> parts) {
    if (vertices.empty() || indices.size() < 3 || indices.size() % 3 != 0) return false;
    for (uint32_t i : indices) {
        if (i >= vertices.size()) return false;
    }
    if (parts.empty()) parts.push_back({0, static_cast<uint32_t>(indices.size())});
    for (const Part& p : parts) {
        if (p.firstIndex % 3 != 0 || p.indexCount % 3 != 0 || p.firstIndex + p.indexCount > indices.size()) return false;
    }
    vertices_ = std::move(vertices);
    indices_ = std::move(indices);
    parts_ = std::move(parts);

    Vec3 lo{std::numeric_limits<float>::max(), std::numeric_limits<float>::max(), std::numeric_limits<float>::max()};
    Vec3 hi = lo * -1.0f;
    for (const auto& v : vertices_) {
        lo = {std::min(lo.x, v.x), std::min(lo.y, v.y), std::min(lo.z, v.z)};
        hi = {std::max(hi.x, v.x), std::max(hi.y, v.y), std::max(hi.z, v.z)};
    }
    center_ = (lo + hi) * 0.5f;
    radius_ = 0.0f;
    for (const auto& v : vertices_) radius_ = std::max(radius_, (Vec3{v.x, v.y, v.z} - center_).length());
    if (radius_ <= 0.0f) radius_ = 1.0f;

    const uint32_t triangles = static_cast<uint32_t>(indices_.size() / 3);
    order_.resize(triangles);
    centroids_.resize(triangles);
    for (uint32_t t = 0; t < triangles; ++t) {
        order_[t] = t;
        centroids_[t] = (vertexAt(vertices_, indices_[t * 3]) + vertexAt(vertices_, indices_[t * 3 + 1]) +
                         vertexAt(vertices_, indices_[t * 3 + 2])) *
                        (1.0f / 3.0f);
    }
    nodes_.clear();
    nodes_.reserve(triangles * 2 / kLeafTriangles + 1);
    build(0, triangles, 0);
    centroids_.clear();
    centroids_.shrink_to_fit();
    return true;
}

uint32_t Model3D::build(uint32_t first, uint32_t count, int depth) {
    const uint32_t index = static_cast<uint32_t>(nodes_.size());
    nodes_.push_back({});
    Node node{};
    for (int axis = 0; axis < 3; ++axis) {
        node.min[axis] = std::numeric_limits<float>::max();
        node.max[axis] = -std::numeric_limits<float>::max();
    }
    for (uint32_t i = first; i < first + count; ++i) {
        const uint32_t t = order_[i];
        for (int k = 0; k < 3; ++k) {
            const auto& v = vertices_[indices_[t * 3 + k]];
            const float p[3] = {v.x, v.y, v.z};
            for (int axis = 0; axis < 3; ++axis) {
                node.min[axis] = std::min(node.min[axis], p[axis]);
                node.max[axis] = std::max(node.max[axis], p[axis]);
            }
        }
    }
    if (count <= kLeafTriangles || depth >= kMaxDepth) {
        node.first = first;
        node.count = count;
        nodes_[index] = node;
        return index;
    }
    // Teilen an der Mitte der längsten Achse der Schwerpunkte (Median bei Schieflage).
    float cmin[3] = {std::numeric_limits<float>::max(), std::numeric_limits<float>::max(),
                     std::numeric_limits<float>::max()};
    float cmax[3] = {-cmin[0], -cmin[1], -cmin[2]};
    for (uint32_t i = first; i < first + count; ++i) {
        const Vec3 c = centroids_[order_[i]];
        const float p[3] = {c.x, c.y, c.z};
        for (int axis = 0; axis < 3; ++axis) {
            cmin[axis] = std::min(cmin[axis], p[axis]);
            cmax[axis] = std::max(cmax[axis], p[axis]);
        }
    }
    int axis = 0;
    for (int a = 1; a < 3; ++a) {
        if (cmax[a] - cmin[a] > cmax[axis] - cmin[axis]) axis = a;
    }
    const auto key = [&](uint32_t t) {
        const Vec3 c = centroids_[t];
        return axis == 0 ? c.x : (axis == 1 ? c.y : c.z);
    };
    const uint32_t mid = first + count / 2;
    std::nth_element(order_.begin() + first, order_.begin() + mid, order_.begin() + first + count,
                     [&](uint32_t a, uint32_t b) { return key(a) < key(b); });
    build(first, mid - first, depth + 1);
    node.first = build(mid, first + count - mid, depth + 1);
    node.count = 0;
    nodes_[index] = node;
    return index;
}

int Model3D::partOf(uint32_t triangle) const {
    const uint32_t index = triangle * 3;
    for (size_t i = 0; i < parts_.size(); ++i) {
        if (index >= parts_[i].firstIndex && index < parts_[i].firstIndex + parts_[i].indexCount) {
            return static_cast<int>(i);
        }
    }
    return -1;
}

std::optional<Model3D::Hit> Model3D::raycast(Vec3 origin, Vec3 dir, int onlyPart) const {
    if (nodes_.empty()) return std::nullopt;
    const Vec3 inv{dir.x != 0.0f ? 1.0f / dir.x : std::numeric_limits<float>::max(),
                   dir.y != 0.0f ? 1.0f / dir.y : std::numeric_limits<float>::max(),
                   dir.z != 0.0f ? 1.0f / dir.z : std::numeric_limits<float>::max()};
    float best = std::numeric_limits<float>::max();
    uint32_t bestTriangle = 0;
    float bestB1 = 0.0f, bestB2 = 0.0f;
    bool found = false;
    uint32_t stack[64];
    int top = 0;
    stack[top++] = 0;
    while (top > 0) {
        const Node& node = nodes_[stack[--top]];
        if (!hitsBox(node.min, node.max, origin, inv, best)) continue;
        if (node.count > 0) {
            for (uint32_t i = node.first; i < node.first + node.count; ++i) {
                const uint32_t t = order_[i];
                float tt = 0.0f, b1 = 0.0f, b2 = 0.0f;
                if (intersect(origin, dir, vertexAt(vertices_, indices_[t * 3]), vertexAt(vertices_, indices_[t * 3 + 1]),
                              vertexAt(vertices_, indices_[t * 3 + 2]), tt, b1, b2) &&
                    tt < best) {
                    best = tt;
                    bestTriangle = t;
                    bestB1 = b1;
                    bestB2 = b2;
                    found = true;
                }
            }
        } else if (top + 2 <= 64) {
            const uint32_t self = static_cast<uint32_t>(&node - nodes_.data());
            stack[top++] = node.first;
            stack[top++] = self + 1;
        }
    }
    if (!found) return std::nullopt;
    Hit hit;
    hit.t = best;
    hit.triangle = bestTriangle;
    hit.part = partOf(bestTriangle);
    if (onlyPart >= 0 && hit.part != onlyPart) return std::nullopt;
    const auto& a = vertices_[indices_[bestTriangle * 3]];
    const auto& b = vertices_[indices_[bestTriangle * 3 + 1]];
    const auto& c = vertices_[indices_[bestTriangle * 3 + 2]];
    const float b0 = 1.0f - bestB1 - bestB2;
    hit.u = b0 * a.u + bestB1 * b.u + bestB2 * c.u;
    hit.v = b0 * a.v + bestB1 * b.v + bestB2 * c.v;
    return hit;
}

Vec3 Light3D::direction() const {
    return Vec3{std::cos(elevation) * std::sin(azimuth), std::sin(elevation), std::cos(elevation) * std::cos(azimuth)}
        .normalized();
}

bool Scene3D::operator==(const Scene3D& o) const {
    const auto same = [](const float* a, const float* b, int n) { return std::equal(a, a + n, b); };
    if (active != o.active || yaw != o.yaw || pitch != o.pitch || zoom != o.zoom || panX != o.panX ||
        panY != o.panY || fovY != o.fovY || lightCount != o.lightCount || exposure != o.exposure ||
        showEnvironment != o.showEnvironment || transparent != o.transparent || selectedPart != o.selectedPart ||
        highlight != o.highlight || !same(sky, o.sky, 3) || !same(horizon, o.horizon, 3) || !same(ground, o.ground, 3)) {
        return false;
    }
    for (int i = 0; i < 4; ++i) {
        const Light3D& a = lights[static_cast<size_t>(i)];
        const Light3D& b = o.lights[static_cast<size_t>(i)];
        if (a.azimuth != b.azimuth || a.elevation != b.elevation || a.intensity != b.intensity ||
            !same(a.color, b.color, 3)) {
            return false;
        }
    }
    return true;
}

Camera3D Camera3D::of(const Scene3D& scene, const Model3D& model, float width, float height) {
    Camera3D cam;
    cam.aspect = height > 0.0f ? width / height : 1.0f;
    cam.tanHalfY = std::tan(scene.fovY * 0.5f);
    const float r = model.radius();
    // Abstand so, dass die Hüllkugel bei Zoom 1 in die kürzere Seite passt (mit etwas Rand).
    const float fit = r / std::sin(std::atan(cam.tanHalfY * std::min(1.0f, cam.aspect))) * 1.1f;
    const float distance = fit / std::max(scene.zoom, 0.01f);
    const float cp = std::cos(scene.pitch);
    const Vec3 back{cp * std::sin(scene.yaw), std::sin(scene.pitch), cp * std::cos(scene.yaw)};
    cam.forward = back * -1.0f;
    const Vec3 worldUp{0.0f, 1.0f, 0.0f};
    cam.right = cam.forward.cross(worldUp).normalized();
    if (cam.right.length() < 0.5f) cam.right = {1.0f, 0.0f, 0.0f};
    cam.up = cam.right.cross(cam.forward).normalized();
    const Vec3 target = model.center() + cam.right * (scene.panX * r) + cam.up * (scene.panY * r);
    cam.eye = target + back * distance;

    const float toCenter = (model.center() - cam.eye).length();
    const float nearPlane = std::max(toCenter - r * 1.5f, r * 0.01f);
    const float farPlane = toCenter + r * 1.5f;
    // Blickmatrix (spaltenweise) und Perspektive nach OpenGL.
    const Vec3& f = cam.forward;
    const Vec3& s = cam.right;
    const Vec3& u = cam.up;
    const float view[16] = {s.x, u.x, -f.x, 0.0f, s.y, u.y, -f.y, 0.0f, s.z, u.z, -f.z, 0.0f,
                            -s.dot(cam.eye), -u.dot(cam.eye), f.dot(cam.eye), 1.0f};
    const float fy = 1.0f / cam.tanHalfY;
    float proj[16] = {};
    proj[0] = fy / cam.aspect;
    proj[5] = fy;
    proj[10] = (farPlane + nearPlane) / (nearPlane - farPlane);
    proj[11] = -1.0f;
    proj[14] = 2.0f * farPlane * nearPlane / (nearPlane - farPlane);
    multiply(proj, view, cam.viewProjection.data());
    return cam;
}

Vec3 Camera3D::rayThrough(float x, float y, float width, float height) const {
    const float nx = (2.0f * x / std::max(width, 1.0f) - 1.0f) * tanHalfY * aspect;
    const float ny = (1.0f - 2.0f * y / std::max(height, 1.0f)) * tanHalfY;
    return (forward + right * nx + up * ny).normalized();
}

}  // namespace atelier
