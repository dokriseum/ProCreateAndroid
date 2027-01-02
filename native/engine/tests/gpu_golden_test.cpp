// Golden-Image-Tests (Spec 10 §4): Aufzeichnungen (JSON) deterministisch abspielen und das fertige Bild mit dem
// hinterlegten PNG vergleichen. Läuft auf Gerät oder Emulator über tools/golden.sh bzw.
// tools/run-native-tests-on-device.sh.
//
// Umgebungsvariablen:
//   ATELIER_GOLDEN_DIR       Ordner mit <name>.json und <name>.png (ohne: Test wird übersprungen)
//   ATELIER_GOLDEN_OUT       Ausgabeordner für <name>.actual.png und <name>.diff.png bei Abweichung
//   ATELIER_GOLDEN_UPDATE=1  statt zu vergleichen neue Referenzen <name>.png nach ATELIER_GOLDEN_OUT schreiben
//   ATELIER_GOLDEN_GENERATE  Ordner, in den die eingebauten Szenen als <name>.json geschrieben werden

#include <gtest/gtest.h>

#include <dirent.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdlib>
#include <fstream>
#include <optional>
#include <sstream>
#include <string>
#include <utility>
#include <vector>

#include "atelier/adjust.h"
#include "atelier/half.h"
#include "atelier/recording.h"
#include "atelier/tile_codec.h"
#include "golden_image.h"
#include "gpu_fixture.h"

using atelier::BrushImage;
using atelier::BrushParams;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::Json;
using atelier::RecordedEvent;
using atelier::Recording;
using atelier::RenderMode;
using atelier::Renderer;
using atelier::SurfaceSize;
using atelier::ToolType;
using atelier::ViewTransform;

namespace {

constexpr SurfaceSize kSurface{1000, 600};
constexpr SurfaceSize kCanvas{512, 512};
constexpr int64_t kSampleStep = 4'000'000;  // 250 Hz

using Point = std::array<float, 3>;  // x, y, Druck in Leinwandpixeln

/// Baut eine Aufzeichnung aus Strichen in Leinwandkoordinaten, so wie ein Stift sie auf der Oberfläche erzeugt hätte.
class SceneBuilder {
public:
    explicit SceneBuilder(std::string description) {
        recording_.canvas = kCanvas;
        recording_.description = std::move(description);
    }

    SceneBuilder& brush(const BrushParams& brush) {
        RecordedEvent e;
        e.kind = RecordedEvent::Kind::Brush;
        e.brush = brush;
        recording_.events.push_back(e);
        return *this;
    }
    SceneBuilder& image(int32_t id, BrushImage image) {
        RecordedEvent e;
        e.kind = RecordedEvent::Kind::Image;
        e.imageId = id;
        e.image = std::move(image);
        recording_.events.push_back(e);
        return *this;
    }
    SceneBuilder& guide(const atelier::GuideParams& guide) {
        RecordedEvent e;
        e.kind = RecordedEvent::Kind::Guide;
        e.guide = guide;
        recording_.events.push_back(e);
        return *this;
    }
    SceneBuilder& view(std::optional<ViewTransform> view) {
        RecordedEvent e;
        e.kind = RecordedEvent::Kind::View;
        e.view = view;
        recording_.events.push_back(e);
        view_ = view;
        return *this;
    }

    /// Ein Strich durch die Punkte; dazwischen wird alle step Leinwandpixel ein Sample erzeugt.
    SceneBuilder& stroke(const std::vector<Point>& points, ToolType tool = ToolType::Stylus, float step = 6.0f) {
        const atelier::CanvasLayout layout =
            view_ ? Renderer::layoutOf(kCanvas, *view_) : Renderer::fitCanvas(kCanvas, kSurface);
        RecordedEvent e;
        e.kind = RecordedEvent::Kind::Samples;
        e.surface = kSurface;
        const auto add = [&](InputPhase phase, const Point& p) {
            InputSample s;
            s.timestampNanos = time_;
            time_ += kSampleStep;
            s.x = layout.screenX(p[0], p[1]);
            s.y = layout.screenY(p[0], p[1]);
            s.pressure = p[2];
            s.tool = tool;
            s.phase = phase;
            e.samples.push_back(s);
        };
        add(InputPhase::Down, points.front());
        for (size_t i = 1; i < points.size(); ++i) {
            const Point& a = points[i - 1];
            const Point& b = points[i];
            const int n = std::max(1, static_cast<int>(std::hypot(b[0] - a[0], b[1] - a[1]) / step));
            for (int k = 1; k <= n; ++k) {
                const float t = static_cast<float>(k) / static_cast<float>(n);
                add(InputPhase::Move, {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t});
            }
        }
        add(InputPhase::Up, points.back());
        time_ += 100 * kSampleStep;  // Pause zwischen Strichen
        recording_.events.push_back(std::move(e));
        return *this;
    }

