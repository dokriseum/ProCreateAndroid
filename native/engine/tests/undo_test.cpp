#include <gtest/gtest.h>

#include <vector>

#include "atelier/undo.h"

using atelier::PixelRecords;
using atelier::TileSnapshot;

TEST(PixelRecords, KompressionIstVerlustfrei) {
    std::vector<uint8_t> pixels(256 * 256 * 4);
    for (size_t i = 0; i < pixels.size(); ++i) pixels[i] = static_cast<uint8_t>((i * 31) ^ (i >> 7));
    const auto packed = PixelRecords::compress(pixels.data(), pixels.size());
    ASSERT_FALSE(packed.empty());
    std::vector<uint8_t> unpacked(pixels.size());
    ASSERT_TRUE(PixelRecords::decompress(packed, unpacked.data(), unpacked.size()));
    EXPECT_EQ(unpacked, pixels);
}

TEST(PixelRecords, TransparenteTilesWerdenWinzig) {
    std::vector<uint8_t> transparent(256 * 256 * 4, 0);
    const auto packed = PixelRecords::compress(transparent.data(), transparent.size());
    EXPECT_LT(packed.size(), 2048u);  // 256 KiB → rund 1 KiB (LZ4 schafft höchstens etwa 255:1)
}

TEST(PixelRecords, BeschaedigteDatenWerdenAbgelehnt) {
    std::vector<uint8_t> out(64);
    EXPECT_FALSE(PixelRecords::decompress({}, out.data(), out.size()));
    EXPECT_FALSE(PixelRecords::decompress({0xFF, 0x00, 0x13}, out.data(), out.size()));
    std::vector<uint8_t> pixels(64, 7);
    const auto packed = PixelRecords::compress(pixels.data(), pixels.size());
    std::vector<uint8_t> wrongSize(32);
    EXPECT_FALSE(PixelRecords::decompress(packed, wrongSize.data(), wrongSize.size()));
}

TEST(PixelRecords, ZaehltBytesUndGibtNichtMehrErreichbareFrei) {
    PixelRecords records;
    TileSnapshot full;
    full.empty = false;
    full.data.assign(1000, 1);
    records.put(1, {full, TileSnapshot{}});
    records.put(2, {full});
    EXPECT_EQ(records.count(), 2u);
    const size_t both = records.bytes();
    EXPECT_GT(both, 2000u);

    records.retainOnly({2});
    EXPECT_EQ(records.count(), 1u);
    EXPECT_EQ(records.find(1), nullptr);
    EXPECT_LT(records.bytes(), both);

    // Nach dem Tauschen ändert sich die Größe; recount hält den Zähler aktuell.
    (*records.find(2))[0].data.clear();
    records.recount(2);
    EXPECT_LT(records.bytes(), 1000u);
    records.retainOnly({});
    EXPECT_EQ(records.bytes(), 0u);
}
