#pragma once

// Druckvorschau (Soft-Proof) für CMYK-Leinwände (Spec 01 §2, 05 §4). Ohne ICC-Profile: ein eigenes, einfaches
// Druckmodell. Gemalt wird in RGB; die Separation bildet RGB auf CMYK ab (wie beim CMYK-TIFF-Export,
// core/io CmykModel), der Druck die CMYK-Werte zurück auf RGB. Die Vorschau zeigt print(separate(rgb)).
//
// Beide rechnen im Yule-Nielsen-Raum: linearer Reflexionsgrad^(1/n), in dem sich Rasterpunkte linear mischen.
// - separate: Schwarz voll aus dem Grauanteil (hellster Kanal), so dass Grau mit K allein tonwertrichtig druckt;
//   der Rest je Kanal aus der zugehörigen Farbe (Rot → C, Grün → M, Blau → Y). Gesamtfarbauftrag begrenzt.
// - print: Neugebauer-Mischung der acht Volltonfarben aus C, M, Y (Demichel-Gewichte), Schwarz darüber als Filter.
//   Papierweiß = Weiß (relativ farbmetrisch).
//
// Dieselben Formeln und Zahlen stehen in shaders/quad.glsl (Anzeige) und in core/io CmykModel.kt (Export);
// Tests halten sie gleich. Werte sRGB-kodiert 0…1, nicht premultiplied.

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace atelier {

/// Druckmodelle (Device::setColorProof); 0 = keine Vorschau.
enum class ColorProof : int32_t {
    Off = 0,
    Coated = 1,    ///< Generisches CMYK, gestrichenes Papier (Gesamtauftrag 300 %)
    Uncoated = 2,  ///< ungestrichenes Papier (260 %), stumpfere Volltöne, mehr Tonwertzuwachs
};

struct ProofModel {
    /// Volltöne, Bit 0 = C, Bit 1 = M, Bit 2 = Y: Papier, C, M, CM (Blau), Y, CY (Grün), MY (Rot), CMY.
    std::array<std::array<float, 3>, 8> primaries;
    std::array<float, 3> black;  ///< K-Vollton
    float n;                     ///< Yule-Nielsen-Faktor
    float maxInk;                ///< Gesamtfarbauftrag (Summe C + M + Y + K)
};

inline const ProofModel& proofModel(ColorProof proof) {
    static const ProofModel coated{
        {{{1.0f, 1.0f, 1.0f},
          {0.0f, 0.620f, 0.878f},
          {0.886f, 0.0f, 0.478f},
          {0.180f, 0.192f, 0.573f},
          {1.0f, 0.929f, 0.0f},
          {0.0f, 0.588f, 0.251f},
          {0.886f, 0.137f, 0.102f},
          {0.212f, 0.200f, 0.204f}}},
        {0.137f, 0.122f, 0.125f},
        1.8f,
        3.0f};
    static const ProofModel uncoated{
        {{{1.0f, 1.0f, 1.0f},
          {0.188f, 0.592f, 0.796f},
          {0.824f, 0.235f, 0.502f},
          {0.306f, 0.282f, 0.549f},
          {0.980f, 0.898f, 0.235f},
          {0.220f, 0.569f, 0.345f},
          {0.831f, 0.294f, 0.243f},
          {0.333f, 0.306f, 0.306f}}},
        {0.235f, 0.224f, 0.227f},
        2.4f,
        2.6f};
    return proof == ColorProof::Uncoated ? uncoated : coated;
}

inline float srgbToLinear(float v) {
    return v <= 0.04045f ? v / 12.92f : std::pow((v + 0.055f) / 1.055f, 2.4f);
}
inline float linearToSrgb(float v) {
    return v <= 0.0031308f ? v * 12.92f : 1.055f * std::pow(v, 1.0f / 2.4f) - 0.055f;
}

/// Wert im Yule-Nielsen-Raum des Modells.
inline float yuleNielsen(const ProofModel& model, float srgb) { return std::pow(srgbToLinear(srgb), 1.0f / model.n); }

/// RGB → CMYK (je 0…1).
inline std::array<float, 4> separate(const ProofModel& model, float r, float g, float b) {
    const float u[3] = {yuleNielsen(model, std::clamp(r, 0.0f, 1.0f)), yuleNielsen(model, std::clamp(g, 0.0f, 1.0f)),
                        yuleNielsen(model, std::clamp(b, 0.0f, 1.0f))};
    const float kb[3] = {yuleNielsen(model, model.black[0]), yuleNielsen(model, model.black[1]),
                         yuleNielsen(model, model.black[2])};
    const float kbMean = (kb[0] + kb[1] + kb[2]) / 3.0f;
    const float k = std::clamp((1.0f - std::max({u[0], u[1], u[2]})) / (1.0f - kbMean), 0.0f, 1.0f);
    float ink[3];
    // Je Kanal die Farbe, die ihn schluckt: Cyan den Rot-, Magenta den Grün-, Gelb den Blauanteil.
    const float solid[3] = {yuleNielsen(model, model.primaries[1][0]), yuleNielsen(model, model.primaries[2][1]),
                            yuleNielsen(model, model.primaries[4][2])};
    for (int ch = 0; ch < 3; ++ch) {
        const float rest = std::clamp(u[ch] / (1.0f + k * (kb[ch] - 1.0f)), 0.0f, 1.0f);
        ink[ch] = std::clamp((1.0f - rest) / (1.0f - solid[ch]), 0.0f, 1.0f);
    }
    float c = ink[0];
    float m = ink[1];
    float y = ink[2];
    const float cmy = c + m + y;
    if (cmy + k > model.maxInk && cmy > 0.0f) {
        const float scale = std::max(0.0f, model.maxInk - k) / cmy;
        c *= scale;
        m *= scale;
        y *= scale;
    }
    return {c, m, y, k};
}

/// CMYK → RGB, wie es gedruckt aussähe.
inline std::array<float, 3> print(const ProofModel& model, float c, float m, float y, float k) {
    const float inv = 1.0f / model.n;
    std::array<float, 3> q{0.0f, 0.0f, 0.0f};
    for (int i = 0; i < 8; ++i) {
        const float w = ((i & 1) ? c : 1.0f - c) * ((i & 2) ? m : 1.0f - m) * ((i & 4) ? y : 1.0f - y);
        for (int ch = 0; ch < 3; ++ch) q[ch] += w * std::pow(srgbToLinear(model.primaries[i][ch]), inv);
    }
    std::array<float, 3> out{};
    for (int ch = 0; ch < 3; ++ch) {
        const float filter = 1.0f + k * (std::pow(srgbToLinear(model.black[ch]), inv) - 1.0f);
        out[ch] = linearToSrgb(std::pow(q[ch] * filter, model.n));
    }
    return out;
}

/// Die Vorschau: wie die Farbe nach Separation und Druck aussieht.
inline std::array<float, 3> proofColor(ColorProof proof, float r, float g, float b) {
    const ProofModel& model = proofModel(proof);
    const auto cmyk = separate(model, r, g, b);
    return print(model, cmyk[0], cmyk[1], cmyk[2], cmyk[3]);
}

}  // namespace atelier
