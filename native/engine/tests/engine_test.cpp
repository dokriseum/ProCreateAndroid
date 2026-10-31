#include <gtest/gtest.h>

#include <memory>

#include "atelier/engine.h"

namespace {

class FakeSurface : public atelier::RenderSurface {
public:
    FakeSurface(int32_t w, int32_t h, bool* released) : w_(w), h_(h), released_(released) {}
    ~FakeSurface() override {
        if (released_ != nullptr) *released_ = true;
    }
    int32_t width() const override { return w_; }
    int32_t height() const override { return h_; }

private:
    int32_t w_;
    int32_t h_;
    bool* released_;
};

}  // namespace

using atelier::Engine;
using atelier::EngineState;
using atelier::SurfaceSize;

TEST(Engine, StartetOhneOberflaeche) {
    Engine engine;
    EXPECT_EQ(engine.state(), EngineState::Idle);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{0, 0}));
    EXPECT_EQ(engine.surfaceGeneration(), 0u);
}

TEST(Engine, AnbindenUebernimmtGroesse) {
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(1920, 1200, nullptr));
    EXPECT_EQ(engine.state(), EngineState::Ready);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{1920, 1200}));
    EXPECT_EQ(engine.surfaceGeneration(), 1u);
}

TEST(Engine, LoesenGibtOberflaecheFrei) {
    bool released = false;
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, &released));
    engine.detachSurface();
    EXPECT_TRUE(released);
    EXPECT_EQ(engine.state(), EngineState::Idle);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{0, 0}));
}

TEST(Engine, ErneutesAnbindenErsetztAlteOberflaeche) {
    bool firstReleased = false;
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, &firstReleased));
    engine.attachSurface(std::make_unique<FakeSurface>(200, 300, nullptr));
    EXPECT_TRUE(firstReleased);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{200, 300}));
    EXPECT_EQ(engine.surfaceGeneration(), 2u);
}

TEST(Engine, ResizeNurMitOberflaecheUndGueltigerGroesse) {
    Engine engine;
    EXPECT_FALSE(engine.resize(800, 600));

    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, nullptr));
    EXPECT_TRUE(engine.resize(800, 600));
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{800, 600}));

    EXPECT_FALSE(engine.resize(0, 600));
    EXPECT_FALSE(engine.resize(800, -1));
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{800, 600}));
}

TEST(Engine, DestruktorGibtOberflaecheFrei) {
    bool released = false;
    {
        Engine engine;
        engine.attachSurface(std::make_unique<FakeSurface>(10, 10, &released));
    }
    EXPECT_TRUE(released);
}

TEST(Engine, LoesenOhneOberflaecheIstWirkungslos) {
    Engine engine;
    engine.detachSurface();
    EXPECT_EQ(engine.state(), EngineState::Idle);
}
