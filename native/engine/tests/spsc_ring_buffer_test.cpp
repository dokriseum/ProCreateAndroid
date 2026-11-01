#include <gtest/gtest.h>

#include <cstdint>
#include <thread>
#include <vector>

#include "atelier/spsc_ring_buffer.h"

using atelier::SpscRingBuffer;

TEST(SpscRingBuffer, GibtElementeInReihenfolgeZurueck) {
    SpscRingBuffer<int, 8> ring;
    const int in[] = {1, 2, 3};
    EXPECT_EQ(ring.push(in, 3), 3u);
    EXPECT_EQ(ring.size(), 3u);

    int out[8] = {};
    EXPECT_EQ(ring.pop(out, 8), 3u);
    EXPECT_EQ(out[0], 1);
    EXPECT_EQ(out[1], 2);
    EXPECT_EQ(out[2], 3);
    EXPECT_EQ(ring.size(), 0u);
}

TEST(SpscRingBuffer, VollerPufferNimmtNurRestplatzAn) {
    SpscRingBuffer<int, 4> ring;
    const int in[] = {1, 2, 3, 4, 5, 6};
    EXPECT_EQ(ring.push(in, 6), 4u);
    EXPECT_EQ(ring.push(in, 1), 0u);

    int out[4] = {};
    EXPECT_EQ(ring.pop(out, 4), 4u);
    EXPECT_EQ(out[3], 4);  // die zuerst geschriebenen bleiben erhalten
}

TEST(SpscRingBuffer, UeberlaeuftDieIndizesKorrekt) {
    SpscRingBuffer<int, 4> ring;
    int out[4] = {};
    for (int round = 0; round < 1000; ++round) {
        const int in[] = {round, round + 1, round + 2};
        ASSERT_EQ(ring.push(in, 3), 3u);
        ASSERT_EQ(ring.pop(out, 2), 2u);
        ASSERT_EQ(out[0], round);
        ASSERT_EQ(ring.pop(out, 4), 1u);
        ASSERT_EQ(out[0], round + 2);
    }
}

TEST(SpscRingBuffer, LeererPufferLiefertNichts) {
    SpscRingBuffer<int, 4> ring;
    int out[4] = {};
    EXPECT_EQ(ring.pop(out, 4), 0u);
}

TEST(SpscRingBuffer, ZweiThreadsVerlierenUndVertauschenNichts) {
    constexpr uint64_t kTotal = 1'000'000;
    SpscRingBuffer<uint64_t, 1024> ring;

    std::thread producer([&] {
        uint64_t next = 0;
        uint64_t chunk[37];
        while (next < kTotal) {
            size_t n = 0;
            while (n < std::size(chunk) && next + n < kTotal) {
                chunk[n] = next + n;
                ++n;
            }
            next += ring.push(chunk, n);  // bei vollem Puffer erneut versuchen
        }
    });

    uint64_t expected = 0;
    bool inOrder = true;
    uint64_t chunk[53];
    while (expected < kTotal) {
        const size_t n = ring.pop(chunk, std::size(chunk));
        for (size_t i = 0; i < n; ++i) {
            inOrder = inOrder && chunk[i] == expected;
            ++expected;
        }
    }
    producer.join();
    EXPECT_TRUE(inOrder);
    EXPECT_EQ(expected, kTotal);
}
