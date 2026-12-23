#pragma once

#include <memory>

#include "atelier/vsync.h"

namespace atelier::android {

/// Takt aus der Frame-Timeline des Systems (Android 13, API 33); nullptr auf älteren Versionen.
std::unique_ptr<VsyncSource> createFrameTimeline(VsyncSource::Tick tick);

}  // namespace atelier::android
