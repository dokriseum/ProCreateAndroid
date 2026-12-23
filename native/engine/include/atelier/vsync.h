#pragma once

#include <cstdint>
#include <functional>

namespace atelier {

/// Takt der Anzeige (Spec 13 §1.3). Auf Android ab 13 die Frame-Timeline des Systems, sonst keiner.
class VsyncSource {
public:
    /// Läuft auf einem beliebigen Thread; intervalNanos = Abstand zweier Bilder der Anzeige, 0 = unbekannt.
    using Tick = std::function<void(int64_t intervalNanos)>;

    /// Der Destruktor kehrt erst zurück, wenn kein Tick mehr läuft oder kommt.
    virtual ~VsyncSource() = default;

    /// Meldet den nächsten Bildbeginn genau einmal; mehrere Anforderungen davor ergeben eine Meldung.
    virtual void request() = 0;
};

}  // namespace atelier
