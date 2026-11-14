#pragma once

// Modulationssystem (Spec 03 §3.0): ein Pinselparameter ist ein Basiswert, den Druck, Neigung und Drehung um die
// Stiftachse pro Dab verändern können. Reine CPU-Logik.

#include <array>
#include <cstdint>

namespace atelier {

/// Was der Stift an einem Dab meldet.
struct PenInput {
    float pressure = 1.0f;  ///< 0..1
    float tilt = 0.0f;      ///< Bogenmaß, 0 = senkrecht, π/2 = flach (AXIS_TILT)
    float roll = 0.0f;      ///< Drehung um die Stiftachse, Bogenmaß; 0, wenn der Stift sie nicht meldet
};

/// Kurve auf [0, 1] → [0, 1] wie der Druckgraph (R02 §3): Endpunkte bei x = 0 und x = 1 und bis zu vier Punkte
/// dazwischen, stückweise linear verbunden. Ohne Punkte die Diagonale y = x.
struct Curve {
    static constexpr int32_t kMaxPoints = 6;
    int32_t count = 0;                        ///< 0 = Diagonale, sonst 2..kMaxPoints
    std::array<float, kMaxPoints * 2> xy{};  ///< x0, y0, x1, y1, … mit x aufsteigend

    float operator()(float x) const;
    bool operator==(const Curve&) const = default;

    /// Kurve aus Punkten (x, y); ungültige Eingaben (weniger als 2 oder mehr als kMaxPoints Punkte, x nicht
    /// aufsteigend) ergeben die Diagonale. Werte werden auf [0, 1] begrenzt.
    static Curve of(const float* xy, int32_t count);
};

/// Kopplung eines Parameters an den Stift. Faktor auf den Basiswert:
///   Druck:    1 − pressure · (1 − Kurve(Druck))      (pressure 0..1: Anteil, der am Druck hängt)
///   Neigung:  1 − tilt · q,  q = 0 bis tiltAngle, dann linear bis 1 bei flach liegendem Stift
///   Drehung:  1 − roll · (1 − cos(Drehung)) / 2
/// tilt und roll −1..1: positiv schwächt ab, negativ verstärkt (bis zum Doppelten). Alle Anteile 0 = keine Wirkung.
struct Modulation {
    float pressure = 0.0f;
    Curve pressureCurve;
    float tilt = 0.0f;
    float tiltAngle = kDefaultTiltAngle;  ///< Bogenmaß 0..π/2: ab dieser Neigung wirkt sie
    float roll = 0.0f;

    /// Standard-Neigungsschwelle (R02 §3: 9°).
    static constexpr float kDefaultTiltAngle = 0.15707963f;

    float factor(const PenInput& pen) const;
    bool active() const { return pressure != 0.0f || tilt != 0.0f || roll != 0.0f; }
    bool operator==(const Modulation&) const = default;
};

/// Die koppelbaren Parameter eines Pinsels (Spec 03 §3.10 und R02 §4: Größe, Fluss, Rundheit, Körnungstiefe,
/// Jitter). Größe hängt standardmäßig zu 85 % am Druck (wie bisher minDiameterRatio 0,15).
struct PenDynamics {
    Modulation size{0.85f};
    Modulation flow;
    Modulation roundness;
    Modulation grainDepth;
    Modulation spacingJitter;
    Modulation jitterLateral;
    Modulation jitterLinear;
    Modulation scatter;
    Modulation opacity;  ///< Deckkraft pro Dab (Spec 03 §3.10: Druck, Neigung, Drehung → Deckkraft)
    Modulation attack;   ///< Angriff der Nassmischung (§3.7, koppelbar an Neigung und Drehung)

    static constexpr int32_t kCount = 10;
    /// Feste Reihenfolge für Dateien und die JNI-Grenze.
    Modulation& at(int32_t i);
    const Modulation& at(int32_t i) const { return const_cast<PenDynamics*>(this)->at(i); }
    static const char* name(int32_t i);
    bool operator==(const PenDynamics&) const = default;
};

}  // namespace atelier
