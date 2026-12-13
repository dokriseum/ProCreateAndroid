#pragma once

// ColorDrop (Spec 05 §3): Flächenfüllung auf der CPU. Reine Logik auf einem RGBA8-Bild (premultiplied, Zeile 0
// oben), unabhängig von Tiles und GPU.

#include <cstdint>
#include <vector>

namespace atelier {

/// Schwellwert 100 % wird so gespeichert, damit die Füllung nicht die ganze Ebene überflutet (R03 §1.8).
inline constexpr float kMaxFillThreshold = 0.976f;

/// Ergebnis der Flächensuche: pro Pixel 0 = unberührt, 1 = Randsaum, 2 = Fläche.
struct FillMask {
    int32_t width = 0;
    int32_t height = 0;
    std::vector<uint8_t> cells;
    /// Umgebendes Rechteck aller nicht unberührten Pixel (leer = nichts zu füllen).
    int32_t left = 0, top = 0, right = 0, bottom = 0;

    bool empty() const { return right <= left || bottom <= top; }
    static constexpr uint8_t kEdge = 1;
    static constexpr uint8_t kArea = 2;
};

/// Abstand zweier Pixel in RGBA, 0 (gleich) … 1 (Schwarz deckend gegen Weiß transparent und Ähnliches).
float pixelDistance(const uint8_t* a, const uint8_t* b);

/// Zusammenhängende Fläche (4er-Nachbarschaft) um (x, y), deren Pixel höchstens threshold (0..1, begrenzt auf
/// kMaxFillThreshold) vom Startpixel abweichen, dazu ein 1 px breiter Saum außen herum (Kantenglättung: der Saum
/// wird hinter vorhandene Pixel gefüllt, so bleiben keine hellen Ränder an weichen Linien). Außerhalb des Bilds:
/// leere Maske.
FillMask floodFill(const uint8_t* rgba, int32_t width, int32_t height, int32_t x, int32_t y, float threshold);

/// Umfärben (R03 §1.9): zusammenhängende Fläche (4er-Nachbarschaft) um (x, y) aus Pixeln mit Deckung, deren Farbe
/// (ohne Deckung, nicht premultiplied) höchstens threshold (0..1, begrenzt auf kMaxFillThreshold) vom Startpixel
/// abweicht. So gehören die weichen Kanten eines Strichs zur Fläche. Kein Saum; leere Maske, wenn das Startpixel leer
/// oder außerhalb ist.
FillMask recolorMask(const uint8_t* rgba, int32_t width, int32_t height, int32_t x, int32_t y, float threshold);

/// Färbt die Fläche der Maske in color (RGB, nicht premultiplied) um und behält dabei die Deckung jedes Pixels.
void applyRecolor(uint8_t* rgba, const FillMask& mask, const uint8_t rgb[3]);

/// Füllt rgba nach der Maske mit color (RGBA8 premultiplied): Fläche ersetzen, Saum dahinter legen.
void applyFill(uint8_t* rgba, const FillMask& mask, const uint8_t color[4]);

}  // namespace atelier
