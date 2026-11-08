#include "atelier/rhi/backend.h"

#include <algorithm>
#include <cctype>

namespace atelier::rhi {

namespace {

bool equalsIgnoreCase(std::string_view a, std::string_view b) {
    return a.size() == b.size() && std::equal(a.begin(), a.end(), b.begin(), [](char x, char y) {
               return std::tolower(static_cast<unsigned char>(x)) == std::tolower(static_cast<unsigned char>(y));
           });
}

std::string_view trim(std::string_view text) {
    while (!text.empty() && std::isspace(static_cast<unsigned char>(text.front()))) text.remove_prefix(1);
    while (!text.empty() && std::isspace(static_cast<unsigned char>(text.back()))) text.remove_suffix(1);
    return text;
}

}  // namespace

const char* backendName(Backend backend) {
    switch (backend) {
        case Backend::Gles: return "GLES";
        case Backend::Vulkan: return "Vulkan";
        case Backend::None: break;
    }
    return "-";
}

BackendPreference parseBackendPreference(std::string_view text) {
    text = trim(text);
    if (equalsIgnoreCase(text, "gles") || equalsIgnoreCase(text, "opengl") || equalsIgnoreCase(text, "gl")) {
        return BackendPreference::Gles;
    }
    if (equalsIgnoreCase(text, "vulkan") || equalsIgnoreCase(text, "vk")) return BackendPreference::Vulkan;
    return BackendPreference::Auto;
}

// Noch leer: Einträge kommen aus den Gerätetests auf Mali, Adreno und Xclipse (Architektur §11), z. B.
// {0x13B5, "Mali-G", <höchste betroffene Version>, "<Fehlerbild>"}.
std::span<const DriverBlock> defaultBlocklist() {
    return {};
}

const DriverBlock* findBlock(const VulkanDriverInfo& driver, std::span<const DriverBlock> blocklist) {
    for (const DriverBlock& block : blocklist) {
        if (block.vendorId == 0 && block.nameContains.empty()) continue;  // leerer Eintrag sperrt nicht alles
        if (block.vendorId != 0 && block.vendorId != driver.vendorId) continue;
        if (!block.nameContains.empty() && driver.deviceName.find(block.nameContains) == std::string::npos) continue;
        if (block.maxDriverVersion != 0 && driver.driverVersion > block.maxDriverVersion) continue;
        return &block;
    }
    return nullptr;
}

bool vulkanSupported(const VulkanDriverInfo& driver) {
    return driver.featuresOk && driver.apiVersion >= kMinVulkanApi;
}

Backend chooseBackend(BackendPreference preference, const std::optional<VulkanDriverInfo>& driver,
                      std::span<const DriverBlock> blocklist) {
    if (preference == BackendPreference::Gles || !driver || !vulkanSupported(*driver)) return Backend::Gles;
    if (preference == BackendPreference::Vulkan) return Backend::Vulkan;
    return findBlock(*driver, blocklist) == nullptr ? Backend::Vulkan : Backend::Gles;
}

}  // namespace atelier::rhi
