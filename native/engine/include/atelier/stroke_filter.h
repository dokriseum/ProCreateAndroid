#pragma once

// Glättung des Strichpfads (Spec 03 §2 „StreamLine → Stabilisierung → Bewegungsfilter → Pfad-Interpolation",
// §3.2). Reine CPU-Logik in Leinwandpixeln; Zeit aus den Zeitstempeln der Eingabe.

#include <cstdint>
#include <deque>
#include <vector>

#include "atelier/brush.h"

namespace atelier {

/// Glättet Eingabepunkte und interpoliert sie mit einer zentripetalen Catmull-Rom-Kurve.
///
/// Die Kurve zwischen zwei Stützpunkten steht erst fest, wenn der nächste eintrifft: das jeweils letzte Stück
/// liefert previewTail zur Anzeige. Beim Absetzen holt finish den Strich bis zum tatsächlichen Endpunkt auf,
/// so wie StreamLine es verlangt („der Strich hängt am Stift" und schließt am Ende auf).
class StrokeFilter {
public:
    /// Zeitkonstante von StreamLine bei Menge 1.
    static constexpr float kStreamLineSeconds = 0.12f;
    /// Zeitfenster der Stabilisierung bei Menge 1.
    static constexpr float kStabilizationSeconds = 0.25f;
    /// Zeitkonstante der Bewegungsfilterung bei Menge 1.
    static constexpr float kMotionFilterSeconds = 0.06f;
    /// Geschwindigkeit in Leinwandpixeln pro Sekunde, die als „schnell" gilt (StrokePoint::speed = 1).
    static constexpr float kFastSpeedPx = 2500.0f;
    /// Zeitkonstante, mit der die Geschwindigkeit geglättet wird.
    static constexpr float kSpeedSeconds = 0.05f;
    /// Länge der geraden Stücke, in die die Kurve zerlegt wird.
    static constexpr float kCurveStepPx = 2.0f;
    /// Näher liegende Stützpunkte werden zusammengefasst (sonst entartet die zentripetale Parametrisierung).
    static constexpr float kMinControlDistancePx = 0.5f;

    explicit StrokeFilter(SmoothingParams params = {}) : params_(params) {}

    void setParams(const SmoothingParams& params) { params_ = params; }
    /// Geschwindigkeit, die als 100 % gilt (Erweiterte Einstellungen, „Maximale Geschwindigkeitsdistanz").
    void setFastSpeed(float pxPerSecond) { fastSpeedPx_ = pxPerSecond > 1.0f ? pxPerSecond : kFastSpeedPx; }
    float fastSpeed() const { return fastSpeedPx_; }
    const SmoothingParams& params() const { return params_; }

    /// Beginnt einen Strich; der Startpunkt wird unverändert in out gelegt.
    void begin(StrokePoint point, int64_t timestampNanos, std::vector<StrokePoint>& out);
    /// Nimmt einen Punkt auf und legt die nun feststehenden Kurvenpunkte in out.
    void add(StrokePoint point, int64_t timestampNanos, std::vector<StrokePoint>& out);
    /// Strichende bei point (ungefiltert): legt den Rest der Kurve bis dorthin in out.
    void finish(StrokePoint point, std::vector<StrokePoint>& out);
    /// Noch nicht feststehendes Ende der Kurve zur Anzeige (gerade bis zum letzten Stützpunkt).
    void previewTail(std::vector<StrokePoint>& out) const;

private:
    StrokePoint filter(StrokePoint point, int64_t timestampNanos);
    void pushControl(StrokePoint point, std::vector<StrokePoint>& out);
    /// Kurvenstück von ctrl_[i] nach ctrl_[i + 1]; fehlende Nachbarn werden gespiegelt.
    void emitSegment(size_t i, std::vector<StrokePoint>& out) const;

    SmoothingParams params_;
    float fastSpeedPx_ = kFastSpeedPx;
    int64_t lastNanos_ = 0;
    StrokePoint streamLine_;
    StrokePoint raw_;      ///< letzter ungefilterter Punkt (Geschwindigkeit)
    float speed_ = 0.0f;   ///< geglättete Geschwindigkeit in Pixeln pro Sekunde
    StrokePoint motion_;
    struct Timed {
        int64_t nanos;
        StrokePoint point;
    };
    std::deque<Timed> window_;       ///< Stabilisierung
    std::vector<StrokePoint> ctrl_;  ///< die letzten (bis zu vier) Stützpunkte der Kurve
};

}  // namespace atelier
