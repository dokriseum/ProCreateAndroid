#include "android_window_surface.h"

namespace atelier::android {

AndroidWindowSurface::AndroidWindowSurface(ANativeWindow* window) noexcept : window_(window) {}

AndroidWindowSurface::~AndroidWindowSurface() {
    if (window_ != nullptr) {
        ANativeWindow_release(window_);
    }
}

int32_t AndroidWindowSurface::width() const {
    return ANativeWindow_getWidth(window_);
}

int32_t AndroidWindowSurface::height() const {
    return ANativeWindow_getHeight(window_);
}

}  // namespace atelier::android
