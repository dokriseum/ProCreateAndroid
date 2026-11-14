#include "atelier/modulation.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {
constexpr float kHalfPi = 1.57079632679f;
}

float Curve::operator()(float x) const {
    x = std::clamp(x, 0.0f, 1.0f);
    if (count < 2) return x;
    for (int32_t i = 1; i < count; ++i) {
        const float x0 = xy[2 * (i - 1)], y0 = xy[2 * (i - 1) + 1];
        const float x1 = xy[2 * i], y1 = xy[2 * i + 1];
        if (x <= x1 || i == count - 1) {
            return x1 > x0 ? y0 + (y1 - y0) * std::clamp((x - x0) / (x1 - x0), 0.0f, 1.0f) : y1;
        }
    }
    return xy[2 * (count - 1) + 1];
}

Curve Curve::of(const float* points, int32_t count) {
    Curve curve;
    if (points == nullptr || count < 2 || count > kMaxPoints) return curve;
    for (int32_t i = 0; i < count; ++i) {
        const float x = points[2 * i];
        const float y = points[2 * i + 1];
        if (!std::isfinite(x) || !std::isfinite(y)) return {};
        if (i > 0 && x < curve.xy[2 * (i - 1)]) return {};
        curve.xy[2 * i] = std::clamp(x, 0.0f, 1.0f);
        curve.xy[2 * i + 1] = std::clamp(y, 0.0f, 1.0f);
    }
    curve.count = count;
    return curve;
}

float Modulation::factor(const PenInput& pen) const {
    float f = 1.0f;
    if (pressure != 0.0f) {
        f *= 1.0f - std::clamp(pressure, 0.0f, 1.0f) * (1.0f - pressureCurve(pen.pressure));
    }
    if (tilt != 0.0f) {
        const float start = std::clamp(tiltAngle, 0.0f, kHalfPi - 1e-3f);
        const float q = std::clamp((std::fabs(pen.tilt) - start) / (kHalfPi - start), 0.0f, 1.0f);
        f *= 1.0f - std::clamp(tilt, -1.0f, 1.0f) * q;
    }
    if (roll != 0.0f) {
        f *= 1.0f - std::clamp(roll, -1.0f, 1.0f) * (1.0f - std::cos(pen.roll)) * 0.5f;
    }
    return std::max(f, 0.0f);
}

Modulation& PenDynamics::at(int32_t i) {
    switch (i) {
        case 0: return size;
        case 1: return flow;
        case 2: return roundness;
        case 3: return grainDepth;
        case 4: return spacingJitter;
        case 5: return jitterLateral;
        case 6: return jitterLinear;
        case 7: return scatter;
        case 8: return opacity;
        default: return attack;
    }
}

const char* PenDynamics::name(int32_t i) {
    static constexpr const char* kNames[kCount] = {"size",          "flow",          "roundness",    "grainDepth",
                                                   "spacingJitter", "jitterLateral", "jitterLinear", "scatter",
                                                   "opacity",       "attack"};
    return i >= 0 && i < kCount ? kNames[i] : "";
}

}  // namespace atelier
