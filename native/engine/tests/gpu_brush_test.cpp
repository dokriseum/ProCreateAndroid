// Form und Körnung mit echtem GLES-Kontext (Spec 03 §3.4–3.5).
// Läuft nur auf Gerät oder Emulator (tools/run-native-tests-on-device.sh). Mit der Umgebungsvariable
// ATELIER_BRUSH_PNG=<Pfad> schreibt SchaubildFuerDieSichtpruefung ein PNG mit Beispielstrichen.

#include <gtest/gtest.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushImage;
using atelier::BrushParams;
using atelier::GrainMode;
using atelier::testing::alphaAt;
using atelier::testing::GpuRenderer;

namespace {

constexpr int32_t kShapeId = 1;
constexpr int32_t kGrainId = 2;

/// 32² Form: obere Hälfte weiß, untere schwarz.
BrushImage topHalf() {
    BrushImage image{32, 32, std::vector<uint8_t>(32 * 32, 0)};
    for (int y = 0; y < 16; ++y) {
        for (int x = 0; x < 32; ++x) image.gray[static_cast<size_t>(y * 32 + x)] = 255;
    }
    return image;
}

/// 16² Körnung: senkrechte Streifen, Spalten 0–7 weiß, 8–15 schwarz.
BrushImage stripes() {
    BrushImage image{16, 16, std::vector<uint8_t>(16 * 16, 0)};
    for (int y = 0; y < 16; ++y) {
        for (int x = 0; x < 8; ++x) image.gray[static_cast<size_t>(y * 16 + x)] = 255;
    }
    return image;
}

/// Ein Dab pro Tipp, 64 px groß, volle Deckung.
BrushParams bigDab() {
    BrushParams brush;
    brush.maxDiameter = 64.0f;
    brush.minDiameterRatio = 1.0f;
    brush.spacing = 2.0f;  // 128 px zwischen Dabs
    brush.hardness = 1.0f;
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    return brush;
}

}  // namespace

TEST(GpuBrushShape, FormbildBestimmtDieDeckungSpiegelnUndUmkehren) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.defineBrushImage(kShapeId, topHalf());
    BrushParams brush = bigDab();
    brush.shape = kShapeId;
    g.renderer.setBrush(brush);
    g.tap(64, 64);
    brush.flipY = true;
    g.renderer.setBrush(brush);
    g.tap(192, 64);
    brush.flipY = false;
    brush.invertShape = true;
    g.renderer.setBrush(brush);
    g.tap(64, 192);

    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_GT(alphaAt(tile, 64, 48), 250);  // obere Hälfte deckt
    EXPECT_EQ(alphaAt(tile, 64, 80), 0);
    EXPECT_EQ(alphaAt(tile, 192, 48), 0);  // gespiegelt: unten deckt
    EXPECT_GT(alphaAt(tile, 192, 80), 250);
    EXPECT_EQ(alphaAt(tile, 64, 176), 0);  // umgekehrt
    EXPECT_GT(alphaAt(tile, 64, 208), 250);
    EXPECT_EQ(alphaAt(tile, 64, 140), 0) << "außerhalb des Dab-Quadrats bleibt nichts";
}

TEST(GpuBrushShape, DrehungFolgtDerStrichrichtung) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.defineBrushImage(kShapeId, topHalf());
    BrushParams brush = bigDab();
    brush.shape = kShapeId;
    brush.rotation = 1.0f;
    g.renderer.setBrush(brush);
    // Dabs bei y = 40 (noch ohne Richtung) und y = 168 (Richtung nach unten, 90° im Uhrzeigersinn).
    g.stroke(128, 40, 128, 200);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_GT(alphaAt(tile, 128, 24), 250);  // erster Dab ungedreht: oben
    // Gedreht wandert „oben" nach rechts.
    EXPECT_GT(alphaAt(tile, 144, 168), 250);
    EXPECT_EQ(alphaAt(tile, 112, 168), 0);
}

TEST(GpuBrushGrain, TexturierteKoernungLiegtFestAufDerLeinwand) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.defineBrushImage(kGrainId, stripes());
    BrushParams brush = bigDab();
    brush.grain = kGrainId;
    brush.grainMode = GrainMode::Textured;
    g.renderer.setBrush(brush);
    g.tap(148, 64);
    g.tap(316, 64);  // anderes Tile, gleiches Muster auf der Leinwand
    const std::vector<uint8_t> left = g.tile(0);
    const std::vector<uint8_t> right = g.tile(1);
    // Spalte x deckt, wenn x mod 16 < 8.
    EXPECT_GT(alphaAt(left, 132, 64), 250);
    EXPECT_EQ(alphaAt(left, 140, 64), 0);
    EXPECT_EQ(alphaAt(left, 136, 64), 0);
    EXPECT_GT(alphaAt(right, 308 - 256, 64), 250);
    EXPECT_EQ(alphaAt(right, 316 - 256, 64), 0);

    // Halbe Tiefe: die schwarzen Streifen decken zur Hälfte.
    brush.grainDepth = 0.5f;
    g.renderer.setBrush(brush);
    g.tap(148, 192);
    const std::vector<uint8_t> half = g.tile(0);
    EXPECT_NEAR(alphaAt(half, 140, 192), 128, 2);
    EXPECT_GT(alphaAt(half, 132, 192), 250);
}

