#include <gtest/gtest.h>

#include <vector>

#include "atelier/renderer.h"
#include "fake_device.h"

using atelier::InputPhase;
using atelier::InputSample;
using atelier::Renderer;
using atelier::SurfaceSize;
using atelier::rhi::Rect;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

TEST(Checkerboard, ZellenWechselnUndSindDeckend) {
    const auto px = atelier::makeCheckerboard(4, 2);
    ASSERT_EQ(px.size(), 4u * 4u * 4u);
    auto at = [&](int x, int y) { return px[(y * 4 + x) * 4]; };
    EXPECT_EQ(at(0, 0), at(1, 1));  // gleiche Zelle
    EXPECT_NE(at(0, 0), at(2, 0));  // Nachbarzelle horizontal
    EXPECT_NE(at(0, 0), at(0, 2));  // Nachbarzelle vertikal
    EXPECT_EQ(at(0, 0), at(2, 2));  // diagonal gleich
    for (size_t i = 3; i < px.size(); i += 4) {
        EXPECT_EQ(px[i], 0xFF);
    }
}

TEST(Renderer, InitLegtTesttexturAn) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.init(device);
    ASSERT_EQ(log.count("createTexture"), 3u);  // Leinwand + Kontakt- und Hover-Markierung
    EXPECT_EQ(device.textureDescs[0].width, Renderer::kTestTextureSize);
    EXPECT_EQ(device.textureDescs[0].filter, atelier::rhi::TextureFilter::Nearest);
    renderer.release();
    EXPECT_EQ(log.count("texture-destroyed"), 3u);
}

TEST(Renderer, FrameLoeschtUndZeichnetLeinwandZentriert) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.init(device);
    renderer.renderFrame(device, {1000, 600});

    const std::vector<std::string> expected{"device-created", "createTexture", "createTexture", "createTexture",
                                            "begin",          "clear",         "quad",          "end"};
    EXPECT_EQ(log.entries(), expected);
    EXPECT_EQ(device.lastClear, atelier::kWorkspaceColor);
    EXPECT_EQ(device.lastQuad, (Rect{350.0f, 150.0f, 300.0f, 300.0f}));
    renderer.release();
}

TEST(Renderer, LayoutFolgtDemTatsaechlichenPuffer) {
    CallLog log;
    FakeDevice device(&log);
    device.staleFrames = 1;
    device.staleSize = {1000, 600};  // Puffer noch im Querformat, gemeldet ist Hochformat
    Renderer renderer;
    renderer.init(device);

    EXPECT_EQ(renderer.renderFrame(device, {600, 1000}), (SurfaceSize{1000, 600}));
    EXPECT_EQ(device.lastQuad, Renderer::canvasRect({1000, 600}));

    EXPECT_EQ(renderer.renderFrame(device, {600, 1000}), (SurfaceSize{600, 1000}));
    EXPECT_EQ(device.lastQuad, Renderer::canvasRect({600, 1000}));
    renderer.release();
}

TEST(Renderer, UebersprungenerFrameZeichnetNichts) {
    CallLog log;
    FakeDevice device(&log, /* beginSucceeds = */ false);
    Renderer renderer;
    renderer.init(device);
    EXPECT_TRUE(renderer.renderFrame(device, {100, 100}).isEmpty());
    EXPECT_EQ(log.count("begin"), 1u);
    EXPECT_EQ(log.count("clear"), 0u);
    EXPECT_EQ(log.count("end"), 0u);
    renderer.release();
}

TEST(Renderer, LeereGroesseStartetKeinenFrame) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.renderFrame(device, {0, 100});
    EXPECT_EQ(log.count("begin"), 0u);
}

namespace {

InputSample sample(InputPhase phase, float x, float y, float pressure = 0.5f) {
    InputSample s;
    s.phase = phase;
    s.x = x;
    s.y = y;
    s.pressure = pressure;
    s.tool = atelier::ToolType::Stylus;
    return s;
}

}  // namespace

TEST(RendererInput, KontaktZeichnetMarkierungAnDerStiftspitze) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.init(device);

    const InputSample samples[] = {sample(InputPhase::Down, 100, 200, 0.0f), sample(InputPhase::Move, 300, 400, 1.0f)};
    renderer.applyInput(samples, 2);
    renderer.renderFrame(device, {1000, 600});

    ASSERT_EQ(device.quads.size(), 2u);  // Leinwand + Markierung
    EXPECT_EQ(device.quads[1], Renderer::markerRect(300, 400, Renderer::kMarkerMaxSize));
    renderer.release();
}

TEST(RendererInput, UpUndCancelEntfernenDieMarkierung) {
    for (const InputPhase end : {InputPhase::Up, InputPhase::Cancel}) {
        CallLog log;
        FakeDevice device(&log);
        Renderer renderer;
        renderer.init(device);
        const InputSample samples[] = {sample(InputPhase::Down, 10, 10), sample(end, 10, 10)};
        renderer.applyInput(samples, 2);
        renderer.renderFrame(device, {100, 100});
        EXPECT_EQ(device.quads.size(), 1u);
        renderer.release();
    }
}

TEST(RendererInput, HoverZeigtEigeneMarkierungBisZumKontakt) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.init(device);

    const InputSample hover[] = {sample(InputPhase::Hover, 50, 60)};
    renderer.applyInput(hover, 1);
    renderer.renderFrame(device, {100, 100});
    ASSERT_EQ(device.quads.size(), 2u);
    EXPECT_EQ(device.quads[1], Renderer::markerRect(50, 60, Renderer::kHoverMarkerSize));

    const InputSample down[] = {sample(InputPhase::Down, 50, 60, 0.5f)};
    renderer.applyInput(down, 1);
    renderer.renderFrame(device, {100, 100});
    ASSERT_EQ(device.quads.size(), 4u);  // nur Leinwand + Kontakt, Hover ist aus
    EXPECT_EQ(device.quads[3], Renderer::markerRect(50, 60, Renderer::markerSize(0.5f)));

    const InputSample exit[] = {sample(InputPhase::Up, 50, 60), sample(InputPhase::HoverExit, 50, 60)};
    renderer.applyInput(exit, 2);
    renderer.renderFrame(device, {100, 100});
    EXPECT_EQ(device.quads.size(), 5u);
    renderer.release();
}

TEST(RendererInput, DruckWirdAufGueltigenBereichBegrenzt) {
    EXPECT_FLOAT_EQ(Renderer::markerSize(-1.0f), Renderer::kMarkerMinSize);
    EXPECT_FLOAT_EQ(Renderer::markerSize(5.0f), Renderer::kMarkerMaxSize);
    EXPECT_FLOAT_EQ(Renderer::markerSize(0.5f), (Renderer::kMarkerMinSize + Renderer::kMarkerMaxSize) / 2);
}
