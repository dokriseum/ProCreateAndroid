#pragma once

// Eingabe-Samples vom Main-Thread zum Render-Thread (Architektur §3, §7; Spec 02 §3.2).
// Das Speicherlayout ist Teil der JNI-Grenze: app.atelier.core.input.InputSampleBatch schreibt
// genau diese Struktur in einen Direct-ByteBuffer (native Bytereihenfolge). Änderungen nur paarweise.

#include <cstddef>
#include <cstdint>

namespace atelier {

enum class ToolType : int32_t {
    Unknown = 0,
    Finger = 1,
    Stylus = 2,
    Eraser = 3,  ///< Stift-Rückseite
    Mouse = 4,
};

enum class InputPhase : int32_t {
    Down = 0,       ///< Kontakt beginnt
    Move = 1,       ///< Kontakt bewegt sich
    Up = 2,         ///< Kontakt endet regulär
    Cancel = 3,     ///< Kontakt verworfen (z. B. Handballen erkannt): Strich zurücknehmen
    Hover = 4,      ///< Stift über dem Display ohne Kontakt
    HoverExit = 5,  ///< Stift verlässt den Hover-Bereich
    /// QuickShape (Spec 08 §2): Strich des Zeigers liegt ruhig, in eine Form umwandeln; mit InputFlags::ShapePerfect
    /// (zweiter Finger) die Form perfekt machen und Drehungen in 15°-Schritten. Lage und Druck werden nicht gelesen.
    Shape = 6,
};

/// Bitmaske in InputSample::flags.
namespace InputFlags {
inline constexpr int32_t Historical = 1 << 0;        ///< aus getHistorical*: zwischen zwei Events gebündelt
inline constexpr int32_t StylusPrimary = 1 << 1;     ///< erste Seitentaste gedrückt
inline constexpr int32_t StylusSecondary = 1 << 2;   ///< zweite Seitentaste gedrückt
inline constexpr int32_t Predicted = 1 << 3;         ///< vorhergesagt, nicht gemessen: nur zur Anzeige (Spec 10 §3)
inline constexpr int32_t ShapePerfect = 1 << 4;      ///< nur InputPhase::Shape: perfekte Form (Spec 08 §2)
/// Nur InputPhase::Down – Gestensteuerung (Spec 02 §3.1): dieser Strich wischt, radiert bzw. zeichnet assistiert,
/// unabhängig vom gewählten Werkzeug bzw. der Ebenenoption (Assistiert braucht eine Zeichenhilfe).
inline constexpr int32_t ToolSmudge = 1 << 5;
inline constexpr int32_t ToolErase = 1 << 6;
inline constexpr int32_t Assisted = 1 << 7;
}  // namespace InputFlags

/// Ein Abtastwert eines Zeigers. Koordinaten in Pixeln der Leinwand-Oberfläche, Ursprung oben links.
struct InputSample {
    int64_t timestampNanos = 0;  ///< Zeitbasis SystemClock.uptimeNanos
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 0.0f;     ///< 0..1 (Finger meist konstant)
    float tilt = 0.0f;         ///< Radiant, 0 = senkrecht zum Display (AXIS_TILT)
    float orientation = 0.0f;  ///< Radiant, Azimut der Stiftneigung (AXIS_ORIENTATION)
    int32_t pointerId = 0;
    ToolType tool = ToolType::Unknown;
    InputPhase phase = InputPhase::Move;
    int32_t flags = 0;
    float barrelRoll = 0.0f;  ///< Radiant, Drehung um die Stiftachse; 0, wenn der Stift sie nicht meldet (Spec 03 §3.10)
};

static_assert(sizeof(InputSample) == 48, "Layout ist Teil der JNI-Grenze");
static_assert(offsetof(InputSample, timestampNanos) == 0);
static_assert(offsetof(InputSample, x) == 8);
static_assert(offsetof(InputSample, y) == 12);
static_assert(offsetof(InputSample, pressure) == 16);
static_assert(offsetof(InputSample, tilt) == 20);
static_assert(offsetof(InputSample, orientation) == 24);
static_assert(offsetof(InputSample, pointerId) == 28);
static_assert(offsetof(InputSample, tool) == 32);
static_assert(offsetof(InputSample, phase) == 36);
static_assert(offsetof(InputSample, flags) == 40);
static_assert(offsetof(InputSample, barrelRoll) == 44);

/// Zähler der Eingabe-Warteschlange (Diagnose, Latenz-Overlay in M0-QA-01).
struct InputStats {
    uint64_t received = 0;  ///< vom Render-Thread verarbeitet
    uint64_t dropped = 0;   ///< verworfen, weil die Warteschlange voll war
};

}  // namespace atelier
