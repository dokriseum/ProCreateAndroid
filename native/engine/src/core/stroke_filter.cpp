#include "atelier/stroke_filter.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;
/// Zeitschritt, wenn Zeitstempel fehlen oder gleich sind; große Lücken werden begrenzt.
constexpr float kMinStepSeconds = 0.001f;
constexpr float kMaxStepSeconds = 0.05f;

float distance(const StrokePoint& a, const StrokePoint& b) {
    return std::hypot(b.x - a.x, b.y - a.y);
}

/// Anteil, um den ein Tiefpass mit Zeitkonstante tau in dt nachzieht; tau 0 = sofort.
float follow(float dt, float tau) {
    return tau <= 0.0f ? 1.0f : 1.0f - std::exp(-dt / tau);
}

float lerpAngle(float a, float b, float t) {
    return a + std::remainder(b - a, 2.0f * kPi) * t;
}

}  // namespace

void StrokeFilter::begin(StrokePoint point, int64_t timestampNanos, std::vector<StrokePoint>& out) {
    lastNanos_ = timestampNanos;
    point.speed = 0.0f;
    raw_ = point;
    speed_ = 0.0f;
    streamLine_ = point;
    motion_ = point;
    window_.clear();
    window_.push_back({timestampNanos, point});
    ctrl_.assign(1, point);
    out.push_back(point);
}

StrokePoint StrokeFilter::filter(StrokePoint point, int64_t timestampNanos) {
    const float dt = std::clamp(static_cast<float>(timestampNanos - lastNanos_) * 1e-9f, kMinStepSeconds,
                                kMaxStepSeconds);
    lastNanos_ = std::max(lastNanos_, timestampNanos);

    // Geschwindigkeit (Spec 03 §3.9) aus den ungefilterten Punkten, geglättet gegen Ausreißer.
    const float travelled = std::hypot(point.x - raw_.x, point.y - raw_.y);
    raw_ = point;
    speed_ += (travelled / dt - speed_) * follow(dt, kSpeedSeconds);

    // StreamLine: Tiefpass auf Lage, getrennt auf Druck.
    const float a = follow(dt, params_.streamLine * kStreamLineSeconds);
    const float ap = follow(dt, params_.streamLinePressure * kStreamLineSeconds);
    streamLine_.x += (point.x - streamLine_.x) * a;
    streamLine_.y += (point.y - streamLine_.y) * a;
    streamLine_.pressure += (point.pressure - streamLine_.pressure) * ap;
    streamLine_.azimuth = lerpAngle(streamLine_.azimuth, point.azimuth, a);
    streamLine_.tilt += (point.tilt - streamLine_.tilt) * a;
    streamLine_.roll = lerpAngle(streamLine_.roll, point.roll, a);
    StrokePoint p = streamLine_;
    p.speed = std::clamp(speed_ / kFastSpeedPx, 0.0f, 1.0f);

    // Stabilisierung: Mittel über ein Zeitfenster; bei schnellen Strichen liegen die Punkte darin weiter
    // auseinander, das Mittel glättet also stärker.
    if (params_.stabilization > 0.0f) {
        const auto window = static_cast<int64_t>(params_.stabilization * kStabilizationSeconds * 1e9f);
        window_.push_back({timestampNanos, p});
        while (window_.size() > 1 && window_.front().nanos < timestampNanos - window) window_.pop_front();
        float x = 0.0f, y = 0.0f;
        for (const Timed& t : window_) {
            x += t.point.x;
            y += t.point.y;
        }
        p.x = x / static_cast<float>(window_.size());
        p.y = y / static_cast<float>(window_.size());
    }

    // Bewegungsfilterung: Tiefpass gegen Zittern; „Ausdruck" gibt einen Teil der Abweichung zurück, umso
    // weniger, je stärker gefiltert wird.
    if (params_.motionFilter > 0.0f) {
        const float am = follow(dt, params_.motionFilter * kMotionFilterSeconds);
        motion_.x += (p.x - motion_.x) * am;
        motion_.y += (p.y - motion_.y) * am;
        const float back = params_.motionExpression * (1.0f - params_.motionFilter);
        p.x = motion_.x + (p.x - motion_.x) * back;
        p.y = motion_.y + (p.y - motion_.y) * back;
    } else {
        motion_ = p;
    }
    return p;
}

