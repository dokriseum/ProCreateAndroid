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

/// Wirkung einer Geschwindigkeits-Kopplung (§3.9): positiv = schnell weniger, negativ = langsam weniger.
float speedFactor(float amount, float speed) {
    if (amount == 0.0f) return 1.0f;
    const float s = std::clamp(speed, 0.0f, 1.0f);
    const float q = amount > 0.0f ? s : 1.0f - s;
    return std::max(0.0f, 1.0f - std::min(std::abs(amount), 1.0f) * q);
}

struct Hsv {
    float h = 0.0f;  ///< 0..1
    float s = 0.0f;
    float v = 0.0f;
};

Hsv toHsv(const rhi::Color& c) {
    const float mx = std::max({c.r, c.g, c.b});
    const float mn = std::min({c.r, c.g, c.b});
    const float d = mx - mn;
    Hsv out{0.0f, mx > 0.0f ? d / mx : 0.0f, mx};
    if (d > 0.0f) {
        float h;
        if (mx == c.r) h = std::fmod((c.g - c.b) / d, 6.0f);
        else if (mx == c.g) h = (c.b - c.r) / d + 2.0f;
        else h = (c.r - c.g) / d + 4.0f;
        out.h = h / 6.0f;
        if (out.h < 0.0f) out.h += 1.0f;
    }
    return out;
}

rhi::Color fromHsv(Hsv hsv, float alpha) {
    const float h = (hsv.h - std::floor(hsv.h)) * 6.0f;
    const float s = std::clamp(hsv.s, 0.0f, 1.0f);
    const float v = std::clamp(hsv.v, 0.0f, 1.0f);
    const float c = v * s;
    const float x = c * (1.0f - std::abs(std::fmod(h, 2.0f) - 1.0f));
    const float m = v - c;
    float r = 0.0f, g = 0.0f, b = 0.0f;
    switch (static_cast<int>(h) % 6) {
        case 0: r = c; g = x; break;
        case 1: r = x; g = c; break;
        case 2: g = c; b = x; break;
        case 3: g = x; b = c; break;
        case 4: r = x; b = c; break;
        default: r = c; b = x; break;
    }
    return {r + m, g + m, b + m, alpha};
}

rhi::Color mixColor(const rhi::Color& a, const rhi::Color& b, float t) {
    t = std::clamp(t, 0.0f, 1.0f);
    return {a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t, a.a};
}

/// Schwankung von Farbton, Sättigung, Helligkeit und Dunkelheit (§3.8); Zufall nur für aktive Anteile.
void jitterHsv(Hsv& hsv, const ColorJitter& j, StrokeRandom& random) {
    if (j.hue > 0.0f) hsv.h += 0.5f * std::min(j.hue, 1.0f) * random.nextSigned();
    if (j.saturation > 0.0f) hsv.s *= 1.0f - std::min(j.saturation, 1.0f) * random.next();
    if (j.brightness > 0.0f) hsv.v += (1.0f - hsv.v) * std::min(j.brightness, 1.0f) * random.next();
    if (j.darkness > 0.0f) hsv.v *= 1.0f - std::min(j.darkness, 1.0f) * random.next();
}

}  // namespace

namespace {

template <typename T, size_t N>
void packFields(const T& value, float* out, float T::*const (&fields)[N]) {
    for (size_t i = 0; i < N; ++i) out[i] = value.*fields[i];
}

template <typename T, size_t N>
void unpackFields(const float* in, T& value, float T::*const (&fields)[N]) {
    for (size_t i = 0; i < N; ++i) value.*fields[i] = in[i];
}

constexpr float ColorJitter::*kJitterFields[] = {&ColorJitter::hue, &ColorJitter::saturation, &ColorJitter::brightness,
                                                 &ColorJitter::darkness, &ColorJitter::secondary};
constexpr float ColorResponse::*kResponseFields[] = {&ColorResponse::hue, &ColorResponse::saturation,
                                                     &ColorResponse::brightness, &ColorResponse::secondary};
constexpr float SpeedDynamics::*kSpeedFields[] = {&SpeedDynamics::size, &SpeedDynamics::opacity,
                                                  &SpeedDynamics::spacing, &SpeedDynamics::jitterSize,
                                                  &SpeedDynamics::jitterOpacity};
constexpr float WetMix::*kWetFields[] = {&WetMix::dilution, &WetMix::charge, &WetMix::attack, &WetMix::pull,
                                         &WetMix::grade,    &WetMix::blur,   &WetMix::blurJitter,
                                         &WetMix::wetnessJitter};

}  // namespace

