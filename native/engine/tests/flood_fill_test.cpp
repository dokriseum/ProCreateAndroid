// ColorDrop (Spec 05 §3): Flächensuche und Füllen auf der CPU.

#include <gtest/gtest.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <thread>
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

// --- Lückenschluss, mehrere Startpunkte, Abbruch (Spec 13 §4.1) ---

namespace {

/// Weißes Blatt mit schwarzen, deckenden Linien.
struct Sketch {
    int32_t w, h;
    std::vector<uint8_t> px;
    Sketch(int32_t width, int32_t height) : w(width), h(height), px(static_cast<size_t>(width) * height * 4, 255) {}
    void rect(int x0, int y0, int x1, int y1, uint8_t v = 0) {
        for (int y = y0; y < y1; ++y) {
            for (int x = x0; x < x1; ++x) {
                uint8_t* p = &px[(static_cast<size_t>(y) * w + x) * 4];
                p[0] = p[1] = p[2] = v;
            }
        }
    }
    /// Rahmen von (40, 40) bis (160, 160), 3 px stark, mit einer Lücke in der rechten Seite.
    static Sketch box(int gap) {
        Sketch s(200, 200);
        s.rect(40, 40, 160, 43);
        s.rect(40, 157, 160, 160);
        s.rect(40, 40, 43, 160);
        s.rect(157, 40, 160, 160);
        s.rect(157, 100, 160, 100 + gap, 255);
        return s;
    }
    FillMask fill(int x, int y, int gap, float threshold = 0.25f) const {
        return atelier::floodFill(atelier::FillRequest{px.data(), w, h, {{x, y}}, threshold, gap, nullptr});
    }
    uint8_t cell(const FillMask& m, int x, int y) const { return m.cells[static_cast<size_t>(y) * w + x]; }
};

}  // namespace

TEST(GapFill, SkizzeMitLueckeLaeuftNichtAus) {
    for (int gap : {1, 2, 3, 8, 15, 32}) {
        SCOPED_TRACE(gap);
        const Sketch s = Sketch::box(gap);
        EXPECT_EQ(s.cell(s.fill(100, 100, 0), 10, 10), FillMask::kArea) << "ohne Lückenschluss läuft sie aus";
        const FillMask m = s.fill(100, 100, gap);
        size_t outside = 0;
        for (int y = 0; y < s.h; ++y) {
            for (int x = 0; x < s.w; ++x) {
                const bool inside = x >= 43 && x < 157 && y >= 43 && y < 157;
                if (inside) {
                    ASSERT_EQ(s.cell(m, x, y), FillMask::kArea) << x << ", " << y << ": bis in die Ecken gefüllt";
                }
                if (x >= 160 || x < 40 || y < 40 || y >= 160) outside += s.cell(m, x, y) != 0;
            }
        }
        EXPECT_EQ(outside, 0u) << "endet in der Lücke";
    }
}

TEST(GapFill, SaumLiegtEinPixelUnterDerLinie) {
    const Sketch s = Sketch::box(8);
    const FillMask m = s.fill(100, 100, 8);
    EXPECT_EQ(s.cell(m, 42, 70), FillMask::kEdge);
    EXPECT_EQ(s.cell(m, 41, 70), 0);
    EXPECT_EQ(m.left, 42);
    EXPECT_EQ(m.top, 42);
}

TEST(GapFill, GroessereLueckeAlsEingestelltBleibtOffen) {
    const Sketch s = Sketch::box(20);
    EXPECT_EQ(s.cell(s.fill(100, 100, 8), 10, 10), FillMask::kArea);
}

