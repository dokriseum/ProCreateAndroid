// ColorDrop (Spec 05 §3): Flächensuche und Füllen auf der CPU.

#include <gtest/gtest.h>

#include <vector>

#include "atelier/flood_fill.h"

using atelier::FillMask;

namespace {

constexpr int32_t kW = 20;
constexpr int32_t kH = 10;

struct Image {
    std::vector<uint8_t> px = std::vector<uint8_t>(kW * kH * 4, 0);
    uint8_t* at(int x, int y) { return &px[(static_cast<size_t>(y) * kW + x) * 4]; }
    void set(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a) {
        uint8_t* p = at(x, y);
        p[0] = r, p[1] = g, p[2] = b, p[3] = a;
    }
};

/// Senkrechte schwarze Linie bei x = 8 teilt das Bild.
Image split() {
    Image img;
    for (int y = 0; y < kH; ++y) img.set(8, y, 0, 0, 0, 255);
    return img;
}

}  // namespace

TEST(FloodFill, FuelltBisZurLinieMitSaum) {
    Image img = split();
    const FillMask mask = atelier::floodFill(img.px.data(), kW, kH, 2, 5, 0.1f);
    EXPECT_EQ(mask.cells[5 * kW + 2], FillMask::kArea);
    EXPECT_EQ(mask.cells[5 * kW + 7], FillMask::kArea);
    EXPECT_EQ(mask.cells[5 * kW + 8], FillMask::kEdge) << "die Linie ist Saum";
    EXPECT_EQ(mask.cells[5 * kW + 9], 0) << "dahinter nichts";
    EXPECT_EQ(mask.left, 0);
    EXPECT_EQ(mask.right, 9);

    const uint8_t red[4] = {200, 0, 0, 255};
    atelier::applyFill(img.px.data(), mask, red);
    EXPECT_EQ(img.at(3, 3)[0], 200);
    EXPECT_EQ(img.at(8, 3)[0], 0) << "deckende Linie bleibt: Saum liegt dahinter";
    EXPECT_EQ(img.at(12, 3)[3], 0);
}

TEST(FloodFill, SaumFuelltHinterHalbdurchsichtigeKanten) {
    Image img = split();
    for (int y = 0; y < kH; ++y) img.set(7, y, 0, 0, 0, 128);  // weiche Kante der Linie
    const FillMask mask = atelier::floodFill(img.px.data(), kW, kH, 2, 5, 0.1f);
    EXPECT_EQ(mask.cells[5 * kW + 7], FillMask::kEdge);
    const uint8_t red[4] = {200, 0, 0, 255};
    atelier::applyFill(img.px.data(), mask, red);
    const uint8_t* p = img.at(7, 5);
    EXPECT_EQ(p[3], 255) << "kein heller Rand mehr";
    EXPECT_NEAR(p[0], 200 * 127 / 255, 1) << "Rot nur hinter dem halb deckenden Schwarz";
}

TEST(FloodFill, SchwellwertNimmtAehnlicheFarbenMit) {
    Image img;
    for (int y = 0; y < kH; ++y)
        for (int x = 0; x < kW; ++x) img.set(x, y, 100, 100, 100, 255);
    for (int y = 0; y < kH; ++y) img.set(10, y, 120, 100, 100, 255);  // leicht andere Spalte
    const FillMask strict = atelier::floodFill(img.px.data(), kW, kH, 0, 0, 0.0f);
    EXPECT_EQ(strict.cells[10], FillMask::kEdge);
    EXPECT_EQ(strict.cells[15], 0);
    const FillMask loose = atelier::floodFill(img.px.data(), kW, kH, 0, 0, 0.05f);
    EXPECT_EQ(loose.cells[10], FillMask::kArea);
    EXPECT_EQ(loose.cells[15], FillMask::kArea);
    EXPECT_NEAR(atelier::pixelDistance(img.at(10, 0), img.at(0, 0)), 20.0f / 510.0f, 1e-6f);
}

TEST(FloodFill, HundertProzentUeberflutetNichtAlles) {
    Image img;
    for (int y = 0; y < kH; ++y)
        for (int x = 0; x < kW; ++x) img.set(x, y, 255, 255, 255, 255);
    img.set(5, 5, 0, 0, 0, 0);  // durchsichtig: Abstand fast 1
    const FillMask mask = atelier::floodFill(img.px.data(), kW, kH, 0, 0, 1.0f);
    EXPECT_NE(mask.cells[5 * kW + 5], FillMask::kArea) << "100 % gilt als 97,6 %";
}