void pack(const ColorDynamics& d, float* out) {
    packFields(d.stamp, out, kJitterFields);
    packFields(d.stroke, out + 5, kJitterFields);
    packFields(d.pressure, out + 10, kResponseFields);
    packFields(d.tilt, out + 14, kResponseFields);
    packFields(d.roll, out + 18, kResponseFields);
}

void unpack(const float* in, ColorDynamics& d) {
    unpackFields(in, d.stamp, kJitterFields);
    unpackFields(in + 5, d.stroke, kJitterFields);
    unpackFields(in + 10, d.pressure, kResponseFields);
    unpackFields(in + 14, d.tilt, kResponseFields);
    unpackFields(in + 18, d.roll, kResponseFields);
}

BrushParams lassoBrush(const BrushParams& brush, float lineWidth) {
    BrushParams line;
    line.maxDiameter = lineWidth;
    line.setMinDiameterRatio(1.0f);
    line.spacing = 0.25f;
    line.hardness = 1.0f;
    line.color = brush.color;
    line.opacity = brush.opacity;
    line.tool = brush.tool;
    line.smoothing = brush.smoothing;
    line.lasso = brush.lasso;
    line.paper = brush.paper;
    return line;
}

BrushParams secondaryFor(const BrushParams& primary) {
    BrushParams b = primary.secondary ? *primary.secondary : primary;
    b.maxDiameter = primary.maxDiameter;
    b.opacity = primary.opacity;
    b.color = primary.color;
    b.secondaryColor = primary.secondaryColor;
    b.tool = primary.tool;
    b.secondary = nullptr;
    return b;
}

void pack(const SpeedDynamics& d, float* out) { packFields(d, out, kSpeedFields); }
void unpack(const float* in, SpeedDynamics& d) { unpackFields(in, d, kSpeedFields); }
void pack(const WetMix& w, float* out) { packFields(w, out, kWetFields); }
void unpack(const float* in, WetMix& w) { unpackFields(in, w, kWetFields); }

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
            a.tilt + (b.tilt - a.tilt) * t, lerpAngle(a.roll, b.roll, t),
            a.speed + (b.speed - a.speed) * t};
}

rhi::Color StrokeBuilder::dabColor(const StrokePoint& point) {
    const ColorDynamics& d = brush_.colorDynamics;
    rhi::Color c = strokeColor_;
    if (d.stamp.secondary > 0.0f && random_.next() < d.stamp.secondary) c = brush_.secondaryColor;
    // Stifteingaben: q = 1 − Druck, Neigung (0 senkrecht … 1 flach), Drehung.
    const float qp = 1.0f - clampPressure(point.pressure);
    const float qt = std::clamp(std::abs(point.tilt) / (kPi * 0.5f), 0.0f, 1.0f);
    const float qr = (1.0f - std::cos(point.roll)) * 0.5f;
    const auto sum = [&](float ColorResponse::*field) {
        return d.pressure.*field * qp + d.tilt.*field * qt + d.roll.*field * qr;
    };
    c = mixColor(c, brush_.secondaryColor, sum(&ColorResponse::secondary));
    Hsv hsv = toHsv(c);
    hsv.h += 0.5f * sum(&ColorResponse::hue);
    hsv.s *= 1.0f - std::clamp(sum(&ColorResponse::saturation), 0.0f, 1.0f);
    hsv.v *= 1.0f - std::clamp(sum(&ColorResponse::brightness), 0.0f, 1.0f);
    jitterHsv(hsv, d.stamp, random_);
    return fromHsv(hsv, c.a);
}

float StrokeBuilder::diameterFor(const PenInput& pen) const {
    PenInput clamped = pen;
    clamped.pressure = clampPressure(pen.pressure);
    return brush_.maxDiameter * brush_.dynamics.size.factor(clamped);
}

float StrokeBuilder::spacingFor(float pressure) const {
    return std::max(kMinSpacingPx, brush_.spacing * diameterFor(pressure));
}

