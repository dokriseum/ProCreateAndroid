#include "atelier/quickshape.h"

#include <algorithm>
#include <cmath>
#include <utility>

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;
constexpr float kTwoPi = 2.0f * kPi;
constexpr float kSnap = kPi / 12.0f;  // 15°

/// Kürzester Strich, der noch als Form gilt (Leinwandpixel).
constexpr float kMinLength = 12.0f;

using P = ShapePoint;

P operator+(P a, P b) { return {a.x + b.x, a.y + b.y}; }
P operator-(P a, P b) { return {a.x - b.x, a.y - b.y}; }
P operator*(P a, float s) { return {a.x * s, a.y * s}; }
float dot(P a, P b) { return a.x * b.x + a.y * b.y; }
float cross(P a, P b) { return a.x * b.y - a.y * b.x; }
float len(P a) { return std::sqrt(dot(a, a)); }
float dist(P a, P b) { return len(a - b); }
P perp(P a) { return {-a.y, a.x}; }
P unit(P a) {
    const float l = len(a);
    return l > 1e-6f ? a * (1.0f / l) : P{1.0f, 0.0f};
}
P rotate(P a, float angle) {
    const float c = std::cos(angle);
    const float s = std::sin(angle);
    return {a.x * c - a.y * s, a.x * s + a.y * c};
}
float snapAngle(float angle) { return std::round(angle / kSnap) * kSnap; }

float pathLength(const std::vector<P>& pts) {
    float total = 0.0f;
    for (size_t i = 1; i < pts.size(); ++i) total += dist(pts[i - 1], pts[i]);
    return total;
}

float segmentDistance(P p, P a, P b) {
    const P ab = b - a;
    const float l2 = dot(ab, ab);
    const float t = l2 > 1e-12f ? std::clamp(dot(p - a, ab) / l2, 0.0f, 1.0f) : 0.0f;
    return dist(p, a + ab * t);
}

/// Douglas-Peucker: Indizes der behaltenen Punkte (aufsteigend, mit erstem und letztem).
std::vector<size_t> simplify(const std::vector<P>& pts, float eps) {
    std::vector<bool> keep(pts.size(), false);
    if (pts.empty()) return {};
    keep.front() = keep.back() = true;
    std::vector<std::pair<size_t, size_t>> stack{{0, pts.size() - 1}};
    while (!stack.empty()) {
        const auto [a, b] = stack.back();
        stack.pop_back();
        float worst = 0.0f;
        size_t index = a;
        for (size_t i = a + 1; i < b; ++i) {
            const float d = segmentDistance(pts[i], pts[a], pts[b]);
            if (d > worst) {
                worst = d;
                index = i;
            }
        }
        if (worst > eps) {
            keep[index] = true;
            stack.push_back({a, index});
            stack.push_back({index, b});
        }
    }
    std::vector<size_t> out;
    for (size_t i = 0; i < pts.size(); ++i) {
        if (keep[i]) out.push_back(i);
    }
    return out;
}

/// Abstand zum Linienzug (closed: mit Kante vom letzten zum ersten Punkt).
float polylineDistance(P p, const std::vector<P>& poly, bool closed) {
    float best = 1e30f;
    const size_t edges = closed ? poly.size() : poly.size() - 1;
    for (size_t i = 0; i < edges; ++i) {
        best = std::min(best, segmentDistance(p, poly[i], poly[(i + 1) % poly.size()]));
    }
    return best;
}

float rmsPolylineDistance(const std::vector<P>& pts, const std::vector<P>& poly, bool closed) {
    if (poly.size() < 2) return 1e30f;
    double sum = 0.0;
    for (P p : pts) {
        const float d = polylineDistance(p, poly, closed);
        sum += static_cast<double>(d) * d;
    }
    return static_cast<float>(std::sqrt(sum / static_cast<double>(pts.size())));
}

/// Abbiegewinkel an b (0 = geradeaus, π = Kehrtwende).
float turn(P a, P b, P c) {
    const P u = b - a;
    const P v = c - b;
    if (len(u) < 1e-6f || len(v) < 1e-6f) return 0.0f;
    return std::abs(std::atan2(cross(u, v), dot(u, v)));
}

float signedArea(const std::vector<P>& ring) {
    float area = 0.0f;
    for (size_t i = 0; i < ring.size(); ++i) area += cross(ring[i], ring[(i + 1) % ring.size()]);
    return 0.5f * area;
}

