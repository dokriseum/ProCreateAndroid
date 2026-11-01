// JNI-Einstiegspunkte für app.atelier.engine.JniEngineNative.
// Die Grenze bleibt bewusst schmal: Handles und primitive Werte, keine Objekte pro Dab (Architektur §1).

#include <android/native_window_jni.h>
#include <jni.h>

#include <memory>

#include "android_window_surface.h"
#include "atelier/engine.h"
#include "atelier/version.h"
#include "render/gles/gles_device.h"

namespace {

atelier::Engine* fromHandle(jlong handle) {
    return reinterpret_cast<atelier::Engine*>(handle);
}

// Vulkan folgt in M1-RD-02; bis dahin ist GLES das einzige Backend.
std::unique_ptr<atelier::rhi::Device> createDevice(atelier::RenderSurface& surface) {
    auto& window = static_cast<atelier::android::AndroidWindowSurface&>(surface);
    return atelier::gles::GlesDevice::create(window.window());
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_app_atelier_engine_JniEngineNative_nativeVersion(JNIEnv* env, jobject /* this */) {
    return env->NewStringUTF(atelier::engineVersion());
}

JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeCreate(JNIEnv* /* env */, jobject /* this */) {
    return reinterpret_cast<jlong>(new atelier::Engine(&createDevice));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeDestroy(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    delete fromHandle(handle);
}

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAttachSurface(
    JNIEnv* env, jobject /* this */, jlong handle, jobject surface) {
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) {
        return JNI_FALSE;
    }
    fromHandle(handle)->attachSurface(std::make_unique<atelier::android::AndroidWindowSurface>(window));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeDetachSurface(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    fromHandle(handle)->detachSurface();
}

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeResize(
    JNIEnv* /* env */, jobject /* this */, jlong handle, jint width, jint height) {
    return fromHandle(handle)->resize(width, height) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRequestRender(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    fromHandle(handle)->requestRender();
}

}  // extern "C"
