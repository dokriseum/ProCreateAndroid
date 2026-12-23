#include "atelier/frame_budget.h"

#include <algorithm>

namespace atelier {

namespace {

constexpr double kDecay = 0.8;
/// Streuung der Arbeit relativ zum Mittel, ab der sich die Grundlast aus den Messungen trennen lässt.
constexpr double kMinSpread = 0.1;
/// Höchste Strichzeit je Bild, wenn schon das Zusammensetzen allein das Ziel sprengt.
constexpr double kMaxWorkNanos = 25e6;

}  // namespace

void FrameBudget::add(double cost, int64_t nanos) {
    if (cost <= 0.0 || nanos <= 0) return;
    const auto time = static_cast<double>(nanos);
    w_ = w_ * kDecay + 1.0;
    x_ = x_ * kDecay + cost;
    y_ = y_ * kDecay + time;
    xx_ = xx_ * kDecay + cost * cost;
    xy_ = xy_ * kDecay + cost * time;
    const double meanX = x_ / w_;
    const double meanY = y_ / w_;
    const double variance = xx_ / w_ - meanX * meanX;
    const double covariance = xy_ / w_ - meanX * meanY;
    if (variance > kMinSpread * kMinSpread * meanX * meanX && covariance > 0.0) {
        const double slope = covariance / variance;
        const double intercept = meanY - slope * meanX;
        // Eine negative Grundlast gibt es nicht: dann erklärt die Arbeit alles.
        base_ = std::max(0.0, intercept);
        factor_ = intercept < 0.0 ? meanY / meanX : slope;
    } else {
        // Kaum Streuung: Grundlast behalten und nur den Faktor nachführen.
        base_ = std::min(base_, 0.9 * meanY);
        factor_ = (meanY - base_) / meanX;
    }
    updateLimit(cost, time);
}

void FrameBudget::updateLimit(double lastCost, double lastNanos) {
    if (lastNanos <= kTargetNanos) {
        // Im Rahmen: nie kleiner als das eben Geschaffte, und mehr, soweit Luft ist. Kleinere Portionen brächten nichts,
        // denn jedes Bild kostet das Zusammensetzen noch einmal.
        // Bei viel Luft gleich mehr als das Doppelte: sonst bliebe es bei einem Dab je Bild, wenn einer schon das Limit
        // füllt und vor allem die Grundlast kostet.
        const double growth = lastNanos < 0.7 * kTargetNanos ? kMaxGrowth : kTargetNanos / lastNanos;
        limit_ = std::max(limit_, lastCost * growth);
    } else {
        // Zu langsam. Der Strich bekommt mindestens so viel Zeit wie die Grundlast, sonst wartete er vor allem auf sie.
        const double available = std::max({kTargetNanos - base_, std::min(base_, kMaxWorkNanos), kTargetNanos * kMinWorkShare});
        limit_ = std::min(available / std::max(factor_, 1e-6), limit_ * kMaxGrowth);
    }
    limit_ = std::clamp(limit_, kMinLimit, kMaxLimit);
}

}  // namespace atelier
