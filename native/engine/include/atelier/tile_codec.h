#pragma once

// Tile-Dateien des Leinwandformats (Spec 09 §1): RGBA8 oder RGBA16F (16-Bit-Leinwand) premultiplied,
// LZ4-komprimiert, mit kleinem Kopf.

#include <cstdint>
#include <vector>

namespace atelier {

/// Ein Tile einer Ebene zum Speichern oder Laden; data leer = Tile ist leer (beim Speichern: Datei entfernen).
struct TileData {
    int64_t layer = 0;
    int32_t tile = 0;  ///< Index im Tile-Raster: y · Spalten + x
    std::vector<uint8_t> data;
};

/// Pixelformat einer Tile-Datei.
enum class TileFormat : uint32_t {
    Rgba8 = 0,     ///< 4 Byte je Pixel
    Rgba16F = 1,   ///< 8 Byte je Pixel, Halbfloat little endian
};

/// Kopf (16 Byte, little endian): "ATT1", Breite (u16), Höhe (u16), Format (u32, TileFormat), Größe der LZ4-Daten
/// (u32); danach die LZ4-Daten.
std::vector<uint8_t> encodeTile(const uint8_t* pixels, int32_t width, int32_t height,
                                TileFormat format = TileFormat::Rgba8);
/// Als RGBA8 (Halbfloat wird gerundet). false bei falschem Kopf, anderer Größe oder beschädigten Daten.
bool decodeTile(const std::vector<uint8_t>& data, int32_t width, int32_t height, std::vector<uint8_t>& rgba);
/// Als RGBA16F (8-Bit-Dateien werden erweitert); sonst wie decodeTile.
bool decodeTileHalf(const std::vector<uint8_t>& data, int32_t width, int32_t height, std::vector<uint8_t>& half);

}  // namespace atelier