    Recording build() const { return recording_; }

private:
    Recording recording_;
    std::optional<ViewTransform> view_;
    int64_t time_ = 1'000'000'000;
};

BrushParams pen(float diameter, atelier::rhi::Color color) {
    BrushParams b;
    b.maxDiameter = diameter;
    b.color = color;
    return b;
}

/// Weiche, ausgefranste Kreisform.
BrushImage ragged() {
    BrushImage image{48, 48, std::vector<uint8_t>(48 * 48, 0)};
    atelier::StrokeRandom random(5);
    for (int y = 0; y < 48; ++y) {
        for (int x = 0; x < 48; ++x) {
            const float d = std::hypot(static_cast<float>(x) - 23.5f, static_cast<float>(y) - 23.5f) / 24.0f;
            const float v = std::clamp((1.0f - d) * 3.0f, 0.0f, 1.0f) * (0.4f + 0.6f * random.next());
            image.gray[static_cast<size_t>(y * 48 + x)] = static_cast<uint8_t>(v * 255.0f);
        }
    }
    return image;
}

/// Kachelbares Papierrauschen.
BrushImage paper() {
    BrushImage image{64, 64, std::vector<uint8_t>(64 * 64, 0)};
    atelier::StrokeRandom random(9);
    for (auto& v : image.gray) v = static_cast<uint8_t>(random.next() < 0.55f ? 255 : 60);
    return image;
}

/// Schmale Feder.
BrushImage nib() {
    BrushImage image{48, 48, std::vector<uint8_t>(48 * 48, 0)};
    for (int y = 0; y < 48; ++y) {
        for (int x = 0; x < 48; ++x) {
            const float dx = (static_cast<float>(x) - 23.5f) / 22.0f;
            const float dy = (static_cast<float>(y) - 23.5f) / 5.0f;
            image.gray[static_cast<size_t>(y * 48 + x)] = dx * dx + dy * dy <= 1.0f ? 255 : 0;
        }
    }
    return image;
}

/// Die eingebauten Szenen; ATELIER_GOLDEN_GENERATE schreibt sie als JSON (danach gelten die Dateien).
std::vector<std::pair<std::string, Recording>> builtInScenes() {
    std::vector<std::pair<std::string, Recording>> scenes;
    const atelier::rhi::Color blue{0.10f, 0.20f, 0.55f, 1.0f};
    const atelier::rhi::Color red{0.70f, 0.12f, 0.10f, 1.0f};
    const atelier::rhi::Color black{0.05f, 0.05f, 0.06f, 1.0f};

    {
        SceneBuilder s("Runde Pinsel: Druckverlauf, Härte, Größe, Strich-Deckkraft");
        BrushParams b = pen(40.0f, blue);
        s.brush(b).stroke({{40, 60, 0.1f}, {470, 80, 1.0f}});
        b.hardness = 0.0f;
        s.brush(b).stroke({{40, 150, 1.0f}, {470, 150, 0.2f}});
        b = pen(12.0f, black);
        b.setMinDiameterRatio(1.0f);
        s.brush(b).stroke({{40, 230, 1}, {150, 330, 1}, {260, 230, 1}, {370, 330, 1}, {470, 230, 1}});
        b = pen(60.0f, red);
        b.opacity = 0.5f;
        s.brush(b).stroke({{60, 420, 1}, {460, 420, 1}}).stroke({{260, 360, 1}, {260, 490, 1}});
        scenes.emplace_back("rund", s.build());
    }
    {
        SceneBuilder s("Rendering-Modi (Spec 03 §4): je zwei sich kreuzende Striche mit Fluss 0,3");
        const RenderMode modes[] = {RenderMode::LightGlaze,   RenderMode::UniformGlaze,    RenderMode::IntenseGlaze,
                                    RenderMode::HeavyGlaze,   RenderMode::UniformBlending, RenderMode::IntenseBlending};
        for (int i = 0; i < 6; ++i) {
            BrushParams b = pen(36.0f, i % 2 ? red : blue);
            b.flow = 0.3f;
            b.hardness = 0.3f;
            b.setMinDiameterRatio(1.0f);
            b.spacing = 0.05f;
            b.renderMode = modes[i];
            const float x = 40.0f + 160.0f * static_cast<float>(i % 3);
            const float y = 40.0f + 240.0f * static_cast<float>(i / 3);
            s.brush(b).stroke({{x, y, 1}, {x + 120, y + 180, 1}}).stroke({{x + 120, y, 1}, {x, y + 180, 1}});
        }
        scenes.emplace_back("rendering_modi", s.build());
    }
    {
        SceneBuilder s("Form und Körnung (Spec 03 §3.4–3.5): Papier, Streuung, Feder, bewegende Körnung");
        s.image(1, ragged()).image(2, paper()).image(3, nib());
        BrushParams b = pen(36.0f, blue);
        b.grain = 2;
        s.brush(b).stroke({{40, 60, 1}, {470, 70, 1}});
        b.grain = 0;
        b.shape = 1;
        b.scatter = 1.0f;
        b.jitterLateral = 0.3f;
        b.spacing = 0.25f;
        b.flow = 0.7f;
        s.brush(b).stroke({{40, 160, 1}, {470, 170, 1}});
        b = pen(30.0f, black);
        b.setMinDiameterRatio(1.0f);
        b.shape = 3;
        b.spacing = 0.03f;
        s.brush(b).stroke({{40, 230, 1}, {200, 340, 1}, {470, 240, 1}});
        b = pen(40.0f, red);
        b.shape = 1;
        b.rotation = 1.0f;
        b.count = 3;
        b.jitterLateral = 0.4f;
        b.spacing = 0.35f;
        b.grain = 2;
        b.grainMode = atelier::GrainMode::Moving;
        s.brush(b).stroke({{40, 420, 1}, {250, 480, 1}, {470, 400, 1}});
        scenes.emplace_back("form_koernung", s.build());
    }
    {
        SceneBuilder s("Glättung und Verjüngung (Spec 03 §3.2–3.3): StreamLine auf Zickzack, Verjüngung");
        std::vector<Point> zigzag;
        for (int i = 0; i <= 40; ++i) {
            zigzag.push_back({40.0f + 10.5f * static_cast<float>(i), i % 2 ? 60.0f : 100.0f, 1.0f});
        }
        BrushParams b = pen(10.0f, blue);
        b.setMinDiameterRatio(1.0f);
        s.brush(b).stroke(zigzag, ToolType::Stylus, 3.0f);
        b.smoothing.streamLine = 1.0f;
        for (Point& p : zigzag) p[1] += 90.0f;
        s.brush(b).stroke(zigzag, ToolType::Stylus, 3.0f);
        b = pen(18.0f, black);
        b.setMinDiameterRatio(1.0f);
        b.pressureTaper = {0.8f, 0.8f, 1.0f, 0.0f, 0.0f};
        s.brush(b).stroke({{40, 300, 1}, {250, 360, 1}, {470, 290, 1}});
        b.touchTaper = {0.5f, 0.5f, 1.0f, 1.0f, 0.3f};
        s.brush(b).stroke({{40, 440, 1}, {470, 440, 1}}, ToolType::Finger);
        scenes.emplace_back("glaettung_verjuengung", s.build());
    }
    {
        SceneBuilder s("Gedrehte und vergrößerte Ansicht: Eingabe landet trotzdem richtig auf der Leinwand");
        s.view(ViewTransform{1.6f, 0.6f, 500.0f, -120.0f});
        BrushParams b = pen(24.0f, red);
        s.brush(b).stroke({{100, 100, 1}, {400, 120, 1}});
        s.view(std::nullopt);
        b.color = blue;
        s.brush(b).stroke({{100, 400, 1}, {400, 380, 1}});
        scenes.emplace_back("ansicht", s.build());
    }
    {
        SceneBuilder s("Radieren und Wischen (Spec 03 §5–6) auf drei Farbstreifen");
        BrushParams b = pen(70.0f, blue);
        b.setMinDiameterRatio(1.0f);
        s.brush(b).stroke({{40, 80, 1}, {470, 80, 1}});
        b.color = red;
        s.brush(b).stroke({{40, 190, 1}, {470, 190, 1}});
        b.color = black;
        s.brush(b).stroke({{40, 300, 1}, {470, 300, 1}});
        // Radieren: Lasur voll, Lasur halb, weiche Mischung, Stift-Rückseite mit dem Malpinsel.
        BrushParams e = pen(28.0f, red);
        e.setMinDiameterRatio(1.0f);
        e.tool = atelier::BrushTool::Erase;
        s.brush(e).stroke({{80, 30, 1}, {90, 350, 1}});
        e.opacity = 0.5f;
        s.brush(e).stroke({{150, 30, 1}, {160, 350, 1}});
        e.opacity = 0.3f;
        e.hardness = 0.0f;
        e.flow = 0.4f;
        e.renderMode = RenderMode::UniformBlending;
        s.brush(e).stroke({{220, 30, 1}, {230, 350, 1}});
        s.brush(pen(16.0f, blue)).stroke({{40, 40, 1}, {470, 340, 1}}, ToolType::Eraser);
        // Wischen: kräftig senkrecht nach unten, sanft mit dem Finger in Wellen, mit nachlassendem Druck.
        BrushParams w = pen(40.0f, blue);
        w.setMinDiameterRatio(1.0f);
        w.tool = atelier::BrushTool::Smudge;
        w.opacity = 0.9f;
        s.brush(w).stroke({{300, 40, 1}, {300, 470, 1}});
        w.opacity = 0.5f;
        w.hardness = 0.2f;
        s.brush(w).stroke({{340, 60, 1}, {370, 200, 1}, {340, 330, 1}, {370, 470, 1}}, ToolType::Finger);
        w.opacity = 1.0f;
        w.hardness = 0.8f;
        s.brush(w).stroke({{420, 50, 1}, {430, 260, 0.6f}, {440, 470, 0.1f}});
        scenes.emplace_back("radieren_wischen", s.build());
    }
    // Radialsymmetrie (Spec 13 §7.1): 5 Segmente gedreht, 12 gespiegelt. Ein Bogen mit Druckverlauf, eine schräge Feder
    // (ihre Form dreht und spiegelt sich mit) und ein durchscheinender Strich über die Mitte.
    for (const bool mirrored : {false, true}) {
        SceneBuilder s(mirrored ? "Radialsymmetrie mit 12 gespiegelten Segmenten" : "Radialsymmetrie mit 5 gedrehten Segmenten");
        atelier::GuideParams g;
        g.type = atelier::GuideType::Symmetry;
        g.symmetry = atelier::SymmetryMode::Radial;
        g.assist = true;
        g.rotational = !mirrored;
        g.sectors = mirrored ? 12 : 5;
        g.originX = 256.0f;
        g.originY = 256.0f;
        g.rotation = 0.2f;
        s.image(1, nib()).guide(g);
        BrushParams b = pen(16.0f, blue);
        s.brush(b).stroke({{300, 262, 0.2f}, {400, 275, 1.0f}, {450, 300, 0.3f}});
        b = pen(24.0f, black);
        b.setMinDiameterRatio(1.0f);
        b.shape = 1;
        b.spacing = 0.04f;
        s.brush(b).stroke({{350, 300, 1}, {400, 340, 1}});
        b = pen(14.0f, red);
        b.opacity = 0.5f;
        s.brush(b).stroke({{240, 256, 1}, {300, 300, 1}});
        scenes.emplace_back(mirrored ? "radial_12" : "radial_5", s.build());
    }
    return scenes;
}

std::string env(const char* name) {
    const char* value = std::getenv(name);
    return value ? value : "";
}

bool readText(const std::string& path, std::string& out) {
    std::ifstream file(path, std::ios::binary);
    if (!file) return false;
    std::ostringstream text;
    text << file.rdbuf();
    out = text.str();
    return true;
}

std::vector<std::string> recordingsIn(const std::string& dir) {
    std::vector<std::string> names;
    if (DIR* d = opendir(dir.c_str())) {
        while (dirent* entry = readdir(d)) {
            const std::string file = entry->d_name;
            if (file.size() > 5 && file.compare(file.size() - 5, 5, ".json") == 0) names.push_back(file.substr(0, file.size() - 5));
        }
        closedir(d);
    }
    std::sort(names.begin(), names.end());
    return names;
}

/// Spielt die Aufzeichnung auf einem frischen Renderer ab und liefert das fertige Bild.
atelier::testing::Image render(const Recording& recording) {
    auto device = atelier::testing::createGpuTestDevice();
    if (!device) return {};
    Renderer renderer(recording.canvas);
    renderer.init(*device);
    atelier::replay(recording, renderer, *device);
    const std::vector<uint8_t> rgba = renderer.readCanvas(*device);
    renderer.release(device.get());
    return atelier::testing::fromPremultiplied(recording.canvas.width, recording.canvas.height, rgba);
}

}  // namespace

