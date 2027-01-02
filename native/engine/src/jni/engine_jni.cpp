// JNI-Einstiegspunkte für app.atelier.engine.JniEngineNative.
// Die Grenze bleibt bewusst schmal: Handles und primitive Werte, keine Objekte pro Dab (Architektur §1).

#include <android/native_window_jni.h>
#include <jni.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <iterator>
#include <map>
#include <memory>
#include <vector>

#include "android_window_surface.h"
#include "frame_timeline.h"
#include "atelier/canvas_resize.h"
#include "atelier/brush_preview.h"
#include "atelier/engine.h"
#include "atelier/pipeline_store.h"
#include "atelier/version.h"
#include "render/device_factory.h"

namespace {

atelier::Engine* fromHandle(jlong handle) {
    return reinterpret_cast<atelier::Engine*>(handle);
}

// Backend nach Prüfung und Blockliste, Rückfall auf GLES (Architektur §4.1).
std::unique_ptr<atelier::rhi::Device> createDevice(atelier::RenderSurface& surface) {
    auto& window = static_cast<atelier::android::AndroidWindowSurface&>(surface);
    return atelier::render::createWindowDevice(window.window());
}

// Pinselstil über die JNI-Grenze: Reihenfolge wie app.atelier.engine.BrushStyle.pack(). Änderungen nur paarweise.
enum BrushFloat {
    kSpacing, kHardness, kFlow, kSpacingJitter, kJitterLateral, kJitterLinear, kRotation,
    kScatter, kCountJitter, kRoundness, kGrainScale, kGrainMovement, kGrainRotation, kGrainDepth, kGrainDepthMin,
    kGrainDepthJitter, kGrainOffsetJitter, kStreamLine, kStreamLinePressure, kStabilization, kMotionFilter,
    kMotionExpression, kPressureTaper, kTouchTaper = kPressureTaper + 5, kDynamics = kTouchTaper + 5,
    // Je Kopplung (PenDynamics-Reihenfolge): Druck, Neigung, Neigungsschwelle, Drehung, Kurvenpunkte, 6 × (x, y).
    kModulationStride = 5 + 2 * atelier::Curve::kMaxPoints,
    kFallOff = kDynamics + atelier::PenDynamics::kCount * kModulationStride,
    kColorDynamics,
    kSpeedDynamics = kColorDynamics + atelier::kColorDynamicsFloats,
    kWetMix = kSpeedDynamics + atelier::kSpeedDynamicsFloats,
    kBrushFloatCount = kWetMix + atelier::kWetMixFloats
};
enum BrushInt { kShape, kGrain, kShapeInput, kGrainMode, kCount, kFlags, kRenderMode, kBrushIntCount };
enum BrushFlag { kInvertShape = 1, kRandomized = 2, kFlipX = 4, kFlipY = 8, kLasso = 16, kLassoOutline = 32, kIgnorePaper = 64 };

/// Pinsel aus den Werten von EngineFacade.setBrush bzw. BrushPreviewRenderer.render.
atelier::BrushParams brushFromJava(JNIEnv* env, jfloat diameter, jfloat opacity, jint argb, jint tool,
                                   jfloatArray floats, jintArray ints, jint secondaryArgb = -1) {
    const auto channel = [argb](int shift) {
        return static_cast<float>((static_cast<uint32_t>(argb) >> shift) & 0xFFu) / 255.0f;
    };
    atelier::BrushParams brush;
    brush.maxDiameter = diameter;
    brush.opacity = opacity;
    if (tool >= 0 && tool <= static_cast<jint>(atelier::BrushTool::Erase)) brush.tool = static_cast<atelier::BrushTool>(tool);
    brush.color = {channel(16), channel(8), channel(0), 1.0f};  // Farbe deckend; die Deckkraft regelt opacity
    const auto secondary = [secondaryArgb](int shift) {
        return static_cast<float>((static_cast<uint32_t>(secondaryArgb) >> shift) & 0xFFu) / 255.0f;
    };
    brush.secondaryColor = {secondary(16), secondary(8), secondary(0), 1.0f};  // Farbdynamik (§3.8)
    if (env->GetArrayLength(floats) == kBrushFloatCount && env->GetArrayLength(ints) == kBrushIntCount) {
        float f[kBrushFloatCount];
        jint i[kBrushIntCount];
        env->GetFloatArrayRegion(floats, 0, kBrushFloatCount, f);
        env->GetIntArrayRegion(ints, 0, kBrushIntCount, i);
        brush.spacing = f[kSpacing];
        brush.hardness = f[kHardness];
        brush.flow = f[kFlow];
        brush.spacingJitter = f[kSpacingJitter];
        brush.jitterLateral = f[kJitterLateral];
        brush.jitterLinear = f[kJitterLinear];
        brush.rotation = f[kRotation];
        brush.scatter = f[kScatter];
        brush.countJitter = f[kCountJitter];
        brush.roundness = f[kRoundness];
        brush.grainScale = f[kGrainScale];
        brush.grainMovement = f[kGrainMovement];
        brush.grainRotation = f[kGrainRotation];
        brush.grainDepth = f[kGrainDepth];
        brush.grainDepthMin = f[kGrainDepthMin];
        brush.grainDepthJitter = f[kGrainDepthJitter];
        brush.grainOffsetJitter = f[kGrainOffsetJitter];
        brush.fallOff = f[kFallOff];
        atelier::unpack(f + kColorDynamics, brush.colorDynamics);
        atelier::unpack(f + kSpeedDynamics, brush.speed);
        atelier::unpack(f + kWetMix, brush.wetMix);
        brush.smoothing = {f[kStreamLine], f[kStreamLinePressure], f[kStabilization], f[kMotionFilter],
                           f[kMotionExpression]};
        // Je Verjüngung: Anfang, Ende, Größe, Deckkraft, Spitze.
        const auto taper = [&f](int first) {
            return atelier::TaperParams{f[first], f[first + 1], f[first + 2], f[first + 3], f[first + 4]};
        };
        brush.pressureTaper = taper(kPressureTaper);
        brush.touchTaper = taper(kTouchTaper);
        for (int32_t k = 0; k < atelier::PenDynamics::kCount; ++k) {
            const float* m = f + kDynamics + k * kModulationStride;
            atelier::Modulation& mod = brush.dynamics.at(k);
            mod.pressure = m[0];
            mod.tilt = m[1];
            mod.tiltAngle = m[2];
            mod.roll = m[3];
            mod.pressureCurve = atelier::Curve::of(m + 5, static_cast<int32_t>(m[4]));
        }
        brush.shape = i[kShape];
        brush.grain = i[kGrain];
        brush.shapeInput = i[kShapeInput] == 1 ? atelier::ShapeInput::Azimuth : atelier::ShapeInput::Touch;
        brush.grainMode = i[kGrainMode] == 0 ? atelier::GrainMode::Moving : atelier::GrainMode::Textured;
        brush.count = i[kCount];
        if (i[kRenderMode] >= 0 && i[kRenderMode] <= static_cast<jint>(atelier::RenderMode::IntenseBlending)) {
            brush.renderMode = static_cast<atelier::RenderMode>(i[kRenderMode]);
        }
        brush.invertShape = (i[kFlags] & kInvertShape) != 0;
        brush.randomized = (i[kFlags] & kRandomized) != 0;
        brush.flipX = (i[kFlags] & kFlipX) != 0;
        brush.flipY = (i[kFlags] & kFlipY) != 0;
        brush.paper = (i[kFlags] & kIgnorePaper) == 0;
        if ((i[kFlags] & kLasso) != 0) {
            brush.lasso = (i[kFlags] & kLassoOutline) != 0 ? atelier::LassoMode::Outline : atelier::LassoMode::Area;
        }
    }
    return brush;
}

/// Szene der 3D-Ansicht aus float[] (Layout siehe EngineFacade.Scene3D.toFloats).
constexpr jsize kSceneFloats = 22 + 4 * 6;

atelier::Scene3D sceneFromJava(JNIEnv* env, jfloatArray values) {
    atelier::Scene3D scene;
    if (values == nullptr || env->GetArrayLength(values) != kSceneFloats) return scene;
    float f[kSceneFloats];
    env->GetFloatArrayRegion(values, 0, kSceneFloats, f);
    scene.active = f[0] != 0.0f;
    scene.yaw = f[1];
    scene.pitch = f[2];
    scene.zoom = f[3];
    scene.panX = f[4];
    scene.panY = f[5];
    scene.fovY = f[6];
    scene.lightCount = static_cast<int>(f[7]);
    for (int k = 0; k < 3; ++k) {
        scene.sky[k] = f[8 + k];
        scene.horizon[k] = f[11 + k];
        scene.ground[k] = f[14 + k];
    }
    scene.exposure = f[17];
    scene.showEnvironment = f[18] != 0.0f;
    scene.transparent = f[19] != 0.0f;
    scene.selectedPart = static_cast<int>(f[20]);
    scene.highlight = f[21];
    for (size_t i = 0; i < 4; ++i) {
        const float* l = f + 22 + i * 6;
        atelier::Light3D& light = scene.lights[i];
        light.azimuth = l[0];
        light.elevation = l[1];
        light.color[0] = l[2];
        light.color[1] = l[3];
        light.color[2] = l[4];
        light.intensity = l[5];
    }
    return scene;
}

/// Vorschau-Kontext der Pinselbibliothek: eigenes Gerät ohne Fenster, nur auf dem erzeugenden Thread nutzbar.
struct PreviewContext {
    std::unique_ptr<atelier::rhi::Device> device;
    std::map<int32_t, atelier::BrushImage> images;
};

atelier::BrushImage imageFromJava(JNIEnv* env, jint width, jint height, jbyteArray gray) {
    atelier::BrushImage image;
    if (gray != nullptr && width > 0 && height > 0 &&
        env->GetArrayLength(gray) == static_cast<jsize>(static_cast<int64_t>(width) * height)) {
        image.width = width;
        image.height = height;
        image.gray.resize(static_cast<size_t>(width) * static_cast<size_t>(height));
        env->GetByteArrayRegion(gray, 0, static_cast<jsize>(image.gray.size()),
                                reinterpret_cast<jbyte*>(image.gray.data()));
    }
    return image;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_app_atelier_engine_JniEngineNative_nativeVersion(JNIEnv* env, jobject /* this */) {
    return env->NewStringUTF(atelier::engineVersion());
}

JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeCreate(JNIEnv* /* env */, jobject /* this */, jint width,
                                                     jint height, jboolean deepColor) {
    if (width <= 0 || height <= 0) return 0;
    auto engine = std::make_unique<atelier::Engine>(&createDevice, atelier::SurfaceSize{width, height}, deepColor == JNI_TRUE);
    engine->setVsync(&atelier::android::createFrameTimeline);
    return reinterpret_cast<jlong>(engine.release());
}

// Ordner für kompilierte Pipelines; gilt für alle Engines des Prozesses.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetPipelineDirectory(JNIEnv* env, jobject /* this */, jstring directory) {
    const char* chars = env->GetStringUTFChars(directory, nullptr);
    if (chars == nullptr) return;
    atelier::pipelineStore().setDirectory(chars);
    env->ReleaseStringUTFChars(directory, chars);
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetPreviewRate(JNIEnv* /* env */, jobject /* this */, jlong handle, jint fps) {
    fromHandle(handle)->setPreviewRate(fps);
}

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFinishStrokes(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    return fromHandle(handle)->finishStrokes() ? JNI_TRUE : JNI_FALSE;
}

// out: Bilder, langsamstes Bild in ms, längste Zeit nach dem Absetzen in ms, 1 = es wartet noch Arbeit.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeStrokeStats(JNIEnv* env, jobject /* this */, jlong handle, jdoubleArray out) {
    const atelier::Engine::StrokeStats s = fromHandle(handle)->takeStrokeStats();
    const jdouble values[4] = {static_cast<jdouble>(s.frames), s.slowestFrameMs, s.settleMs, s.pending ? 1.0 : 0.0};
    if (out != nullptr && env->GetArrayLength(out) >= 4) env->SetDoubleArrayRegion(out, 0, 4, values);
}

// 16-Bit-Leinwand (Spec 01 §2): liegen die Ebenen tatsächlich in RGBA16F?
JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeDeepColor(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    return fromHandle(handle)->deepColor() ? JNI_TRUE : JNI_FALSE;
}

// Druckvorschau einer CMYK-Leinwand (Spec 05 §4); 0 = aus.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetColorProof(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                            jint model) {
    fromHandle(handle)->setColorProof(model);
}

