// Tile-Dateien des Leinwandformats (Spec 09 §1).

#include <gtest/gtest.h>

#include <vector>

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
