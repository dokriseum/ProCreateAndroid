#include <gtest/gtest.h>

#include <vector>

#include "atelier/renderer.h"
#include "fake_device.h"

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
    EXPECT_EQ(log.count("createTexture"), 1u);
    EXPECT_EQ(device.lastTextureDesc.width, Renderer::kTestTextureSize);
    EXPECT_EQ(device.lastTextureDesc.filter, atelier::rhi::TextureFilter::Nearest);
    renderer.release();
    EXPECT_EQ(log.count("texture-destroyed"), 1u);
}

TEST(Renderer, FrameLoeschtUndZeichnetLeinwandZentriert) {
    CallLog log;
    FakeDevice device(&log);
    Renderer renderer;
    renderer.init(device);
    renderer.renderFrame(device, {1000, 600});

    const std::vector<std::string> expected{"device-created", "createTexture", "begin", "clear", "quad", "end"};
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