// Ansichtshilfen (Spec 13 §2.2): values = Kontrast der Werteansicht, 0 = aus.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetViewAids(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                          jfloat values, jboolean smoothZoom) {
    fromHandle(handle)->setViewAids({std::isfinite(values) ? std::max(values, 0.0f) : 0.0f, smoothZoom == JNI_TRUE});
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

// Ein Aufruf pro MotionEvent: buffer ist ein Direct-ByteBuffer aus InputSampleBatch mit count Samples.
// Gibt die Anzahl angenommener Samples zurück (weniger bei voller Warteschlange, -1 bei ungültigem Puffer).
JNIEXPORT jint JNICALL
Java_app_atelier_engine_JniEngineNative_nativePushInput(
    JNIEnv* env, jobject /* this */, jlong handle, jobject buffer, jint count) {
    auto* data = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buffer));
    const jlong capacity = env->GetDirectBufferCapacity(buffer);
    if (data == nullptr || count < 0 ||
        static_cast<jlong>(count) * static_cast<jlong>(sizeof(atelier::InputSample)) > capacity) {
        return -1;
    }
    atelier::Engine* engine = fromHandle(handle);
    if (reinterpret_cast<uintptr_t>(data) % alignof(atelier::InputSample) == 0) {
        return static_cast<jint>(
            engine->pushInput(reinterpret_cast<const atelier::InputSample*>(data), static_cast<size_t>(count)));
    }
    // Direct-Buffer ohne passende Ausrichtung: stückweise über einen ausgerichteten Zwischenpuffer.
    atelier::InputSample chunk[64];
    size_t accepted = 0;
    for (size_t done = 0; done < static_cast<size_t>(count);) {
        const size_t n = std::min(std::size(chunk), static_cast<size_t>(count) - done);
        std::memcpy(chunk, data + done * sizeof(atelier::InputSample), n * sizeof(atelier::InputSample));
        accepted += engine->pushInput(chunk, n);  // zählt Verworfenes selbst
        done += n;
    }
    return static_cast<jint>(accepted);
}

