#pragma once

// Füllmethoden (Spec 04 §5): CPU-Referenz. Der GPU-Shader (render/gles) setzt dieselben Formeln um;
// der Golden-Test vergleicht beide pixelweise. Gemischt wird gamma-kodiert (sRGB-Werte), wie im Referenzprodukt;
// „Lineares Mischen" folgt als Leinwandoption.

#include <array>
#include <cstdint>

namespace atelier {

/// Reihenfolge und Werte sind Teil der JNI-Grenze (app.atelier.core.document.BlendMode) und des Dateiformats.
enum class BlendMode : int32_t {
    Normal = 0,
    // Abdunkeln
    Multiply = 1,
    Darken = 2,
    Shade = 3,  ///< Formel undokumentiert; vorläufig wie Darken (Spec 04, offene Frage)
    ColorBurn = 4,
    LinearBurn = 5,
    DarkerColor = 6,
    // Aufhellen
    Lighten = 7,
    Screen = 8,
    ColorDodge = 9,
    LinearDodge = 10,  ///< „Hinzufügen"
    LighterColor = 11,
    // Kontrast
    Overlay = 12,
    SoftLight = 13,
    HardLight = 14,
    VividLight = 15,
    LinearLight = 16,
    PinLight = 17,
    HardMix = 18,
    // Differenz
    Difference = 19,
    Exclusion = 20,
    Subtract = 21,
    Divide = 22,
    // Farbe (nicht separierbar)
    Hue = 23,
    Saturation = 24,
    Color = 25,
    Luminosity = 26,
};

inline constexpr int32_t kBlendModeCount = 27;

/// Farbe mit Alpha, premultiplied, Kanäle 0..1.
struct Rgba {
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
    float a = 0.0f;
};

/// Mischfunktion B(Cb, Cs) auf nicht premultiplizierten Farben (W3C Compositing Level 1, §10).
std::array<float, 3> blendColors(BlendMode mode, std::array<float, 3> backdrop, std::array<float, 3> source);

/// Legt source (mit opacity abgeschwächt) per Füllmethode über backdrop; beide premultiplied.
/// Allgemeine W3C-Formel: co = cs·(1−αb) + cb·(1−αs) + αs·αb·B(Cb, Cs), αo = αs + αb·(1−αs).
Rgba composite(BlendMode mode, Rgba source, Rgba backdrop, float opacity = 1.0f);

/// Wie composite auf 8-Bit-Pixeln (RGBA, premultiplied), mit Rundung wie beim Schreiben in eine RGBA8-Textur.
std::array<uint8_t, 4> composite8(BlendMode mode, std::array<uint8_t, 4> source, std::array<uint8_t, 4> backdrop,
                                  float opacity = 1.0f);

/// Englische Kennung für Tests und Diagnose („multiply" …).
const char* blendModeId(BlendMode mode);

}  // namespace atelier