P centroid(const std::vector<P>& pts) {
    P sum{0.0f, 0.0f};
    for (P p : pts) sum = sum + p;
    return pts.empty() ? sum : sum * (1.0f / static_cast<float>(pts.size()));
}

// --- Lineare Algebra (double) ---------------------------------------------------

bool invert3(const double m[3][3], double out[3][3]) {
    const double det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
                       m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
                       m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
    if (std::abs(det) < 1e-12) return false;
    const double inv = 1.0 / det;
    out[0][0] = (m[1][1] * m[2][2] - m[1][2] * m[2][1]) * inv;
    out[0][1] = (m[0][2] * m[2][1] - m[0][1] * m[2][2]) * inv;
    out[0][2] = (m[0][1] * m[1][2] - m[0][2] * m[1][1]) * inv;
    out[1][0] = (m[1][2] * m[2][0] - m[1][0] * m[2][2]) * inv;
    out[1][1] = (m[0][0] * m[2][2] - m[0][2] * m[2][0]) * inv;
    out[1][2] = (m[0][2] * m[1][0] - m[0][0] * m[1][2]) * inv;
    out[2][0] = (m[1][0] * m[2][1] - m[1][1] * m[2][0]) * inv;
    out[2][1] = (m[0][1] * m[2][0] - m[0][0] * m[2][1]) * inv;
    out[2][2] = (m[0][0] * m[1][1] - m[0][1] * m[1][0]) * inv;
    return true;
}

/// Reelle Nullstellen von λ³ + a λ² + b λ + c.
std::vector<double> cubicRoots(double a, double b, double c) {
    const double p = b - a * a / 3.0;
    const double q = 2.0 * a * a * a / 27.0 - a * b / 3.0 + c;
    const double shift = -a / 3.0;
    const double disc = q * q / 4.0 + p * p * p / 27.0;
    if (disc > 0.0) {
        const double s = std::sqrt(disc);
        return {std::cbrt(-q / 2.0 + s) + std::cbrt(-q / 2.0 - s) + shift};
    }
    const double r = std::sqrt(std::max(0.0, -p / 3.0));
    if (r < 1e-15) return {shift};
    const double phi = std::acos(std::clamp(-q / (2.0 * r * r * r), -1.0, 1.0));
    std::vector<double> roots;
    for (int k = 0; k < 3; ++k) roots.push_back(2.0 * r * std::cos((phi + 2.0 * 3.141592653589793 * k) / 3.0) + shift);
    return roots;
}

// --- Fits ------------------------------------------------------------------------

struct Circle {
    P center;
    float radius = 0.0f;
    bool ok = false;
};

/// Kreis nach Kåsa: kleinste Quadrate über x² + y² + Dx + Ey + F = 0.
Circle fitCircle(const std::vector<P>& pts) {
    const P m = centroid(pts);
    double a[3][3] = {};
    double rhs[3] = {};
    for (P q : pts) {
        const double x = q.x - m.x;
        const double y = q.y - m.y;
        const double row[3] = {x, y, 1.0};
        const double z = -(x * x + y * y);
        for (int i = 0; i < 3; ++i) {
            for (int j = 0; j < 3; ++j) a[i][j] += row[i] * row[j];
            rhs[i] += row[i] * z;
        }
    }
    double inv[3][3];
    if (!invert3(a, inv)) return {};
    double s[3] = {};
    for (int i = 0; i < 3; ++i) {
        for (int j = 0; j < 3; ++j) s[i] += inv[i][j] * rhs[j];
    }
    const double cx = -s[0] / 2.0;
    const double cy = -s[1] / 2.0;
    const double r2 = cx * cx + cy * cy - s[2];
    if (r2 <= 0.0) return {};
    return {{static_cast<float>(cx + m.x), static_cast<float>(cy + m.y)}, static_cast<float>(std::sqrt(r2)), true};
}

struct Ellipse {
    P center;
    P u;  ///< große Halbachse
    P v;  ///< kleine Halbachse, ⟂ u
    bool ok = false;
};