// Ebenenstapel von unten nach oben als parallele Arrays gleicher Länge; Farbe ARGB, nicht premultiplied.
namespace {
/// Filterebene: Art, zwölf Werte, dann die Tabelle; null = keiner bzw. unbekannt.
std::shared_ptr<const atelier::AdjustParams> filterParams(JNIEnv* env, jobjectArray filters, jsize index) {
    const auto words = static_cast<jfloatArray>(env->GetObjectArrayElement(filters, index));
    if (words == nullptr) return nullptr;
    std::vector<float> v(static_cast<size_t>(env->GetArrayLength(words)));
    env->GetFloatArrayRegion(words, 0, static_cast<jsize>(v.size()), v.data());
    env->DeleteLocalRef(words);
    if (v.size() < 13 || !(v[0] >= 0.0f && v[0] <= static_cast<float>(atelier::kLastAdjustKind))) return nullptr;
    atelier::AdjustParams p;
    p.kind = static_cast<atelier::AdjustKind>(static_cast<int32_t>(v[0]));
    std::copy_n(v.begin() + 1, 12, p.v);
    p.lut.assign(v.begin() + 13, v.end());
    return std::make_shared<const atelier::AdjustParams>(std::move(p));
}
}  // namespace

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetLayers(JNIEnv* env, jobject /* this */, jlong handle, jlongArray ids,
                                                        jbooleanArray visible, jfloatArray opacity, jintArray blendModes,
                                                        jbooleanArray locked, jlongArray structure, jlong activeId,
                                                        jint backgroundArgb, jboolean backgroundVisible,
                                                        jobjectArray filters) {
    const jsize count = env->GetArrayLength(ids);
    if (count == 0 || env->GetArrayLength(visible) != count || env->GetArrayLength(opacity) != count ||
        env->GetArrayLength(blendModes) != count || env->GetArrayLength(locked) != count ||
        env->GetArrayLength(structure) != count * 3) {
        return JNI_FALSE;
    }
    std::vector<jlong> structureValues(static_cast<size_t>(count) * 3);
    env->GetLongArrayRegion(structure, 0, count * 3, structureValues.data());
    std::vector<jlong> idValues(static_cast<size_t>(count));
    std::vector<jboolean> visibleValues(static_cast<size_t>(count));
    std::vector<jfloat> opacityValues(static_cast<size_t>(count));
    env->GetLongArrayRegion(ids, 0, count, idValues.data());
    env->GetBooleanArrayRegion(visible, 0, count, visibleValues.data());
    env->GetFloatArrayRegion(opacity, 0, count, opacityValues.data());
    std::vector<jint> modeValues(static_cast<size_t>(count));
    env->GetIntArrayRegion(blendModes, 0, count, modeValues.data());
    std::vector<jboolean> lockedValues(static_cast<size_t>(count));
    env->GetBooleanArrayRegion(locked, 0, count, lockedValues.data());

    atelier::LayerStack stack;
    for (jsize i = 0; i < count; ++i) {
        const jint mode = modeValues[static_cast<size_t>(i)];
        const auto blendMode = mode >= 0 && mode < atelier::kBlendModeCount ? static_cast<atelier::BlendMode>(mode)
                                                                            : atelier::BlendMode::Normal;
        atelier::LayerDesc desc{idValues[static_cast<size_t>(i)], visibleValues[static_cast<size_t>(i)] == JNI_TRUE,
                                opacityValues[static_cast<size_t>(i)], blendMode,
                                lockedValues[static_cast<size_t>(i)] == JNI_TRUE};
        const auto at = static_cast<size_t>(i) * 3;
        const jlong kind = structureValues[at];
        desc.kind = kind == 1 ? atelier::LayerKind::Group : kind == 2 ? atelier::LayerKind::Mask
                    : kind == 3 ? atelier::LayerKind::Filter : atelier::LayerKind::Raster;
        if (kind == 3 && filters != nullptr && i < env->GetArrayLength(filters)) desc.filter = filterParams(env, filters, i);
        desc.parent = structureValues[at + 1];
        const jlong flags = structureValues[at + 2];
        desc.alphaLock = (flags & 1) != 0;
        desc.clipping = (flags & 2) != 0;
        desc.reference = (flags & 4) != 0;
        desc.passThrough = (flags & 8) != 0;
        desc.soloHidden = (flags & 16) != 0;
        desc.privateLayer = (flags & 32) != 0;
        // Anzeige (Zwiebelhaut): Bit 6 zeigt trotz Ausblenden, Bit 7 färbt ein, Bit 8 = Durchpausen; obere 32 Bit = ARGB, A = Deckkraft-Faktor.
        desc.viewShown = (flags & 64) != 0;
        const auto view = static_cast<uint32_t>(static_cast<uint64_t>(flags) >> 32);
        desc.faded = (flags & 256) != 0;
        if (view != 0) {
            desc.viewOpacity = static_cast<float>((view >> 24) & 0xFFu) / 255.0f;
            desc.tinted = (flags & 128) != 0;
            desc.tint = {static_cast<float>((view >> 16) & 0xFFu) / 255.0f, static_cast<float>((view >> 8) & 0xFFu) / 255.0f,
                         static_cast<float>(view & 0xFFu) / 255.0f};
        }
        stack.layers.push_back(std::move(desc));
    }
    stack.activeId = activeId;
    const auto argb = static_cast<uint32_t>(backgroundArgb);
    const auto channel = [argb](int shift) { return static_cast<float>((argb >> shift) & 0xFFu) / 255.0f; };
    stack.background = {channel(16), channel(8), channel(0), channel(24)};
    stack.backgroundVisible = backgroundVisible == JNI_TRUE;
    fromHandle(handle)->setLayers(std::move(stack));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeCopyLayer(JNIEnv* /* env */, jobject /* this */, jlong handle, jlong from,
                                                        jlong to) {
    fromHandle(handle)->submit(atelier::DocumentCommand::copy(from, to));
}

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeMergeLayers(JNIEnv* env, jobject /* this */, jlong handle,
                                                          jlongArray sources, jlong target, jlong record) {
    const jsize count = env->GetArrayLength(sources);
    if (count < 1) return JNI_FALSE;
    std::vector<jlong> ids(static_cast<size_t>(count));
    env->GetLongArrayRegion(sources, 0, count, ids.data());
    fromHandle(handle)->submit(
        atelier::DocumentCommand::merge({ids.begin(), ids.end()}, target, static_cast<uint64_t>(record)));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeApplyMask(JNIEnv* /* env */, jobject /* this */, jlong handle, jlong owner,
                                                        jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::applyMask(owner, static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRasterizeFilter(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                              jlong layer, jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::rasterizeFilter(layer, static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeInvertLayer(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                          jlong layer, jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::invert(layer, static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFillLayer(JNIEnv* /* env */, jobject /* this */, jlong handle, jlong layer,
                                                        jint argb, jlong record) {
    const auto c = static_cast<uint32_t>(argb);
    const auto channel = [c](int shift) { return static_cast<float>((c >> shift) & 0xFFu) / 255.0f; };
    fromHandle(handle)->submit(atelier::DocumentCommand::fillLayer(
        layer, {channel(16), channel(8), channel(0), channel(24)}, static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeClearLayer(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                         jlong layer, jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::clear(layer, static_cast<uint64_t>(record)));
}

// --- Speichern und Laden (Spec 09 §1) ---

// Ergebnis: Object[5] = { long[] Ebenen, int[] Tiles, byte[][] Daten (leer = Tile leer), int[] {Breite, Höhe}
// des Vorschaubilds, byte[] RGBA8 premultiplied (leer ohne Vorschaubild) }; null bei Zeitüberschreitung.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeExportTiles(JNIEnv* env, jobject /* this */, jlong handle,
                                                          jlongArray fullLayers, jint thumbnailSide) {
    const jsize n = env->GetArrayLength(fullLayers);
    std::vector<jlong> raw(static_cast<size_t>(n));
    env->GetLongArrayRegion(fullLayers, 0, n, raw.data());
    const auto exported =
        fromHandle(handle)->exportTiles(std::vector<int64_t>(raw.begin(), raw.end()), thumbnailSide);
    if (!exported) return nullptr;
    const std::vector<atelier::TileData>* result = &exported->tiles;
    const auto count = static_cast<jsize>(result->size());
    jlongArray layers = env->NewLongArray(count);
    jintArray tiles = env->NewIntArray(count);
    jclass bytesClass = env->FindClass("[B");
    jobjectArray data = env->NewObjectArray(count, bytesClass, nullptr);
    for (jsize i = 0; i < count; ++i) {
        const atelier::TileData& t = (*result)[static_cast<size_t>(i)];
        const jlong layer = t.layer;
        const jint tile = t.tile;
        env->SetLongArrayRegion(layers, i, 1, &layer);
        env->SetIntArrayRegion(tiles, i, 1, &tile);
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(t.data.size()));
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(t.data.size()), reinterpret_cast<const jbyte*>(t.data.data()));
        env->SetObjectArrayElement(data, i, bytes);
        env->DeleteLocalRef(bytes);
    }
    jintArray size = env->NewIntArray(2);
    const jint dims[2] = {exported->thumbnailWidth, exported->thumbnailHeight};
    env->SetIntArrayRegion(size, 0, 2, dims);
    jbyteArray thumb = env->NewByteArray(static_cast<jsize>(exported->thumbnail.size()));
    env->SetByteArrayRegion(thumb, 0, static_cast<jsize>(exported->thumbnail.size()),
                            reinterpret_cast<const jbyte*>(exported->thumbnail.data()));
    jobjectArray out = env->NewObjectArray(5, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(out, 0, layers);
    env->SetObjectArrayElement(out, 1, tiles);
    env->SetObjectArrayElement(out, 2, data);
    env->SetObjectArrayElement(out, 3, size);
    env->SetObjectArrayElement(out, 4, thumb);
    return out;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeImportTiles(JNIEnv* env, jobject /* this */, jlong handle,
                                                          jlongArray layers, jintArray tiles, jobjectArray data) {
    const jsize n = env->GetArrayLength(layers);
    std::vector<jlong> layerIds(static_cast<size_t>(n));
    std::vector<jint> tileIds(static_cast<size_t>(n));
    env->GetLongArrayRegion(layers, 0, n, layerIds.data());
    env->GetIntArrayRegion(tiles, 0, n, tileIds.data());
    std::vector<atelier::TileData> out(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(data, i));
        atelier::TileData& t = out[static_cast<size_t>(i)];
        t.layer = layerIds[static_cast<size_t>(i)];
        t.tile = tileIds[static_cast<size_t>(i)];
        if (bytes != nullptr) {
            t.data.resize(static_cast<size_t>(env->GetArrayLength(bytes)));
            env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(t.data.size()), reinterpret_cast<jbyte*>(t.data.data()));
            env->DeleteLocalRef(bytes);
        }
    }
    fromHandle(handle)->submit(atelier::DocumentCommand::importTiles(std::move(out)));
}

// Bild einfügen (Spec 09 §2): Pixel in Leinwandgröße, RGBA8 premultiplied.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativePlaceImage(JNIEnv* env, jobject /* this */, jlong handle, jlong layer,
                                                         jbyteArray rgba) {
    std::vector<uint8_t> pixels(static_cast<size_t>(env->GetArrayLength(rgba)));
    env->GetByteArrayRegion(rgba, 0, static_cast<jsize>(pixels.size()), reinterpret_cast<jbyte*>(pixels.data()));
    fromHandle(handle)->submit(atelier::DocumentCommand::placeImage(layer, std::move(pixels)));
}

// In eine Maske einfügen (Spec 13 §5.1): Pixel wie bei nativePlaceImage.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativePasteMask(JNIEnv* env, jobject /* this */, jlong handle, jlong mask,
                                                        jbyteArray rgba, jlong record) {
    std::vector<uint8_t> pixels(static_cast<size_t>(env->GetArrayLength(rgba)));
    env->GetByteArrayRegion(rgba, 0, static_cast<jsize>(pixels.size()), reinterpret_cast<jbyte*>(pixels.data()));
    fromHandle(handle)->submit(
        atelier::DocumentCommand::pasteMask(mask, std::move(pixels), static_cast<uint64_t>(record)));
}

// Auswahl (Spec 06 §1). points: Oberflächenkoordinaten x/y abwechselnd (nur Polygon), mask: Leinwandgröße, 1 Byte je
// Pixel (nur Laden).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSelect(JNIEnv* env, jobject /* this */, jlong handle, jint op,
                                                     jboolean subtract, jfloatArray points, jfloat x, jfloat y,
                                                     jfloat threshold, jfloat amount, jlong layer, jbyteArray mask,
                                                     jlong record) {
    if (op < 0 || op > static_cast<jint>(atelier::SelectionOp::Load)) return;
    auto command = atelier::DocumentCommand::select(static_cast<atelier::SelectionOp>(op), static_cast<uint64_t>(record));
    command.subtract = subtract == JNI_TRUE;
    command.x = x;
    command.y = y;
    command.threshold = threshold;
    command.amount = amount;
    command.target = layer;
    if (points != nullptr) {
        std::vector<float> values(static_cast<size_t>(env->GetArrayLength(points)));
        env->GetFloatArrayRegion(points, 0, static_cast<jsize>(values.size()), values.data());
        command.points = std::make_shared<const std::vector<float>>(std::move(values));
    }
    if (mask != nullptr) {
        std::vector<uint8_t> values(static_cast<size_t>(env->GetArrayLength(mask)));
        env->GetByteArrayRegion(mask, 0, static_cast<jsize>(values.size()), reinterpret_cast<jbyte*>(values.data()));
        command.pixels = std::make_shared<const std::vector<uint8_t>>(std::move(values));
    }
    fromHandle(handle)->submit(std::move(command));
}

// Zuschneiden und Größe ändern (Spec 06 §4): Tiles in die neue Größe umrechnen, ohne Engine. transform = neuer →
// alter Leinwandpunkt {a, b, c, d, tx, ty}. Ergebnis Object[3] = { long[] Ebenen, int[] Tiles, byte[][] Daten }.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeResizeTiles(JNIEnv* env, jobject /* this */, jlongArray layers,
                                                          jintArray tiles, jobjectArray data, jint oldWidth,
                                                          jint oldHeight, jint newWidth, jint newHeight,
                                                          jfloatArray transform, jint interpolation) {
    const jsize n = env->GetArrayLength(layers);
    if (env->GetArrayLength(tiles) != n || env->GetArrayLength(data) != n || env->GetArrayLength(transform) != 6) {
        return nullptr;
    }
    std::vector<jlong> ids(static_cast<size_t>(n));
    std::vector<jint> indices(static_cast<size_t>(n));
    env->GetLongArrayRegion(layers, 0, n, ids.data());
    env->GetIntArrayRegion(tiles, 0, n, indices.data());
    std::vector<atelier::TileData> input(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(data, i));
        auto& t = input[static_cast<size_t>(i)];
        t.layer = ids[static_cast<size_t>(i)];
        t.tile = indices[static_cast<size_t>(i)];
        if (bytes != nullptr) {
            t.data.resize(static_cast<size_t>(env->GetArrayLength(bytes)));
            env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(t.data.size()), reinterpret_cast<jbyte*>(t.data.data()));
            env->DeleteLocalRef(bytes);
        }
    }
    float m[6];
    env->GetFloatArrayRegion(transform, 0, 6, m);
    atelier::CanvasResize resize;
    resize.from = {oldWidth, oldHeight};
    resize.to = {newWidth, newHeight};
    resize.toOld = {m[0], m[1], m[2], m[3], m[4], m[5]};
    resize.interpolation = std::clamp(interpolation, 0, 2);
    const std::vector<atelier::TileData> out = atelier::resizeTiles(input, resize);
    const auto count = static_cast<jsize>(out.size());
    jlongArray outLayers = env->NewLongArray(count);
    jintArray outTiles = env->NewIntArray(count);
    jobjectArray outData = env->NewObjectArray(count, env->FindClass("[B"), nullptr);
    if (outLayers == nullptr || outTiles == nullptr || outData == nullptr) return nullptr;
    for (jsize i = 0; i < count; ++i) {
        const auto& t = out[static_cast<size_t>(i)];
        const jlong layer = t.layer;
        const jint tile = t.tile;
        env->SetLongArrayRegion(outLayers, i, 1, &layer);
        env->SetIntArrayRegion(outTiles, i, 1, &tile);
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(t.data.size()));
        if (bytes == nullptr) return nullptr;
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(t.data.size()), reinterpret_cast<const jbyte*>(t.data.data()));
        env->SetObjectArrayElement(outData, i, bytes);
        env->DeleteLocalRef(bytes);
    }
    jobjectArray result = env->NewObjectArray(3, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(result, 0, outLayers);
    env->SetObjectArrayElement(result, 1, outTiles);
    env->SetObjectArrayElement(result, 2, outData);
    return result;
}

