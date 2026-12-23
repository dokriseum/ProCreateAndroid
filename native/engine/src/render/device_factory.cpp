#include "device_factory.h"

#include <android/log.h>
#include <sys/system_properties.h>

#include <atomic>
#include <mutex>

#include "render/gles/gles_device.h"
#include "render/vulkan/vulkan_device.h"

#define LOG_TAG "AtelierRenderer"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace atelier::render {

namespace {

constexpr const char* kPreferenceProperty = "debug.atelier.renderer";

/// Fällt der Vulkan-Treiber so oft aus, geht es in diesem Prozess mit GLES weiter.
constexpr int kMaxVulkanLosses = 2;

std::once_flag selectionOnce;
rhi::Backend selection = rhi::Backend::Gles;
/// Vulkan ließ sich trotz bestandener Prüfung nicht einrichten: ab dann nur noch GLES.
std::atomic<bool> vulkanFailed{false};

void select() {
    char value[PROP_VALUE_MAX] = {};
    __system_property_get(kPreferenceProperty, value);
    const rhi::BackendPreference preference = rhi::parseBackendPreference(value);
    const std::optional<rhi::VulkanDriverInfo> driver = vulkan::VulkanDevice::probe();
    selection = rhi::chooseBackend(preference, driver, rhi::defaultBlocklist());

    const char* reason = "Prüfung bestanden";
    if (preference == rhi::BackendPreference::Gles) {
        reason = "per debug.atelier.renderer gewünscht";
    } else if (!driver) {
        reason = "kein Vulkan-Treiber";
    } else if (!rhi::vulkanSupported(*driver)) {
        reason = "Vulkan 1.1 oder benötigte Formate fehlen";
    } else if (const rhi::DriverBlock* block = rhi::findBlock(*driver, rhi::defaultBlocklist())) {
        reason = preference == rhi::BackendPreference::Vulkan ? "Blockliste per debug.atelier.renderer übergangen"
                                                              : block->reason.data();
    }
    LOGI("Backend %s (%s)%s%s", rhi::backendName(selection), reason, driver ? ", Gerät " : "",
         driver ? driver->deviceName.c_str() : "");
}

rhi::Backend effective() {
    std::call_once(selectionOnce, select);
    if (vulkan::VulkanDevice::losses() >= kMaxVulkanLosses) return rhi::Backend::Gles;
    return vulkanFailed.load() ? rhi::Backend::Gles : selection;
}

void markVulkanFailed() {
    if (!vulkanFailed.exchange(true)) LOGW("Vulkan nicht einsatzbereit, weiter mit GLES");
}

}  // namespace

rhi::Backend selectedBackend() {
    return effective();
}

std::unique_ptr<rhi::Device> createWindowDevice(ANativeWindow* window) {
    if (effective() == rhi::Backend::Vulkan) {
        if (auto device = vulkan::VulkanDevice::create(window)) return device;
        markVulkanFailed();
    }
    return gles::GlesDevice::create(window);
}

std::unique_ptr<rhi::Device> createOffscreenDevice() {
    if (effective() == rhi::Backend::Vulkan) {
        if (auto device = vulkan::VulkanDevice::createOffscreen()) return device;
        markVulkanFailed();
    }
    return gles::GlesDevice::createOffscreen();
}

std::unique_ptr<rhi::Device> createOffscreenDevice(rhi::Backend backend) {
    switch (backend) {
        case rhi::Backend::Vulkan: return vulkan::VulkanDevice::createOffscreen();
        case rhi::Backend::Gles: return gles::GlesDevice::createOffscreen();
        case rhi::Backend::None: break;
    }
    return nullptr;
}

}  // namespace atelier::render
