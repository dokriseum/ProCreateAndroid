#include <gtest/gtest.h>

#include <map>
#include <random>
#include <vector>

#include "atelier/tile_store.h"

using atelier::TileStore;

namespace {

std::vector<uint8_t> bytes(size_t size, uint8_t value) { return std::vector<uint8_t>(size, value); }

}  // namespace

TEST(TileStore, UeberDemBudgetWandertDasAeltesteInDieDatei) {
    TileStore store;
    store.configure(250, ::testing::TempDir());
    const int64_t a = store.put(bytes(100, 1));
    const int64_t b = store.put(bytes(100, 2));
    std::vector<uint8_t> out;
    ASSERT_TRUE(store.get(a, out));  // a ist jetzt jünger als b
    store.put(bytes(100, 3));
    EXPECT_EQ(store.ramBytes(), 200u);
    EXPECT_EQ(store.diskBytes(), 100u);
    ASSERT_TRUE(store.get(b, out));
    EXPECT_EQ(out, bytes(100, 2));
    EXPECT_EQ(store.ramBytes(), 200u) << "Lesen holt nichts zurück";
}

TEST(TileStore, OhneVerzeichnisBleibtAllesImSpeicher) {
    TileStore store;
    store.configure(10, "");
    const int64_t a = store.put(bytes(100, 7));
    std::vector<uint8_t> out;
    ASSERT_TRUE(store.get(a, out));
    EXPECT_EQ(out, bytes(100, 7));
    EXPECT_EQ(store.ramBytes(), 100u);

    TileStore broken;
    broken.configure(10, "/gibt/es/nicht");
    const int64_t c = broken.put(bytes(100, 8));
    ASSERT_TRUE(broken.get(c, out));
    EXPECT_EQ(out, bytes(100, 8));
}

TEST(TileStore, FreieStellenWerdenWiederverwendet) {
    TileStore store;
    store.configure(1, ::testing::TempDir());
    std::vector<int64_t> ids;
    for (uint8_t i = 0; i < 8; ++i) ids.push_back(store.put(bytes(100, i)));
    const int64_t size = store.fileSize();
    store.drop(ids[2]);
    store.drop(ids[3]);
    const int64_t big = store.put(bytes(200, 9));  // passt nur in beide zusammen
    EXPECT_EQ(store.fileSize(), size);
    std::vector<uint8_t> out;
    ASSERT_TRUE(store.get(big, out));
    EXPECT_EQ(out, bytes(200, 9));
    store.drop(big);
    for (size_t i : {0u, 1u, 4u, 5u, 6u, 7u}) store.drop(ids[i]);
    EXPECT_EQ(store.count(), 0u);
    EXPECT_EQ(store.fileSize(), 0);
    EXPECT_FALSE(store.get(ids[0], out));
}

TEST(TileStore, ZufaelligeFolgeBleibtFehlerfrei) {
    TileStore store;
    store.configure(4000, ::testing::TempDir());
    std::mt19937 random(5);
    std::map<int64_t, std::vector<uint8_t>> expected;
    std::vector<uint8_t> out;
    for (int step = 0; step < 4000; ++step) {
        if (expected.empty() || random() % 5 < 3) {
            std::vector<uint8_t> data(1 + random() % 700);
            for (uint8_t& v : data) v = static_cast<uint8_t>(random());
            const int64_t id = store.put(data);
            expected.emplace(id, std::move(data));
        } else {
            const auto it = std::next(expected.begin(), static_cast<std::ptrdiff_t>(random() % expected.size()));
            ASSERT_TRUE(store.get(it->first, out));
            ASSERT_EQ(out, it->second);
            store.drop(it->first);
            expected.erase(it);
        }
        ASSERT_LE(store.ramBytes(), 4000u);
    }
    for (const auto& [id, data] : expected) {
        ASSERT_TRUE(store.get(id, out));
        ASSERT_EQ(out, data);
    }
}