TEST(Golden, EingebauteSzenenGehenUeberJsonVerlustfreiHinUndZurueck) {
    for (const auto& [name, recording] : builtInScenes()) {
        const std::string text = recording.toJson().dump();
        Json json;
        ASSERT_TRUE(Json::parse(text, json)) << name;
        Recording back;
        ASSERT_TRUE(Recording::fromJson(json, back)) << name;
        EXPECT_EQ(back.toJson().dump(), text) << name;
    }
}

TEST(Golden, AbspielenIstDeterministisch) {
    const Recording recording = builtInScenes()[2].second;  // Form und Körnung: Zufall, Bilder, Körnung
    const atelier::testing::Image a = render(recording);
    const atelier::testing::Image b = render(recording);
    ASSERT_FALSE(a.empty()) << "Kein GLES-Kontext verfügbar";
    EXPECT_EQ(a.rgba, b.rgba);
}

TEST(Golden, SzenenErzeugen) {
    const std::string out = env("ATELIER_GOLDEN_GENERATE");
    if (out.empty()) GTEST_SKIP() << "ATELIER_GOLDEN_GENERATE nicht gesetzt";
    for (const auto& [name, recording] : builtInScenes()) {
        std::ofstream file(out + "/" + name + ".json", std::ios::binary);
        file << recording.toJson().dump();
        EXPECT_TRUE(file.good()) << name;
    }
}