float StrokeBuilder::nextSpacing(float diameter, const StrokePoint& point) {
    const PenInput pen = point.pen();
    float spacing = std::max(kMinSpacingPx, brush_.spacing * diameter);
    // Geschwindigkeit (§3.9): bis zum Vierfachen bzw. bei negativem Wert langsam größer.
    if (brush_.speed.spacing != 0.0f) {
        const float s = std::clamp(point.speed, 0.0f, 1.0f);
        const float q = brush_.speed.spacing > 0.0f ? s : 1.0f - s;
        spacing *= 1.0f + 3.0f * std::min(std::abs(brush_.speed.spacing), 1.0f) * q;
    }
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
    const float diameter = diameterFor(pen) * size * speedFactor(b.speed.size, point.speed);
    // Deckkraft: Stift (§3.10), Geschwindigkeit (§3.9), Nassmischung (§3.7).
    alpha *= dyn.opacity.factor(pen) * speedFactor(b.speed.opacity, point.speed);
    const WetMix& wet = b.wetMix;
    if (wet.dilution > 0.0f) alpha *= 1.0f - 0.9f * std::clamp(wet.dilution * wetness_, 0.0f, 1.0f);
    if (wet.attack < 1.0f || dyn.attack.active()) alpha *= std::clamp(wet.attack * dyn.attack.factor(pen), 0.0f, 1.0f);
    alpha = std::min(alpha, 1.0f);
    // Nassmischung: Anteil der mitgenommenen Leinwandfarbe; mit Ladung geht die Farbe über die Strichlänge aus.
    float pickUp = 1.0f;
    float pickUpAlpha = 1.0f;
    if (b.wetPaint()) {
        float load = 1.0f;
        if (wet.charge > 0.0f) {
            load = std::clamp(1.0f - s / (b.maxDiameter * (2.0f + 60.0f * std::min(wet.charge, 1.0f))), 0.0f, 1.0f);
        }
        const float pull = std::clamp(wet.pull * wetness_, 0.0f, 1.0f);
        pickUp = 1.0f - (1.0f - pull) * load;
        pickUpAlpha = 1.0f - load;  // erst ohne Farbe zieht der Pinsel auch Transparenz mit
    }
    const bool blurred = wet.blur > 0.0f && (b.tool == BrushTool::Smudge || b.wetPaint());
    const bool colored = b.tool == BrushTool::Paint && b.colorDynamics.active();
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
        // Neue Schwankungen ziehen Zufall nur, wenn sie aktiv sind: bestehende Pinsel bleiben bitgleich.
        if (b.speed.jitterSize > 0.0f) dab.radius *= 1.0f - std::min(b.speed.jitterSize, 1.0f) * random_.next();
        if (b.speed.jitterOpacity > 0.0f) dab.opacity *= 1.0f - std::min(b.speed.jitterOpacity, 1.0f) * random_.next();
        if (colored) {
            const rhi::Color c = dabColor(point);
            dab.r = c.r;
            dab.g = c.g;
            dab.b = c.b;
            dab.tinted = 1.0f;
        }
        if (b.wetPaint()) {
            dab.mix = pickUp;
            dab.mixAlpha = pickUpAlpha;
        }
        if (blurred) {
            float blur = std::min(wet.blur, 1.0f) * dab.radius * 0.5f;
            if (wet.blurJitter > 0.0f) blur *= 1.0f - std::min(wet.blurJitter, 1.0f) * random_.next();
            dab.blur = blur;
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
    // Farbe und Nässe dieses Strichs (§3.7, §3.8).
    strokeColor_ = brush_.color;
    const ColorJitter& stroke = brush_.colorDynamics.stroke;
    if (brush_.tool == BrushTool::Paint && stroke.active()) {
        if (stroke.secondary > 0.0f) {
            strokeColor_ = mixColor(strokeColor_, brush_.secondaryColor, std::min(stroke.secondary, 1.0f) * random_.next());
        }
        Hsv hsv = toHsv(strokeColor_);
        jitterHsv(hsv, stroke, random_);
        strokeColor_ = fromHsv(hsv, strokeColor_.a);
    }
    wetness_ = 1.0f;
    if (brush_.wetMix.wetnessJitter > 0.0f) wetness_ -= std::min(brush_.wetMix.wetnessJitter, 1.0f) * random_.next();
    if (!taper().active()) emitStart(out);
}

void StrokeBuilder::emitStart(std::vector<rhi::DabInstance>& out) {
    started_ = true;
    distanceToNext_ = nextSpacing(emit(last_, direction_, 0.0f, out), last_);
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
        distanceToNext_ = nextSpacing(emit(dab, direction_, head_ + travelled, out), dab);
    }
    distanceToNext_ -= length - travelled;
    head_ += length;
    last_ = point;
}

}  // namespace atelier
