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

StrokePoint interpolate(const StrokePoint& a, const StrokePoint& b, float t) {
    return {a.x + (b.x - a.x) * t,         a.y + (b.y - a.y) * t,
            a.pressure + (b.pressure - a.pressure) * t, lerpAngle(a.azimuth, b.azimuth, t),
            a.tilt + (b.tilt - a.tilt) * t, lerpAngle(a.roll, b.roll, t)};
}

float StrokeBuilder::diameterFor(const PenInput& pen) const {
    PenInput clamped = pen;
    clamped.pressure = clampPressure(pen.pressure);
    return brush_.maxDiameter * brush_.dynamics.size.factor(clamped);
}

float StrokeBuilder::spacingFor(float pressure) const {
    return std::max(kMinSpacingPx, brush_.spacing * diameterFor(pressure));
}

float StrokeBuilder::nextSpacing(float diameter, const PenInput& pen) {
    float spacing = std::max(kMinSpacingPx, brush_.spacing * diameter);
    const float jitter = brush_.spacingJitter * brush_.dynamics.spacingJitter.factor(pen);
    if (jitter > 0.0f) spacing *= 1.0f + std::min(jitter, 1.0f) * random_.nextSigned();
    return std::max(kMinSpacingPx, spacing);
}

float StrokeBuilder::emit(StrokePoint point, float direction, float s, std::vector<rhi::DabInstance>& out) {
    const BrushParams& b = brush_;
    // Verjüngung: zur Spitze hin kleiner und durchsichtiger, mit sanftem Übergang (Viertelsinus).
    float size = 1.0f;
    float alpha = 1.0f;
    const TaperParams& t = taper();
    const auto applyTaper = [&](float progress) {
        const float eased = std::sin(std::clamp(progress, 0.0f, 1.0f) * kPi * 0.5f);
        const float tipSize = 1.0f - std::clamp(t.size, 0.0f, 1.0f) * (1.0f - std::clamp(t.tip, 0.0f, 1.0f));
        size *= tipSize + (1.0f - tipSize) * eased;
        alpha *= 1.0f - std::clamp(t.opacity, 0.0f, 1.0f) * (1.0f - eased);
    };
    if (!fullSize_) {
        const float startLength = taperLength(t.start);
        if (startLength > 0.0f && s < startLength) applyTaper(s / startLength);
        if (ending_ && endLength_ > 0.0f && total_ - s < endLength_) applyTaper((total_ - s) / endLength_);
    }
    // Abfall (§3.1): linear über die Strichlänge ausblenden.
    if (b.fallOff > 0.0f) {
        const float length = b.maxDiameter * (1.0f + BrushParams::kFallOffDiameters * (1.0f - std::min(b.fallOff, 1.0f)));
        alpha *= std::clamp(1.0f - s / length, 0.0f, 1.0f);
    }
    const PenInput pen = point.pen();
    const PenDynamics& dyn = b.dynamics;
    const float diameter = diameterFor(pen) * size;
    const float flow = std::clamp(b.flow * dyn.flow.factor(pen), 0.0f, 1.0f);
    const float lateral = b.jitterLateral * dyn.jitterLateral.factor(pen);
    const float linear = b.jitterLinear * dyn.jitterLinear.factor(pen);
    const float scatter = b.scatter * dyn.scatter.factor(pen);
    int32_t count = std::clamp(b.count, 1, BrushParams::kMaxCount);
    if (count > 1 && b.countJitter > 0.0f) {
        count -= static_cast<int32_t>(std::lround(random_.next() * b.countJitter * static_cast<float>(count - 1)));
    }
    const float base = b.shapeInput == ShapeInput::Azimuth ? point.azimuth : direction;
    const float cosDir = std::cos(direction);
    const float sinDir = std::sin(direction);
    const float roundness = std::clamp(b.roundness * dyn.roundness.factor(pen), BrushParams::kMinRoundness, 1.0f);

    for (int32_t i = 0; i < count; ++i) {
        rhi::DabInstance dab{point.x, point.y, diameter * 0.5f, flow * alpha};
        // Wischen: Mischfaktor = Wischstärke × Druck (Spec 03 §5); die Wischstärke wirkt im Renderer.
        if (b.tool == BrushTool::Smudge) dab.opacity *= std::clamp(point.pressure, 0.0f, 1.0f);
        if (lateral > 0.0f) {
            const float offset = random_.nextSigned() * lateral * diameter;
            dab.x -= sinDir * offset;
            dab.y += cosDir * offset;
        }
        if (linear > 0.0f) {
            const float offset = random_.nextSigned() * linear * diameter;
            dab.x += cosDir * offset;
            dab.y += sinDir * offset;
        }
        dab.angle = startAngle_ + b.rotation * base;
        if (scatter > 0.0f) dab.angle += std::min(scatter, 1.0f) * kPi * random_.nextSigned();
        dab.scaleX = b.flipX ? -1.0f : 1.0f;
        dab.scaleY = (b.flipY ? -1.0f : 1.0f) * roundness;

        if (b.grain != 0) {
            float depth = b.grainDepth * dyn.grainDepth.factor(pen);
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
    return diameter;
}

void StrokeBuilder::begin(StrokePoint point, std::vector<rhi::DabInstance>& out, uint64_t seed, bool touch) {
    active_ = true;
    touch_ = touch;
    last_ = point;
    input_ = point;
    held_.clear();
    total_ = 0.0f;
    head_ = 0.0f;
    ending_ = false;
    fullSize_ = false;
    started_ = false;
    random_ = StrokeRandom(seed);
    direction_ = 0.0f;
    startAngle_ = brush_.randomized ? random_.next() * 2.0f * kPi : 0.0f;
    grainOffsetX_ = 0.0f;
    grainOffsetY_ = 0.0f;
    if (brush_.grain != 0 && brush_.grainOffsetJitter > 0.0f) {
        grainOffsetX_ = random_.next() * brush_.grainOffsetJitter * kGrainOffsetRange;
        grainOffsetY_ = random_.next() * brush_.grainOffsetJitter * kGrainOffsetRange;
    }
    if (!taper().active()) emitStart(out);
}

void StrokeBuilder::emitStart(std::vector<rhi::DabInstance>& out) {
    started_ = true;
    distanceToNext_ = nextSpacing(emit(last_, direction_, 0.0f, out), last_.pen());
}

void StrokeBuilder::moveTo(StrokePoint point, std::vector<rhi::DabInstance>& out) {
    if (!active_) {
        return;
    }
    const float length = std::hypot(point.x - input_.x, point.y - input_.y);
    if (length <= 0.0f) {
        // Stillstand: nur die Stift-Werte übernehmen.
        takePen(held_.empty() ? last_ : held_.back().point, point);
        takePen(input_, point);
        return;
    }
    total_ += length;
    input_ = point;
    held_.push_back({point, total_});
    release(total_ - taperLength(taper().end), false, out);
}

void StrokeBuilder::finish(std::vector<rhi::DabInstance>& out) {
    if (!active_) return;
    ending_ = true;
    endLength_ = std::min(taperLength(taper().end), total_);
    fullSize_ = !started_ && total_ <= 0.0f;  // ein Tipp: ein Punkt in voller Größe
    release(total_, true, out);
    ending_ = false;
    active_ = false;
}

void StrokeBuilder::flushPreview(std::vector<rhi::DabInstance>& out) {
    if (!active_) return;
    fullSize_ = !started_ && total_ <= 0.0f;
    release(total_, true, out);
}

void StrokeBuilder::release(float limit, bool unmovedStart, std::vector<rhi::DabInstance>& out) {
    if (!started_) {
        if (limit < 0.0f || (total_ <= 0.0f && !unmovedStart)) return;
        emitStart(out);
    }
    while (!held_.empty()) {
        const Held& next = held_.front();
        if (next.length <= limit) {
            walkTo(next.point, out);
            held_.pop_front();
            continue;
        }
        // Bis zur Grenze mitten im Stück laufen; der Rest bleibt zurück.
        const float segment = next.length - head_;
        if (limit > head_ && segment > 0.0f) {
            const float u = (limit - head_) / segment;
            walkTo(interpolate(last_, next.point, u), out);
        }
        break;
    }
}

void StrokeBuilder::walkTo(StrokePoint point, std::vector<rhi::DabInstance>& out) {
    const float dx = point.x - last_.x;
    const float dy = point.y - last_.y;
    const float length = std::hypot(dx, dy);
    if (length <= 0.0f) {
        takePen(last_, point);
        return;
    }
    direction_ = std::atan2(dy, dx);

    float travelled = 0.0f;
    while (distanceToNext_ <= length - travelled) {
        travelled += distanceToNext_;
        const float t = travelled / length;
        const StrokePoint dab = interpolate(last_, point, t);
        distanceToNext_ = nextSpacing(emit(dab, direction_, head_ + travelled, out), dab.pen());
    }
    distanceToNext_ -= length - travelled;
    head_ += length;
    last_ = point;
}

}  // namespace atelier