/// Ellipse nach Fitzgibbon (direkter Fit), numerisch stabil nach Halíř/Flusser.
Ellipse fitEllipse(const std::vector<P>& pts) {
    if (pts.size() < 6) return {};
    const P m = centroid(pts);
    double scale = 0.0;
    for (P q : pts) scale += dot(q - m, q - m);
    scale = std::sqrt(scale / static_cast<double>(pts.size()));
    if (scale < 1e-6) return {};
    double s1[3][3] = {}, s2[3][3] = {}, s3[3][3] = {};
    for (P q : pts) {
        const double x = (q.x - m.x) / scale;
        const double y = (q.y - m.y) / scale;
        const double d1[3] = {x * x, x * y, y * y};
        const double d2[3] = {x, y, 1.0};
        for (int i = 0; i < 3; ++i) {
            for (int j = 0; j < 3; ++j) {
                s1[i][j] += d1[i] * d1[j];
                s2[i][j] += d1[i] * d2[j];
                s3[i][j] += d2[i] * d2[j];
            }
        }
    }
    double s3i[3][3];
    if (!invert3(s3, s3i)) return {};
    double t[3][3] = {};  // T = -S3⁻¹ S2ᵀ
    for (int i = 0; i < 3; ++i) {
        for (int j = 0; j < 3; ++j) {
            for (int k = 0; k < 3; ++k) t[i][j] -= s3i[i][k] * s2[j][k];
        }
    }
    double mm[3][3];  // M = S1 + S2 T
    for (int i = 0; i < 3; ++i) {
        for (int j = 0; j < 3; ++j) {
            mm[i][j] = s1[i][j];
            for (int k = 0; k < 3; ++k) mm[i][j] += s2[i][k] * t[k][j];
        }
    }
    double c[3][3];  // C1⁻¹ M
    for (int j = 0; j < 3; ++j) {
        c[0][j] = mm[2][j] / 2.0;
        c[1][j] = -mm[1][j];
        c[2][j] = mm[0][j] / 2.0;
    }
    const double tr = c[0][0] + c[1][1] + c[2][2];
    const double minors = c[0][0] * c[1][1] - c[0][1] * c[1][0] + c[0][0] * c[2][2] - c[0][2] * c[2][0] +
                          c[1][1] * c[2][2] - c[1][2] * c[2][1];
    const double det = c[0][0] * (c[1][1] * c[2][2] - c[1][2] * c[2][1]) -
                       c[0][1] * (c[1][0] * c[2][2] - c[1][2] * c[2][0]) +
                       c[0][2] * (c[1][0] * c[2][1] - c[1][1] * c[2][0]);
    double best[3] = {};
    bool found = false;
    for (double lambda : cubicRoots(-tr, minors, -det)) {
        double n[3][3];
        for (int i = 0; i < 3; ++i) {
            for (int j = 0; j < 3; ++j) n[i][j] = c[i][j] - (i == j ? lambda : 0.0);
        }
        // Nullraum über das Kreuzprodukt zweier Zeilen (das größte ist am genauesten).
        double v[3] = {};
        double vn = -1.0;
        for (auto [r0, r1] : {std::pair{0, 1}, std::pair{0, 2}, std::pair{1, 2}}) {
            const double w[3] = {n[r0][1] * n[r1][2] - n[r0][2] * n[r1][1], n[r0][2] * n[r1][0] - n[r0][0] * n[r1][2],
                                 n[r0][0] * n[r1][1] - n[r0][1] * n[r1][0]};
            const double wn = w[0] * w[0] + w[1] * w[1] + w[2] * w[2];
            if (wn > vn) {
                vn = wn;
                std::copy(w, w + 3, v);
            }
        }
        if (vn <= 1e-30) continue;
        if (4.0 * v[0] * v[2] - v[1] * v[1] > 0.0) {
            std::copy(v, v + 3, best);
            found = true;
            break;
        }
    }
    if (!found) return {};
    const double A = best[0], B = best[1], C = best[2];
    const double D = t[0][0] * A + t[0][1] * B + t[0][2] * C;
    const double E = t[1][0] * A + t[1][1] * B + t[1][2] * C;
    const double F = t[2][0] * A + t[2][1] * B + t[2][2] * C;
    const double den = 4.0 * A * C - B * B;
    if (den <= 1e-15) return {};
    const double x0 = (B * E - 2.0 * C * D) / den;
    const double y0 = (B * D - 2.0 * A * E) / den;
    const double f0 = A * x0 * x0 + B * x0 * y0 + C * y0 * y0 + D * x0 + E * y0 + F;
    const double theta = 0.5 * std::atan2(B, A - C);
    const double ct = std::cos(theta), st = std::sin(theta);
    const double la = A * ct * ct + B * ct * st + C * st * st;
    const double lb = A * st * st - B * ct * st + C * ct * ct;
    if (-f0 / la <= 0.0 || -f0 / lb <= 0.0) return {};
    double ra = std::sqrt(-f0 / la) * scale;
    double rb = std::sqrt(-f0 / lb) * scale;
    P du{static_cast<float>(ct), static_cast<float>(st)};
    if (rb > ra) {
        std::swap(ra, rb);
        du = perp(du);
    }
    Ellipse e;
    e.center = {static_cast<float>(x0 * scale + m.x), static_cast<float>(y0 * scale + m.y)};
    e.u = du * static_cast<float>(ra);
    e.v = perp(du) * static_cast<float>(rb);
    e.ok = std::isfinite(e.center.x) && std::isfinite(e.center.y) && ra > 0.5;
    return e;
}