TEST(Golden, AufzeichnungenErgebenIhreReferenzbilder) {
    const std::string dir = env("ATELIER_GOLDEN_DIR");
    if (dir.empty()) GTEST_SKIP() << "ATELIER_GOLDEN_DIR nicht gesetzt";
    const std::string out = env("ATELIER_GOLDEN_OUT").empty() ? dir : env("ATELIER_GOLDEN_OUT");
    const bool update = env("ATELIER_GOLDEN_UPDATE") == "1";
    const std::vector<std::string> names = recordingsIn(dir);
    ASSERT_FALSE(names.empty()) << "keine Aufzeichnungen in " << dir;
    for (const std::string& name : names) {
        SCOPED_TRACE(name);
        std::string text, error;
        ASSERT_TRUE(readText(dir + "/" + name + ".json", text));
        Json json;
        ASSERT_TRUE(Json::parse(text, json, &error)) << error;
        Recording recording;
        ASSERT_TRUE(Recording::fromJson(json, recording, &error)) << error;
        const atelier::testing::Image actual = render(recording);
        ASSERT_FALSE(actual.empty()) << "Kein GLES-Kontext verfügbar";

        if (update) {
            EXPECT_TRUE(atelier::testing::writePng(out + "/" + name + ".png", actual));
            continue;
        }
        atelier::testing::Image expected;
        ASSERT_TRUE(atelier::testing::readPng(dir + "/" + name + ".png", expected, &error))
            << "Referenzbild fehlt oder ist unlesbar (" << error << "); mit tools/golden.sh update erzeugen";
        const atelier::testing::Comparison result = atelier::testing::compare(expected, actual, recording.tolerance);
        EXPECT_TRUE(result.sameSize) << "Größe weicht ab";
        EXPECT_EQ(result.pixelsOver, 0u) << "größte Abweichung " << result.maxDifference << "/255, Toleranz "
                                         << recording.tolerance << "; Bilder in " << out;
        if (!result.passed()) {
            atelier::testing::writePng(out + "/" + name + ".actual.png", actual);
            if (result.sameSize) atelier::testing::writePng(out + "/" + name + ".diff.png", result.diff);
        }
    }
}

