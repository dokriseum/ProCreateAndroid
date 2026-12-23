#include "frame_timeline.h"

#include <android/choreographer.h>
#include <android/looper.h>
#include <dlfcn.h>
#include <pthread.h>

#include <atomic>
#include <condition_variable>
#include <mutex>
#include <thread>
#include <type_traits>
#include <utility>

namespace atelier::android {

namespace {

// Ab API 33 vorhanden, minSdk ist 29: zur Laufzeit nachschlagen. Eigene Zeigertypen, weil die NDK-Kopfdatei die
// Funktionen unter minSdk ausblendet.
struct Api {
    using Callback = void (*)(const void* data, void* user);
    void (*post)(AChoreographer*, Callback, void*) = nullptr;
    size_t (*count)(const void*) = nullptr;
    size_t (*preferred)(const void*) = nullptr;
    int64_t (*present)(const void*, size_t) = nullptr;

    static const Api* get() {
        static const Api api = [] {
            Api a;
            void* lib = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
            if (lib == nullptr) return a;
            const auto find = [lib](auto& target, const char* name) {
                target = reinterpret_cast<std::remove_reference_t<decltype(target)>>(dlsym(lib, name));
            };
            find(a.post, "AChoreographer_postVsyncCallback");
            find(a.count, "AChoreographerFrameCallbackData_getFrameTimelinesLength");
            find(a.preferred, "AChoreographerFrameCallbackData_getPreferredFrameTimelineIndex");
            find(a.present, "AChoreographerFrameCallbackData_getFrameTimelineExpectedPresentationTimeNanos");
            return a;
        }();
        const bool complete = api.post != nullptr && api.count != nullptr && api.preferred != nullptr && api.present != nullptr;
        return complete ? &api : nullptr;
    }
};

/// Eigener Thread mit Looper: der Main-Thread kann mitten in der Compose-Arbeit stecken, der Render-Thread hat keinen.
class FrameTimeline final : public VsyncSource {
public:
    FrameTimeline(const Api& api, Tick tick) : api_(api), tick_(std::move(tick)), thread_([this] { run(); }) {
        std::unique_lock lock(mutex_);
        started_.wait(lock, [this] { return looper_ != nullptr; });
    }

    ~FrameTimeline() override {
        quit_.store(true);
        ALooper_wake(looper_);
        thread_.join();
        ALooper_release(looper_);
    }

    void request() override {
        requested_.store(true);
        ALooper_wake(looper_);
    }

private:
    void run() {
        pthread_setname_np(pthread_self(), "AtelierVsync");
        ALooper* looper = ALooper_prepare(0);
        ALooper_acquire(looper);
        AChoreographer* choreographer = AChoreographer_getInstance();
        {
            std::lock_guard lock(mutex_);
            looper_ = looper;
        }
        started_.notify_all();
        while (!quit_.load()) {
            if (requested_.exchange(false) && !posted_) {
                posted_ = true;
                api_.post(choreographer, &FrameTimeline::onVsync, this);
            }
            ALooper_pollOnce(-1, nullptr, nullptr, nullptr);
        }
        // Ein noch wartender Callback läuft nie: er käme nur über diesen Looper, und der wird nicht mehr abgefragt.
    }

    static void onVsync(const void* data, void* user) {
        auto* self = static_cast<FrameTimeline*>(user);
        self->posted_ = false;
        const Api& api = self->api_;
        // Abstand zweier Bilder: voraussichtliche Anzeigezeiten der bevorzugten und der folgenden Timeline.
        int64_t interval = 0;
        const size_t count = api.count(data);
        const size_t preferred = api.preferred(data);
        if (count >= 2 && preferred < count) {
            const size_t next = preferred + 1 < count ? preferred + 1 : preferred;
            interval = api.present(data, next) - api.present(data, next - 1);
        }
        self->tick_(interval > 0 && interval < 100'000'000 ? interval : 0);
    }

    const Api& api_;
    Tick tick_;
    std::mutex mutex_;
    std::condition_variable started_;
    ALooper* looper_ = nullptr;
    bool posted_ = false;  ///< nur auf dem eigenen Thread
    std::atomic<bool> requested_{false};
    std::atomic<bool> quit_{false};
    std::thread thread_;
};

}  // namespace

std::unique_ptr<VsyncSource> createFrameTimeline(VsyncSource::Tick tick) {
    const Api* api = Api::get();
    if (api == nullptr) return nullptr;
    return std::make_unique<FrameTimeline>(*api, std::move(tick));
}

}  // namespace atelier::android