TEST(FloodFill, LeereEbeneWirdGanzGefuelltAusserhalbNichts) {
    Image img;
    const FillMask mask = atelier::floodFill(img.px.data(), kW, kH, 3, 3, 0.0f);
    for (uint8_t c : mask.cells) EXPECT_EQ(c, FillMask::kArea);
    EXPECT_EQ(mask.right, kW);
    EXPECT_EQ(mask.bottom, kH);
    EXPECT_TRUE(atelier::floodFill(img.px.data(), kW, kH, -1, 3, 0.5f).empty());
    EXPECT_TRUE(atelier::floodFill(img.px.data(), kW, kH, 3, kH, 0.5f).empty());
}

TEST(FloodFill, GrosseFlaecheOhneRekursionsTiefe) {
    // Spirale aus Wänden: viele Spannen, Stapel statt Rekursion.
    const int32_t w = 512, h = 512;
    std::vector<uint8_t> px(static_cast<size_t>(w) * h * 4, 0);
    for (int y = 0; y < h; y += 4)
        for (int x = (y / 4) % 2 ? 0 : 4; x < w - ((y / 4) % 2 ? 4 : 0); ++x) px[(static_cast<size_t>(y) * w + x) * 4 + 3] = 255;
    const FillMask mask = atelier::floodFill(px.data(), w, h, 1, 1, 0.0f);
    EXPECT_EQ(mask.cells[static_cast<size_t>(h - 2) * w + 1], FillMask::kArea) << "durch den Zickzack bis unten";
}

TEST(Recolor, FaerbtZusammenhaengendeFarbeUmUndBehaeltDeckung) {
    Image img;
    // Blauer Strich in Zeile 5 (x 2..10) mit weichen Enden, daneben ein getrennter blauer Punkt.
    for (int x = 3; x <= 9; ++x) img.set(x, 5, 0, 0, 200, 255);
    img.set(2, 5, 0, 0, 100, 128);   // halb deckend, gleiche Farbe (premultiplied)
    img.set(10, 5, 0, 0, 50, 64);
    img.set(15, 5, 0, 0, 200, 255);  // nicht verbunden
    img.set(6, 4, 200, 0, 0, 255);   // rot, andere Farbe
    const FillMask mask = atelier::recolorMask(img.px.data(), kW, kH, 5, 5, 0.1f);
    EXPECT_EQ(mask.cells[5 * kW + 2], FillMask::kArea) << "weiche Kante gehört dazu";
    EXPECT_EQ(mask.cells[5 * kW + 10], FillMask::kArea);
    EXPECT_EQ(mask.cells[5 * kW + 15], 0) << "nicht zusammenhängend";
    EXPECT_EQ(mask.cells[4 * kW + 6], 0) << "andere Farbe";
    EXPECT_EQ(mask.cells[5 * kW + 11], 0) << "leere Pixel nie";
    EXPECT_EQ(mask.left, 2);
    EXPECT_EQ(mask.right, 11);
    EXPECT_EQ(mask.top, 5);
    EXPECT_EQ(mask.bottom, 6);

    const uint8_t green[3] = {0, 255, 0};
    atelier::applyRecolor(img.px.data(), mask, green);
    EXPECT_EQ(img.at(5, 5)[1], 255);
    EXPECT_EQ(img.at(5, 5)[2], 0);
    EXPECT_EQ(img.at(2, 5)[3], 128) << "Deckung bleibt";
    EXPECT_EQ(img.at(2, 5)[1], 128) << "premultiplied";
    EXPECT_EQ(img.at(15, 5)[2], 200);
    EXPECT_EQ(img.at(6, 4)[0], 200);
}

TEST(Recolor, FlutNimmtAehnlicheToeneMitLeerBleibtLeer) {
    Image img;
    for (int x = 0; x < 10; ++x) img.set(x, 0, 0, 0, static_cast<uint8_t>(150 + x * 10), 255);  // Blau-Verlauf
    const FillMask narrow = atelier::recolorMask(img.px.data(), kW, kH, 0, 0, 0.05f);
    const FillMask wide = atelier::recolorMask(img.px.data(), kW, kH, 0, 0, 0.5f);
    EXPECT_LT(narrow.right, wide.right) << "mehr Flut, weiter in ähnliche Töne";
    EXPECT_EQ(wide.right, 10);
    EXPECT_TRUE(atelier::recolorMask(img.px.data(), kW, kH, 5, 5, 1.0f).empty()) << "Start auf leerem Pixel";
    EXPECT_TRUE(atelier::recolorMask(img.px.data(), kW, kH, -1, 0, 1.0f).empty());
}
