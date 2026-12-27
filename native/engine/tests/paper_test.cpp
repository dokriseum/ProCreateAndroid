// Papier (Spec 13 §3.2): Kachel in Leinwandauflösung und Abweisung der Vertiefungen.

#include <gtest/gtest.h>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <numeric>

#include "atelier/paper.h"

using namespace atelier;

namespace {

/// Nahtlose Wellen.
BrushImage waves(int32_t size) {
    BrushImage image{size, size, {}};
    for (int32_t y = 0; y < size; ++y) {
        for (int32_t x = 0; x < size; ++x) {
            const float a = 6.2831853f / static_cast<float>(size);
            const float v = 0.5f + 0.25f * std::sin(a * static_cast<float>(x)) + 0.25f * std::cos(a * static_cast<float>(y));
            image.gray.push_back(static_cast<uint8_t>(std::lround(v * 255.0f)));
        }
    }
    return image;
}

int at(const BrushImage& image, int32_t x, int32_t y) {
    return image.gray[static_cast<size_t>(y) * static_cast<size_t>(image.width) + static_cast<size_t>(x)];
}

double mean(const BrushImage& image) {
    return std::accumulate(image.gray.begin(), image.gray.end(), 0.0) / static_cast<double>(image.gray.size());
}

}  // namespace

TEST(Paper, GroesseErgibtDieKachelInLeinwandpixeln) {
    const BrushImage image = waves(64);
    EXPECT_EQ(scalePaper(image, 1.0f).gray, image.gray);
    EXPECT_EQ(scalePaper(image, 2.5f).width, 160);
    EXPECT_EQ(scalePaper(image, 0.25f).height, 16);
    EXPECT_EQ(scalePaper(image, 1000.0f).width, kMaxPaperTile);
    EXPECT_EQ(scalePaper(image, 0.0f).width, 1);
    EXPECT_FALSE(scalePaper({}, 1.0f).valid());
}

TEST(Paper, SkaliertBleibtDieKachelNahtlos) {
    for (float scale : {0.3f, 1.7f, 4.0f}) {
        const BrushImage tile = scalePaper(waves(64), scale);
        int inside = 0;
        for (int32_t y = 0; y < tile.height; ++y) {
            for (int32_t x = 1; x < tile.width; ++x) inside = std::max(inside, std::abs(at(tile, x, y) - at(tile, x - 1, y)));
        }
        for (int32_t y = 0; y < tile.height; ++y) {
            EXPECT_LE(std::abs(at(tile, 0, y) - at(tile, tile.width - 1, y)), inside + 1) << scale;
        }
        EXPECT_NEAR(mean(tile), mean(waves(64)), 2.0) << scale;
    }
}

TEST(Paper, StaerkeBegrenztWasVertiefungenAbweisen) {
    const BrushImage image{3, 1, {0, 128, 255}};
    EXPECT_EQ(paperLimit(image, 0.0f, 0.5f).gray, (std::vector<uint8_t>{255, 255, 255}));
    const BrushImage full = paperLimit(image, 1.0f, 0.0f);
    EXPECT_EQ(full.gray[0], 0);
    EXPECT_EQ(full.gray[2], 255);
    const BrushImage half = paperLimit(image, 0.5f, 0.0f);
    EXPECT_NEAR(half.gray[0], 128, 1);
    EXPECT_EQ(half.gray[2], 255);
}

TEST(Paper, ZahnungMachtDenUebergangHartOhneDieReihenfolgeZuAendern) {
    BrushImage ramp{256, 1, {}};
    for (int i = 0; i < 256; ++i) ramp.gray.push_back(static_cast<uint8_t>(i));
    const auto between = [](const BrushImage& image) {
        return std::count_if(image.gray.begin(), image.gray.end(), [](uint8_t v) { return v > 10 && v < 245; });
    };
    long last = 300;
    for (float tooth : {0.0f, 0.4f, 0.8f, 1.0f}) {
        const BrushImage limit = paperLimit(ramp, 1.0f, tooth);
        EXPECT_TRUE(std::is_sorted(limit.gray.begin(), limit.gray.end())) << tooth;
        EXPECT_LT(between(limit), last) << tooth;
        last = static_cast<long>(between(limit));
    }
    EXPECT_LT(last, 20);
}

TEST(Paper, DunkleBilderNehmenBeiHarterZahnungNochFarbeAn) {
    BrushImage dark = waves(64);
    for (uint8_t& v : dark.gray) v = static_cast<uint8_t>(v / 4);
    EXPECT_NEAR(mean(paperLimit(dark, 1.0f, 1.0f)), 128.0, 25.0);
}
