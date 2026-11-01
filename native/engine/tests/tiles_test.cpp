#include <gtest/gtest.h>

#include <set>
#include <vector>

#include "atelier/tiles.h"

using atelier::TileAtlas;
using atelier::TileGrid;
using atelier::TileLayer;
using atelier::TileSlot;
using atelier::rhi::Rect;

TEST(TileGrid, ZerlegtDieLeinwandInTiles) {
    const TileGrid grid({2048, 1536});
    EXPECT_EQ(grid.columns(), 8);
    EXPECT_EQ(grid.rows(), 6);
    EXPECT_EQ(grid.tileCount(), 48u);
    EXPECT_EQ(grid.tileRect(0), (Rect{0, 0, 256, 256}));
    EXPECT_EQ(grid.tileRect(9), (Rect{256, 256, 256, 256}));  // zweite Zeile, zweite Spalte
}

TEST(TileGrid, RandtilesWerdenAufDieLeinwandZugeschnitten) {
    const TileGrid grid({1000, 300});
    EXPECT_EQ(grid.columns(), 4);
    EXPECT_EQ(grid.rows(), 2);
    EXPECT_EQ(grid.tileRect(3), (Rect{768, 0, 232, 256}));
    EXPECT_EQ(grid.tileRect(7), (Rect{768, 256, 232, 44}));
}

TEST(TileGrid, TilesImRechteck) {
    const TileGrid grid({1024, 1024});
    EXPECT_EQ(grid.tilesIn({10, 10, 20, 20}), (std::vector<size_t>{0}));
    EXPECT_EQ(grid.tilesIn({250, 250, 10, 10}), (std::vector<size_t>{0, 1, 4, 5}));  // über eine Ecke
    EXPECT_EQ(grid.tilesIn({0, 0, 256, 256}), (std::vector<size_t>{0}));  // endet genau an der Grenze
    EXPECT_EQ(grid.tilesIn({-50, -50, 100, 100}), (std::vector<size_t>{0}));  // ragt über den Rand
    EXPECT_EQ(grid.tilesIn({2000, 2000, 10, 10}), (std::vector<size_t>{}));  // ganz außerhalb
    EXPECT_EQ(grid.tilesIn({}), (std::vector<size_t>{}));
    EXPECT_EQ(grid.tilesIn({0, 0, 1024, 1024}).size(), 16u);
}

TEST(TileAtlas, VergibtPlaetzeUndLegtSeitenNachBedarfAn) {
    TileAtlas atlas;
    EXPECT_EQ(atlas.pageCount(), 0);
    std::set<std::pair<int, int>> seen;
    for (int i = 0; i < TileAtlas::kSlotsPerPage; ++i) {
        const TileSlot s = atlas.allocate();
        EXPECT_EQ(s.page, 0);
        EXPECT_TRUE(seen.insert({s.page, s.index}).second);  // kein Platz doppelt
    }
    EXPECT_EQ(atlas.pageCount(), 1);
    EXPECT_EQ(atlas.allocate().page, 1);  // erste Seite voll
    EXPECT_EQ(atlas.usedSlots(), static_cast<size_t>(TileAtlas::kSlotsPerPage) + 1);
}

TEST(TileAtlas, FreigegebenePlaetzeWerdenWiederverwendet) {
    TileAtlas atlas;
    const TileSlot a = atlas.allocate();
    atlas.allocate();
    atlas.release(a);
    EXPECT_EQ(atlas.allocate(), a);
    EXPECT_EQ(atlas.pageCount(), 1);
    atlas.release({});  // ungültiger Platz: wirkungslos
    EXPECT_EQ(atlas.usedSlots(), 2u);
}

TEST(TileAtlas, PlatzRechteckInDerSeite) {
    EXPECT_EQ(TileAtlas::slotRect({0, 0}), (Rect{0, 0, 256, 256}));
    EXPECT_EQ(TileAtlas::slotRect({3, 9}), (Rect{256, 256, 256, 256}));
    EXPECT_EQ(TileAtlas::slotRect({0, 63}), (Rect{1792, 1792, 256, 256}));
}

TEST(TileLayer, IstDuennBesetzt) {
    TileLayer layer(16);
    EXPECT_EQ(layer.allocatedCount(), 0u);
    layer.set(5, {0, 2});
    layer.set(11, {0, 7});
    EXPECT_TRUE(layer.has(5));
    EXPECT_FALSE(layer.has(6));
    EXPECT_EQ(layer.allocatedTiles(), (std::vector<size_t>{5, 11}));
    EXPECT_EQ(layer.take(5), (TileSlot{0, 2}));
    EXPECT_FALSE(layer.has(5));
    EXPECT_FALSE(layer.take(5).valid());
    EXPECT_EQ(layer.allocatedCount(), 1u);
}
