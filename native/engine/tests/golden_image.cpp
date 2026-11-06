#include "golden_image.h"

#include <zlib.h>

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace atelier::testing {

namespace {

constexpr uint8_t kSignature[8] = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

void put32(std::vector<uint8_t>& out, uint32_t v) {
    for (int shift = 24; shift >= 0; shift -= 8) out.push_back(static_cast<uint8_t>(v >> shift));
}

uint32_t get32(const uint8_t* p) {
    return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
           (static_cast<uint32_t>(p[2]) << 8) | p[3];
}

void chunk(std::vector<uint8_t>& out, const char* type, const std::vector<uint8_t>& data) {
    put32(out, static_cast<uint32_t>(data.size()));
    const size_t start = out.size();
    out.insert(out.end(), type, type + 4);
    out.insert(out.end(), data.begin(), data.end());
    put32(out, static_cast<uint32_t>(crc32(0, out.data() + start, static_cast<uInt>(out.size() - start))));
}

bool readFile(const std::string& path, std::vector<uint8_t>& out) {
    FILE* file = std::fopen(path.c_str(), "rb");
    if (file == nullptr) return false;
    std::fseek(file, 0, SEEK_END);
    const long size = std::ftell(file);
    std::fseek(file, 0, SEEK_SET);
    out.resize(size > 0 ? static_cast<size_t>(size) : 0);
    const bool ok = std::fread(out.data(), 1, out.size(), file) == out.size();
    std::fclose(file);
    return ok;
}

uint8_t paeth(int a, int b, int c) {
    const int p = a + b - c;
    const int pa = std::abs(p - a);
    const int pb = std::abs(p - b);
    const int pc = std::abs(p - c);
    if (pa <= pb && pa <= pc) return static_cast<uint8_t>(a);
    return static_cast<uint8_t>(pb <= pc ? b : c);
}

}  // namespace

Image fromPremultiplied(int32_t width, int32_t height, const std::vector<uint8_t>& rgba) {
    Image image{width, height, rgba};
    for (size_t i = 0; i + 3 < image.rgba.size(); i += 4) {
        const uint8_t a = image.rgba[i + 3];
        if (a == 0 || a == 255) continue;
        for (int c = 0; c < 3; ++c) {
            image.rgba[i + c] = static_cast<uint8_t>(std::min(255, (image.rgba[i + c] * 255 + a / 2) / a));
        }
    }
    return image;
}

bool writePng(const std::string& path, const Image& image) {
    // Zeilenfilter „Sub": kleinere Dateien bei glatten Flächen, einfach umkehrbar.
    const size_t stride = static_cast<size_t>(image.width) * 4;
    std::vector<uint8_t> raw;
    raw.reserve((stride + 1) * static_cast<size_t>(image.height));
    for (int32_t y = 0; y < image.height; ++y) {
        const uint8_t* row = image.rgba.data() + static_cast<size_t>(y) * stride;
        raw.push_back(1);
        for (size_t x = 0; x < stride; ++x) raw.push_back(static_cast<uint8_t>(row[x] - (x >= 4 ? row[x - 4] : 0)));
    }
    uLongf packedSize = compressBound(static_cast<uLong>(raw.size()));
    std::vector<uint8_t> packed(packedSize);
    if (compress2(packed.data(), &packedSize, raw.data(), static_cast<uLong>(raw.size()), 9) != Z_OK) return false;
    packed.resize(packedSize);

    std::vector<uint8_t> png(kSignature, kSignature + 8);
    std::vector<uint8_t> header;
    put32(header, static_cast<uint32_t>(image.width));
    put32(header, static_cast<uint32_t>(image.height));
    header.insert(header.end(), {8, 6, 0, 0, 0});  // 8 Bit, RGBA, Deflate, Standardfilter, kein Zeilensprung
    chunk(png, "IHDR", header);
    chunk(png, "IDAT", packed);
    chunk(png, "IEND", {});
    FILE* file = std::fopen(path.c_str(), "wb");
    if (file == nullptr) return false;
    const bool ok = std::fwrite(png.data(), 1, png.size(), file) == png.size();
    std::fclose(file);
    return ok;
}

bool readPng(const std::string& path, Image& out, std::string* error) {
    const auto fail = [error](const char* reason) {
        if (error) *error = reason;
        return false;
    };
    std::vector<uint8_t> file;
    if (!readFile(path, file)) return fail("Datei nicht lesbar");
    if (file.size() < 8 || std::memcmp(file.data(), kSignature, 8) != 0) return fail("kein PNG");
    int32_t width = 0, height = 0, channels = 0;
    std::vector<uint8_t> packed;
    for (size_t pos = 8; pos + 12 <= file.size();) {
        const uint32_t length = get32(&file[pos]);
        if (pos + 12 + length > file.size()) return fail("Chunk abgeschnitten");
        const char* type = reinterpret_cast<const char*>(&file[pos + 4]);
        const uint8_t* data = &file[pos + 8];
        if (std::strncmp(type, "IHDR", 4) == 0) {
            width = static_cast<int32_t>(get32(data));
            height = static_cast<int32_t>(get32(data + 4));
            const uint8_t depth = data[8], color = data[9], interlace = data[12];
            if (depth != 8 || interlace != 0 || (color != 6 && color != 2)) return fail("nur 8-Bit-RGB(A) ohne Zeilensprung");
            channels = color == 6 ? 4 : 3;
        } else if (std::strncmp(type, "IDAT", 4) == 0) {
            packed.insert(packed.end(), data, data + length);
        } else if (std::strncmp(type, "IEND", 4) == 0) {
            break;
        }
        pos += 12 + length;
    }
    if (width <= 0 || height <= 0) return fail("IHDR fehlt");
    const size_t stride = static_cast<size_t>(width) * static_cast<size_t>(channels);
    std::vector<uint8_t> raw((stride + 1) * static_cast<size_t>(height));
    uLongf rawSize = static_cast<uLongf>(raw.size());
    if (uncompress(raw.data(), &rawSize, packed.data(), static_cast<uLong>(packed.size())) != Z_OK ||
        rawSize != raw.size()) {
        return fail("Bilddaten beschädigt");
    }
    std::vector<uint8_t> pixels(stride * static_cast<size_t>(height));
    const size_t bpp = static_cast<size_t>(channels);
    for (size_t y = 0; y < static_cast<size_t>(height); ++y) {
        const uint8_t filter = raw[y * (stride + 1)];
        const uint8_t* in = &raw[y * (stride + 1) + 1];
        uint8_t* row = &pixels[y * stride];
        const uint8_t* up = y > 0 ? &pixels[(y - 1) * stride] : nullptr;
        for (size_t x = 0; x < stride; ++x) {
            const int a = x >= bpp ? row[x - bpp] : 0;
            const int b = up ? up[x] : 0;
            const int c = (up && x >= bpp) ? up[x - bpp] : 0;
            int v = in[x];
            switch (filter) {
                case 0: break;
                case 1: v += a; break;
                case 2: v += b; break;
                case 3: v += (a + b) / 2; break;
                case 4: v += paeth(a, b, c); break;
                default: return fail("unbekannter Zeilenfilter");
            }
            row[x] = static_cast<uint8_t>(v);
        }
    }
    out.width = width;
    out.height = height;
    out.rgba.assign(static_cast<size_t>(width) * static_cast<size_t>(height) * 4, 255);
    for (size_t i = 0; i < static_cast<size_t>(width) * static_cast<size_t>(height); ++i) {
        std::copy_n(&pixels[i * bpp], bpp, &out.rgba[i * 4]);
    }
    return true;
}

Comparison compare(const Image& expected, const Image& actual, int tolerance) {
    Comparison result;
    result.sameSize = expected.width == actual.width && expected.height == actual.height &&
                      expected.rgba.size() == actual.rgba.size();
    if (!result.sameSize) return result;
    result.diff = {expected.width, expected.height, std::vector<uint8_t>(expected.rgba.size())};
    for (size_t i = 0; i < expected.rgba.size(); i += 4) {
        const bool faint = expected.rgba[i + 3] < 16 && actual.rgba[i + 3] < 16;
        int worst = 0;
        for (int c = faint ? 3 : 0; c < 4; ++c) {
            worst = std::max(worst, std::abs(int(expected.rgba[i + c]) - int(actual.rgba[i + c])));
        }
        result.maxDifference = std::max(result.maxDifference, worst);
        uint8_t* d = &result.diff.rgba[i];
        if (worst > tolerance) {
            ++result.pixelsOver;
            d[0] = 255, d[1] = 0, d[2] = 0;
        } else {
            // Blasses Graubild des Erwarteten als Orientierung.
            const int gray = (expected.rgba[i] + expected.rgba[i + 1] + expected.rgba[i + 2]) / 3;
            d[0] = d[1] = d[2] = static_cast<uint8_t>(192 + gray / 4);
        }
        d[3] = 255;
    }
    return result;
}

}  // namespace atelier::testing