TEST(GapFill, LueckeZumBildrandUndSchraegeLinien) {
    // Linie von oben, die 6 px vor dem unteren Rand endet.
    Sketch s(100, 100);
    s.rect(50, 0, 52, 94);
    EXPECT_EQ(s.cell(s.fill(20, 50, 6), 80, 50), 0);
    EXPECT_EQ(s.cell(s.fill(20, 50, 6), 2, 98), FillMask::kArea);
    // Schräge aus einzelnen Pixeln, in der Mitte unterbrochen.
    Sketch d(100, 100);
    for (int i = 0; i < 100; ++i) {
        if (i < 47 || i > 52) d.rect(i, i, std::min(100, i + 2), i + 1);
    }
    EXPECT_EQ(d.cell(d.fill(20, 70, 8), 70, 20), 0);
    EXPECT_EQ(d.cell(d.fill(20, 70, 0), 70, 20), FillMask::kArea);
}

TEST(GapFill, EngeStelleFuelltTrotzGrosserLuecke) {
    // 5 px breiter Streifen: enger als die eingestellte Lücke, also gilt dort eine kleinere.
    Sketch s(100, 60);
    s.rect(0, 20, 100, 22);
    s.rect(0, 27, 100, 29);
    const FillMask m = s.fill(50, 24, 32);
    EXPECT_EQ(s.cell(m, 5, 24), FillMask::kArea);
    EXPECT_EQ(s.cell(m, 95, 22), FillMask::kArea);
    EXPECT_EQ(s.cell(m, 50, 10), 0);
    EXPECT_EQ(s.cell(m, 50, 40), 0);
}

TEST(GapFill, TropfenNebenDerLinieFindetSeineSeite) {
    const Sketch s = Sketch::box(8);
    const FillMask inside = s.fill(44, 44, 16);
    EXPECT_EQ(s.cell(inside, 100, 100), FillMask::kArea);
    EXPECT_EQ(s.cell(inside, 20, 20), 0);
    const FillMask outside = s.fill(161, 60, 16);
    EXPECT_EQ(s.cell(outside, 20, 20), FillMask::kArea);
    EXPECT_EQ(s.cell(outside, 100, 100), 0);
}

TEST(GapFill, MehrereStartpunkteMitEigenerFarbe) {
    Sketch s(60, 20);
    s.rect(20, 0, 22, 20);
    s.rect(40, 0, 42, 20);
    s.rect(42, 0, 60, 20, 128);
    for (int gap : {0, 4}) {
        const FillMask m = atelier::floodFill(
            atelier::FillRequest{s.px.data(), s.w, s.h, {{5, 5}, {50, 5}, {-3, 5}, {6, 6}}, 0.1f, gap, nullptr});
        EXPECT_EQ(s.cell(m, 10, 10), FillMask::kArea);
        EXPECT_EQ(s.cell(m, 30, 10), 0) << "kein Startpunkt in der Mitte";
        EXPECT_EQ(s.cell(m, 55, 10), FillMask::kArea);
        EXPECT_EQ(s.cell(m, 20, 10), FillMask::kEdge);
    }
}

TEST(GapFill, AbbruchLiefertLeereMaske) {
    const Sketch s = Sketch::box(8);
    const std::atomic<bool> cancel{true};
    for (int gap : {0, 8}) {
        EXPECT_TRUE(atelier::floodFill(atelier::FillRequest{s.px.data(), s.w, s.h, {{100, 100}}, 0.2f, gap, &cancel}).empty());
    }
}

TEST(GapFill, RechenzeitGrosserLeinwaende) {
    // Kein fester Grenzwert (Emulator): die Zahlen stehen in der Ausgabe.
    Sketch s(4096, 4096);
    for (int i = 0; i < 4096; i += 512) {
        s.rect(i, 0, i + 6, 4000);
        s.rect(0, i, 4000, i + 6);
    }
    std::printf("%u Kerne\n", std::thread::hardware_concurrency());
    for (int gap : {0, 8, 32}) {
        const auto start = std::chrono::steady_clock::now();
        const FillMask m = s.fill(300, 300, gap);
        const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - start).count();
        std::printf("4096 x 4096, Luecke %d: %lld ms\n", gap, static_cast<long long>(ms));
        EXPECT_FALSE(m.empty());
    }
}
