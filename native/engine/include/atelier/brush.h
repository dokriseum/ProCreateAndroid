#pragma once

// Runder Pinsel und Dab-Resampling (Spec 03 §2, §3.1). Reine CPU-Logik ohne GPU-Abhängigkeit.

#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier {

/// Parameter des runden Standardpinsels; Größen in Leinwandpixeln.
struct BrushParams {
    float maxDiameter = 24.0f;     ///< Durchmesser bei vollem Druck
    float minDiameterRatio = 0.15f;  ///< Durchmesser bei Druck 0 als Anteil von maxDiameter
    float spacing = 0.1f;          ///< Abstand zwischen Dabs als Anteil des aktuellen Durchmessers
    float hardness = 0.8f;         ///< 0 = ganz weich, 1 = harte Kante (Kantenglättung bleibt)
    float flow = 1.0f;             ///< Deckkraft pro Dab
    float opacity = 1.0f;          ///< Deckkraft des ganzen Strichs (Seitenleiste); Dabs überdecken sich darin nicht
    rhi::Color color{0.08f, 0.08f, 0.10f, 1.0f};  ///< nicht premultiplied
};

/// Ein Abtastpunkt des Strichs in Leinwandpixeln.
struct StrokePoint {
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 1.0f;  ///< 0..1, außerhalb wird begrenzt
};

/// Zerlegt einen Strich in gleichmäßig verteilte Dabs.
///
/// Der Abstand wird entlang des Pfads gemessen und über Segmentgrenzen fortgeführt: wie die
/// Eingabe in Events zerfällt, ändert die Dab-Positionen nicht. Zwischen zwei Punkten wird linear
/// interpoliert (Position und Druck); Kurveninterpolation folgt mit der Glättung (M1-BR-04).
class StrokeBuilder {
public:
    /// Untergrenze des Dab-Abstands in Pixeln, damit winzige Pinsel nicht explodieren.
    static constexpr float kMinSpacingPx = 0.25f;

    explicit StrokeBuilder(BrushParams brush = {}) : brush_(brush) {}

    const BrushParams& brush() const { return brush_; }
    void setBrush(const BrushParams& brush) { brush_ = brush; }

    /// Startet einen Strich und setzt den ersten Dab auf den Startpunkt (ein Tipp ergibt einen Punkt).
    void begin(StrokePoint point, std::vector<rhi::DabInstance>& out);

    /// Verlängert den Strich bis point und hängt alle fälligen Dabs an.
    void moveTo(StrokePoint point, std::vector<rhi::DabInstance>& out);

    /// Zuletzt erreichter Punkt des Strichs.
    const StrokePoint& lastPoint() const { return last_; }

    void end() { active_ = false; }
    bool active() const { return active_; }

    float diameterFor(float pressure) const;
    float spacingFor(float pressure) const;

private:
    rhi::DabInstance dabAt(StrokePoint point) const;

    BrushParams brush_;
    StrokePoint last_;
    float distanceToNext_ = 0.0f;
    bool active_ = false;
};

}  // namespace atelier
