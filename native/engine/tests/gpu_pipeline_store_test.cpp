// Übersetzte Vulkan-Pipelines überleben den Neustart (Spec 13 §1.3).

#include <gtest/gtest.h>

#include <filesystem>

#include "atelier/pipeline_store.h"
#include "gpu_fixture.h"

using namespace atelier;
using atelier::testing::GpuRenderer;

namespace fs = std::filesystem;

TEST(GpuPipelineStore, ZweiterStartLaedtUndBewaehrtSich) {
    const fs::path folder = fs::path(::testing::TempDir()) / "atelier-gpu-pipelines";
    fs::remove_all(folder);
    fs::create_directories(folder);
    const fs::path file = folder / PipelineStore::kFileName;
    const fs::path marker = folder / PipelineStore::kMarkerName;
    struct Restore {
        ~Restore() { pipelineStore().setDirectory(""); }
    } restore;
    pipelineStore().setDirectory(folder.string());
    std::vector<uint8_t> first;
    {
        GpuRenderer g;
        if (!g.device || g.device->backend() != rhi::Backend::Vulkan) GTEST_SKIP() << "kein Vulkan";
        g.stroke(60, 60, 300, 300);
        first = g.tile(0);
    }
    ASSERT_TRUE(fs::exists(file));
    EXPECT_GT(fs::file_size(file), 24u);  // mehr als der Kopf; der Software-Renderer selbst legt kaum etwas ab
    EXPECT_FALSE(fs::exists(marker));
    {
        auto device = atelier::testing::createGpuTestDevice();
        ASSERT_TRUE(device);
        EXPECT_TRUE(fs::exists(marker));  // geladen, aber noch kein Bild gezeichnet
    }
    EXPECT_FALSE(fs::exists(marker));  // sauber beendet
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    EXPECT_FALSE(fs::exists(marker));  // erstes Bild übergeben
    g.stroke(60, 60, 300, 300);
    EXPECT_EQ(g.tile(0), first);
}
