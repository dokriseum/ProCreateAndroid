#include "atelier/tile_codec.h"

#include "atelier/half.h"

#include <cstring>

#include "atelier/undo.h"

namespace atelier {

namespace {
constexpr uint8_t kMagic[4] = {'A', 'T', 'T', '1'};
constexpr size_t kHeader = 16;

void put16(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
}
void put32(uint8_t* p, uint32_t v) {
    for (int i = 0; i < 4; ++i) p[i] = static_cast<uint8_t>(v >> (8 * i));
}
uint32_t get16(const uint8_t* p) { return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8); }
uint32_t get32(const uint8_t* p) {
    uint32_t v = 0;
    for (int i = 0; i < 4; ++i) v |= static_cast<uint32_t>(p[i]) << (8 * i);
    return v;
}
}  // namespace

std::vector<uint8_t> encodeTile(const uint8_t* pixels, int32_t width, int32_t height, TileFormat format) {
    const size_t size = static_cast<size_t>(width) * static_cast<size_t>(height) * (format == TileFormat::Rgba16F ? 8 : 4);
    const std::vector<uint8_t> packed = PixelRecords::compress(pixels, size);
    std::vector<uint8_t> out(kHeader + packed.size());
    std::memcpy(out.data(), kMagic, 4);
    put16(&out[4], static_cast<uint32_t>(width));
    put16(&out[6], static_cast<uint32_t>(height));
    put32(&out[8], static_cast<uint32_t>(format));
    put32(&out[12], static_cast<uint32_t>(packed.size()));
    std::memcpy(out.data() + kHeader, packed.data(), packed.size());
    return out;
}

namespace {

/// Kopf prüfen und entpacken: Pixel im gespeicherten Format nach raw. false bei Fehlern.
bool unpack(const std::vector<uint8_t>& data, int32_t width, int32_t height, TileFormat& format,
            std::vector<uint8_t>& raw) {
    if (data.size() < kHeader || std::memcmp(data.data(), kMagic, 4) != 0) return false;
    if (get16(&data[4]) != static_cast<uint32_t>(width) || get16(&data[6]) != static_cast<uint32_t>(height)) return false;
    const uint32_t stored = get32(&data[8]);
    if (stored > static_cast<uint32_t>(TileFormat::Rgba16F) || get32(&data[12]) != data.size() - kHeader) return false;
    format = static_cast<TileFormat>(stored);
    raw.resize(static_cast<size_t>(width) * static_cast<size_t>(height) * (format == TileFormat::Rgba16F ? 8 : 4));
    const std::vector<uint8_t> packed(data.begin() + kHeader, data.end());
    return PixelRecords::decompress(packed, raw.data(), raw.size());
}

}  // namespace

bool decodeTile(const std::vector<uint8_t>& data, int32_t width, int32_t height, std::vector<uint8_t>& rgba) {
    TileFormat format = TileFormat::Rgba8;
    if (!unpack(data, width, height, format, rgba)) return false;
    if (format == TileFormat::Rgba16F) {
        const size_t channels = rgba.size() / 2;
        std::vector<uint8_t> out(channels);
        for (size_t i = 0; i < channels; ++i) {
            out[i] = halfToUnorm(static_cast<uint16_t>(rgba[2 * i] | (rgba[2 * i + 1] << 8)));
        }
        rgba = std::move(out);
    }
    return true;
}

bool decodeTileHalf(const std::vector<uint8_t>& data, int32_t width, int32_t height, std::vector<uint8_t>& half) {
    TileFormat format = TileFormat::Rgba8;
    if (!unpack(data, width, height, format, half)) return false;
    if (format == TileFormat::Rgba8) {
        std::vector<uint8_t> out(half.size() * 2);
        for (size_t i = 0; i < half.size(); ++i) {
            const uint16_t h = unormToHalf(half[i]);
            out[2 * i] = static_cast<uint8_t>(h);
            out[2 * i + 1] = static_cast<uint8_t>(h >> 8);
        }
        half = std::move(out);
    }
    return true;
}

}  // namespace atelier