void StrokeFilter::add(StrokePoint point, int64_t timestampNanos, std::vector<StrokePoint>& out) {
    if (ctrl_.empty()) return;  // ohne begin
    pushControl(filter(point, timestampNanos), out);
}

void StrokeFilter::finish(StrokePoint point, std::vector<StrokePoint>& out) {
    if (ctrl_.empty()) return;
    pushControl(point, out);
    if (ctrl_.size() >= 2) emitSegment(ctrl_.size() - 2, out);
    ctrl_.clear();
    window_.clear();
}

void StrokeFilter::previewTail(std::vector<StrokePoint>& out) const {
    if (ctrl_.size() >= 2) out.push_back(ctrl_.back());
}

void StrokeFilter::pushControl(StrokePoint point, std::vector<StrokePoint>& out) {
    if (distance(ctrl_.back(), point) < kMinControlDistancePx) {
        if (ctrl_.size() > 1) {  // der Startpunkt ist schon ausgegeben
            takePen(ctrl_.back(), point);
        }
        return;
    }
    ctrl_.push_back(point);
    if (ctrl_.size() > 4) ctrl_.erase(ctrl_.begin());
    if (ctrl_.size() >= 3) emitSegment(ctrl_.size() - 3, out);
}

void StrokeFilter::emitSegment(size_t i, std::vector<StrokePoint>& out) const {
    const StrokePoint& p1 = ctrl_[i];
    const StrokePoint& p2 = ctrl_[i + 1];
    const auto mirror = [](const StrokePoint& a, const StrokePoint& b) {
        StrokePoint m = a;
        m.x = 2 * a.x - b.x;
        m.y = 2 * a.y - b.y;
        return m;
    };
    const StrokePoint p0 = i > 0 ? ctrl_[i - 1] : mirror(p1, p2);
    const StrokePoint p3 = i + 2 < ctrl_.size() ? ctrl_[i + 2] : mirror(p2, p1);

    // Zentripetale Parametrisierung (Alpha 0,5): keine Schleifen und Spitzen bei ungleichen Abständen.
    const float t0 = 0.0f;
    const float t1 = t0 + std::sqrt(std::max(distance(p0, p1), 1e-4f));
    const float t2 = t1 + std::sqrt(std::max(distance(p1, p2), 1e-4f));
    const float t3 = t2 + std::sqrt(std::max(distance(p2, p3), 1e-4f));
    const auto at = [&](float t, float v0, float v1, float v2, float v3) {
        const float a1 = ((t1 - t) * v0 + (t - t0) * v1) / (t1 - t0);
        const float a2 = ((t2 - t) * v1 + (t - t1) * v2) / (t2 - t1);
        const float a3 = ((t3 - t) * v2 + (t - t2) * v3) / (t3 - t2);
        const float b1 = ((t2 - t) * a1 + (t - t0) * a2) / (t2 - t0);
        const float b2 = ((t3 - t) * a2 + (t - t1) * a3) / (t3 - t1);
        return ((t2 - t) * b1 + (t - t1) * b2) / (t2 - t1);
    };
    const int steps = std::max(1, static_cast<int>(std::ceil(distance(p1, p2) / kCurveStepPx)));
    for (int s = 1; s <= steps; ++s) {
        const float u = static_cast<float>(s) / static_cast<float>(steps);
        const float t = t1 + (t2 - t1) * u;
        StrokePoint q = interpolate(p1, p2, u);  // Stift-Werte linear, Lage auf der Kurve
        q.x = at(t, p0.x, p1.x, p2.x, p3.x);
        q.y = at(t, p0.y, p1.y, p2.y, p3.y);
        out.push_back(q);
    }
}

}  // namespace atelier