// Anpassungen (Spec 07)
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustBegin(JNIEnv* /* env */, jobject /* this */, jlong handle, jlong layer,
                                                          jboolean pen) {
    auto c = atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustBegin);
    c.target = layer;
    c.subtract = pen == JNI_TRUE;
    fromHandle(handle)->submit(std::move(c));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustSet(JNIEnv* env, jobject /* this */, jlong handle, jint kind,
                                                        jfloatArray values, jfloatArray lut) {
    if (kind < 0 || kind > static_cast<jint>(atelier::kLastAdjustKind)) return;
    atelier::AdjustParams p;
    p.kind = static_cast<atelier::AdjustKind>(kind);
    const jsize n = std::min<jsize>(env->GetArrayLength(values), 12);
    env->GetFloatArrayRegion(values, 0, n, p.v);
    if (lut != nullptr) {
        p.lut.resize(static_cast<size_t>(env->GetArrayLength(lut)));
        env->GetFloatArrayRegion(lut, 0, static_cast<jsize>(p.lut.size()), p.lut.data());
    }
    auto c = atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustSet);
    c.adjust = std::make_shared<const atelier::AdjustParams>(std::move(p));
    fromHandle(handle)->submit(std::move(c));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustPaint(JNIEnv* env, jobject /* this */, jlong handle,
                                                          jfloatArray points, jfloat radius, jfloat opacity) {
    std::vector<float> values(static_cast<size_t>(env->GetArrayLength(points)));
    env->GetFloatArrayRegion(points, 0, static_cast<jsize>(values.size()), values.data());
    auto c = atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustPaint);
    c.points = std::make_shared<const std::vector<float>>(std::move(values));
    c.amount = radius;
    c.threshold = opacity;
    fromHandle(handle)->submit(std::move(c));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustPreview(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                            jboolean original) {
    auto c = atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustPreview);
    c.subtract = original == JNI_TRUE;
    fromHandle(handle)->submit(std::move(c));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustCommit(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                           jlong record) {
    auto c = atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustCommit);
    c.record = static_cast<uint64_t>(record);
    fromHandle(handle)->submit(std::move(c));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeAdjustCancel(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    fromHandle(handle)->submit(atelier::DocumentCommand::adjustCommand(atelier::DocumentCommand::Type::AdjustCancel));
}