TEST(GpuBrushGrain, BewegendeKoernungWandertMitDemDab) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.defineBrushImage(kGrainId, stripes());
    BrushParams brush = bigDab();
    brush.grain = kGrainId;
    brush.grainMode = GrainMode::Moving;
    brush.grainMovement = 1.0f;
    g.renderer.setBrush(brush);
    g.tap(132, 64);
    // Körnung relativ zur Dabmitte: (x + 0,5 − 132) mod 16 < 8 deckt. Bei x = 104: −27,5 → 4,5 deckt,
    // texturiert läge dort ein schwarzer Streifen.
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_GT(alphaAt(tile, 104, 64), 250);
    EXPECT_EQ(alphaAt(tile, 112, 64), 0);
}

TEST(GpuBrush, GleicherSeedErgibtBitgleicheStriche) {
    BrushParams brush = bigDab();
    brush.spacing = 0.15f;
    brush.shape = kShapeId;
    brush.grain = kGrainId;
    brush.grainMode = GrainMode::Moving;
    brush.grainMovement = 0.5f;
    brush.scatter = 1.0f;
    brush.jitterLateral = 0.4f;
    brush.spacingJitter = 0.5f;
    brush.count = 3;
    brush.countJitter = 0.5f;
    brush.flow = 0.6f;
    std::vector<uint8_t> first;
    for (int run = 0; run < 2; ++run) {
        GpuRenderer g;
        ASSERT_TRUE(g.device);
        g.renderer.defineBrushImage(kShapeId, topHalf());
        g.renderer.defineBrushImage(kGrainId, stripes());
        g.renderer.setBrush(brush);
        g.stroke(30, 30, 220, 200);
        const std::vector<uint8_t> tile = g.tile(0);
        ASSERT_TRUE(atelier::testing::anyInk(tile));
        if (run == 0) {
            first = tile;
        } else {
            EXPECT_EQ(tile, first);
        }
    }
}

// --- Schaubild -------------------------------------------------------------------

namespace {

uint32_t crc32(const uint8_t* data, size_t size, uint32_t crc = 0) {
    crc = ~crc;
    for (size_t i = 0; i < size; ++i) {
        crc ^= data[i];
        for (int k = 0; k < 8; ++k) crc = (crc >> 1) ^ (0xEDB88320u & (0u - (crc & 1u)));
    }
    return ~crc;
}

void put32(std::vector<uint8_t>& out, uint32_t v) {
    for (int shift = 24; shift >= 0; shift -= 8) out.push_back(static_cast<uint8_t>(v >> shift));
}

void chunk(std::vector<uint8_t>& out, const char* type, const std::vector<uint8_t>& data) {
    put32(out, static_cast<uint32_t>(data.size()));
    const size_t start = out.size();
    out.insert(out.end(), type, type + 4);
    out.insert(out.end(), data.begin(), data.end());
    put32(out, crc32(out.data() + start, out.size() - start));
}

/// Unkomprimiertes PNG (zlib mit gespeicherten Blöcken), RGBA8 nicht premultiplied.
bool writePng(const char* path, int32_t width, int32_t height, const std::vector<uint8_t>& rgba) {
    std::vector<uint8_t> raw;
    for (int32_t y = 0; y < height; ++y) {
        raw.push_back(0);  // Filter „keiner"
        raw.insert(raw.end(), rgba.begin() + static_cast<std::ptrdiff_t>(y) * width * 4,
                   rgba.begin() + static_cast<std::ptrdiff_t>(y + 1) * width * 4);
    }
    std::vector<uint8_t> z{0x78, 0x01};
    uint32_t a = 1, b = 0;
    for (uint8_t v : raw) {
        a = (a + v) % 65521;
        b = (b + a) % 65521;
    }
    for (size_t pos = 0; pos < raw.size() || pos == 0; pos += 65535) {
        const size_t n = std::min<size_t>(65535, raw.size() - pos);
        z.push_back(pos + n >= raw.size() ? 1 : 0);
        z.push_back(static_cast<uint8_t>(n));
        z.push_back(static_cast<uint8_t>(n >> 8));
        z.push_back(static_cast<uint8_t>(~n));
        z.push_back(static_cast<uint8_t>(~n >> 8));
        z.insert(z.end(), raw.begin() + static_cast<std::ptrdiff_t>(pos),
                 raw.begin() + static_cast<std::ptrdiff_t>(pos + n));
    }
    put32(z, (b << 16) | a);

    std::vector<uint8_t> png{0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    std::vector<uint8_t> header;
    put32(header, static_cast<uint32_t>(width));
    put32(header, static_cast<uint32_t>(height));
    header.insert(header.end(), {8, 6, 0, 0, 0});  // 8 Bit, RGBA
    chunk(png, "IHDR", header);
    chunk(png, "IDAT", z);
    chunk(png, "IEND", {});
    FILE* file = std::fopen(path, "wb");
    if (file == nullptr) return false;
    const bool ok = std::fwrite(png.data(), 1, png.size(), file) == png.size();
    std::fclose(file);
    return ok;
}

/// Weiche, ausgefranste Kreisform als Beispiel für ein Formbild.
BrushImage ragged() {
    BrushImage image{64, 64, std::vector<uint8_t>(64 * 64, 0)};
    atelier::StrokeRandom random(5);
    for (int y = 0; y < 64; ++y) {
        for (int x = 0; x < 64; ++x) {
            const float d = std::hypot(static_cast<float>(x) - 31.5f, static_cast<float>(y) - 31.5f) / 32.0f;
            const float v = std::clamp((1.0f - d) * 3.0f, 0.0f, 1.0f) * (0.4f + 0.6f * random.next());
            image.gray[static_cast<size_t>(y * 64 + x)] = static_cast<uint8_t>(v * 255.0f);
        }
    }
    return image;
}

/// Kachelbares Rauschen als Papierkörnung.
BrushImage noise() {
    BrushImage image{128, 128, std::vector<uint8_t>(128 * 128, 0)};
    atelier::StrokeRandom random(9);
    for (auto& v : image.gray) v = static_cast<uint8_t>(random.next() < 0.55f ? 255 : 40);
    return image;
}

/// Schmale Ellipse, z. B. für Kalligrafie.
BrushImage nib() {
    BrushImage image{64, 64, std::vector<uint8_t>(64 * 64, 0)};
    for (int y = 0; y < 64; ++y) {
        for (int x = 0; x < 64; ++x) {
            const float dx = (static_cast<float>(x) - 31.5f) / 30.0f;
            const float dy = (static_cast<float>(y) - 31.5f) / 6.0f;
            image.gray[static_cast<size_t>(y * 64 + x)] = dx * dx + dy * dy <= 1.0f ? 255 : 0;
        }
    }
    return image;
}

}  // namespace

TEST(GpuBrush, SchaubildFuerDieSichtpruefung) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.defineBrushImage(1, ragged());
    g.renderer.defineBrushImage(2, noise());
    g.renderer.defineBrushImage(3, nib());
    g.renderer.defineBrushImage(4, stripes());