// --- Anpassungen (Spec 07, M4-FX-01) ----------------------------------------------------------

namespace {

/// Vorlage für alle Anpassungen (Tile 0, premultiplied 0…1): Farbfeld, Grauverlauf, Scan mit Linien, zwei Kreise.
std::vector<float> adjustSource() {
    std::vector<float> out(256u * 256u * 4u, 0.0f);
    for (int y = 0; y < 256; ++y) {
        for (int x = 0; x < 256; ++x) {
            const float fx = static_cast<float>(x) + 0.5f, fy = static_cast<float>(y) + 0.5f;
            float c[3] = {0, 0, 0}, alpha = 0;
            if (x >= 20 && x < 164 && y >= 20 && y < 92) {  // Farbton waagerecht, oben blass, unten satt
                const float hue = (fx - 20) / 144 * 6, pale = 1 - (fy - 20) / 72;
                const float rgb[3] = {std::abs(hue - 3) - 1, 2 - std::abs(hue - 2), 2 - std::abs(hue - 4)};
                for (int k = 0; k < 3; ++k) c[k] = 0.9f * (std::clamp(rgb[k], 0.0f, 1.0f) * (1 - pale) + pale);
                alpha = 1;
            } else if (x >= 20 && x < 164 && y >= 100 && y < 124) {  // Grauverlauf
                c[0] = c[1] = c[2] = (fx - 20) / 144;
                alpha = 1;
            } else if (x >= 20 && x < 164 && y >= 132 && y < 236) {  // Scan: getöntes Papier, zum Rand dunkler
                const float shade = 1 - 0.1f * (fx - 20) / 144;
                const float paper[3] = {0.96f * shade, 0.94f * shade, 0.88f * shade};
                const float pencil = std::clamp(2.5f - std::abs((fx - 20) - (fy - 132)), 0.0f, 1.0f) * 0.85f;
                const float blue = std::clamp(3.0f - std::abs(std::hypot(fx - 110, fy - 184) - 30), 0.0f, 1.0f);
                const float ink[3] = {0.1f, 0.2f, 0.7f};
                for (int k = 0; k < 3; ++k) {
                    c[k] = paper[k] + (0.15f - paper[k]) * pencil;
                    c[k] += (ink[k] - c[k]) * blue;
                }
                alpha = 1;
            } else {  // Kreise mit geglätteter Kante: deckend und halb durchsichtig
                const float full = std::clamp(24.5f - std::hypot(fx - 210, fy - 60), 0.0f, 1.0f);
                const float half = std::clamp(24.5f - std::hypot(fx - 210, fy - 160), 0.0f, 1.0f) * 0.5f;
                alpha = std::max(full, half);
                c[0] = 0.85f;
                c[1] = 0.55f;
                c[2] = 0.35f;
            }
            float* o = out.data() + (static_cast<size_t>(y) * 256 + static_cast<size_t>(x)) * 4;
            for (int k = 0; k < 3; ++k) o[k] = c[k] * alpha;
            o[3] = alpha;
        }
    }
    return out;
}

struct AdjustScene {
    std::string name;
    atelier::AdjustKind kind;
    std::vector<float> values;
};

std::vector<AdjustScene> adjustScenes() {
    using atelier::AdjustKind;
    return {
        {"tontrennung", AdjustKind::Posterize, {4}},
        {"schwarzweiss", AdjustKind::BlackWhite, {1, 0.9f, 0.6f, 0.3f, 0.6f, 0.0f, 0.8f}},
        {"farbtemperatur", AdjustKind::Temperature, {0.7f, 0.2f}},
        {"dynamik", AdjustKind::Vibrance, {0.9f, 0}},
        {"kontur", AdjustKind::Outline, {5, 0.1f, 0.3f, 0.8f, 0}},
        {"kontur_innen", AdjustKind::Outline, {5, 0.1f, 0.3f, 0.8f, 2}},
        {"linien", AdjustKind::LineArt, {0.3f, 0.4f}},
        {"verpixeln", AdjustKind::Pixelate, {12}},
    };
}

/// Vorlage laden, Anpassung auf die ganze Ebene anwenden, Tile 0 zurücklesen (RGBA8).
atelier::testing::Image renderAdjust(const AdjustScene& scene, bool deep, bool& supported) {
    using atelier::DocumentCommand;
    atelier::testing::GpuRenderer g(deep);
    supported = g.device != nullptr && g.renderer.deepColor() == deep;
    if (!supported) return {};
    const std::vector<float> source = adjustSource();
    std::vector<uint8_t> bytes(source.size() * (deep ? 2 : 1));
    for (size_t i = 0; i < source.size(); ++i) {
        if (deep) {
            const uint16_t v = atelier::floatToHalf(source[i]);
            std::copy_n(reinterpret_cast<const uint8_t*>(&v), 2, bytes.begin() + static_cast<std::ptrdiff_t>(i * 2));
        } else {
            bytes[i] = static_cast<uint8_t>(std::lround(source[i] * 255.0f));
        }
    }
    g.submit(DocumentCommand::importTiles({atelier::TileData{
        1, 0, atelier::encodeTile(bytes.data(), 256, 256, deep ? atelier::TileFormat::Rgba16F : atelier::TileFormat::Rgba8)}}));
    DocumentCommand begin = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustBegin);
    begin.target = 1;
    g.submit(begin);
    atelier::AdjustParams params;
    params.kind = scene.kind;
    std::copy(scene.values.begin(), scene.values.end(), params.v);
    DocumentCommand set = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    set.adjust = std::make_shared<const atelier::AdjustParams>(params);
    g.submit(set);
    g.submit(DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCommit));
    return atelier::testing::fromPremultiplied(256, 256, g.tile(0));
}

}  // namespace

