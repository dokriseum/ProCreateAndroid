// Halbfloat der 16-Bit-Leinwand (atelier/half.h).

#include <gtest/gtest.h>

#include <cmath>

#include "atelier/half.h"

using atelier::floatToHalf;
using atelier::halfToFloat;
using atelier::halfToUnorm;
using atelier::unormToHalf;

TEST(Half, BekannteWerte) {
    EXPECT_EQ(floatToHalf(0.0f), 0x0000);
    EXPECT_EQ(floatToHalf(-0.0f), 0x8000);
    EXPECT_EQ(floatToHalf(1.0f), 0x3C00);
    EXPECT_EQ(floatToHalf(0.5f), 0x3800);
    EXPECT_EQ(floatToHalf(-2.0f), 0xC000);
    EXPECT_EQ(floatToHalf(65504.0f), 0x7BFF);
    EXPECT_EQ(floatToHalf(1e6f), 0x7C00) << "zu groß: unendlich";
    EXPECT_EQ(floatToHalf(std::ldexp(1.0f, -24)), 0x0001) << "kleinste subnormale Zahl";
    EXPECT_EQ(floatToHalf(std::ldexp(1.0f, -26)), 0x0000) << "zu klein";
    EXPECT_TRUE(std::isnan(halfToFloat(floatToHalf(NAN))));
    EXPECT_EQ(halfToFloat(0x3555), 0.333251953125f);
    EXPECT_EQ(halfToFloat(0x0001), std::ldexp(1.0f, -24));
}

TEST(Half, RundetZurNaechstenZahl) {
    // 1 + 1/2048 liegt genau zwischen 1 und 1 + 1/1024: gerade Mantisse (1) gewinnt.
    EXPECT_EQ(floatToHalf(1.0f + 1.0f / 2048.0f), 0x3C00);
    EXPECT_EQ(floatToHalf(1.0f + 3.0f / 2048.0f), 0x3C02);
    EXPECT_EQ(floatToHalf(1.0f + 1.0f / 2048.0f + 1e-6f), 0x3C01);
    for (uint32_t h = 0; h < 0x7C00; ++h) {
        EXPECT_EQ(floatToHalf(halfToFloat(static_cast<uint16_t>(h))), h) << h;
    }
}

TEST(Half, AchtBitWerteUeberstehenDenUmweg) {
    for (int v = 0; v <= 255; ++v) {
        EXPECT_EQ(halfToUnorm(unormToHalf(static_cast<uint8_t>(v))), v) << v;
    }
    EXPECT_EQ(halfToUnorm(floatToHalf(-0.25f)), 0);
    EXPECT_EQ(halfToUnorm(floatToHalf(1.5f)), 255);
    // Zwischen zwei 8-Bit-Stufen: 16 Bit unterscheidet, was 8 Bit gleich macht.
    const uint16_t a = floatToHalf(100.0f / 255.0f);
    const uint16_t b = floatToHalf(100.3f / 255.0f);
    EXPECT_NE(a, b);
    EXPECT_EQ(halfToUnorm(a), halfToUnorm(b));
}
