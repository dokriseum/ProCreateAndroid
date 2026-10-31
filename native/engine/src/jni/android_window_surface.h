#pragma once

#include <android/native_window.h>

#include "atelier/engine.h"

namespace atelier::android {

/// RenderSurface auf Basis eines ANativeWindow. Übernimmt die Referenz und gibt sie im Destruktor frei.
class AndroidWindowSurface final : public RenderSurface {
public:
    explicit AndroidWindowSurface(ANativeWindow* window) noexcept;
    ~AndroidWindowSurface() override;

    AndroidWindowSurface(const AndroidWindowSurface&) = delete;
    AndroidWindowSurface& operator=(const AndroidWindowSurface&) = delete;

    int32_t width() const override;
    int32_t height() const override;

    ANativeWindow* window() const noexcept { return window_; }

private:
    ANativeWindow* window_;
};

}  // namespace atelier::android