    BrushParams brush;
    brush.color = {0.1f, 0.2f, 0.5f, 1.0f};
    brush.maxDiameter = 40.0f;
    brush.minDiameterRatio = 1.0f;
    // 1: rund, Papierkörnung (texturiert)
    brush.grain = 2;
    g.renderer.setBrush(brush);
    g.stroke(30, 40, 480, 60);
    // 2: ausgefranste Form, gestreut und gezittert
    brush.grain = 0;
    brush.shape = 1;
    brush.scatter = 1.0f;
    brush.jitterLateral = 0.3f;
    brush.spacing = 0.25f;
    brush.flow = 0.7f;
    g.renderer.setBrush(brush);
    g.stroke(30, 130, 480, 150);
    // 3: Kalligrafie-Feder, fest gedreht, entlang einer Diagonale
    brush = BrushParams{};
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    brush.maxDiameter = 36.0f;
    brush.minDiameterRatio = 1.0f;
    brush.shape = 3;
    brush.spacing = 0.03f;
    brush.randomized = false;
    g.renderer.setBrush(brush);
    g.stroke(40, 200, 200, 320);
    g.stroke(200, 320, 480, 210);
    // 4: Form folgt dem Strich, Anzahl 4, bewegende Streifenkörnung
    brush.shape = 1;
    brush.rotation = 1.0f;
    brush.count = 4;
    brush.jitterLateral = 0.5f;
    brush.spacing = 0.4f;
    brush.grain = 4;
    brush.grainMode = GrainMode::Moving;
    brush.color = {0.6f, 0.1f, 0.1f, 1.0f};
    g.renderer.setBrush(brush);
    g.stroke(30, 400, 480, 470);

    const char* path = std::getenv("ATELIER_BRUSH_PNG");
    if (path == nullptr) GTEST_SKIP() << "ATELIER_BRUSH_PNG nicht gesetzt";
    // 2×2 Tiles auf Weiß zusammensetzen (premultiplied über Weiß).
    std::vector<uint8_t> image(512 * 512 * 4, 255);
    for (size_t t = 0; t < 4; ++t) {
        const std::vector<uint8_t> tile = g.tile(t);
        if (tile.empty()) continue;
        const int ox = static_cast<int>(t % 2) * 256;
        const int oy = static_cast<int>(t / 2) * 256;
        for (int y = 0; y < 256; ++y) {
            for (int x = 0; x < 256; ++x) {
                const uint8_t* src = &tile[(static_cast<size_t>(y) * 256 + static_cast<size_t>(x)) * 4];
                uint8_t* dst = &image[(static_cast<size_t>(oy + y) * 512 + static_cast<size_t>(ox + x)) * 4];
                for (int c = 0; c < 3; ++c) dst[c] = static_cast<uint8_t>(src[c] + (255 - src[3]));
            }
        }
    }
    EXPECT_TRUE(writePng(path, 512, 512, image));
}
