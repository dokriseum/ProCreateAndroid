#pragma once

// Golden-Image-Vergleich (Spec 10 §4): PNG lesen und schreiben, Bilder mit Toleranz vergleichen, Differenzbild.
// Nur für Tests auf Gerät oder Emulator (zlib aus dem NDK).

#include <cstdint>
#include <string>
#include <vector>

namespace atelier::testing {

/// RGBA8, nicht premultiplied, Zeile 0 oben.
struct Image {
    int32_t width = 0;
    int32_t height = 0;
    std::vector<uint8_t> rgba;

    bool empty() const { return rgba.empty(); }
};

/// Premultiplied RGBA8 (wie Renderer::readCanvas) in nicht premultiplied umrechnen.
Image fromPremultiplied(int32_t width, int32_t height, const std::vector<uint8_t>& rgba);

bool writePng(const std::string& path, const Image& image);
/// Liest 8-Bit-RGBA- und RGB-PNGs ohne Zeilensprung (alle fünf Zeilenfilter). false bei anderem Format.
bool readPng(const std::string& path, Image& out, std::string* error = nullptr);

struct Comparison {
    bool sameSize = false;
    int maxDifference = 0;      ///< größte Abweichung eines Kanals in 1/255
    size_t pixelsOver = 0;      ///< Pixel mit einer Abweichung über der Toleranz
    Image diff;                 ///< Abweichungen rot, sonst das erwartete Bild blass

    bool passed() const { return sameSize && pixelsOver == 0; }
};

/// Vergleicht je Kanal; bei fast durchsichtigen Pixeln (Alpha < 16 in beiden) zählt nur Alpha, weil die Farbe dort
/// durch das Zurückrechnen aus premultiplied ungenau ist.
Comparison compare(const Image& expected, const Image& actual, int tolerance);

}  // namespace atelier::testing
