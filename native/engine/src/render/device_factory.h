#pragma once

#include <android/native_window.h>

#include <memory>

#include "atelier/rhi/rhi.h"

namespace atelier::render {

/// Backend dieses Prozesses (Architektur §4.1): einmal beim ersten Aufruf ermittelt aus der Systemeigenschaft
/// debug.atelier.renderer (auto, vulkan, gles), der Vulkan-Prüfung und der Blockliste.
rhi::Backend selectedBackend();

/// Gerät für ein Fenster im gewählten Backend; scheitert Vulkan, dann GLES (und für den Rest des Prozesses GLES).
std::unique_ptr<rhi::Device> createWindowDevice(ANativeWindow* window);

/// Gerät ohne Fenster im gewählten Backend, mit demselben Rückfall.
std::unique_ptr<rhi::Device> createOffscreenDevice();

/// Gerät ohne Fenster in genau diesem Backend, ohne Rückfall (Tests); nullptr, wenn nicht verfügbar.
std::unique_ptr<rhi::Device> createOffscreenDevice(rhi::Backend backend);

}  // namespace atelier::render
