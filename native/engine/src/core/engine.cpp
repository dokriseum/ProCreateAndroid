#include "atelier/engine.h"

namespace atelier {

Engine::~Engine() {
    detachSurface();
}

void Engine::attachSurface(std::unique_ptr<RenderSurface> surface) {
    std::lock_guard lock(mutex_);
    surface_ = std::move(surface);
    if (surface_) {
        size_ = {surface_->width(), surface_->height()};
        ++generation_;
    } else {
        size_ = {};
    }
}

void Engine::detachSurface() {
    std::lock_guard lock(mutex_);
    surface_.reset();
    size_ = {};
}

bool Engine::resize(int32_t width, int32_t height) {
    std::lock_guard lock(mutex_);
    if (!surface_ || width <= 0 || height <= 0) {
        return false;
    }
    size_ = {width, height};
    return true;
}

EngineState Engine::state() const {
    std::lock_guard lock(mutex_);
    return surface_ ? EngineState::Ready : EngineState::Idle;
}

SurfaceSize Engine::surfaceSize() const {
    std::lock_guard lock(mutex_);
    return size_;
}

uint64_t Engine::surfaceGeneration() const {
    std::lock_guard lock(mutex_);
    return generation_;
}

}  // namespace atelier
