#include <gtest/gtest.h>

#include <chrono>
#include <memory>
#include <thread>

#include "atelier/engine.h"
#include "atelier/latency.h"
#include "fake_device.h"

using atelier::LatencyTracker;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

namespace {

constexpr int64_t kMs = 1'000'000;

/// Gerät, das bei jedem endFrame eine Frame-Kennung vergibt (wie mit EGL_ANDROID_get_frame_timestamps).
struct TimestampDevice {
    CallLog log;
    FakeDevice device{&log};
    TimestampDevice() { device.presentTimestamps = true; }

    uint64_t submitFrame() {
        device.endFrame();
        return device.lastFrameId();
    }
};

}  // namespace

TEST(LatencyTracker, OhneMessungSindAlleWerteNull) {
    LatencyTracker tracker;
    const auto stats = tracker.stats();
    EXPECT_EQ(stats.toSwap.count, 0u);
    EXPECT_EQ(stats.toPresent.count, 0u);
    EXPECT_FALSE(stats.presentSupported);
}

TEST(LatencyTracker, UebergabelatenzLetzterMittelMaximum) {
    LatencyTracker tracker;
    tracker.frameSubmitted(0, 100 * kMs, 110 * kMs);  // 10 ms
    tracker.frameSubmitted(0, 200 * kMs, 230 * kMs);  // 30 ms
    tracker.frameSubmitted(0, 300 * kMs, 320 * kMs);  // 20 ms
    const auto s = tracker.stats().toSwap;
    EXPECT_EQ(s.count, 3u);
    EXPECT_DOUBLE_EQ(s.lastMs, 20.0);
    EXPECT_DOUBLE_EQ(s.meanMs, 20.0);
    EXPECT_DOUBLE_EQ(s.maxMs, 30.0);
}

TEST(LatencyTracker, FramesOhneEingabeWerdenNichtGemessen) {
    LatencyTracker tracker;
    tracker.frameSubmitted(7, 0, 110 * kMs);
    EXPECT_EQ(tracker.stats().toSwap.count, 0u);
    EXPECT_EQ(tracker.pendingCount(), 0u);
}

TEST(LatencyTracker, FensterVergisstAlteWerte) {
    LatencyTracker tracker;
    tracker.frameSubmitted(0, 0 + 1, 1 + 500 * kMs);  // Ausreißer 500 ms
    for (size_t i = 0; i < LatencyTracker::kWindow; ++i) {
        tracker.frameSubmitted(0, 1000 * kMs, 1008 * kMs);  // 8 ms
    }
    const auto s = tracker.stats().toSwap;
    EXPECT_EQ(s.count, LatencyTracker::kWindow);
    EXPECT_DOUBLE_EQ(s.maxMs, 8.0);  // Ausreißer ist aus dem Fenster gefallen
    EXPECT_DOUBLE_EQ(s.meanMs, 8.0);
}

TEST(LatencyTracker, AnzeigezeitpunktKommtSpaeterAn) {
    TimestampDevice t;
    LatencyTracker tracker;
    const uint64_t first = t.submitFrame();
    tracker.frameSubmitted(first, 100 * kMs, 105 * kMs);
    const uint64_t second = t.submitFrame();
    tracker.frameSubmitted(second, 120 * kMs, 124 * kMs);

    tracker.pollPresent(t.device);  // beide noch ausstehend
    EXPECT_EQ(tracker.pendingCount(), 2u);
    EXPECT_FALSE(tracker.stats().presentSupported);

    t.device.presentTimes[first] = 118 * kMs;  // 18 ms nach der Eingabe angezeigt
    tracker.pollPresent(t.device);
    EXPECT_EQ(tracker.pendingCount(), 1u);
    const auto stats = tracker.stats();
    EXPECT_TRUE(stats.presentSupported);
    EXPECT_EQ(stats.toPresent.count, 1u);
    EXPECT_DOUBLE_EQ(stats.toPresent.lastMs, 18.0);
}

TEST(LatencyTracker, AelterAusstehenderFrameBlockiertJuengere) {
    TimestampDevice t;
    LatencyTracker tracker;
    const uint64_t first = t.submitFrame();
    tracker.frameSubmitted(first, 100 * kMs, 105 * kMs);
    const uint64_t second = t.submitFrame();
    tracker.frameSubmitted(second, 120 * kMs, 124 * kMs);
    t.device.presentTimes[second] = 140 * kMs;  // jüngerer bekannt, älterer nicht

    tracker.pollPresent(t.device);
    EXPECT_EQ(tracker.pendingCount(), 2u);
    t.device.presentTimes[first] = 130 * kMs;
    tracker.pollPresent(t.device);
    EXPECT_EQ(tracker.pendingCount(), 0u);
    EXPECT_EQ(tracker.stats().toPresent.count, 2u);
    EXPECT_DOUBLE_EQ(tracker.stats().toPresent.maxMs, 30.0);
}

