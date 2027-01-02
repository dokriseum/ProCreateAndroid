#include "atelier/guides.h"

#include <cmath>

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;

SymmetryCopy rotation(float phi) {
    const float c = std::cos(phi), s = std::sin(phi);
    return {c, s, -s, c, false, phi};
}

/// Spiegelung an der Achse durch den Ursprung mit Winkel alpha.
SymmetryCopy reflection(float alpha) {
    const float c = std::cos(2.0f * alpha), s = std::sin(2.0f * alpha);
    return {c, s, s, -c, true, 2.0f * alpha};
}

ShapePoint unit(float x, float y) {
    const float l = std::hypot(x, y);
    return l > 1e-6f ? ShapePoint{x / l, y / l} : ShapePoint{1.0f, 0.0f};
}

ShapePoint polar(float angle) { return {std::cos(angle), std::sin(angle)}; }

}  // namespace

std::vector<SymmetryCopy> symmetryCopies(const GuideParams& p) {
    const float t = p.rotation;
    std::vector<SymmetryCopy> out;
    switch (p.symmetry) {
        case SymmetryMode::Vertical:
            out.push_back(p.rotational ? rotation(kPi) : reflection(t + kPi / 2.0f));
            break;
        case SymmetryMode::Horizontal:
            out.push_back(p.rotational ? rotation(kPi) : reflection(t));
            break;
        case SymmetryMode::Quadrant:
            if (p.rotational) {
                for (int k = 1; k < 4; ++k) out.push_back(rotation(kPi / 2.0f * static_cast<float>(k)));
            } else {
                out.push_back(reflection(t + kPi / 2.0f));
                out.push_back(reflection(t));
                out.push_back(rotation(kPi));
            }
            break;
        case SymmetryMode::Radial: {
            const int32_t n = p.radialSectors();
            const float sector = 2.0f * kPi / static_cast<float>(n);
            if (p.rotational) {
                for (int32_t k = 1; k < n; ++k) out.push_back(rotation(sector * static_cast<float>(k)));
            } else {
                // Segmente abwechselnd gespiegelt: Drehungen um je zwei Segmente, Spiegelachsen im Abstand eines Segments.
                for (int32_t k = 1; k < n / 2; ++k) out.push_back(rotation(2.0f * sector * static_cast<float>(k)));
                for (int32_t k = 0; k < n / 2; ++k) out.push_back(reflection(t + sector * static_cast<float>(k)));
            }
            break;
        }
    }
    return out;
}

rhi::DabInstance mirrorDab(const rhi::DabInstance& dab, const SymmetryCopy& copy, float ox, float oy) {
    rhi::DabInstance out = dab;
    const float x = dab.x - ox, y = dab.y - oy;
    out.x = ox + copy.a * x + copy.c * y;
    out.y = oy + copy.b * x + copy.d * y;
    if (copy.mirror) {
        out.angle = copy.angle - dab.angle;
        out.scaleY = -dab.scaleY;
    } else {
        out.angle = dab.angle + copy.angle;
    }
    return out;
}

std::vector<ShapePoint> assistDirections(const GuideParams& p, float x, float y) {
    std::vector<ShapePoint> out;
    const float t = p.rotation;
    switch (p.type) {
        case GuideType::Grid:
            out = {polar(t), polar(t + kPi / 2.0f)};
            break;
        case GuideType::Isometric:
            out = {polar(t + kPi / 6.0f), polar(t + 5.0f * kPi / 6.0f), polar(t + kPi / 2.0f)};
            break;
        case GuideType::Perspective: {
            for (const ShapePoint& vp : p.vanishing) {
                if (std::hypot(vp.x - x, vp.y - y) > 1.0f) out.push_back(unit(vp.x - x, vp.y - y));
            }
            // Bei 1 und 2 Punkten laufen Waagerechte (entlang des Horizonts) und Senkrechte nicht zusammen; bei 3 Punkten
            // übernimmt der dritte die Senkrechten.
            if (p.vanishing.size() < 3) {
                ShapePoint horizon = p.vanishing.size() == 2
                                         ? unit(p.vanishing[1].x - p.vanishing[0].x, p.vanishing[1].y - p.vanishing[0].y)
                                         : polar(t);
                out.push_back(horizon);
                out.push_back({-horizon.y, horizon.x});
            }
            break;
        }
        default:
            break;
    }
    return out;
}

void StrokeAssist::begin(const GuideParams& params, float x, float y, float decideDistance) {
    candidates_ = assistDirections(params, x, y);
    active_ = !candidates_.empty();
    decided_ = false;
    startX_ = x;
    startY_ = y;
    decide_ = decideDistance;
}

bool StrokeAssist::apply(float& x, float& y, bool final) {
    if (!active_) return true;
    if (!decided_) {
        const float dx = x - startX_, dy = y - startY_;
        const float dist = std::hypot(dx, dy);
        if (dist < decide_ && !(final && dist > 1e-3f)) {
            if (!final) return false;
            x = startX_;
            y = startY_;
            return true;
        }
        float best = -1.0f;
        for (const ShapePoint& c : candidates_) {
            const float score = std::abs(c.x * dx + c.y * dy) / dist;
            if (score > best) {
                best = score;
                dir_ = c;
            }
        }
        decided_ = true;
    }
    const float s = (x - startX_) * dir_.x + (y - startY_) * dir_.y;
    x = startX_ + dir_.x * s;
    y = startY_ + dir_.y * s;
    return true;
}

}  // namespace atelier
