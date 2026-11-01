#pragma once

// Latenzmessung Eingabe → Bild (Spec 10 §2, M0-QA-01). Reine Logik; Zeiten in ns auf CLOCK_MONOTONIC,
// derselben Zeitbasis wie MotionEvent (SystemClock.uptimeNanos) und EGL-Frame-Zeitstempel.

#include <array>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <mutex>

#include "atelier/rhi/rhi.h"

namespace atelier {

/// Kennzahlen über die letzten Messungen in Millisekunden.
struct LatencySummary {
    uint32_t count = 0;  ///< Messungen im Fenster
    double lastMs = 0.0;
    double meanMs = 0.0;
    double maxMs = 0.0;
};

struct LatencyStats {
    LatencySummary toSwap;     ///< jüngstes Sample bis Übergabe des Frames (eglSwapBuffers zurück)
    LatencySummary toPresent;  ///< jüngstes Sample bis tatsächliche Anzeige (nur mit Frame-Zeitstempeln)
    bool presentSupported = false;  ///< mindestens ein Anzeigezeitpunkt kam an
};

/// Sammelt pro Frame die Zeit vom jüngsten gezeichneten Eingabe-Sample bis zu Übergabe und Anzeige.
///
/// Anzeigezeitpunkte liefert das Gerät erst einige Frames später; bis dahin warten Frames in einer
/// begrenzten Schlange. Gemessen wird ab dem Zeitstempel des Events, also ohne die Latenz des Digitizers
/// davor: die Werte sind eine Untergrenze der mit Kamera gemessenen Stift-zu-Pixel-Latenz.
/// Thread-sicher: Schreiben auf dem Render-Thread, stats() von überall.
class LatencyTracker {
public:
    /// Messungen pro Kennzahl im gleitenden Fenster (rund 1 s bei 120 Hz).
    static constexpr size_t kWindow = 120;
    /// Höchstzahl auf ihren Anzeigezeitpunkt wartender Frames; ältere werden verworfen.
    static constexpr size_t kMaxPending = 32;

    /// Ein Frame wurde übergeben. inputNanos = 0: der Frame enthielt keine neue Eingabe (wird nicht gemessen).
    /// frameId = 0: das Gerät liefert keine Anzeigezeitpunkte.
    void frameSubmitted(uint64_t frameId, int64_t inputNanos, int64_t swapNanos);

    /// Fragt für wartende Frames den Anzeigezeitpunkt beim Gerät ab (auf dem Render-Thread).
    void pollPresent(rhi::Device& device);

    /// Gerätewechsel: wartende Frames gehören zum alten Gerät und werden verworfen.
    void dropPending();

    LatencyStats stats() const;

    size_t pendingCount() const;

private:
    class Window {
    public:
        void add(double ms);
        LatencySummary summary() const;

    private:
        std::array<double, kWindow> values_{};
        size_t count_ = 0;
        size_t next_ = 0;
        double last_ = 0.0;
    };

    struct Pending {
        uint64_t frameId;
        int64_t inputNanos;
    };

    mutable std::mutex mutex_;
    Window toSwap_;
    Window toPresent_;
    std::deque<Pending> pending_;
    bool presentSupported_ = false;
};

}  // namespace atelier