/// Ersatz, falls der direkte Fit scheitert: Momente des nach Bogenlänge abgetasteten Rings.
Ellipse ellipseFromMoments(const std::vector<P>& ring) {
    std::vector<P> closedRing = ring;
    closedRing.push_back(ring.front());
    const float total = pathLength(closedRing);
    if (total <= 0.0f) return {};
    constexpr int kSamples = 96;
    std::vector<P> samples;
    size_t seg = 0;
    float segStart = 0.0f;
    for (int i = 0; i < kSamples; ++i) {
        const float s = total * static_cast<float>(i) / kSamples;
        while (seg + 2 < closedRing.size() && segStart + dist(closedRing[seg], closedRing[seg + 1]) < s) {
            segStart += dist(closedRing[seg], closedRing[seg + 1]);
            ++seg;
        }
        const float l = dist(closedRing[seg], closedRing[seg + 1]);
        const float t = l > 0.0f ? std::clamp((s - segStart) / l, 0.0f, 1.0f) : 0.0f;
        samples.push_back(closedRing[seg] + (closedRing[seg + 1] - closedRing[seg]) * t);
    }
    const P c = centroid(samples);
    float xx = 0.0f, xy = 0.0f, yy = 0.0f;
    for (P p : samples) {
        const P d = p - c;
        xx += d.x * d.x;
        xy += d.x * d.y;
        yy += d.y * d.y;
    }
    xx /= kSamples;
    xy /= kSamples;
    yy /= kSamples;
    const float theta = 0.5f * std::atan2(2.0f * xy, xx - yy);
    const float mid = 0.5f * (xx + yy);
    const float diff = std::sqrt(0.25f * (xx - yy) * (xx - yy) + xy * xy);
    const float l1 = mid + diff;
    const float l2 = std::max(0.0f, mid - diff);
    const P du{std::cos(theta), std::sin(theta)};
    return {c, du * std::sqrt(2.0f * l1), perp(du) * std::sqrt(2.0f * l2), l1 > 0.0f};
}

/// Näherung des Abstands eines Punkts zur Ellipse.
float ellipseDistance(const Ellipse& e, P p) {
    const float a = len(e.u);
    const float b = std::max(len(e.v), 1e-3f);
    const P d = p - e.center;
    const float x = dot(d, e.u) / a;
    const float y = dot(d, e.v) / b;
    const float k = std::sqrt((x / a) * (x / a) + (y / b) * (y / b));
    if (k < 1e-6f) return b;
    return std::abs(k - 1.0f) * std::sqrt(x * x + y * y) / k;
}

/// Ecken eines geschlossenen Rings (Douglas-Peucker ab dem Punkt am weitesten von der Mitte, dann schwache Ecken
/// und zu nahe Ecken entfernen).
std::vector<P> ringCorners(const std::vector<P>& ring, float eps, float minEdge) {
    const P c = centroid(ring);
    size_t start = 0;
    for (size_t i = 1; i < ring.size(); ++i) {
        if (dist(ring[i], c) > dist(ring[start], c)) start = i;
    }
    std::vector<P> rotated;
    rotated.reserve(ring.size() + 1);
    for (size_t i = 0; i <= ring.size(); ++i) rotated.push_back(ring[(start + i) % ring.size()]);
    std::vector<P> corners;
    const std::vector<size_t> idx = simplify(rotated, eps);
    for (size_t i = 0; i + 1 < idx.size(); ++i) corners.push_back(rotated[idx[i]]);
    // Schwache Ecken (fast geradeaus) und zu kurze Kanten entfernen, bis keine mehr da sind.
    constexpr float kMinTurn = 22.0f * kPi / 180.0f;
    while (corners.size() > 3) {
        size_t weakest = corners.size();
        float weakestTurn = kMinTurn;
        for (size_t i = 0; i < corners.size(); ++i) {
            const P prev = corners[(i + corners.size() - 1) % corners.size()];
            const P next = corners[(i + 1) % corners.size()];
            float t = turn(prev, corners[i], next);
            if (dist(prev, corners[i]) < minEdge) t = std::min(t, kMinTurn * 0.5f);
            if (t < weakestTurn) {
                weakestTurn = t;
                weakest = i;
            }
        }
        if (weakest == corners.size()) break;
        corners.erase(corners.begin() + static_cast<std::ptrdiff_t>(weakest));
    }
    return corners;
}

