#include "atelier/rhi/backend.h"

#include <gtest/gtest.h>

using namespace atelier::rhi;

namespace {

VulkanDriverInfo driver(uint32_t vendor, const char* name, uint32_t version) {
    VulkanDriverInfo d;
    d.apiVersion = kMinVulkanApi;
    d.vendorId = vendor;
    d.deviceName = name;
    d.driverVersion = version;
    d.featuresOk = true;
    return d;
}

constexpr DriverBlock kTestBlocks[] = {
    {0x13B5, "Mali-G71", 100, "Testgrund A"},
    {0x5143, {}, 0, "Testgrund B"},
};

}  // namespace

TEST(Backend, WunschWirdTolerantGelesen) {
    EXPECT_EQ(parseBackendPreference("vulkan"), BackendPreference::Vulkan);
    EXPECT_EQ(parseBackendPreference(" VK "), BackendPreference::Vulkan);
    EXPECT_EQ(parseBackendPreference("GLES"), BackendPreference::Gles);
    EXPECT_EQ(parseBackendPreference("opengl"), BackendPreference::Gles);
    EXPECT_EQ(parseBackendPreference(""), BackendPreference::Auto);
    EXPECT_EQ(parseBackendPreference("metal"), BackendPreference::Auto);
}

TEST(Backend, AutoNimmtVulkanNurMitTauglichemTreiber) {
    EXPECT_EQ(chooseBackend(BackendPreference::Auto, driver(0x1010, "PowerVR", 1), {}), Backend::Vulkan);
    EXPECT_EQ(chooseBackend(BackendPreference::Auto, std::nullopt, {}), Backend::Gles);

    VulkanDriverInfo old = driver(0x1010, "PowerVR", 1);
    old.apiVersion = (1u << 22);  // 1.0
    EXPECT_FALSE(vulkanSupported(old));
    EXPECT_EQ(chooseBackend(BackendPreference::Auto, old, {}), Backend::Gles);

    VulkanDriverInfo lacking = driver(0x1010, "PowerVR", 1);
    lacking.featuresOk = false;
    EXPECT_EQ(chooseBackend(BackendPreference::Vulkan, lacking, {}), Backend::Gles) << "Wunsch ersetzt keine Prüfung";
}

TEST(Backend, BlocklistePasstNachHerstellerNameUndVersion) {
    EXPECT_NE(findBlock(driver(0x13B5, "Mali-G71 MP8", 100), kTestBlocks), nullptr);
    EXPECT_EQ(findBlock(driver(0x13B5, "Mali-G71 MP8", 101), kTestBlocks), nullptr) << "neuerer Treiber";
    EXPECT_EQ(findBlock(driver(0x13B5, "Mali-G78", 50), kTestBlocks), nullptr) << "anderes Gerät";
    const DriverBlock* all = findBlock(driver(0x5143, "Adreno (TM) 640", 12345), kTestBlocks);
    ASSERT_NE(all, nullptr);
    EXPECT_EQ(all->reason, "Testgrund B");
}

TEST(Backend, BlocklisteWirktNurBeiAuto) {
    const VulkanDriverInfo blocked = driver(0x5143, "Adreno (TM) 640", 1);
    EXPECT_EQ(chooseBackend(BackendPreference::Auto, blocked, kTestBlocks), Backend::Gles);
    EXPECT_EQ(chooseBackend(BackendPreference::Vulkan, blocked, kTestBlocks), Backend::Vulkan);
    EXPECT_EQ(chooseBackend(BackendPreference::Gles, driver(0x1010, "PowerVR", 1), kTestBlocks), Backend::Gles);
}

TEST(Backend, LeererEintragSperrtNichtAlles) {
    constexpr DriverBlock empty[] = {{0, {}, 0, "leer"}};
    EXPECT_EQ(findBlock(driver(0x13B5, "Mali", 1), empty), nullptr);
}

TEST(Backend, NamenFuerAnzeige) {
    EXPECT_STREQ(backendName(Backend::Vulkan), "Vulkan");
    EXPECT_STREQ(backendName(Backend::Gles), "GLES");
}
