#pragma once

// Gerät der GPU-Tests: Backend über ATELIER_GPU_BACKEND (gles oder vulkan, Standard gles). Das Testskript
// startet alle GPU-Tests einmal je Backend; so laufen auch die Golden-Images gegen Vulkan (Parität, M1-RD-02).

#include <cstdlib>
#include <memory>

#include "atelier/rhi/rhi.h"
#include "render/device_factory.h"

namespace atelier::testing {

inline rhi::Backend gpuTestBackend() {
    const char* value = std::getenv("ATELIER_GPU_BACKEND");
    return rhi::parseBackendPreference(value != nullptr ? value : "") == rhi::BackendPreference::Vulkan
               ? rhi::Backend::Vulkan
               : rhi::Backend::Gles;
}

/// Gerät ohne Fenster im gewählten Backend; nullptr, wenn es auf diesem Gerät fehlt.
inline std::unique_ptr<rhi::Device> createGpuTestDevice() {
    return render::createOffscreenDevice(gpuTestBackend());
}

}  // namespace atelier::testing