/// Ordnet die Ecken so, dass die dem Strichanfang nächste vorne steht (Druckverlauf passt dann zum Original).
void startNear(std::vector<P>& corners, P start) {
    size_t best = 0;
    for (size_t i = 1; i < corners.size(); ++i) {
        if (dist(corners[i], start) < dist(corners[best], start)) best = i;
    }
    std::rotate(corners.begin(), corners.begin() + static_cast<std::ptrdiff_t>(best), corners.end());
}

bool circumcircle(P a, P b, P c, P& center, float& radius) {
    const float d = 2.0f * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y));
    const float scale = std::max({dist(a, b), dist(b, c), dist(a, c), 1.0f});
    if (std::abs(d) < 1e-4f * scale * scale) return false;
    const float a2 = dot(a, a), b2 = dot(b, b), c2 = dot(c, c);
    center = {(a2 * (b.y - c.y) + b2 * (c.y - a.y) + c2 * (a.y - b.y)) / d,
              (a2 * (c.x - b.x) + b2 * (a.x - c.x) + c2 * (b.x - a.x)) / d};
    radius = dist(center, a);
    return radius < 1e5f;
}

float wrapPositive(float angle) {
    angle = std::fmod(angle, kTwoPi);
    return angle < 0.0f ? angle + kTwoPi : angle;
}

void appendSegment(std::vector<P>& out, P a, P b, float step) {
    const int n = std::max(1, static_cast<int>(std::ceil(dist(a, b) / step)));
    for (int i = 1; i <= n; ++i) out.push_back(a + (b - a) * (static_cast<float>(i) / static_cast<float>(n)));
}

QuickShape regularPolygon(const QuickShape& shape, int corners) {
    const P c = centroid(shape.points);
    float radius = 0.0f;
    for (P p : shape.points) radius += dist(p, c);
    radius /= static_cast<float>(shape.points.size());
    const float direction = signedArea(shape.points) < 0.0f ? -1.0f : 1.0f;
    const float start = std::atan2(shape.points[0].y - c.y, shape.points[0].x - c.x);
    QuickShape out = shape;
    for (int k = 0; k < corners; ++k) {
        const float angle = start + direction * kTwoPi * static_cast<float>(k) / static_cast<float>(corners);
        out.points[static_cast<size_t>(k)] = c + P{std::cos(angle), std::sin(angle)} * radius;
    }
    return out;
}

}  // namespace

bool QuickShape::isClosed() const {
    switch (type) {
        case ShapeType::Ellipse:
        case ShapeType::Circle:
        case ShapeType::Triangle:
        case ShapeType::Quad:
            return true;
        case ShapeType::Polyline:
            return closed;
        default:
            return false;
    }
}