// Transformieren (Spec 06 §2)
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTransformBegin(JNIEnv* env, jobject /* this */, jlong handle,
                                                             jlongArray layers) {
    std::vector<jlong> ids(static_cast<size_t>(env->GetArrayLength(layers)));
    env->GetLongArrayRegion(layers, 0, static_cast<jsize>(ids.size()), ids.data());
    fromHandle(handle)->submit(atelier::DocumentCommand::transformBegin({ids.begin(), ids.end()}));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTransformUpdate(JNIEnv* env, jobject /* this */, jlong handle, jfloat x,
                                                              jfloat y, jfloat width, jfloat height, jint cols, jint rows,
                                                              jfloatArray points, jint interpolation) {
    atelier::TransformMesh mesh;
    mesh.source = {x, y, width, height};
    mesh.cols = cols;
    mesh.rows = rows;
    mesh.interpolation = std::clamp(interpolation, 0, 2);
    mesh.points.resize(static_cast<size_t>(env->GetArrayLength(points)));
    env->GetFloatArrayRegion(points, 0, static_cast<jsize>(mesh.points.size()), mesh.points.data());
    fromHandle(handle)->submit(atelier::DocumentCommand::transformUpdate(std::move(mesh)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTransformCommit(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                              jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::transformCommit(static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTransformCancel(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    fromHandle(handle)->submit(atelier::DocumentCommand::transformCancel());
}

// Rahmen des Inhalts: float[]{x, y, Breite, Höhe} (Breite 0 = kein Inhalt); null ohne Antwort.
JNIEXPORT jfloatArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTransformBounds(JNIEnv* env, jobject /* this */, jlong handle) {
    const auto bounds = fromHandle(handle)->readTransformBounds();
    if (!bounds) return nullptr;
    jfloatArray out = env->NewFloatArray(4);
    const jfloat v[4] = {bounds->x, bounds->y, bounds->width, bounds->height};
    env->SetFloatArrayRegion(out, 0, 4, v);
    return out;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeCopySelection(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                            jlong from, jlong to) {
    fromHandle(handle)->submit(atelier::DocumentCommand::copySelection(from, to));
}

namespace {
jobjectArray imageResult(JNIEnv* env, const std::optional<atelier::Engine::Image>& image) {
    if (!image) return nullptr;
    jintArray size = env->NewIntArray(2);
    const jint dims[2] = {image->width, image->height};
    env->SetIntArrayRegion(size, 0, 2, dims);
    jbyteArray data = env->NewByteArray(static_cast<jsize>(image->rgba.size()));
    if (data == nullptr) return nullptr;  // zu groß für den Java-Heap
    env->SetByteArrayRegion(data, 0, static_cast<jsize>(image->rgba.size()),
                            reinterpret_cast<const jbyte*>(image->rgba.data()));
    jobjectArray out = env->NewObjectArray(2, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(out, 0, size);
    env->SetObjectArrayElement(out, 1, data);
    return out;
}
}  // namespace

// Auswahl lesen: Object[]{int[]{Breite, Höhe}, byte[] Maske (leer = keine Auswahl)}; null ohne Antwort.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadSelection(JNIEnv* env, jobject /* this */, jlong handle) {
    return imageResult(env, fromHandle(handle)->readSelection());
}

// Kopieren (Spec 02 §6): Object[]{int[]{Breite, Höhe}, byte[] RGBA (leer = keine Pixel)}; null ohne Antwort.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadLayer(JNIEnv* env, jobject /* this */, jlong handle, jlong layer) {
    return imageResult(env, fromHandle(handle)->readLayer(layer));
}

// Wie nativeReadLayer, aber durch Filterebenen (Spec 13 §5.2).
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadFiltered(JNIEnv* env, jobject /* this */, jlong handle, jlong layer) {
    return imageResult(env, fromHandle(handle)->readFiltered(layer));
}

namespace {

jobjectArray imageArray(JNIEnv* env, const std::optional<atelier::Engine::Image>& image) {
    if (!image) return nullptr;
    jintArray size = env->NewIntArray(3);
    const jint dims[3] = {image->width, image->height, image->half ? 1 : 0};
    env->SetIntArrayRegion(size, 0, 3, dims);
    jbyteArray rgba = env->NewByteArray(static_cast<jsize>(image->rgba.size()));
    if (rgba == nullptr) return nullptr;  // zu groß für den Java-Heap
    env->SetByteArrayRegion(rgba, 0, static_cast<jsize>(image->rgba.size()),
                            reinterpret_cast<const jbyte*>(image->rgba.data()));
    jobjectArray out = env->NewObjectArray(2, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(out, 0, size);
    env->SetObjectArrayElement(out, 1, rgba);
    return out;
}

}  // namespace

// 16-Bit-Export: wie nativeReadImage, int[]{Breite, Höhe, 1 = RGBA16F (8 Byte je Pixel) / 0 = RGBA8}.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadImageNative(JNIEnv* env, jobject /* this */, jlong handle) {
    return imageArray(env, fromHandle(handle)->readImageNative());
}

// Export ohne Papier (Spec 13 §3.2): wie nativeReadImageNative; deep = im Speicherformat der Ebenen.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadImagePlain(JNIEnv* env, jobject /* this */, jlong handle,
                                                             jboolean deep) {
    return imageArray(env, fromHandle(handle)->readImagePlain(deep == JNI_TRUE));
}

// Teilen (Spec 09 §3): Object[]{int[]{Breite, Höhe}, byte[] RGBA}; null ohne Antwort.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadImage(JNIEnv* env, jobject /* this */, jlong handle) {
    const auto image = fromHandle(handle)->readImage();
    if (!image) return nullptr;
    jintArray size = env->NewIntArray(2);
    const jint dims[2] = {image->width, image->height};
    env->SetIntArrayRegion(size, 0, 2, dims);
    jbyteArray rgba = env->NewByteArray(static_cast<jsize>(image->rgba.size()));
    if (rgba == nullptr) return nullptr;  // zu groß für den Java-Heap
    env->SetByteArrayRegion(rgba, 0, static_cast<jsize>(image->rgba.size()),
                            reinterpret_cast<const jbyte*>(image->rgba.data()));
    jobjectArray out = env->NewObjectArray(2, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(out, 0, size);
    env->SetObjectArrayElement(out, 1, rgba);
    return out;
}

// 3D-Malen (Spec 08 §8): Ecken je 8 float (Lage, Normale, UV), Dreiecks-Indizes, je Teil {erster Index, Anzahl}
// und {Metallisch, Rauheit}. Leere Ecken entfernen das Modell. false bei ungültigen Daten.
JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetModel(JNIEnv* env, jobject /* this */, jlong handle,
                                                       jfloatArray vertices, jintArray indices, jintArray ranges,
                                                       jfloatArray materials) {
    if (vertices == nullptr || env->GetArrayLength(vertices) == 0) {
        fromHandle(handle)->setModel(nullptr);
        return JNI_TRUE;
    }
    const jsize floats = env->GetArrayLength(vertices);
    if (indices == nullptr || floats % 8 != 0) return JNI_FALSE;
    std::vector<atelier::rhi::MeshVertex> v(static_cast<size_t>(floats / 8));
    env->GetFloatArrayRegion(vertices, 0, floats, reinterpret_cast<jfloat*>(v.data()));
    std::vector<uint32_t> idx(static_cast<size_t>(env->GetArrayLength(indices)));
    env->GetIntArrayRegion(indices, 0, static_cast<jsize>(idx.size()), reinterpret_cast<jint*>(idx.data()));
    std::vector<atelier::Model3D::Part> parts;
    if (ranges != nullptr && materials != nullptr) {
        const jsize count = env->GetArrayLength(ranges) / 2;
        if (env->GetArrayLength(materials) != count * 2) return JNI_FALSE;
        std::vector<jint> r(static_cast<size_t>(count) * 2);
        std::vector<jfloat> m(static_cast<size_t>(count) * 2);
        env->GetIntArrayRegion(ranges, 0, count * 2, r.data());
        env->GetFloatArrayRegion(materials, 0, count * 2, m.data());
        for (jsize i = 0; i < count; ++i) {
            if (r[i * 2] < 0 || r[i * 2 + 1] < 0) return JNI_FALSE;
            parts.push_back({static_cast<uint32_t>(r[i * 2]), static_cast<uint32_t>(r[i * 2 + 1]), m[i * 2],
                             m[i * 2 + 1]});
        }
    }
    auto model = std::make_shared<atelier::Model3D>();
    if (!model->assign(std::move(v), std::move(idx), std::move(parts))) return JNI_FALSE;
    fromHandle(handle)->setModel(std::move(model));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetScene(JNIEnv* env, jobject /* this */, jlong handle,
                                                       jfloatArray scene) {
    fromHandle(handle)->setScene(sceneFromJava(env, scene));
}

// Strahltest an einem Oberflächenpunkt: float[]{u, v, Teil}; null bei Fehlschuss.
JNIEXPORT jfloatArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativePick3D(JNIEnv* env, jobject /* this */, jlong handle, jfloat x, jfloat y,
                                                     jboolean anyPart) {
    const auto hit = fromHandle(handle)->pick3D(x, y, anyPart == JNI_TRUE);
    if (!hit) return nullptr;
    const jfloat v[3] = {hit->u, hit->v, static_cast<jfloat>(hit->part)};
    jfloatArray out = env->NewFloatArray(3);
    env->SetFloatArrayRegion(out, 0, 3, v);
    return out;
}

// Bild der 3D-Ansicht: Object[]{int[]{Breite, Höhe}, byte[] RGBA (leer ohne Modell)}; null ohne Antwort.
JNIEXPORT jobjectArray JNICALL
Java_app_atelier_engine_JniEngineNative_nativeReadView3D(JNIEnv* env, jobject /* this */, jlong handle,
                                                         jfloatArray scene, jint width, jint height) {
    return imageResult(env, fromHandle(handle)->readView3D(sceneFromJava(env, scene), width, height));
}

// ColorDrop (Spec 05 §3): Farbe als ARGB (deckend), Punkt in Oberflächenpixeln.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFillPreview(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                          jlong layer, jfloat x, jfloat y, jint argb,
                                                          jfloat threshold, jboolean recolor, jint boundary,
                                                          jint gapPx, jboolean mirror) {
    const auto channel = [argb](int shift) {
        return static_cast<float>((static_cast<uint32_t>(argb) >> shift) & 0xFFu) / 255.0f;
    };
    fromHandle(handle)->submit(atelier::DocumentCommand::fillPreview(
        layer, x, y, atelier::rhi::Color{channel(16), channel(8), channel(0), 1.0f}, threshold, recolor == JNI_TRUE,
        atelier::FillOptions{static_cast<atelier::FillBoundary>(std::clamp(boundary, 0, 2)), gapPx, mirror == JNI_TRUE}));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFillCommit(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                         jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::fillCommit(static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFillCancel(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                         jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::fillCancel(static_cast<uint64_t>(record)));
}

JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeFillCommitting(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    return fromHandle(handle)->fillCommitting() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetView(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                      jboolean fit, jfloat scale, jfloat rotation, jfloat originX,
                                                      jfloat originY, jboolean mirrored) {
    if (fit) {
        fromHandle(handle)->setView(nullptr);
        return;
    }
    const atelier::ViewTransform view{scale, rotation, originX, originY, mirrored == JNI_TRUE};
    fromHandle(handle)->setView(&view);
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetBrush(JNIEnv* env, jobject /* this */, jlong handle,
                                                       jfloat diameter, jfloat opacity, jint argb, jint tool,
                                                       jfloatArray floats, jintArray ints, jint secondaryArgb,
                                                       jfloatArray dualFloats, jintArray dualInts, jint combineMode) {
    atelier::BrushParams brush = brushFromJava(env, diameter, opacity, argb, tool, floats, ints, secondaryArgb);
    // Dual Brush (Spec 03 §3.14): zweiter Teil mit eigenen Parametern; Größe, Farben und Werkzeug ergänzt die Engine.
    if (dualFloats != nullptr && dualInts != nullptr) {
        brush.secondary = std::make_shared<const atelier::BrushParams>(
            brushFromJava(env, diameter, opacity, argb, tool, dualFloats, dualInts, secondaryArgb));
        brush.combineMode = static_cast<atelier::BlendMode>(
            std::clamp(static_cast<int32_t>(combineMode), 0, static_cast<int32_t>(atelier::BlendMode::Luminosity)));
    }
    fromHandle(handle)->setBrush(brush);
}

JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRequestColorSample(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                                 jfloat x, jfloat y, jboolean activeLayerOnly,
                                                                 jint size) {
    return static_cast<jlong>(fromHandle(handle)->requestColorSample(x, y, activeLayerOnly == JNI_TRUE, size));
}

// out: r, g, b, a (nicht premultiplied, 0..1); Rückgabe -1 = kein Ergebnis, 0 = außerhalb, sonst Nummer der Anfrage.
JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeColorSample(JNIEnv* env, jobject /* this */, jlong handle,
                                                              jfloatArray out) {
    atelier::Engine::ColorSample sample;
    if (!fromHandle(handle)->takeColorSample(sample)) return -1;
    const jfloat values[4] = {sample.color.r, sample.color.g, sample.color.b, sample.color.a};
    env->SetFloatArrayRegion(out, 0, 4, values);
    return sample.inside ? static_cast<jlong>(sample.serial) : 0;
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeStartRecording(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    fromHandle(handle)->startRecording();
}

JNIEXPORT jstring JNICALL
Java_app_atelier_engine_JniEngineNative_nativeStopRecording(JNIEnv* env, jobject /* this */, jlong handle) {
    const std::string json = fromHandle(handle)->stopRecording();
    return env->NewStringUTF(json.c_str());  // nur ASCII: Zahlen, Base64 und feste Namen
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeDefineBrushImage(JNIEnv* env, jobject /* this */, jlong handle, jint id,
                                                               jint width, jint height, jbyteArray gray) {
    fromHandle(handle)->defineBrushImage(id, imageFromJava(env, width, height, gray));  // ungültig = Id entfernen
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetPaper(JNIEnv* /* env */, jobject /* this */, jlong handle, jint image,
                                                       jfloat scale, jfloat strength, jfloat tooth, jfloat visibility) {
    fromHandle(handle)->setPaper({image, scale, strength, tooth, visibility});
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSwapPixels(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                         jlong record) {
    fromHandle(handle)->submit(atelier::DocumentCommand::swap(static_cast<uint64_t>(record)));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRetainHistory(JNIEnv* env, jobject /* this */, jlong handle,
                                                            jlongArray layers, jlongArray records) {
    const jsize layerCount = env->GetArrayLength(layers);
    const jsize recordCount = env->GetArrayLength(records);
    std::vector<jlong> layerIds(static_cast<size_t>(layerCount));
    std::vector<jlong> recordIds(static_cast<size_t>(recordCount));
    env->GetLongArrayRegion(layers, 0, layerCount, layerIds.data());
    env->GetLongArrayRegion(records, 0, recordCount, recordIds.data());
    fromHandle(handle)->submit(atelier::DocumentCommand::retain(
        {layerIds.begin(), layerIds.end()}, {recordIds.begin(), recordIds.end()}));
}

// Schreibt übernommene Striche als Paare (Pixel-Eintrag, Ebene) nach out; Rückgabe: Anzahl der Paare.
// Was nicht hineinpasst, bleibt in Reihenfolge für den nächsten Aufruf.
JNIEXPORT jint JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeStrokeEvents(JNIEnv* env, jobject /* this */, jlong handle,
                                                               jlongArray out) {
    const size_t capacity = static_cast<size_t>(env->GetArrayLength(out)) / 2;
    const auto events = fromHandle(handle)->takeStrokeEvents(capacity);
    const size_t count = events.size();
    std::vector<jlong> values(count * 2);
    for (size_t i = 0; i < count; ++i) {
        values[i * 2] = static_cast<jlong>(events[i].record);
        values[i * 2 + 1] = static_cast<jlong>(events[i].layerId);
    }
    env->SetLongArrayRegion(out, 0, static_cast<jsize>(values.size()), values.data());
    return static_cast<jint>(count);
}

// QuickShape (Spec 08 §2): jüngste Form nach out = [Typ, perfekt möglich (0/1), Anzahl Griffe, x0, y0, x1, y1, …]
// in Leinwandpixeln. Rückgabe: ihr Pixel-Eintrag, 0 ohne neue Form,
// -1, wenn der letzte Strich keine Form ergab. Griffe, die nicht passen, fallen weg.
JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeShape(JNIEnv* env, jobject /* this */, jlong handle, jfloatArray out) {
    atelier::Renderer::ShapeEvent event;
    if (!fromHandle(handle)->takeShapeEvent(event)) return 0;
    if (event.type == atelier::ShapeType::None) return -1;
    const size_t capacity = static_cast<size_t>(env->GetArrayLength(out));
    if (capacity < 3) return 0;
    const size_t count = std::min(event.handles.size(), (capacity - 3) / 2);
    std::vector<jfloat> values(3 + count * 2);
    values[0] = static_cast<jfloat>(static_cast<int32_t>(event.type));
    values[1] = event.canPerfect ? 1.0f : 0.0f;
    values[2] = static_cast<jfloat>(count);
    for (size_t i = 0; i < count; ++i) {
        values[3 + i * 2] = event.handles[i].x;
        values[4 + i * 2] = event.handles[i].y;
    }
    env->SetFloatArrayRegion(out, 0, static_cast<jsize>(values.size()), values.data());
    return static_cast<jlong>(event.record);
}

// Zeitraffer (Spec 08 §7): Aufnahme nach dem nächsten Frame anfordern.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRequestFrameCapture(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                                  jint maxSide) {
    fromHandle(handle)->requestFrameCapture(maxSide);
}

// Ältestes aufgenommenes Bild nach buffer (Direct-ByteBuffer, RGBA8), Breite/Höhe nach size. Rückgabe 1 = entnommen;
// 0 = keins da; -1 = Puffer zu klein (size enthält dann die nötigen Maße, das Bild bleibt in der Schlange).
JNIEXPORT jint JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeFrameCapture(JNIEnv* env, jobject /* this */, jlong handle,
                                                               jobject buffer, jintArray size) {
    atelier::Engine* engine = fromHandle(handle);
    int32_t w = 0, h = 0;
    if (!engine->peekFrameCapture(w, h)) return 0;
    const jint dims[2] = {w, h};
    env->SetIntArrayRegion(size, 0, 2, dims);
    const auto need = static_cast<jlong>(w) * h * 4;
    auto* dst = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (dst == nullptr || env->GetDirectBufferCapacity(buffer) < need) return -1;
    atelier::Engine::Image image;
    if (!engine->takeFrameCapture(image)) return 0;
    std::memcpy(dst, image.rgba.data(), std::min(image.rgba.size(), static_cast<size_t>(need)));
    return 1;
}

// Referenzfenster (Spec 08 §5): Gesamtansicht anfordern bzw. abholen (wie die Zeitraffer-Aufnahme).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeRequestPreview(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                             jint maxSide) {
    fromHandle(handle)->requestPreview(maxSide);
}

JNIEXPORT jint JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakePreview(JNIEnv* env, jobject /* this */, jlong handle, jobject buffer,
                                                          jintArray size) {
    atelier::Engine* engine = fromHandle(handle);
    int32_t w = 0, h = 0;
    if (!engine->peekPreview(w, h)) return 0;
    const jint dims[2] = {w, h};
    env->SetIntArrayRegion(size, 0, 2, dims);
    const auto need = static_cast<jlong>(w) * h * 4;
    auto* dst = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (dst == nullptr || env->GetDirectBufferCapacity(buffer) < need) return -1;
    atelier::Engine::Image image;
    if (!engine->takePreview(image)) return 0;
    std::memcpy(dst, image.rgba.data(), std::min(image.rgba.size(), static_cast<size_t>(need)));
    return 1;
}

// Maximale Geschwindigkeitsdistanz (R01 §8.3) in Leinwandpixeln pro Sekunde.
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetSpeedDistance(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                               jfloat pxPerSecond) {
    fromHandle(handle)->setSpeedDistance(pxPerSecond);
}

// Farbe der Arbeitsfläche um die Leinwand (Spec 13 §8.1).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetWorkspaceColor(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                                jint argb) {
    fromHandle(handle)->setWorkspaceColor(static_cast<uint32_t>(argb));
}

// Sichtbarkeit der Auswahlmaske 0..1 (Spec 02 §4).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetSelectionVisibility(JNIEnv* /* env */, jobject /* this */,
                                                                     jlong handle, jfloat visibility) {
    fromHandle(handle)->setSelectionVisibility(visibility);
}

// Zeichenhilfe (Spec 08 §1): Typ und Symmetrie als Codes, vanishing = x/y-Paare der Fluchtpunkte (Leinwandpixel).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetGuide(JNIEnv* env, jobject /* this */, jlong handle, jint type,
                                                       jboolean assist, jfloat originX, jfloat originY,
                                                       jfloat rotation, jfloatArray vanishing, jint symmetry,
                                                       jboolean rotational, jint sectors) {
    atelier::GuideParams guide;
    guide.type = type >= 0 && type <= 4 ? static_cast<atelier::GuideType>(type) : atelier::GuideType::None;
    guide.assist = assist == JNI_TRUE;
    guide.originX = originX;
    guide.originY = originY;
    guide.rotation = rotation;
    guide.symmetry = symmetry >= 0 && symmetry <= 3 ? static_cast<atelier::SymmetryMode>(symmetry)
                                                     : atelier::SymmetryMode::Vertical;
    guide.rotational = rotational == JNI_TRUE;
    guide.sectors = sectors;
    if (vanishing != nullptr) {
        const jsize n = std::min<jsize>(env->GetArrayLength(vanishing) / 2, 3);
        std::vector<jfloat> values(static_cast<size_t>(n) * 2);
        env->GetFloatArrayRegion(vanishing, 0, n * 2, values.data());
        for (jsize i = 0; i < n; ++i) guide.vanishing.push_back({values[i * 2], values[i * 2 + 1]});
    }
    fromHandle(handle)->setGuide(std::move(guide));
}

// Form bearbeiten (DocumentCommand::ShapeEdit): op 0 Griff nach (x, y), 1 skalieren mit amount, 2 perfekt,
// 3 letzten Strich umwandeln (ohne record).
JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeShapeEdit(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                        jlong record, jint op, jint index, jfloat x, jfloat y,
                                                        jfloat amount) {
    if (op < 0 || op > 3) return;
    fromHandle(handle)->submit(
        atelier::DocumentCommand::shapeEdit(static_cast<uint64_t>(record), op, index, x, y, amount));
}

// --- Speicher und Ausfall der GPU (Spec 13 §1.1) ---

JNIEXPORT jint JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSessionLoss(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    return static_cast<jint>(fromHandle(handle)->sessionLoss());
}

/// out: Bilder, langsame Bilder, längste Dauer in ms; Rückgabe: Name der GPU.
JNIEXPORT jstring JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTakeDiagnostics(JNIEnv* env, jobject /* this */, jlong handle, jdoubleArray out) {
    atelier::Engine::Diagnostics d = fromHandle(handle)->takeDiagnostics();
    const jdouble values[3] = {static_cast<jdouble>(d.frames), static_cast<jdouble>(d.slowFrames), d.slowestMs};
    if (out != nullptr && env->GetArrayLength(out) >= 3) env->SetDoubleArrayRegion(out, 0, 3, values);
    // Treibernamen sind ASCII; alles andere wäre für NewStringUTF womöglich ungültig.
    for (char& c : d.gpu) {
        if (static_cast<unsigned char>(c) >= 0x80) c = '?';
    }
    return env->NewStringUTF(d.gpu.c_str());
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeSetMemoryBudget(JNIEnv* env, jobject /* this */, jlong handle,
                                                              jlong gpuBytes, jlong storeBytes, jstring directory) {
    const char* chars = env->GetStringUTFChars(directory, nullptr);
    if (chars == nullptr) return;
    std::string path(chars);
    env->ReleaseStringUTFChars(directory, chars);
    fromHandle(handle)->setMemoryBudget(static_cast<size_t>(gpuBytes), static_cast<size_t>(storeBytes), std::move(path));
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_JniEngineNative_nativeTrimMemory(JNIEnv* /* env */, jobject /* this */, jlong handle,
                                                         jboolean critical) {
    fromHandle(handle)->trimMemory(critical ? atelier::Renderer::Pressure::Critical : atelier::Renderer::Pressure::Moderate);
}

JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeHistoryBytes(JNIEnv* /* env */, jobject /* this */, jlong handle) {
    return static_cast<jlong>(fromHandle(handle)->historyBytes());
}

// Kopiert ein neueres Vorschaubild als RGBA8 (premultiplied, Zeile 0 oben) nach buffer und Breite/Höhe nach size.
// Rückgabe: seine Version, 0 wenn es keins oder kein neueres gibt bzw. der Puffer zu klein ist.
JNIEXPORT jlong JNICALL
Java_app_atelier_engine_JniEngineNative_nativeThumbnail(JNIEnv* env, jobject /* this */, jlong handle, jlong layer,
                                                        jlong knownVersion, jobject buffer, jintArray size) {
    std::vector<uint8_t> rgba;
    int32_t width = 0;
    int32_t height = 0;
    uint64_t version = 0;
    if (!fromHandle(handle)->thumbnail(layer, static_cast<uint64_t>(knownVersion), rgba, width, height, version)) {
        return 0;
    }
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (out == nullptr || env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(rgba.size()) ||
        env->GetArrayLength(size) < 2) {
        return 0;
    }
    std::memcpy(out, rgba.data(), rgba.size());
    const jint dims[2] = {width, height};
    env->SetIntArrayRegion(size, 0, 2, dims);
    return static_cast<jlong>(version);
}

// Füllt out (Länge kLatencyFields, Reihenfolge wie LatencyStats.fromArray in Kotlin):
// Übergabe Anzahl/letzte/Mittel/Max, Anzeige Anzahl/letzte/Mittel/Max, Anzeige unterstützt, Front-Buffer, verworfene Samples,
// Backend (rhi::Backend).
JNIEXPORT jboolean JNICALL
Java_app_atelier_engine_JniEngineNative_nativeLatencyStats(JNIEnv* env, jobject /* this */, jlong handle, jdoubleArray out) {
    constexpr jsize kLatencyFields = 12;
    if (out == nullptr || env->GetArrayLength(out) < kLatencyFields) {
        return JNI_FALSE;
    }
    const atelier::Engine* engine = fromHandle(handle);
    const atelier::LatencyStats stats = engine->latencyStats();
    const jdouble values[kLatencyFields] = {
        static_cast<jdouble>(stats.toSwap.count),
        stats.toSwap.lastMs,
        stats.toSwap.meanMs,
        stats.toSwap.maxMs,
        static_cast<jdouble>(stats.toPresent.count),
        stats.toPresent.lastMs,
        stats.toPresent.meanMs,
        stats.toPresent.maxMs,
        stats.presentSupported ? 1.0 : 0.0,
        engine->frontBufferActive() ? 1.0 : 0.0,
        static_cast<jdouble>(engine->inputStats().dropped),
        static_cast<jdouble>(engine->backend()),
    };
    env->SetDoubleArrayRegion(out, 0, kLatencyFields, values);
    return JNI_TRUE;
}

// --- Strichvorschau der Pinselbibliothek (app.atelier.engine.BrushPreviewRenderer) ---

JNIEXPORT jlong JNICALL
Java_app_atelier_engine_BrushPreviewRenderer_nativeCreate(JNIEnv* /* env */, jclass /* clazz */) {
    auto device = atelier::render::createOffscreenDevice();
    if (!device) return 0;
    auto* context = new PreviewContext{std::move(device), {}};
    return reinterpret_cast<jlong>(context);
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_BrushPreviewRenderer_nativeDestroy(JNIEnv* /* env */, jclass /* clazz */, jlong handle) {
    delete reinterpret_cast<PreviewContext*>(handle);
}

JNIEXPORT void JNICALL
Java_app_atelier_engine_BrushPreviewRenderer_nativeDefineImage(JNIEnv* env, jclass /* clazz */, jlong handle, jint id,
                                                               jint width, jint height, jbyteArray gray) {
    auto* context = reinterpret_cast<PreviewContext*>(handle);
    atelier::BrushImage image = imageFromJava(env, width, height, gray);
    if (image.valid()) {
        context->images[id] = std::move(image);
    } else {
        context->images.erase(id);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_app_atelier_engine_BrushPreviewRenderer_nativeRender(JNIEnv* env, jclass /* clazz */, jlong handle,
                                                          jfloat diameter, jfloat opacity, jint argb,
                                                          jfloatArray floats, jintArray ints, jint width, jint height) {
    auto* context = reinterpret_cast<PreviewContext*>(handle);
    const atelier::BrushParams brush = brushFromJava(env, diameter, opacity, argb, 0, floats, ints);
    const std::vector<uint8_t> rgba =
        atelier::renderBrushPreview(*context->device, brush, context->images, atelier::SurfaceSize{width, height});
    if (rgba.empty()) return nullptr;
    jbyteArray out = env->NewByteArray(static_cast<jsize>(rgba.size()));
    if (out != nullptr) {
        env->SetByteArrayRegion(out, 0, static_cast<jsize>(rgba.size()), reinterpret_cast<const jbyte*>(rgba.data()));
    }
    return out;
}

}  // extern "C"
