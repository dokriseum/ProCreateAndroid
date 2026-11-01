#include "atelier/brush.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {

float clampPressure(float pressure) {
    return std::clamp(pressure, 0.0f, 1.0f);
}

}  // namespace

float StrokeBuilder::diameterFor(float pressure) const {
    const float ratio = brush_.minDiameterRatio + (1.0f - brush_.minDiameterRatio) * clampPressure(pressure);
    return brush_.maxDiameter * ratio;
}

float StrokeBuilder::spacingFor(float pressure) const {
    return std::max(kMinSpacingPx, brush_.spacing * diameterFor(pressure));
}

rhi::DabInstance StrokeBuilder::dabAt(StrokePoint point) const {
    return {point.x, point.y, diameterFor(point.pressure) * 0.5f, brush_.flow};
}

void StrokeBuilder::begin(StrokePoint point, std::vector<rhi::DabInstance>& out) {
    active_ = true;
    last_ = point;
    out.push_back(dabAt(point));
    distanceToNext_ = spacingFor(point.pressure);
}

void StrokeBuilder::moveTo(StrokePoint point, std::vector<rhi::DabInstance>& out) {
    if (!active_) {
        return;
    }
    const float dx = point.x - last_.x;
    const float dy = point.y - last_.y;
    const float length = std::hypot(dx, dy);
    if (length <= 0.0f) {
        last_.pressure = point.pressure;
        return;
    }

    float travelled = 0.0f;
    while (distanceToNext_ <= length - travelled) {
        travelled += distanceToNext_;
        const float t = travelled / length;
        const StrokePoint dab{last_.x + dx * t, last_.y + dy * t,
                              last_.pressure + (point.pressure - last_.pressure) * t};
        out.push_back(dabAt(dab));
        distanceToNext_ = spacingFor(dab.pressure);
    }
    distanceToNext_ -= length - travelled;
    last_ = point;
}

}  // namespace atelier