QuickShape recognizeShape(const std::vector<ShapePoint>& input) {
    std::vector<P> pts;
    for (P p : input) {
        if (pts.empty() || dist(pts.back(), p) >= 0.5f) pts.push_back(p);
    }
    if (pts.size() < 3) return {};
    float minX = pts[0].x, maxX = minX, minY = pts[0].y, maxY = minY;
    for (P p : pts) {
        minX = std::min(minX, p.x);
        maxX = std::max(maxX, p.x);
        minY = std::min(minY, p.y);
        maxY = std::max(maxY, p.y);
    }
    const float diag = std::hypot(maxX - minX, maxY - minY);
    const float total = pathLength(pts);
    if (total < kMinLength || diag < kMinLength * 0.5f) return {};
    const P first = pts.front();

    // Geschlossen? Ende nahe am Anfang, oder der Strich läuft über den Anfang hinaus (dann dort abschneiden).
    bool closed = dist(first, pts.back()) < 0.15f * total;
    if (!closed) {
        float s = 0.0f;
        size_t best = 0;
        float bestDist = 1e30f;
        for (size_t i = 1; i < pts.size(); ++i) {
            s += dist(pts[i - 1], pts[i]);
            if (s > 0.6f * total && dist(pts[i], first) < bestDist) {
                bestDist = dist(pts[i], first);
                best = i;
            }
        }
        if (best > 0 && bestDist < 0.06f * total && pathLength({pts.begin() + static_cast<std::ptrdiff_t>(best), pts.end()}) < 0.3f * total) {
            closed = true;
            pts.resize(best + 1);
        }
    }

    if (!closed) {
        const P last = pts.back();
        const float chord = dist(first, last);
        float maxDev = 0.0f;
        double sum = 0.0;
        for (P p : pts) {
            const float d = segmentDistance(p, first, last);
            maxDev = std::max(maxDev, d);
            sum += static_cast<double>(d) * d;
        }
        const float rmsDev = static_cast<float>(std::sqrt(sum / static_cast<double>(pts.size())));
        if (chord > 0.0f && maxDev < 0.07f * chord && rmsDev < 0.03f * chord) {
            return {ShapeType::Line, {first, last}};
        }

        const float eps = std::max(1.5f, 0.04f * diag);
        const std::vector<size_t> idx = simplify(pts, eps);
        float sharpest = 0.0f;
        for (size_t i = 1; i + 1 < idx.size(); ++i) sharpest = std::max(sharpest, turn(pts[idx[i - 1]], pts[idx[i]], pts[idx[i + 1]]));

        // Bogen: Kreis passt, der Strich dreht stetig in eine Richtung und hat keine echten Ecken.
        const Circle circle = fitCircle(pts);
        if (circle.ok && sharpest < 65.0f * kPi / 180.0f) {
            double err = 0.0;
            float sweep = 0.0f;
            float absSweep = 0.0f;
            float prev = std::atan2(pts[0].y - circle.center.y, pts[0].x - circle.center.x);
            for (size_t i = 0; i < pts.size(); ++i) {
                const float d = dist(pts[i], circle.center) - circle.radius;
                err += static_cast<double>(d) * d;
                if (i == 0) continue;
                const float angle = std::atan2(pts[i].y - circle.center.y, pts[i].x - circle.center.x);
                float delta = angle - prev;
                if (delta > kPi) delta -= kTwoPi;
                if (delta < -kPi) delta += kTwoPi;
                sweep += delta;
                absSweep += std::abs(delta);
                prev = angle;
            }
            const float rms = static_cast<float>(std::sqrt(err / static_cast<double>(pts.size())));
            const float degrees = std::abs(sweep) * 180.0f / kPi;
            if (rms < 0.045f * circle.radius && std::abs(sweep) > 0.9f * absSweep && degrees > 20.0f && degrees < 340.0f) {
                // Mittlerer Punkt: der Punkt bei halber Strichlänge, auf den Kreis gelegt.
                float s = 0.0f;
                P mid = pts[pts.size() / 2];
                for (size_t i = 1; i < pts.size(); ++i) {
                    s += dist(pts[i - 1], pts[i]);
                    if (s >= total * 0.5f) {
                        mid = pts[i];
                        break;
                    }
                }
                mid = circle.center + unit(mid - circle.center) * circle.radius;
                return {ShapeType::Arc, {first, mid, last}};
            }
        }

        if (idx.size() == 2) return {ShapeType::Line, {first, last}};
        if (idx.size() - 1 <= 8) {
            QuickShape shape{ShapeType::Polyline, {}};
            for (size_t i : idx) shape.points.push_back(pts[i]);
            return shape;
        }
        return {};
    }

    std::vector<P> ring = pts;
    if (ring.size() > 3 && dist(ring.front(), ring.back()) < 0.5f) ring.pop_back();
    if (ring.size() < 6) return {};

    Ellipse ellipse = fitEllipse(ring);
    if (!ellipse.ok) ellipse = ellipseFromMoments(ring);
    float ellipseRms = 1e30f;
    if (ellipse.ok) {
        double sum = 0.0;
        for (P p : ring) {
            const float d = ellipseDistance(ellipse, p);
            sum += static_cast<double>(d) * d;
        }
        ellipseRms = static_cast<float>(std::sqrt(sum / static_cast<double>(ring.size())));
    }
    const float ellipseSize = ellipse.ok ? std::sqrt(len(ellipse.u) * std::max(len(ellipse.v), 1e-3f)) : 0.0f;
    const bool ellipseOk = ellipse.ok && ellipseRms < 0.06f * ellipseSize && len(ellipse.v) > 0.04f * len(ellipse.u) &&
                           len(ellipse.u) < 2.0f * diag;

    std::vector<P> corners = ringCorners(ring, std::max(1.5f, 0.05f * diag), 0.08f * diag);
    float polyRms = corners.size() >= 3 ? rmsPolylineDistance(ring, corners, true) : 1e30f;
    // Lücke oder Überschuss am Schluss erzeugen gern eine Scheinecke: Ecken weglassen, solange die Form kaum leidet.
    while (corners.size() > 3 && polyRms < 0.035f * diag) {
        size_t best = corners.size();
        float bestRms = 1e30f;
        for (size_t i = 0; i < corners.size(); ++i) {
            std::vector<P> fewer = corners;
            fewer.erase(fewer.begin() + static_cast<std::ptrdiff_t>(i));
            const float rms = rmsPolylineDistance(ring, fewer, true);
            if (rms < bestRms) {
                bestRms = rms;
                best = i;
            }
        }
        if (best == corners.size() || bestRms > polyRms + 0.006f * diag || bestRms > 0.03f * diag) break;
        corners.erase(corners.begin() + static_cast<std::ptrdiff_t>(best));
        polyRms = bestRms;
    }
    const bool polyOk = polyRms < 0.035f * diag;

    if (polyOk && (corners.size() == 3 || corners.size() == 4) && (!ellipseOk || polyRms < ellipseRms)) {
        startNear(corners, first);
        return {corners.size() == 3 ? ShapeType::Triangle : ShapeType::Quad, corners};
    }
    if (ellipseOk) {
        QuickShape shape{ShapeType::Ellipse, {}};
        P v = ellipse.v;
        // Laufrichtung des Pfads wie gezeichnet.
        if ((signedArea(ring) < 0.0f) != (cross(ellipse.u, v) < 0.0f)) v = v * -1.0f;
        shape.points = {ellipse.center, ellipse.center + ellipse.u, ellipse.center + v};
        const P d = first - ellipse.center;
        shape.startAngle = std::atan2(dot(d, v) / std::max(dot(v, v), 1e-6f), dot(d, ellipse.u) / dot(ellipse.u, ellipse.u));
        return shape;
    }
    if (polyOk && corners.size() >= 3 && corners.size() <= 10) {
        startNear(corners, first);
        QuickShape shape{ShapeType::Polyline, corners};
        shape.closed = true;
        return shape;
    }
    return {};
}

