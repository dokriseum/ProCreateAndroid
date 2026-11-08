#pragma once

// Tile-Dateien des Leinwandformats (Spec 09 §1): RGBA8 premultiplied, LZ4-komprimiert, mit kleinem Kopf.

#include <cstdint>
#include <vector>

namespace atelier {

/// Ein Tile einer Ebene zum Speichern oder Laden; data leer = Tile ist leer (beim Speichern: Datei entfernen).
struct TileData {
    int64_t layer = 0;
    int32_t tile = 0;  ///< Index im Tile-Raster: y · Spalten + x
    std::vector<uint8_t> data;
};

/// Kopf (16 Byte, little endian): "ATT1", Breite (u16), Höhe (u16), Format (u32, 0 = RGBA8 premultiplied),
/// Größe der LZ4-Daten (u32); danach die LZ4-Daten.
std::vector<uint8_t> encodeTile(const uint8_t* rgba, int32_t width, int32_t height);
/// false bei falschem Kopf, anderer Größe oder beschädigten Daten.
bool decodeTile(const std::vector<uint8_t>& data, int32_t width, int32_t height, std::vector<uint8_t>& rgba);

}  // namespace atelier
