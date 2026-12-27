#pragma once

// Papier einer Leinwand (Spec 13 §3.2): eine kachelbare Höhenkarte, die fest auf der Leinwand liegt. Helle Stellen
// sind Erhebungen und nehmen Farbe an, dunkle sind Vertiefungen und weisen sie ab.

#include <cstdint>

#include "atelier/brush.h"

namespace atelier {

struct Paper {
    int32_t image = 0;        ///< Bild wie bei Körnungen (Renderer::defineBrushImage); 0 = kein Papier
    float scale = 1.0f;       ///< Leinwandpixel je Bildpixel
    float strength = 0.6f;    ///< 0..1: Anteil der Farbe, den die tiefsten Stellen abweisen
    float tooth = 0.3f;       ///< Zahnung 0..1: 0 = weicher Übergang wie im Bild, 1 = harte Kante
    float visibility = 0.5f;  ///< 0..1: wie deutlich das Papier unter dem Bild zu sehen ist

    bool operator==(const Paper&) const = default;
};

/// Größte Kachel in Leinwandpixeln je Richtung.
inline constexpr int32_t kMaxPaperTile = 2048;

/// Höhenkarte in Leinwandauflösung: ein Pixel je Leinwandpixel, weiterhin nahtlos kachelbar.
BrushImage scalePaper(const BrushImage& image, float scale);

/// Anteil der Farbe, den jeder Pixel annimmt (255 = alles), aus der Höhenkarte von scalePaper. Die Schwelle der Zahnung
/// liegt bei der mittleren Höhe, damit helle und dunkle Bilder gleich viel Farbe annehmen.
BrushImage paperLimit(const BrushImage& heights, float strength, float tooth);

}  // namespace atelier