bool hasPerfectShape(ShapeType type) {
    switch (type) {
        case ShapeType::Line:
        case ShapeType::Polyline:
        case ShapeType::Ellipse:
        case ShapeType::Triangle:
        case ShapeType::Quad:
            return true;
        default:
            return false;
    }
}

QuickShape perfectShape(const QuickShape& shape) {
    QuickShape out = shape;
    switch (shape.type) {
        case ShapeType::Line: {
            const P d = shape.points[1] - shape.points[0];
            const float angle = snapAngle(std::atan2(d.y, d.x));
            out.points[1] = shape.points[0] + P{std::cos(angle), std::sin(angle)} * len(d);
            break;
        }
        case ShapeType::Polyline:
            if (shape.closed) break;  // Schließen und Einrasten widersprechen sich
            for (size_t i = 1; i < shape.points.size(); ++i) {
                const P d = shape.points[i] - shape.points[i - 1];
                const float angle = snapAngle(std::atan2(d.y, d.x));
                out.points[i] = out.points[i - 1] + P{std::cos(angle), std::sin(angle)} * len(d);
            }
            break;
        case ShapeType::Ellipse: {
            const P c = shape.points[0];
            const P u = shape.points[1] - c;
            const P v = shape.points[2] - c;
            const float r = 0.5f * (len(u) + len(v));
            out.type = ShapeType::Circle;
            out.points[1] = c + unit(u) * r;
            out.points[2] = c + unit(v) * r;
            break;
        }
        case ShapeType::Triangle:
            out = regularPolygon(shape, 3);
            break;
        case ShapeType::Quad:
            out = regularPolygon(shape, 4);
            break;
        default:
            break;
    }
    return out;
}

ShapePoint shapeCenter(const QuickShape& shape) {
    if (shape.points.empty()) return {};
    if (shape.type == ShapeType::Ellipse || shape.type == ShapeType::Circle) return shape.points[0];
    return centroid(shape.points);
}

ShapePoint shapeAnchor(const QuickShape& shape) {
    if (shape.points.empty()) return {};
    return shape.isClosed() ? shapeCenter(shape) : shape.points[0];
}

