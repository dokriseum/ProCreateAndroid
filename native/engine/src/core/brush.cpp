#include "atelier/brush.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;

float clampPressure(float pressure) {
    return std::clamp(pressure, 0.0f, 1.0f);
}

/// Winkel von a nach b über den kürzeren Weg interpoliert.
float lerpAngle(float a, float b, float t) {
    float delta = std::remainder(b - a, 2.0f * kPi);
    return a + delta * t;
}

}  // namespace

float StrokeRandom::next() {
    // SplitMix64: schnell, gut verteilt und auf allen Plattformen bitgleich.
    uint64_t z = (state_ += 0x9E3779B97F4A7C15ull);
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    z ^= z >> 31;
    return static_cast<float>(z >> 40) / static_cast<float>(1ull << 24);
}

float StrokeBuilder::diameterFor(float pressure) const {
    const float ratio = brush_.minDiameterRatio + (1.0f - brush_.minDiameterRatio) * clampPressure(pressure);
    return brush_.maxDiameter * ratio;
}

float StrokeBuilder::spacingFor(float pressure) const {
    return std::max(kMinSpacingPx, brush_.spacing * diameterFor(pressure));
}

float StrokeBuilder::nextSpacing(float pressure) {
    float spacing = spacingFor(pressure);
    if (brush_.spacingJitter > 0.0f) spacing *= 1.0f + brush_.spacingJitter * random_.nextSigned();
    return std::max(kMinSpacingPx, spacing);
}

void StrokeBuilder::emit(StrokePoint point, float direction, std::vector<rhi::DabInstance>& out) {
    const BrushParams& b = brush_;
    const float diameter = diameterFor(point.pressure);
    int32_t count = std::clamp(b.count, 1, BrushParams::kMaxCount);
    if (count > 1 && b.countJitter > 0.0f) {
        count -= static_cast<int32_t>(std::lround(random_.next() * b.countJitter * static_cast<float>(count - 1)));
    }
    const float base = b.shapeInput == ShapeInput::Azimuth ? point.azimuth : direction;
    const float cosDir = std::cos(direction);
    const float sinDir = std::sin(direction);
    const float roundness = std::clamp(b.roundness, BrushParams::kMinRoundness, 1.0f);

    for (int32_t i = 0; i < count; ++i) {
        rhi::DabInstance dab{point.x, point.y, diameter * 0.5f, b.flow};
        if (b.jitterLateral > 0.0f) {
            const float offset = random_.nextSigned() * b.jitterLateral * diameter;
            dab.x -= sinDir * offset;
            dab.y += cosDir * offset;
        }
        if (b.jitterLinear > 0.0f) {
            const float offset = random_.nextSigned() * b.jitterLinear * diameter;
            dab.x += cosDir * offset;
            dab.y += sinDir * offset;
        }
        dab.angle = startAngle_ + b.rotation * base;
        if (b.scatter > 0.0f) dab.angle += b.scatter * kPi * random_.nextSigned();
        dab.scaleX = b.flipX ? -1.0f : 1.0f;
        dab.scaleY = (b.flipY ? -1.0f : 1.0f) * roundness;

        if (b.grain != 0) {
            float depth = b.grainDepth;
            if (b.grainDepthJitter > 0.0f) depth *= 1.0f - b.grainDepthJitter * random_.next();
            dab.depth = std::clamp(std::max(depth, b.grainDepthMin), 0.0f, 1.0f);
            // Körnungskoordinate eines Pixels p = grain + Drehung(grainAngle)·(p − Dabmitte), siehe rhi::DabInstance.
            if (b.grainMode == GrainMode::Moving) {
                const float stay = 1.0f - std::clamp(b.grainMovement, 0.0f, 1.0f);
                dab.grainX = stay * dab.x + grainOffsetX_;
                dab.grainY = stay * dab.y + grainOffsetY_;
                dab.grainAngle = b.grainRotation * direction;
            } else {
                dab.grainX = dab.x + grainOffsetX_;
                dab.grainY = dab.y + grainOffsetY_;
            }
        }
        out.push_back(dab);
    }
}

void StrokeBuilder::begin(StrokePoint point, std::vector<rhi::DabInstance>& out, uint64_t seed) {
    active_ = true;
    last_ = point;
    random_ = StrokeRandom(seed);
    direction_ = 0.0f;
    startAngle_ = brush_.randomized ? random_.next() * 2.0f * kPi : 0.0f;
    grainOffsetX_ = 0.0f;
    grainOffsetY_ = 0.0f;
    if (brush_.grain != 0 && brush_.grainOffsetJitter > 0.0f) {
        grainOffsetX_ = random_.next() * brush_.grainOffsetJitter * kGrainOffsetRange;
        grainOffsetY_ = random_.next() * brush_.grainOffsetJitter * kGrainOffsetRange;
    }
    emit(point, direction_, out);
    distanceToNext_ = nextSpacing(point.pressure);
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
        last_.azimuth = point.azimuth;
        return;
    }
    direction_ = std::atan2(dy, dx);

    float travelled = 0.0f;
    while (distanceToNext_ <= length - travelled) {
        travelled += distanceToNext_;
        const float t = travelled / length;
        const StrokePoint dab{last_.x + dx * t, last_.y + dy * t,
                              last_.pressure + (point.pressure - last_.pressure) * t,
                              lerpAngle(last_.azimuth, point.azimuth, t)};
        emit(dab, direction_, out);
        distanceToNext_ = nextSpacing(dab.pressure);
    }
    distanceToNext_ -= length - travelled;
    last_ = point;
}

}  // namespace atelier
