#pragma once

// Anpassungen (Spec 07): Farb- und Filterfunktionen auf einem RGBA8-Bild (premultiplied, Zeile 0 oben), reine
// CPU-Logik. Der Renderer rechnet damit in einer Anpassungs-Sitzung immer vom Original.

#include <cstdint>
#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier {

enum class AdjustKind : int32_t {
    HueSaturationBrightness = 0,  ///< v[0] Farbton −180…180°, v[1] Sättigung −1…1, v[2] Helligkeit −1…1
    ColorBalance = 1,             ///< v[0..2] Tiefen, v[3..5] Mitten, v[6..8] Lichter: Cyan↔Rot, Magenta↔Grün, Gelb↔Blau (−1…1)
    Curves = 2,                   ///< lut: 4 × 256 Werte 0…1 (Gesamt, Rot, Grün, Blau)
    GradientMap = 3,              ///< lut: 256 × RGB 0…1 nach Luminanz; v[0] Stärke 0…1
    GaussianBlur = 4,             ///< v[0] Radius in Pixeln
    MotionBlur = 5,               ///< v[0] Länge in Pixeln, v[1] Richtung (Bogenmaß)
    Sharpen = 6,                  ///< v[0] Stärke 0…1
    Noise = 7,                    ///< v[0] Menge 0…1, v[1] Größe (Pixel), v[2] Oktaven 1…8, v[3] Turbulenz 0…1, v[4] Typ (0 Wolken, 1 Wogen, 2 Kämme), v[5] Überlagerung (0/1), v[6] Seed
    PerspectiveBlur = 8,          ///< v[0] Stärke 0…1, v[1..2] Punkt (Leinwandpixel), v[3] richtungsabhängig (0/1), v[4] Richtung (Bogenmaß)
    Bloom = 9,                    ///< v[0] Übergang 0…1, v[1] Größe (Pixel), v[2] Brennen 0…1, v[3] Stärke 0…1
    Glitch = 10,                  ///< v[0] Art (0 Artefakt, 1 Welle, 2 Signal, 3 Divergieren), v[1] Menge 0…1, v[2] Blockgröße (Pixel), v[3] Zoom, v[4] Seed
    Halftone = 11,                ///< v[0] Art (0 Vollfarbe, 1 Zeitung, 2 Bildschirmdruck), v[1] Rastergröße (Pixel)
    ChromaticAberration = 12,     ///< v[0] Verschieben (0/1), v[1] Stärke (Pixel), v[2..3] Fokuspunkt, v[4] Abfall 0…1, v[5] Transparenz 0…1, v[6] Richtung
    Clone = 13,                   ///< v[0..1] Versatz zur Quelle (Pixel); nur im Stift-Modus sinnvoll
    Liquify = 14,                 ///< v[0] Modus (0 Schieben, 1/2 Wirbel links/rechts, 3 Zusammenziehen, 4 Ausdehnen, 5 Kristalle, 6 Kante, 7 Rekonstruieren), v[1] Druck 0…1, v[2] Verzerrung 0…1, v[3] Menge 0…1
};

struct AdjustParams {
    AdjustKind kind = AdjustKind::HueSaturationBrightness;
    float v[12] = {};
    std::vector<float> lut;
};

/// Wie weit die Anpassung über Inhalt hinausreicht (Weichzeichner verteilen Farbe in leere Pixel), in Pixeln.
float adjustReach(const AdjustParams& params);
/// Wirkt die Anpassung über die ganze Leinwand (Fokuspunkte, Versatz), statt nur um den Inhalt?
bool adjustCoversCanvas(const AdjustParams& params);

/// Rechnet params für den Ausschnitt area (ganze Pixel) von src nach dst (beide width × height, RGBA8 premultiplied).
/// Außerhalb von area bleibt dst unverändert.
void applyAdjustment(const std::vector<uint8_t>& src, std::vector<uint8_t>& dst, int32_t width, int32_t height,
                     const rhi::Rect& area, const AdjustParams& params);

}  // namespace atelier