QuickShape transformShape(const QuickShape& shape, ShapePoint anchor, float scale, float angle) {
    QuickShape out = shape;
    for (P& p : out.points) p = anchor + rotate(p - anchor, angle) * scale;
    return out;
}

std::vector<ShapePoint> shapePath(const QuickShape& shape, float step) {
    step = std::max(step, 0.25f);
    std::vector<P> out;
    if (shape.points.empty()) return out;
    switch (shape.type) {
        case ShapeType::None:
            break;
        case ShapeType::Line:
        case ShapeType::Polyline:
        case ShapeType::Triangle:
        case ShapeType::Quad: {
            out.push_back(shape.points[0]);
            for (size_t i = 1; i < shape.points.size(); ++i) appendSegment(out, shape.points[i - 1], shape.points[i], step);
            if (shape.isClosed()) appendSegment(out, shape.points.back(), shape.points[0], step);
            break;
        }
        case ShapeType::Ellipse:
        case ShapeType::Circle: {
            const P c = shape.points[0];
            const P u = shape.points[1] - c;
            const P v = shape.points[2] - c;
            const float a = len(u), b = len(v);
            const float h = (a - b) * (a - b) / std::max((a + b) * (a + b), 1e-6f);
            const float perimeter = kPi * (a + b) * (1.0f + 3.0f * h / (10.0f + std::sqrt(4.0f - 3.0f * h)));
            const int n = std::max(24, static_cast<int>(std::ceil(perimeter / step)));
            for (int i = 0; i <= n; ++i) {
                const float t = shape.startAngle + kTwoPi * static_cast<float>(i) / static_cast<float>(n);
                out.push_back(c + u * std::cos(t) + v * std::sin(t));
            }
            break;
        }
        case ShapeType::Arc: {
            const P a = shape.points[0], m = shape.points[1], b = shape.points[2];
            P center;
            float radius = 0.0f;
            if (!circumcircle(a, m, b, center, radius)) {
                out.push_back(a);
                appendSegment(out, a, m, step);
                appendSegment(out, m, b, step);
                break;
            }
            const float a0 = std::atan2(a.y - center.y, a.x - center.x);
            const float toEnd = wrapPositive(std::atan2(b.y - center.y, b.x - center.x) - a0);
            const float toMid = wrapPositive(std::atan2(m.y - center.y, m.x - center.x) - a0);
            const float sweep = toMid <= toEnd ? toEnd : toEnd - kTwoPi;
            const int n = std::max(8, static_cast<int>(std::ceil(std::abs(sweep) * radius / step)));
            for (int i = 0; i <= n; ++i) {
                const float t = a0 + sweep * static_cast<float>(i) / static_cast<float>(n);
                out.push_back(center + P{std::cos(t), std::sin(t)} * radius);
            }
            break;
        }
    }
    return out;
}

std::vector<ShapePoint> shapeHandles(const QuickShape& shape) {
    if (shape.type == ShapeType::Ellipse || shape.type == ShapeType::Circle) {
        const P c = shape.points[0];
        const P u = shape.points[1] - c;
        const P v = shape.points[2] - c;
        return {c + u, c + v, c - u, c - v};
    }
    return shape.points;
}

QuickShape moveShapeHandle(const QuickShape& shape, size_t index, ShapePoint to) {
    QuickShape out = shape;
    if (shape.type == ShapeType::Ellipse || shape.type == ShapeType::Circle) {
        if (index > 3) return out;
        const P c = shape.points[0];
        const P u = shape.points[1] - c;
        const P v = shape.points[2] - c;
        const float orient = cross(u, v) < 0.0f ? -1.0f : 1.0f;
        const float sign = index < 2 ? 1.0f : -1.0f;
        P dragged = (to - c) * sign;
        if (len(dragged) < 1.0f) dragged = unit(dragged);
        P nu, nv;
        if (index % 2 == 0) {  // Achse u
            nu = dragged;
            const float vl = shape.type == ShapeType::Circle ? len(nu) : len(v);
            nv = perp(unit(nu)) * (vl * orient);
        } else {
            nv = dragged;
            const float ul = shape.type == ShapeType::Circle ? len(nv) : len(u);
            nu = perp(unit(nv)) * (-orient * ul);
        }
        // Drehung der Achsen verschiebt den Startpunkt sonst nicht mit: den Parameter beibehalten genügt.
        out.points[1] = c + nu;
        out.points[2] = c + nv;
        return out;
    }
    if (index < out.points.size()) out.points[index] = to;
    return out;
}

}  // namespace atelier
