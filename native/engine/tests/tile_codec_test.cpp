// Tile-Dateien des Leinwandformats (Spec 09 §1).

#include <gtest/gtest.h>

#include <cstring>

#include <vector>

#include "atelier/half.h"
#include "atelier/tile_codec.h"

TEST(TileCodec, HinUndZurueckBitgleich) {
    std::vector<uint8_t> rgba(64 * 32 * 4);
    for (size_t i = 0; i < rgba.size(); ++i) rgba[i] = static_cast<uint8_t>(i * 7 % 251);
    const std::vector<uint8_t> data = atelier::encodeTile(rgba.data(), 64, 32);
    EXPECT_EQ(data[0], 'A');
    EXPECT_EQ(data[3], '1');
    std::vector<uint8_t> back;
    ASSERT_TRUE(atelier::decodeTile(data, 64, 32, back));
    EXPECT_EQ(back, rgba);
}

TEST(TileCodec, LeereFlaecheIstKleinFalscheDatenWerdenAbgelehnt) {
    std::vector<uint8_t> empty(256 * 256 * 4, 0);
    const std::vector<uint8_t> data = atelier::encodeTile(empty.data(), 256, 256);
    EXPECT_LT(data.size(), 2000u);
    std::vector<uint8_t> back;
    EXPECT_FALSE(atelier::decodeTile(data, 128, 256, back)) << "andere Größe";
    std::vector<uint8_t> broken = data;
    broken[0] = 'X';
    EXPECT_FALSE(atelier::decodeTile(broken, 256, 256, back));
    broken = data;
    broken.resize(broken.size() - 3);
    EXPECT_FALSE(atelier::decodeTile(broken, 256, 256, back)) << "abgeschnitten";
    EXPECT_FALSE(atelier::decodeTile({}, 256, 256, back));
}

TEST(TileCodec, HalbfloatTilesUndUmrechnung) {
    // 2 × 1 Pixel RGBA16F: Werte zwischen den 8-Bit-Stufen bleiben erhalten.
    const uint16_t values[8] = {atelier::floatToHalf(0.25f), atelier::floatToHalf(0.5f + 1.0f / 1024.0f),
                                atelier::floatToHalf(0.75f), atelier::floatToHalf(1.0f),
                                0, 0, 0, 0};
    std::vector<uint8_t> half(16);
    std::memcpy(half.data(), values, 16);
    const auto file = atelier::encodeTile(half.data(), 2, 1, atelier::TileFormat::Rgba16F);
    EXPECT_EQ(file[8], 1) << "Format im Kopf";
    std::vector<uint8_t> back;
    ASSERT_TRUE(atelier::decodeTileHalf(file, 2, 1, back));
    EXPECT_EQ(back, half);
    std::vector<uint8_t> rgba;
    ASSERT_TRUE(atelier::decodeTile(file, 2, 1, rgba));
    EXPECT_EQ(rgba, (std::vector<uint8_t>{64, 128, 191, 255, 0, 0, 0, 0}));

    // 8-Bit-Dateien lassen sich als Halbfloat laden (16-Bit-Leinwand aus älteren Tiles).
    const std::vector<uint8_t> eight{0, 51, 255, 255};
    const auto file8 = atelier::encodeTile(eight.data(), 1, 1);
    ASSERT_TRUE(atelier::decodeTileHalf(file8, 1, 1, back));
    ASSERT_EQ(back.size(), 8u);
    uint16_t channels[4];
    std::memcpy(channels, back.data(), 8);
    EXPECT_EQ(channels[0], 0);
    EXPECT_FLOAT_EQ(atelier::halfToFloat(channels[1]), atelier::halfToFloat(atelier::floatToHalf(0.2f)));
    EXPECT_EQ(channels[3], 0x3C00);

    auto broken = file;
    broken[8] = 7;  // unbekanntes Format
    EXPECT_FALSE(atelier::decodeTile(broken, 2, 1, rgba));
}