// Je Filter ein Bild für 8 und eins für 16 Bit: zurückgerechnet aus premultiplied weichen dünn deckende Pixel und die
// Stufengrenzen der Tontrennung voneinander ab. Den direkten Vergleich beider Tiefen macht adjust_test.cpp.
TEST(Golden, AnpassungenErgebenIhreReferenzbilder) {
    const std::string dir = env("ATELIER_GOLDEN_DIR");
    if (dir.empty()) GTEST_SKIP() << "ATELIER_GOLDEN_DIR nicht gesetzt";
    const std::string out = env("ATELIER_GOLDEN_OUT").empty() ? dir : env("ATELIER_GOLDEN_OUT");
    for (const AdjustScene& scene : adjustScenes()) {
        for (const bool deep : {false, true}) {
            const std::string name = "anpassung_" + scene.name + (deep ? "_16" : "");
            SCOPED_TRACE(name);
            bool supported = false;
            const atelier::testing::Image actual = renderAdjust(scene, deep, supported);
            if (deep && !supported) continue;  // Gerät ohne Halbfloat-Zeichenziele
            ASSERT_FALSE(actual.empty()) << "Kein Gerät verfügbar";
            if (env("ATELIER_GOLDEN_UPDATE") == "1") {
                EXPECT_TRUE(atelier::testing::writePng(out + "/" + name + ".png", actual));
                continue;
            }
            atelier::testing::Image expected;
            std::string error;
            ASSERT_TRUE(atelier::testing::readPng(dir + "/" + name + ".png", expected, &error))
                << "Referenzbild fehlt oder ist unlesbar (" << error << "); mit tools/golden.sh update erzeugen";
            const atelier::testing::Comparison result = atelier::testing::compare(expected, actual, 2);
            EXPECT_TRUE(result.sameSize);
            EXPECT_EQ(result.pixelsOver, 0u) << "größte Abweichung " << result.maxDifference << "/255; Bilder in " << out;
            if (!result.passed()) {
                atelier::testing::writePng(out + "/" + name + ".actual.png", actual);
                if (result.sameSize) atelier::testing::writePng(out + "/" + name + ".diff.png", result.diff);
            }
        }
    }
}