TEST(LatencyTracker, VerworfenerFrameZaehltNicht) {
    TimestampDevice t;
    LatencyTracker tracker;
    const uint64_t dropped = t.submitFrame();
    tracker.frameSubmitted(dropped, 100 * kMs, 105 * kMs);
    t.device.presentTimes[dropped] = -1;  // nie angezeigt
    tracker.pollPresent(t.device);
    EXPECT_EQ(tracker.pendingCount(), 0u);
    EXPECT_EQ(tracker.stats().toPresent.count, 0u);
}

TEST(LatencyTracker, WarteschlangeIstBegrenzt) {
    TimestampDevice t;
    LatencyTracker tracker;
    for (size_t i = 0; i < LatencyTracker::kMaxPending + 10; ++i) {
        tracker.frameSubmitted(t.submitFrame(), 100 * kMs, 105 * kMs);
    }
    EXPECT_EQ(tracker.pendingCount(), LatencyTracker::kMaxPending);
    tracker.dropPending();
    EXPECT_EQ(tracker.pendingCount(), 0u);
}

// --- Engine ---------------------------------------------------------------------

namespace {

class SizedSurface : public atelier::RenderSurface {
public:
    int32_t width() const override { return 640; }
    int32_t height() const override { return 480; }
};

bool waitUntil(const std::function<bool()>& condition) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(2);
    while (std::chrono::steady_clock::now() < deadline) {
        if (condition()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return condition();
}

int64_t nowNanos() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

}  // namespace

TEST(EngineLatency, FrameMitEingabeWirdGemessen) {
    CallLog log;
    atelier::Engine engine([&log](atelier::RenderSurface&) { return std::make_unique<FakeDevice>(&log); },
                           atelier::SurfaceSize{64, 64});
    engine.attachSurface(std::make_unique<SizedSurface>());
    ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() >= 1; }));
    EXPECT_EQ(engine.latencyStats().toSwap.count, 0u);  // erster Frame ohne Eingabe

    atelier::InputSample sample;
    sample.phase = atelier::InputPhase::Hover;
    sample.timestampNanos = nowNanos() - 5 * kMs;  // Event vor 5 ms
    engine.pushInput(&sample, 1);

    ASSERT_TRUE(waitUntil([&] { return engine.latencyStats().toSwap.count == 1; }));
    const auto diagnostics = engine.takeDiagnostics();
    EXPECT_GE(diagnostics.frames, 1);
    EXPECT_LE(diagnostics.slowFrames, diagnostics.frames);
    EXPECT_GT(diagnostics.slowestMs, 0.0);
    EXPECT_EQ(diagnostics.gpu, "Testgerät");
    const auto s = engine.latencyStats().toSwap;
    EXPECT_GE(s.lastMs, 5.0);
    EXPECT_LT(s.lastMs, 1000.0);
    EXPECT_FALSE(engine.frontBufferActive());
}

TEST(EngineLatency, VorhergesagteSamplesZaehlenNichtAlsEingabe) {
    CallLog log;
    atelier::Engine engine([&log](atelier::RenderSurface&) { return std::make_unique<FakeDevice>(&log); },
                           atelier::SurfaceSize{64, 64});
    engine.attachSurface(std::make_unique<SizedSurface>());
    ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() >= 1; }));

    atelier::InputSample prediction;
    prediction.timestampNanos = nowNanos() + 20 * kMs;  // Vorhersage liegt in der Zukunft
    prediction.flags = atelier::InputFlags::Predicted;
    const auto before = engine.framesRendered();
    engine.pushInput(&prediction, 1);
    ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() > before; }));
    EXPECT_EQ(engine.latencyStats().toSwap.count, 0u);
}

TEST(EngineLatency, FrontBufferStatusFolgtDemGeraet) {
    CallLog log;
    atelier::Engine engine(
        [&log](atelier::RenderSurface&) {
            auto device = std::make_unique<FakeDevice>(&log);
            device->preserveContents = true;
            return device;
        },
        atelier::SurfaceSize{64, 64});
    engine.attachSurface(std::make_unique<SizedSurface>());
    ASSERT_TRUE(waitUntil([&] { return engine.frontBufferActive(); }));
    engine.detachSurface();
    EXPECT_FALSE(engine.frontBufferActive());
}
