#pragma once

#include <cstdint>

namespace atelier {

/// Arbeitslimit je Bild (Spec 13 §1.3): lernt aus gemessenen Bildern, wie viel Zeit die GPU je Arbeitseinheit braucht,
/// und sagt, wie viel davon in das nächste Bild passt. Arbeitseinheit = gewichtetes Leinwandpixel (Renderer::dabCost).
///
/// Modell: Zeit = Grundlast + Arbeit × Faktor. Beide werden aus den letzten Bildern geschätzt (gewichtete Regression,
/// jüngere zählen mehr). Die Grundlast ist nötig, weil das Zusammensetzen der Tiles auch bei wenig Arbeit Zeit kostet:
/// ohne sie würde das Limit auf langsamen Geräten immer weiter fallen.
class FrameBudget {
public:
    /// Bild mit cost Arbeit hat die GPU nanos beschäftigt. Bilder ohne Arbeit zählen nicht.
    void add(double cost, int64_t nanos);

    /// So viel Arbeit darf das nächste Bild auslösen.
    double limit() const { return limit_; }

    /// Startwert, bis das erste Bild gemessen ist: acht Millionen Pixel, auf Einstiegsgeräten rund 8 ms.
    static constexpr double kInitialLimit = 8e6;
    static constexpr double kMinLimit = 5e4;
    static constexpr double kMaxLimit = 1e9;
    /// Erst längere Bilder (30 Hz) werden aufgeteilt. Ein kürzeres Ziel macht nichts flüssiger: jede Portion kostet das
    /// Zusammensetzen noch einmal, und der Strich hinkte dem Stift hinterher.
    static constexpr double kTargetNanos = 33e6;
    /// Mindestens dieser Anteil davon geht an den Strich, auch wenn die Grundlast allein schon zu hoch ist.
    static constexpr double kMinWorkShare = 0.4;
    /// Je Messung wächst das Limit höchstens um diesen Faktor.
    static constexpr double kMaxGrowth = 2.1;

private:
    void updateLimit(double lastCost, double lastNanos);

    double base_ = 2e6;    ///< Grundlast in ns
    double factor_ = 0.0;  ///< ns je Arbeitseinheit; 0 = noch nichts gemessen
    double limit_ = kInitialLimit;
    // Gewichtete Summen der letzten Bilder.
    double w_ = 0.0, x_ = 0.0, y_ = 0.0, xx_ = 0.0, xy_ = 0.0;
};

}  // namespace atelier
