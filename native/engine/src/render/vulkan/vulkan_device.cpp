#include "vulkan_device.h"

#include "shaders_spirv.h"

#include "atelier/half.h"
#include "atelier/pipeline_store.h"
#include "atelier/version.h"

#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstring>

#define LOG_TAG "AtelierVulkan"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace atelier::vulkan {

namespace {

constexpr VkFormat kRgba8 = VK_FORMAT_R8G8B8A8_UNORM;
constexpr VkFormat kRgba16f = VK_FORMAT_R16G16B16A16_SFLOAT;
/// Größe der Upload-Puffer; größere Uploads bekommen einen eigenen.
constexpr VkDeviceSize kChunkSize = VkDeviceSize{4} << 20;
/// Ab so vielen hochgeladenen Bytes wird zwischendurch übergeben (z. B. beim Laden vieler Tiles ohne Frame).
constexpr VkDeviceSize kUploadFlushBytes = VkDeviceSize{64} << 20;
constexpr uint32_t kSetsPerPool = 256;
constexpr uint32_t kPushConstantBytes = 128;  // garantiertes Minimum von maxPushConstantsSize
constexpr float kQuadCorners[] = {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f, 1.0f};
constexpr VkFormatFeatureFlags kRgba8Features =
    VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT |
    VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK_FORMAT_FEATURE_BLIT_DST_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT |
    VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
constexpr VkFormatFeatureFlags kRgba16fFeatures =
    VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT |
    VK_FORMAT_FEATURE_TRANSFER_DST_BIT;

const std::pair<const uint32_t*, size_t> kShaderCode[8] = {
    {shaders::k_quad_vert, sizeof(shaders::k_quad_vert)},
    {shaders::k_quad_frag, sizeof(shaders::k_quad_frag)},
    {shaders::k_dab_vert, sizeof(shaders::k_dab_vert)},
    {shaders::k_dab_frag, sizeof(shaders::k_dab_frag)},
    {shaders::k_composite_vert, sizeof(shaders::k_composite_vert)},
    {shaders::k_composite_frag, sizeof(shaders::k_composite_frag)},
    {shaders::k_mesh_vert, sizeof(shaders::k_mesh_vert)},
    {shaders::k_mesh_frag, sizeof(shaders::k_mesh_frag)},
};

// Spiegel der Parameterblöcke in shaders/*.glsl (std430). Änderungen nur paarweise.
struct QuadParams {
    float rect[4];
    float source[4];
    float clamp[4];
    float mapX[3];
    float opacity;
    float mapY[3];
    float ySign;
    float viewport[2];
    float proof;
    float value;
};
static_assert(sizeof(QuadParams) == 96 && offsetof(QuadParams, proof) == 88, "Layout wie quad.glsl");

struct DabParams {
    float color[4];
    float toCanvasX[3];
    float hardness;
    float toCanvasY[3];
    float margin;
    float toSmudgeX[3];
    int32_t shapeMode;
    float toSmudgeY[3];
    int32_t hasGrain;
    float viewport[2];
    float grainSize[2];
    float smudgeSize[2];
    float ySign;
    int32_t harden;
    int32_t pass;
    float grade;
    int32_t hasPaper;
};
static_assert(sizeof(DabParams) == 124 && offsetof(DabParams, viewport) == 80 && offsetof(DabParams, hasPaper) == 120,
              "Layout wie dab.glsl");

struct CompositeParams {
    float rect[4];
    float viewport[2];
    float at[6][2];  ///< source, backdrop, overlay, mask, clip, selection: Lage in der Textur (Pixel)
    float ySign;
    float opacity;
    float overlayOpacity;
    int32_t mode;
    int32_t flags;  ///< Bits 0–4, 8: Eingang vorhanden; 5: overlay radiert; 6: Alpha-Sperre; 7: Alpha aus clip; 9: Auswahl-Mischung; 10: einfärben; 11: Filterebene (Art in 12–15)
    float pad;      ///< vec4 beginnt auf 16 Byte
    float tint[4];
};
static_assert(sizeof(CompositeParams) == 112 && offsetof(CompositeParams, flags) == 88 && offsetof(CompositeParams, tint) == 96,
              "Layout wie composite.glsl");
static_assert(sizeof(CompositeParams) <= kPushConstantBytes, "Push-Konstanten");

struct MeshParams {
    float viewProjection[16];
    float camera[4];
    float material[4];
};
static_assert(sizeof(MeshParams) == 96, "Layout wie mesh.glsl");
static_assert(sizeof(DabParams) <= kPushConstantBytes, "Push-Konstanten");

bool hasExtension(const std::vector<VkExtensionProperties>& list, const char* name) {
    return std::any_of(list.begin(), list.end(),
                       [name](const VkExtensionProperties& e) { return std::strcmp(e.extensionName, name) == 0; });
}

std::vector<VkExtensionProperties> instanceExtensions() {
    uint32_t count = 0;
    vkEnumerateInstanceExtensionProperties(nullptr, &count, nullptr);
    std::vector<VkExtensionProperties> list(count);
    vkEnumerateInstanceExtensionProperties(nullptr, &count, list.data());
    return list;
}

std::vector<VkExtensionProperties> deviceExtensions(VkPhysicalDevice physical) {
    uint32_t count = 0;
    vkEnumerateDeviceExtensionProperties(physical, nullptr, &count, nullptr);
    std::vector<VkExtensionProperties> list(count);
    vkEnumerateDeviceExtensionProperties(physical, nullptr, &count, list.data());
    return list;
}

uint32_t instanceVersion() {
    uint32_t version = VK_API_VERSION_1_0;
    if (vkEnumerateInstanceVersion(&version) != VK_SUCCESS) version = VK_API_VERSION_1_0;
    return version;
}

VkInstance createInstance(const std::vector<const char*>& extensions) {
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "Atelier";
    app.pEngineName = "atelier";
    app.apiVersion = VK_API_VERSION_1_1;
    VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    info.pApplicationInfo = &app;
    info.enabledExtensionCount = static_cast<uint32_t>(extensions.size());
    info.ppEnabledExtensionNames = extensions.data();
    VkInstance instance = VK_NULL_HANDLE;
    const VkResult result = vkCreateInstance(&info, nullptr, &instance);
    if (result != VK_SUCCESS) {
        LOGE("vkCreateInstance fehlgeschlagen: %d", result);
        return VK_NULL_HANDLE;
    }
    return instance;
}

std::optional<uint32_t> graphicsQueueFamily(VkPhysicalDevice physical, VkSurfaceKHR surface) {
    uint32_t count = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &count, nullptr);
    std::vector<VkQueueFamilyProperties> families(count);
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &count, families.data());
    for (uint32_t i = 0; i < count; ++i) {
        if ((families[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) == 0) continue;
        if (surface != VK_NULL_HANDLE) {
            VkBool32 present = VK_FALSE;
            vkGetPhysicalDeviceSurfaceSupportKHR(physical, i, surface, &present);
            if (present != VK_TRUE) continue;
        }
        return i;
    }
    return std::nullopt;
}

bool formatSupports(VkPhysicalDevice physical, VkFormat format, VkFormatFeatureFlags features) {
    VkFormatProperties props{};
    vkGetPhysicalDeviceFormatProperties(physical, format, &props);
    return (props.optimalTilingFeatures & features) == features;
}

/// Erfüllt das Gerät, was das Backend braucht? Mindestversion, Grafik-Queue, RGBA8 als gemischtes Zeichenziel.
bool suitable(VkPhysicalDevice physical, VkSurfaceKHR surface) {
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physical, &props);
    return props.apiVersion >= VK_API_VERSION_1_1 && graphicsQueueFamily(physical, surface).has_value() &&
           formatSupports(physical, kRgba8, kRgba8Features) &&
           props.limits.maxPushConstantsSize >= kPushConstantBytes;
}

VkImageMemoryBarrier imageBarrier(VkImage image, VkImageLayout from, VkImageLayout to, VkAccessFlags srcAccess,
                                  VkAccessFlags dstAccess, uint32_t levels) {
    VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.srcAccessMask = srcAccess;
    b.dstAccessMask = dstAccess;
    b.oldLayout = from;
    b.newLayout = to;
    b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = image;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, levels, 0, 1};
    return b;
}

void setTransform(float out[3], float a, float b, float c) {
    out[0] = a;
    out[1] = b;
    out[2] = c;
}

}  // namespace

/// Textur samt Speicher; als Zeichenziel mit eigenem Framebuffer (bei der ersten Nutzung angelegt).
class VulkanTexture final : public rhi::Texture {
public:
    VulkanTexture(VulkanDevice* owner, const rhi::TextureDesc& desc, VkFormat format, VkImage image,
                  VkDeviceMemory memory, VkImageView view, uint32_t levels)
        : owner_(owner), desc_(desc), format_(format), image_(image), memory_(memory), view_(view), levels_(levels) {}
    ~VulkanTexture() override {
        owner_->retire(image_, memory_, view_, framebuffer);
        if (depthImage != VK_NULL_HANDLE) owner_->retire(depthImage, depthMemory, depthView, VK_NULL_HANDLE);
    }

    const rhi::TextureDesc& desc() const override { return desc_; }
    VkFormat format() const { return format_; }
    VkImage image() const { return image_; }
    VkImageView view() const { return view_; }
    uint32_t levels() const { return levels_; }

    VkFramebuffer framebuffer = VK_NULL_HANDLE;
    /// Tiefenpuffer (TextureDesc::depth), im Layout DEPTH_STENCIL_ATTACHMENT_OPTIMAL.
    VkImage depthImage = VK_NULL_HANDLE;
    VkDeviceMemory depthMemory = VK_NULL_HANDLE;
    VkImageView depthView = VK_NULL_HANDLE;
    bool hasDepth() const { return depthView != VK_NULL_HANDLE; }

private:
    VulkanDevice* owner_;
    rhi::TextureDesc desc_;
    VkFormat format_;
    VkImage image_;
    VkDeviceMemory memory_;
    VkImageView view_;
    uint32_t levels_;
};

/// Netz: Ecken und Indizes in einem host-sichtbaren Puffer (Indizes ab indexOffset).
class VulkanMesh final : public rhi::Mesh {
public:
    VulkanMesh(VulkanDevice* owner, VkBuffer buffer, VkDeviceMemory memory, VkDeviceSize indexOffset, size_t vertices,
               size_t indices)
        : owner_(owner), buffer_(buffer), memory_(memory), indexOffset_(indexOffset), vertices_(vertices),
          indices_(indices) {}
    ~VulkanMesh() override { owner_->retireBuffer(buffer_, memory_); }
    size_t vertexCount() const override { return vertices_; }
    size_t indexCount() const override { return indices_; }
    VkBuffer buffer() const { return buffer_; }
    VkDeviceSize indexOffset() const { return indexOffset_; }

private:
    VulkanDevice* owner_;
    VkBuffer buffer_;
    VkDeviceMemory memory_;
    VkDeviceSize indexOffset_;
    size_t vertices_, indices_;
};

// --- Erzeugung ---

std::optional<rhi::VulkanDriverInfo> VulkanDevice::probe() {
    const uint32_t version = instanceVersion();
    if (version < VK_API_VERSION_1_1) {
        rhi::VulkanDriverInfo info;
        info.apiVersion = version;
        return info;
    }
    VkInstance instance = createInstance({});
    if (instance == VK_NULL_HANDLE) return std::nullopt;
    uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance, &count, nullptr);
    std::vector<VkPhysicalDevice> devices(count);
    vkEnumeratePhysicalDevices(instance, &count, devices.data());
    std::optional<rhi::VulkanDriverInfo> result;
    for (VkPhysicalDevice physical : devices) {
        VkPhysicalDeviceProperties props{};
        vkGetPhysicalDeviceProperties(physical, &props);
        rhi::VulkanDriverInfo info;
        info.apiVersion = props.apiVersion;
        info.vendorId = props.vendorID;
        info.deviceId = props.deviceID;
        info.driverVersion = props.driverVersion;
        info.deviceName = props.deviceName;
        info.featuresOk = suitable(physical, VK_NULL_HANDLE);
        if (!result || (info.featuresOk && !result->featuresOk)) result = info;
    }
    vkDestroyInstance(instance, nullptr);
    return result;
}

std::unique_ptr<VulkanDevice> VulkanDevice::create(ANativeWindow* window) {
    std::unique_ptr<VulkanDevice> device(new VulkanDevice());
    if (!device->initInstance(true) || !device->initSurface(window) || !device->pickPhysicalDevice() ||
        !device->initDevice() || !device->initResources()) {
        return nullptr;
    }
    // Swapchain gleich anlegen: scheitert sie, fällt die Auswahl auf GLES zurück, solange das Fenster frei ist.
    VkSurfaceCapabilitiesKHR caps{};
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(device->physical_, device->surface_, &caps);
    VkExtent2D extent = caps.currentExtent;
    if (extent.width == UINT32_MAX) {
        extent = {static_cast<uint32_t>(ANativeWindow_getWidth(window)),
                  static_cast<uint32_t>(ANativeWindow_getHeight(window))};
    }
    if (extent.width > 0 && extent.height > 0 && !device->createSwapchain(extent)) {
        return nullptr;
    }
    return device;
}

std::unique_ptr<VulkanDevice> VulkanDevice::createOffscreen() {
    std::unique_ptr<VulkanDevice> device(new VulkanDevice());
    if (!device->initInstance(false) || !device->pickPhysicalDevice() || !device->initDevice() ||
        !device->initResources()) {
        return nullptr;
    }
    return device;
}

bool VulkanDevice::initInstance(bool window) {
    if (instanceVersion() < VK_API_VERSION_1_1) {
        LOGI("Vulkan 1.1 nicht verfügbar");
        return false;
    }
    std::vector<const char*> extensions;
    if (window) {
        const auto available = instanceExtensions();
        extensions.push_back(VK_KHR_SURFACE_EXTENSION_NAME);
        extensions.push_back(VK_KHR_ANDROID_SURFACE_EXTENSION_NAME);
        surfaceCaps2_ = hasExtension(available, VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME);
        if (surfaceCaps2_) extensions.push_back(VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME);
    }
    instance_ = createInstance(extensions);
    return instance_ != VK_NULL_HANDLE;
}

bool VulkanDevice::initSurface(ANativeWindow* window) {
    VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    info.window = window;
    const VkResult result = vkCreateAndroidSurfaceKHR(instance_, &info, nullptr, &surface_);
    if (result != VK_SUCCESS) {
        LOGE("vkCreateAndroidSurfaceKHR fehlgeschlagen: %d", result);
        return false;
    }
    return true;
}

bool VulkanDevice::pickPhysicalDevice() {
    uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance_, &count, nullptr);
    std::vector<VkPhysicalDevice> devices(count);
    vkEnumeratePhysicalDevices(instance_, &count, devices.data());
    for (VkPhysicalDevice physical : devices) {
        if (!suitable(physical, surface_)) continue;
        physical_ = physical;
        queueFamily_ = *graphicsQueueFamily(physical, surface_);
        vkGetPhysicalDeviceMemoryProperties(physical, &memory_);
        halfFloatTargets_ = formatSupports(physical, kRgba16f, kRgba16fFeatures);
        return true;
    }
    LOGE("Kein geeignetes Vulkan-Gerät");
    return false;
}

bool VulkanDevice::initDevice() {
    std::vector<const char*> extensions;
    if (surface_ != VK_NULL_HANDLE) {
        const auto available = deviceExtensions(physical_);
        if (!hasExtension(available, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
            LOGE("VK_KHR_swapchain fehlt");
            return false;
        }
        extensions.push_back(VK_KHR_SWAPCHAIN_EXTENSION_NAME);
        // Front-Buffer (Spec 10 §3): geteiltes, dauerhaft erworbenes Bild statt Wechselpuffern.
        sharedImageExt_ = surfaceCaps2_ && hasExtension(available, VK_KHR_SHARED_PRESENTABLE_IMAGE_EXTENSION_NAME);
        if (sharedImageExt_) extensions.push_back(VK_KHR_SHARED_PRESENTABLE_IMAGE_EXTENSION_NAME);
        // Anzeigezeitpunkte für die Latenzmessung (M0-QA-01).
        displayTiming_ = hasExtension(available, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
        if (displayTiming_) extensions.push_back(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
    }
    const float priority = 1.0f;
    VkDeviceQueueCreateInfo queue{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    queue.queueFamilyIndex = queueFamily_;
    queue.queueCount = 1;
    queue.pQueuePriorities = &priority;
    VkDeviceCreateInfo info{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    info.queueCreateInfoCount = 1;
    info.pQueueCreateInfos = &queue;
    info.enabledExtensionCount = static_cast<uint32_t>(extensions.size());
    info.ppEnabledExtensionNames = extensions.data();
    const VkResult result = vkCreateDevice(physical_, &info, nullptr, &device_);
    if (result != VK_SUCCESS) {
        LOGE("vkCreateDevice fehlgeschlagen: %d", result);
        return false;
    }
    vkGetDeviceQueue(device_, queueFamily_, 0, &queue_);
    if (displayTiming_) {
        getPastTiming_ = reinterpret_cast<PFN_vkGetPastPresentationTimingGOOGLE>(
            vkGetDeviceProcAddr(device_, "vkGetPastPresentationTimingGOOGLE"));
        displayTiming_ = getPastTiming_ != nullptr;
    }
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physical_, &props);
    LOGI("Vulkan bereit: %s (API %u.%u.%u, Treiber 0x%x), Gleitkomma-Ziele %s, Anzeigezeitpunkte %s", props.deviceName,
         VK_API_VERSION_MAJOR(props.apiVersion), VK_API_VERSION_MINOR(props.apiVersion),
         VK_API_VERSION_PATCH(props.apiVersion), props.driverVersion, halfFloatTargets_ ? "ja" : "nein",
         displayTiming_ ? "ja" : "nein");
    return true;
}

std::string VulkanDevice::gpuName() const {
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physical_, &props);
    return props.deviceName;
}

bool VulkanDevice::initResources() {
    VkDescriptorSetLayoutBinding bindings[kTextureSlots]{};
    for (uint32_t i = 0; i < kTextureSlots; ++i) {
        bindings[i].binding = i;
        bindings[i].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        bindings[i].descriptorCount = 1;
        bindings[i].stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
    }
    VkDescriptorSetLayoutCreateInfo setInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    setInfo.bindingCount = kTextureSlots;
    setInfo.pBindings = bindings;
    if (vkCreateDescriptorSetLayout(device_, &setInfo, nullptr, &setLayout_) != VK_SUCCESS) return false;

    VkPushConstantRange range{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, kPushConstantBytes};
    VkPipelineLayoutCreateInfo layoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layoutInfo.setLayoutCount = 1;
    layoutInfo.pSetLayouts = &setLayout_;
    layoutInfo.pushConstantRangeCount = 1;
    layoutInfo.pPushConstantRanges = &range;
    if (vkCreatePipelineLayout(device_, &layoutInfo, nullptr, &pipelineLayout_) != VK_SUCCESS) return false;

    for (size_t i = 0; i < 8; ++i) {
        VkShaderModuleCreateInfo info{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        info.codeSize = kShaderCode[i].second;
        info.pCode = kShaderCode[i].first;
        if (vkCreateShaderModule(device_, &info, nullptr, &modules_[i]) != VK_SUCCESS) {
            LOGE("Shader-Modul %zu konnte nicht angelegt werden", i);
            return false;
        }
    }

    void* mapped = nullptr;
    if (!createBuffer(sizeof(kQuadCorners), VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, corners_,
                      cornersMemory_, &mapped)) {
        return false;
    }
    std::memcpy(mapped, kQuadCorners, sizeof(kQuadCorners));

    for (Slot& s : slots_) {
        VkCommandPoolCreateInfo poolInfo{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        poolInfo.flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT;
        poolInfo.queueFamilyIndex = queueFamily_;
        if (vkCreateCommandPool(device_, &poolInfo, nullptr, &s.pool) != VK_SUCCESS) return false;
        VkCommandBufferAllocateInfo allocInfo{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        allocInfo.commandPool = s.pool;
        allocInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        allocInfo.commandBufferCount = 1;
        if (vkAllocateCommandBuffers(device_, &allocInfo, &s.cmd) != VK_SUCCESS) return false;
        VkFenceCreateInfo fenceInfo{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        if (vkCreateFence(device_, &fenceInfo, nullptr, &s.fence) != VK_SUCCESS) return false;
    }

    // Tiefenformat der 3D-Ansicht: 32 Bit, wenn vorhanden; D16 muss jedes Gerät können.
    VkFormatProperties depthProps{};
    vkGetPhysicalDeviceFormatProperties(physical_, VK_FORMAT_D32_SFLOAT, &depthProps);
    depthFormat_ = (depthProps.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT) != 0
                       ? VK_FORMAT_D32_SFLOAT
                       : VK_FORMAT_D16_UNORM;

    // Zeitstempel für das Arbeitslimit je Bild; ohne sie zählt die Zeit auf dem Render-Thread.
    uint32_t families = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(physical_, &families, nullptr);
    std::vector<VkQueueFamilyProperties> family(families);
    vkGetPhysicalDeviceQueueFamilyProperties(physical_, &families, family.data());
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physical_, &props);
    const uint32_t bits = queueFamily_ < families ? family[queueFamily_].timestampValidBits : 0;
    if (bits > 0 && props.limits.timestampPeriod > 0.0f) {
        VkQueryPoolCreateInfo queryInfo{VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO};
        queryInfo.queryType = VK_QUERY_TYPE_TIMESTAMP;
        queryInfo.queryCount = static_cast<uint32_t>(2 * kSlots);
        if (vkCreateQueryPool(device_, &queryInfo, nullptr, &timestamps_) != VK_SUCCESS) timestamps_ = VK_NULL_HANDLE;
        timestampPeriod_ = static_cast<double>(props.limits.timestampPeriod);
        timestampMask_ = bits >= 64 ? UINT64_MAX : (uint64_t{1} << bits) - 1;
    }

    openPipelineCache();
    // Pipelines vorab anlegen: sonst kostet der erste Strich das Übersetzen der Shader im Treiber.
    prewarm(kRgba8);
    if (halfFloatTargets_) prewarm(kRgba16f);
    savePipelineCache();

    const uint8_t transparent[4] = {0, 0, 0, 0};
    auto dummy = createTexture({1, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest}, transparent);
    dummy_.reset(static_cast<VulkanTexture*>(dummy.release()));
    if (!dummy_) return false;
    if (surface_ == VK_NULL_HANDLE) {
        auto surface = createTexture({1, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, true}, nullptr);
        offscreenSurface_.reset(static_cast<VulkanTexture*>(surface.release()));
        if (!offscreenSurface_) return false;
    }
    return true;
}

VulkanDevice::~VulkanDevice() {
    if (device_ != VK_NULL_HANDLE) {
        vkDeviceWaitIdle(device_);
        destroying_ = true;
        if (!lost_) savePipelineCache();
        pipelinesProven();
        if (pipelineCache_ != VK_NULL_HANDLE) vkDestroyPipelineCache(device_, pipelineCache_, nullptr);
        if (timestamps_ != VK_NULL_HANDLE) vkDestroyQueryPool(device_, timestamps_, nullptr);
        dummy_.reset();
        offscreenSurface_.reset();
        for (Slot& s : slots_) {
            for (const Garbage& g : s.garbage) {
                retire(g.image, g.buffer != VK_NULL_HANDLE ? VK_NULL_HANDLE : g.memory, g.view, g.framebuffer);
                if (g.buffer != VK_NULL_HANDLE) retireBuffer(g.buffer, g.memory);
            }
            for (VkSemaphore semaphore : s.semaphores) vkDestroySemaphore(device_, semaphore, nullptr);
            for (const Chunk& c : s.chunks) {
                vkDestroyBuffer(device_, c.buffer, nullptr);
                vkFreeMemory(device_, c.memory, nullptr);
            }
            for (VkDescriptorPool pool : s.descriptorPools) vkDestroyDescriptorPool(device_, pool, nullptr);
            vkDestroyFence(device_, s.fence, nullptr);
            vkDestroyCommandPool(device_, s.pool, nullptr);
        }
        if (pendingWait_ != VK_NULL_HANDLE) vkDestroySemaphore(device_, pendingWait_, nullptr);
        for (VkSemaphore semaphore : freeSemaphores_) vkDestroySemaphore(device_, semaphore, nullptr);
        releaseSwapchainImages();
        if (swapchain_ != VK_NULL_HANDLE) vkDestroySwapchainKHR(device_, swapchain_, nullptr);
        if (readback_ != VK_NULL_HANDLE) {
            vkDestroyBuffer(device_, readback_, nullptr);
            vkFreeMemory(device_, readbackMemory_, nullptr);
        }
        vkDestroyBuffer(device_, corners_, nullptr);
        vkFreeMemory(device_, cornersMemory_, nullptr);
        for (auto& [key, pipeline] : pipelines_) vkDestroyPipeline(device_, pipeline, nullptr);
        for (auto& [key, pass] : renderPasses_) vkDestroyRenderPass(device_, pass, nullptr);
        for (auto& [key, sampler] : samplers_) vkDestroySampler(device_, sampler, nullptr);
        for (VkShaderModule module : modules_) {
            if (module != VK_NULL_HANDLE) vkDestroyShaderModule(device_, module, nullptr);
        }
        if (pipelineLayout_ != VK_NULL_HANDLE) vkDestroyPipelineLayout(device_, pipelineLayout_, nullptr);
        if (setLayout_ != VK_NULL_HANDLE) vkDestroyDescriptorSetLayout(device_, setLayout_, nullptr);
        vkDestroyDevice(device_, nullptr);
    }
    if (surface_ != VK_NULL_HANDLE) vkDestroySurfaceKHR(instance_, surface_, nullptr);
    if (instance_ != VK_NULL_HANDLE) vkDestroyInstance(instance_, nullptr);
}

// --- Swapchain ---

bool VulkanDevice::createSwapchain(VkExtent2D extent) {
    vkDeviceWaitIdle(device_);
    VkSurfaceCapabilitiesKHR caps{};
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical_, surface_, &caps);

    uint32_t count = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(physical_, surface_, &count, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(count);
    vkGetPhysicalDeviceSurfaceFormatsKHR(physical_, surface_, &count, formats.data());
    // Wie GLES (RGBA8888 ohne sRGB-Kodierung): Werte unverändert ausgeben.
    VkSurfaceFormatKHR format{VK_FORMAT_UNDEFINED, VK_COLOR_SPACE_SRGB_NONLINEAR_KHR};
    for (VkFormat wanted : {VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_B8G8R8A8_UNORM}) {
        for (const VkSurfaceFormatKHR& f : formats) {
            if (f.format == wanted && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                format = f;
                break;
            }
        }
        if (format.format != VK_FORMAT_UNDEFINED) break;
    }
    if (format.format == VK_FORMAT_UNDEFINED) {
        LOGE("Kein RGBA8-Format für die Oberfläche");
        return false;
    }

    vkGetPhysicalDeviceSurfacePresentModesKHR(physical_, surface_, &count, nullptr);
    std::vector<VkPresentModeKHR> modes(count);
    vkGetPhysicalDeviceSurfacePresentModesKHR(physical_, surface_, &count, modes.data());
    const auto offers = [&modes](VkPresentModeKHR m) { return std::find(modes.begin(), modes.end(), m) != modes.end(); };

    // Front-Buffer: geteiltes Bild, wenn es als Zeichenziel taugt; sonst Mailbox (Architektur §4.2).
    std::optional<VkPresentModeKHR> shared;
    if (sharedImageExt_) {
        VkPhysicalDeviceSurfaceInfo2KHR surfaceInfo{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SURFACE_INFO_2_KHR};
        surfaceInfo.surface = surface_;
        VkSharedPresentSurfaceCapabilitiesKHR sharedCaps{VK_STRUCTURE_TYPE_SHARED_PRESENT_SURFACE_CAPABILITIES_KHR};
        VkSurfaceCapabilities2KHR caps2{VK_STRUCTURE_TYPE_SURFACE_CAPABILITIES_2_KHR};
        caps2.pNext = &sharedCaps;
        auto getCaps2 = reinterpret_cast<PFN_vkGetPhysicalDeviceSurfaceCapabilities2KHR>(
            vkGetInstanceProcAddr(instance_, "vkGetPhysicalDeviceSurfaceCapabilities2KHR"));
        const bool usable = getCaps2 != nullptr && getCaps2(physical_, &surfaceInfo, &caps2) == VK_SUCCESS &&
                            (sharedCaps.sharedPresentSupportedUsageFlags & VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT) != 0;
        if (usable && offers(VK_PRESENT_MODE_SHARED_DEMAND_REFRESH_KHR)) {
            shared = VK_PRESENT_MODE_SHARED_DEMAND_REFRESH_KHR;
        } else if (usable && offers(VK_PRESENT_MODE_SHARED_CONTINUOUS_REFRESH_KHR)) {
            shared = VK_PRESENT_MODE_SHARED_CONTINUOUS_REFRESH_KHR;
        }
    }
    const VkPresentModeKHR fallbackMode =
        offers(VK_PRESENT_MODE_MAILBOX_KHR) ? VK_PRESENT_MODE_MAILBOX_KHR : VK_PRESENT_MODE_FIFO_KHR;

    VkCompositeAlphaFlagBitsKHR alpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    for (VkCompositeAlphaFlagBitsKHR wanted : {VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR, VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR,
                                               VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR}) {
        if ((caps.supportedCompositeAlpha & wanted) != 0) {
            alpha = wanted;
            break;
        }
    }

    const VkSwapchainKHR old = swapchain_;
    VkSwapchainKHR created = VK_NULL_HANDLE;
    bool sharedActive = false;
    for (int attempt = 0; attempt < 2 && created == VK_NULL_HANDLE; ++attempt) {
        const bool tryShared = attempt == 0 && shared.has_value();
        if (attempt == 1 && !shared) break;
        const VkPresentModeKHR mode = tryShared ? *shared : fallbackMode;
        uint32_t images = tryShared ? 1 : std::max(caps.minImageCount, mode == VK_PRESENT_MODE_MAILBOX_KHR ? 3u : 2u);
        if (!tryShared && caps.maxImageCount != 0) images = std::min(images, caps.maxImageCount);
        VkSwapchainCreateInfoKHR info{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
        info.surface = surface_;
        info.minImageCount = images;
        info.imageFormat = format.format;
        info.imageColorSpace = format.colorSpace;
        info.imageExtent = extent;
        info.imageArrayLayers = 1;
        info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
        // Wie GLES: ohne eigene Vordrehung, das System dreht bei Bedarf.
        info.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) != 0
                                ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                                : caps.currentTransform;
        info.compositeAlpha = alpha;
        info.presentMode = mode;
        info.clipped = VK_TRUE;
        info.oldSwapchain = old;
        const VkResult result = vkCreateSwapchainKHR(device_, &info, nullptr, &created);
        if (result != VK_SUCCESS) {
            LOGW("Swapchain (Modus %d) nicht möglich: %d", mode, result);
            created = VK_NULL_HANDLE;
        } else {
            sharedActive = tryShared;
        }
    }
    releaseSwapchainImages();
    if (old != VK_NULL_HANDLE) vkDestroySwapchainKHR(device_, old, nullptr);
    swapchain_ = created;
    if (created == VK_NULL_HANDLE) {
        LOGE("Swapchain konnte nicht angelegt werden");
        return false;
    }

    vkGetSwapchainImagesKHR(device_, swapchain_, &count, nullptr);
    swapImages_.resize(count);
    vkGetSwapchainImagesKHR(device_, swapchain_, &count, swapImages_.data());
    swapFormat_ = format.format;
    swapExtent_ = extent;
    sharedPresent_ = sharedActive;
    sharedAcquired_ = false;
    contentValid_ = false;
    swapchainDirty_ = false;
    presentTimes_.clear();
    newestTimingId_ = 0;
    const VkImageLayout layout =
        sharedPresent_ ? VK_IMAGE_LAYOUT_SHARED_PRESENT_KHR : VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    const VkRenderPass pass = renderPass(swapFormat_, layout);
    prewarm(swapFormat_);
    for (VkImage image : swapImages_) {
        VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        viewInfo.image = image;
        viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
        viewInfo.format = swapFormat_;
        viewInfo.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        VkImageView view = VK_NULL_HANDLE;
        vkCreateImageView(device_, &viewInfo, nullptr, &view);
        swapViews_.push_back(view);
        VkFramebufferCreateInfo fbInfo{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        fbInfo.renderPass = pass;
        fbInfo.attachmentCount = 1;
        fbInfo.pAttachments = &view;
        fbInfo.width = extent.width;
        fbInfo.height = extent.height;
        fbInfo.layers = 1;
        VkFramebuffer framebuffer = VK_NULL_HANDLE;
        vkCreateFramebuffer(device_, &fbInfo, nullptr, &framebuffer);
        swapFramebuffers_.push_back(framebuffer);
        presentSemaphores_.push_back(takeSemaphore());
    }
    LOGI("Swapchain %ux%u, %zu Bild(er), %s", extent.width, extent.height, swapImages_.size(),
         sharedPresent_ ? "Front-Buffer (geteiltes Bild)"
                        : (fallbackMode == VK_PRESENT_MODE_MAILBOX_KHR ? "Mailbox" : "FIFO"));
    return true;
}

void VulkanDevice::releaseSwapchainImages() {
    for (VkFramebuffer framebuffer : swapFramebuffers_) vkDestroyFramebuffer(device_, framebuffer, nullptr);
    for (VkImageView view : swapViews_) vkDestroyImageView(device_, view, nullptr);
    for (VkSemaphore semaphore : presentSemaphores_) vkDestroySemaphore(device_, semaphore, nullptr);
    swapFramebuffers_.clear();
    swapViews_.clear();
    presentSemaphores_.clear();
    swapImages_.clear();
    imageIndex_.reset();
}

// --- Hilfsobjekte ---

uint32_t VulkanDevice::memoryType(uint32_t typeBits, VkMemoryPropertyFlags wanted,
                                  VkMemoryPropertyFlags fallback) const {
    for (VkMemoryPropertyFlags flags : {wanted, fallback}) {
        for (uint32_t i = 0; i < memory_.memoryTypeCount; ++i) {
            if ((typeBits & (1u << i)) != 0 && (memory_.memoryTypes[i].propertyFlags & flags) == flags) return i;
        }
    }
    return UINT32_MAX;
}

bool VulkanDevice::createBuffer(VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags wanted,
                                VkMemoryPropertyFlags fallback, VkBuffer& buffer, VkDeviceMemory& memory,
                                void** mapped) {
    VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    info.size = size;
    info.usage = usage;
    info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (vkCreateBuffer(device_, &info, nullptr, &buffer) != VK_SUCCESS) return false;
    VkMemoryRequirements req{};
    vkGetBufferMemoryRequirements(device_, buffer, &req);
    VkMemoryAllocateInfo alloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    alloc.allocationSize = req.size;
    alloc.memoryTypeIndex = memoryType(req.memoryTypeBits, wanted, fallback);
    if (alloc.memoryTypeIndex == UINT32_MAX || vkAllocateMemory(device_, &alloc, nullptr, &memory) != VK_SUCCESS) {
        LOGE("Pufferspeicher (%llu Byte) nicht verfügbar", static_cast<unsigned long long>(size));
        vkDestroyBuffer(device_, buffer, nullptr);
        buffer = VK_NULL_HANDLE;
        return false;
    }
    vkBindBufferMemory(device_, buffer, memory, 0);
    if (mapped != nullptr && vkMapMemory(device_, memory, 0, VK_WHOLE_SIZE, 0, mapped) != VK_SUCCESS) {
        vkDestroyBuffer(device_, buffer, nullptr);
        vkFreeMemory(device_, memory, nullptr);
        buffer = VK_NULL_HANDLE;
        memory = VK_NULL_HANDLE;
        return false;
    }
    return true;
}

VkRenderPass VulkanDevice::renderPass(VkFormat format, VkImageLayout layout, bool depth) {
    auto& pass = renderPasses_[{format, layout, depth}];
    if (pass != VK_NULL_HANDLE) return pass;
    // Inhalt bleibt stehen (LOAD/STORE) wie bei GLES; Abhängigkeiten setzen die Barrieren außerhalb.
    VkAttachmentDescription attachments[2]{};
    VkAttachmentDescription& attachment = attachments[0];
    attachment.format = format;
    attachment.samples = VK_SAMPLE_COUNT_1_BIT;
    attachment.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
    attachment.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    attachment.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    attachment.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    attachment.initialLayout = layout;
    attachment.finalLayout = layout;
    // Tiefe (3D-Ansicht): ebenfalls LOAD/STORE, geleert wird mit clear.
    attachments[1] = attachment;
    attachments[1].format = depthFormat_;
    attachments[1].initialLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
    attachments[1].finalLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
    VkAttachmentReference ref{0, layout};
    VkAttachmentReference depthRef{1, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &ref;
    if (depth) subpass.pDepthStencilAttachment = &depthRef;
    VkRenderPassCreateInfo info{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    info.attachmentCount = depth ? 2 : 1;
    info.pAttachments = attachments;
    info.subpassCount = 1;
    info.pSubpasses = &subpass;
    if (vkCreateRenderPass(device_, &info, nullptr, &pass) != VK_SUCCESS) {
        LOGE("Render-Pass für Format %d nicht möglich", format);
        pass = VK_NULL_HANDLE;
    }
    return pass;
}

VkPipeline VulkanDevice::pipeline(Program program, Blend blend, VkFormat format) {
    auto& pipeline = pipelines_[{program, blend, format}];
    if (pipeline != VK_NULL_HANDLE) return pipeline;

    const size_t base = static_cast<size_t>(program) * 2;
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = modules_[base];
    stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = modules_[base + 1];
    stages[1].pName = "main";

    // Bindung 0: Ecken des Einheitsquadrats; Dabs zusätzlich Bindung 1 mit fünf vec4 je Instanz (rhi::DabInstance).
    static_assert(sizeof(rhi::DabInstance) == 20 * sizeof(float), "Instanzlayout des Dab-Shaders");
    VkVertexInputBindingDescription bindings[2] = {
        {0, 2 * sizeof(float), VK_VERTEX_INPUT_RATE_VERTEX},
        {1, sizeof(rhi::DabInstance), VK_VERTEX_INPUT_RATE_INSTANCE},
    };
    VkVertexInputAttributeDescription attributes[6] = {
        {0, 0, VK_FORMAT_R32G32_SFLOAT, 0},
        {1, 1, VK_FORMAT_R32G32B32A32_SFLOAT, 0},
        {2, 1, VK_FORMAT_R32G32B32A32_SFLOAT, 16},
        {3, 1, VK_FORMAT_R32G32B32A32_SFLOAT, 32},
        {4, 1, VK_FORMAT_R32G32B32A32_SFLOAT, 48},
        {5, 1, VK_FORMAT_R32G32B32A32_SFLOAT, 64},
    };
    const bool instanced = program == Program::Dab;
    const bool mesh = program == Program::Mesh;
    // Netz: eine Bindung mit rhi::MeshVertex (Lage, Normale, UV).
    static_assert(sizeof(rhi::MeshVertex) == 8 * sizeof(float), "Eckenlayout des Netz-Shaders");
    const VkVertexInputBindingDescription meshBinding{0, sizeof(rhi::MeshVertex), VK_VERTEX_INPUT_RATE_VERTEX};
    const VkVertexInputAttributeDescription meshAttributes[3] = {
        {0, 0, VK_FORMAT_R32G32B32_SFLOAT, 0},
        {1, 0, VK_FORMAT_R32G32B32_SFLOAT, 3 * sizeof(float)},
        {2, 0, VK_FORMAT_R32G32_SFLOAT, 6 * sizeof(float)},
    };
    VkPipelineVertexInputStateCreateInfo vertexInput{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    vertexInput.vertexBindingDescriptionCount = instanced ? 2 : 1;
    vertexInput.pVertexBindingDescriptions = mesh ? &meshBinding : bindings;
    vertexInput.vertexAttributeDescriptionCount = mesh ? 3 : (instanced ? 6 : 1);
    vertexInput.pVertexAttributeDescriptions = mesh ? meshAttributes : attributes;

    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology = mesh ? VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST : VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkPipelineDepthStencilStateCreateInfo depthState{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
    depthState.depthTestEnable = VK_TRUE;
    depthState.depthWriteEnable = VK_TRUE;
    depthState.depthCompareOp = VK_COMPARE_OP_LESS_OR_EQUAL;
    VkPipelineViewportStateCreateInfo viewport{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewport.viewportCount = 1;
    viewport.scissorCount = 1;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.polygonMode = VK_POLYGON_MODE_FILL;
    raster.cullMode = VK_CULL_MODE_NONE;
    raster.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    raster.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo multisample{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    multisample.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;

    // Alle Farben premultiplied; Mischfunktionen wie GlesDevice::drawDabs.
    VkPipelineColorBlendAttachmentState attachment{};
    attachment.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT |
                                VK_COLOR_COMPONENT_A_BIT;
    attachment.blendEnable = blend == Blend::Replace ? VK_FALSE : VK_TRUE;
    VkBlendFactor src = VK_BLEND_FACTOR_ONE;
    VkBlendFactor dst = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    VkBlendOp op = VK_BLEND_OP_ADD;
    if (blend == Blend::Max) {
        dst = VK_BLEND_FACTOR_ONE;
        op = VK_BLEND_OP_MAX;
    } else if (blend == Blend::Add) {
        dst = VK_BLEND_FACTOR_ONE;
    } else if (blend == Blend::Erase) {
        src = VK_BLEND_FACTOR_ZERO;
    }
    attachment.srcColorBlendFactor = src;
    attachment.dstColorBlendFactor = dst;
    attachment.colorBlendOp = op;
    attachment.srcAlphaBlendFactor = src;
    attachment.dstAlphaBlendFactor = dst;
    attachment.alphaBlendOp = op;
    VkPipelineColorBlendStateCreateInfo colorBlend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    colorBlend.attachmentCount = 1;
    colorBlend.pAttachments = &attachment;

    const VkDynamicState dynamics[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dynamic{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    dynamic.dynamicStateCount = 2;
    dynamic.pDynamicStates = dynamics;

    VkGraphicsPipelineCreateInfo info{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    info.stageCount = 2;
    info.pStages = stages;
    info.pVertexInputState = &vertexInput;
    info.pInputAssemblyState = &assembly;
    info.pViewportState = &viewport;
    info.pRasterizationState = &raster;
    info.pMultisampleState = &multisample;
    info.pColorBlendState = &colorBlend;
    info.pDynamicState = &dynamic;
    if (mesh) info.pDepthStencilState = &depthState;
    info.layout = pipelineLayout_;
    // Render-Passes gleichen Formats sind kompatibel, unabhängig vom Layout.
    info.renderPass = renderPass(format, VK_IMAGE_LAYOUT_GENERAL, mesh);
    if (vkCreateGraphicsPipelines(device_, pipelineCache_, 1, &info, nullptr, &pipeline) != VK_SUCCESS) {
        LOGE("Pipeline %d/%d für Format %d nicht möglich", static_cast<int>(program), static_cast<int>(blend), format);
        pipeline = VK_NULL_HANDLE;
    }
    pipelinesChanged_ = true;
    return pipeline;
}

void VulkanDevice::openPipelineCache() {
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physical_, &props);
    // Alles, wovon übersetzte Pipelines abhängen: GPU, Treiberstand und unsere Shader.
    pipelineKey_ = std::string(props.deviceName) + '|' + std::to_string(props.vendorID) + '|' +
                   std::to_string(props.deviceID) + '|' + std::to_string(props.driverVersion) + '|' +
                   std::to_string(props.apiVersion) + '|' + std::string(engineVersion()) + '|';
    pipelineKey_.append(reinterpret_cast<const char*>(props.pipelineCacheUUID), VK_UUID_SIZE);
    for (const auto& [code, size] : kShaderCode) {
        pipelineKey_.append(reinterpret_cast<const char*>(code), size);
    }
    const std::vector<uint8_t> data = pipelineStore().load(pipelineKey_);
    pipelinesUnproven_ = !data.empty();
    VkPipelineCacheCreateInfo info{VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO};
    info.initialDataSize = data.size();
    info.pInitialData = data.empty() ? nullptr : data.data();
    if (vkCreatePipelineCache(device_, &info, nullptr, &pipelineCache_) != VK_SUCCESS) {
        pipelineCache_ = VK_NULL_HANDLE;  // geht auch ohne, nur langsamer
        pipelinesProven();
    }
    LOGI("Pipeline-Ablage: %zu Bytes geladen", data.size());
}

void VulkanDevice::savePipelineCache() {
    if (pipelineCache_ == VK_NULL_HANDLE || !pipelinesChanged_) return;
    pipelinesChanged_ = false;
    size_t size = 0;
    if (vkGetPipelineCacheData(device_, pipelineCache_, &size, nullptr) != VK_SUCCESS || size == 0) return;
    std::vector<uint8_t> data(size);
    if (vkGetPipelineCacheData(device_, pipelineCache_, &size, data.data()) != VK_SUCCESS) return;
    data.resize(size);
    pipelineStore().save(pipelineKey_, data);
}

void VulkanDevice::pipelinesProven() {
    if (!pipelinesUnproven_) return;
    pipelinesUnproven_ = false;
    pipelineStore().proven();
}

void VulkanDevice::prewarm(VkFormat format) {
    pipeline(Program::Quad, Blend::Over, format);
    pipeline(Program::Composite, Blend::Replace, format);
    for (Blend blend : {Blend::Over, Blend::Max, Blend::Add, Blend::Erase}) pipeline(Program::Dab, blend, format);
}

VkSampler VulkanDevice::sampler(bool linear, bool repeat, bool mipmaps) {
    const int key = (linear ? 1 : 0) | (repeat ? 2 : 0) | (mipmaps ? 4 : 0);
    auto& sampler = samplers_[key];
    if (sampler != VK_NULL_HANDLE) return sampler;
    VkSamplerCreateInfo info{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    info.magFilter = linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;
    info.minFilter = info.magFilter;
    info.mipmapMode = linear ? VK_SAMPLER_MIPMAP_MODE_LINEAR : VK_SAMPLER_MIPMAP_MODE_NEAREST;
    const VkSamplerAddressMode address = repeat ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    info.addressModeU = address;
    info.addressModeV = address;
    info.addressModeW = address;
    info.maxLod = mipmaps ? VK_LOD_CLAMP_NONE : 0.0f;
    if (vkCreateSampler(device_, &info, nullptr, &sampler) != VK_SUCCESS) sampler = VK_NULL_HANDLE;
    return sampler;
}

VkFramebuffer VulkanDevice::framebufferFor(VulkanTexture& texture) {
    if (texture.framebuffer != VK_NULL_HANDLE || !texture.desc().renderTarget) return texture.framebuffer;
    const VkImageView views[2] = {texture.view(), texture.depthView};
    VkFramebufferCreateInfo info{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    info.renderPass = renderPass(texture.format(), VK_IMAGE_LAYOUT_GENERAL, texture.hasDepth());
    info.attachmentCount = texture.hasDepth() ? 2 : 1;
    info.pAttachments = views;
    info.width = static_cast<uint32_t>(texture.desc().width);
    info.height = static_cast<uint32_t>(texture.desc().height);
    info.layers = 1;
    if (vkCreateFramebuffer(device_, &info, nullptr, &texture.framebuffer) != VK_SUCCESS) {
        texture.framebuffer = VK_NULL_HANDLE;
    }
    return texture.framebuffer;
}

VkSemaphore VulkanDevice::takeSemaphore() {
    if (!freeSemaphores_.empty()) {
        VkSemaphore semaphore = freeSemaphores_.back();
        freeSemaphores_.pop_back();
        return semaphore;
    }
    VkSemaphoreCreateInfo info{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    VkSemaphore semaphore = VK_NULL_HANDLE;
    vkCreateSemaphore(device_, &info, nullptr, &semaphore);
    return semaphore;
}

// --- Aufzeichnung und Übergabe ---

namespace {
std::atomic<int> lossCount{0};
}  // namespace

int VulkanDevice::losses() { return lossCount.load(); }

bool VulkanDevice::markLost(const char* where, VkResult result) {
    if (result == VK_SUCCESS) return false;
    LOGE("%s fehlgeschlagen: %d", where, result);
    if (!lost_) {
        lost_ = true;
        ++lossCount;
    }
    return true;
}

void VulkanDevice::ensureRecording() {
    if (recording_) return;
    Slot& s = slot();
    if (s.submitted) {
        markLost("Warten auf die GPU", vkWaitForFences(device_, 1, &s.fence, VK_TRUE, UINT64_MAX));
        collectTime(current_);
        vkResetFences(device_, 1, &s.fence);
        s.submitted = false;
    }
    // Was diese Übergabe noch brauchte, ist jetzt frei.
    std::vector<Garbage> garbage;
    garbage.swap(s.garbage);
    for (const Garbage& g : garbage) {
        if (g.framebuffer != VK_NULL_HANDLE) vkDestroyFramebuffer(device_, g.framebuffer, nullptr);
        if (g.view != VK_NULL_HANDLE) vkDestroyImageView(device_, g.view, nullptr);
        if (g.image != VK_NULL_HANDLE) vkDestroyImage(device_, g.image, nullptr);
        if (g.buffer != VK_NULL_HANDLE) vkDestroyBuffer(device_, g.buffer, nullptr);
        if (g.memory != VK_NULL_HANDLE) vkFreeMemory(device_, g.memory, nullptr);
    }
    freeSemaphores_.insert(freeSemaphores_.end(), s.semaphores.begin(), s.semaphores.end());
    s.semaphores.clear();
    // Große Einzelpuffer und Überzählige nicht dauerhaft halten.
    size_t kept = 0;
    std::erase_if(s.chunks, [&](Chunk& c) {
        if (c.size == kChunkSize && kept < 4) {
            ++kept;
            c.used = 0;
            return false;
        }
        vkDestroyBuffer(device_, c.buffer, nullptr);
        vkFreeMemory(device_, c.memory, nullptr);
        return true;
    });
    s.uploadBytes = 0;
    for (VkDescriptorPool pool : s.descriptorPools) vkResetDescriptorPool(device_, pool, 0);
    s.descriptorPoolInUse = 0;
    vkResetCommandPool(device_, s.pool, 0);
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(s.cmd, &begin);
    recording_ = true;
    if (timestamps_ != VK_NULL_HANDLE) {
        const auto first = static_cast<uint32_t>(2 * current_);
        vkCmdResetQueryPool(s.cmd, timestamps_, first, 2);
        vkCmdWriteTimestamp(s.cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, timestamps_, first);
    }
    barrier();  // nach allen früheren Übergaben: deren Fence signalisiert damit auch für diese
}

void VulkanDevice::barrier() {
    VkMemoryBarrier b{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    vkCmdPipelineBarrier(slot().cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &b,
                         0, nullptr, 0, nullptr);
}

void VulkanDevice::endPass() {
    if (!inPass_) return;
    vkCmdEndRenderPass(slot().cmd);
    inPass_ = false;
    barrier();
}

bool VulkanDevice::submit(VkSemaphore signal, bool waitForCompletion) {
    if (!recording_) {
        if (signal == VK_NULL_HANDLE && pendingWait_ == VK_NULL_HANDLE && !waitForCompletion) return true;
        ensureRecording();
    }
    endPass();
    const size_t index = current_;
    Slot& s = slots_[index];
    if (timestamps_ != VK_NULL_HANDLE) {
        vkCmdWriteTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, timestamps_, static_cast<uint32_t>(2 * index + 1));
    }
    s.frame = inFrame_ || endingFrame_ ? frameNumber_ + 1 : 0;
    s.endsFrame = endingFrame_;
    s.timed = timestamps_ != VK_NULL_HANDLE;
    vkEndCommandBuffer(s.cmd);
    VkSubmitInfo info{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    const VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
    if (pendingWait_ != VK_NULL_HANDLE) {
        info.waitSemaphoreCount = 1;
        info.pWaitSemaphores = &pendingWait_;
        info.pWaitDstStageMask = &waitStage;
    }
    info.commandBufferCount = 1;
    info.pCommandBuffers = &s.cmd;
    if (signal != VK_NULL_HANDLE) {
        info.signalSemaphoreCount = 1;
        info.pSignalSemaphores = &signal;
    }
    const VkResult result = vkQueueSubmit(queue_, 1, &info, s.fence);
    if (pendingWait_ != VK_NULL_HANDLE) {
        s.semaphores.push_back(pendingWait_);  // nach Abschluss wieder verwendbar
        pendingWait_ = VK_NULL_HANDLE;
    }
    recording_ = false;
    current_ = (current_ + 1) % kSlots;
    // Auch ohne VK_ERROR_DEVICE_LOST fehlt jetzt Gezeichnetes: der Inhalt der Texturen stimmt nicht mehr.
    if (markLost("vkQueueSubmit", result)) return false;
    s.submitted = true;
    if (waitForCompletion &&
        markLost("Warten auf die GPU", vkWaitForFences(device_, 1, &s.fence, VK_TRUE, UINT64_MAX))) {
        return false;
    }
    return true;
}

VulkanDevice::Allocation VulkanDevice::upload(VkDeviceSize size) {
    if (recording_ && slot().uploadBytes > 0 && slot().uploadBytes + size > kUploadFlushBytes) {
        submit(VK_NULL_HANDLE, false);
    }
    ensureRecording();
    Slot& s = slot();
    s.uploadBytes += size;
    const VkDeviceSize aligned = (size + 15) & ~VkDeviceSize{15};
    for (Chunk& c : s.chunks) {
        if (c.size - c.used >= aligned) {
            Allocation a{c.buffer, c.used, c.mapped + c.used};
            c.used += aligned;
            return a;
        }
    }
    Chunk c;
    c.size = std::max(kChunkSize, aligned);
    void* mapped = nullptr;
    if (!createBuffer(c.size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, c.buffer, c.memory,
                      &mapped)) {
        return {};
    }
    c.mapped = static_cast<uint8_t*>(mapped);
    c.used = aligned;
    s.chunks.push_back(c);
    return {c.buffer, 0, c.mapped};
}

void VulkanDevice::retire(VkImage image, VkDeviceMemory memory, VkImageView view, VkFramebuffer framebuffer) {
    if (destroying_) {
        if (framebuffer != VK_NULL_HANDLE) vkDestroyFramebuffer(device_, framebuffer, nullptr);
        if (view != VK_NULL_HANDLE) vkDestroyImageView(device_, view, nullptr);
        if (image != VK_NULL_HANDLE) vkDestroyImage(device_, image, nullptr);
        if (memory != VK_NULL_HANDLE) vkFreeMemory(device_, memory, nullptr);
        return;
    }
    // Erst nach der Übergabe freigeben, die gerade aufgezeichnet wird: sie folgt allen, die das Bild benutzen.
    ensureRecording();
    slot().garbage.push_back({image, memory, view, framebuffer});
}

void VulkanDevice::retireBuffer(VkBuffer buffer, VkDeviceMemory memory) {
    if (destroying_) {
        if (buffer != VK_NULL_HANDLE) vkDestroyBuffer(device_, buffer, nullptr);
        if (memory != VK_NULL_HANDLE) vkFreeMemory(device_, memory, nullptr);
        return;
    }
    ensureRecording();
    Garbage g;
    g.buffer = buffer;
    g.memory = memory;
    slot().garbage.push_back(g);
}

// --- Texturen ---

std::unique_ptr<rhi::Texture> VulkanDevice::createTexture(const rhi::TextureDesc& desc, const void* pixels) {
    // Wie GLES: Gleitkomma-Texturen nur ohne Startinhalt, als Zeichenziel nur mit Unterstützung.
    if (desc.width <= 0 || desc.height <= 0) return nullptr;
    const bool half = desc.format == rhi::TextureFormat::RGBA16F;
    if (half && (pixels != nullptr || (desc.renderTarget && !halfFloatTargets_))) return nullptr;
    const VkFormat format = half ? kRgba16f : kRgba8;
    const uint32_t levels =
        desc.mipmaps ? static_cast<uint32_t>(std::floor(std::log2(std::max(desc.width, desc.height)))) + 1 : 1;

    VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = format;
    info.extent = {static_cast<uint32_t>(desc.width), static_cast<uint32_t>(desc.height), 1};
    info.mipLevels = levels;
    info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.tiling = VK_IMAGE_TILING_OPTIMAL;
    info.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
                 (desc.renderTarget ? VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT : 0);
    info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    VkImage image = VK_NULL_HANDLE;
    if (vkCreateImage(device_, &info, nullptr, &image) != VK_SUCCESS) {
        LOGE("Bild %dx%d nicht möglich", desc.width, desc.height);
        return nullptr;
    }
    VkMemoryRequirements req{};
    vkGetImageMemoryRequirements(device_, image, &req);
    VkMemoryAllocateInfo alloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    alloc.allocationSize = req.size;
    alloc.memoryTypeIndex = memoryType(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    VkDeviceMemory memory = VK_NULL_HANDLE;
    if (alloc.memoryTypeIndex == UINT32_MAX || vkAllocateMemory(device_, &alloc, nullptr, &memory) != VK_SUCCESS) {
        LOGE("Speicher für Bild %dx%d nicht verfügbar", desc.width, desc.height);
        vkDestroyImage(device_, image, nullptr);
        return nullptr;
    }
    vkBindImageMemory(device_, image, memory, 0);
    VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    viewInfo.image = image;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = format;
    viewInfo.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, levels, 0, 1};
    VkImageView view = VK_NULL_HANDLE;
    if (vkCreateImageView(device_, &viewInfo, nullptr, &view) != VK_SUCCESS) {
        vkDestroyImage(device_, image, nullptr);
        vkFreeMemory(device_, memory, nullptr);
        return nullptr;
    }
    auto texture = std::make_unique<VulkanTexture>(this, desc, format, image, memory, view, levels);
    if (desc.depth && desc.renderTarget && !createDepth(*texture)) return nullptr;

    // Startinhalt hochladen; ohne Inhalt transparent statt undefiniert.
    Allocation staging;
    const VkDeviceSize bytes = static_cast<VkDeviceSize>(desc.width) * static_cast<VkDeviceSize>(desc.height) * 4;
    if (pixels != nullptr) {
        staging = upload(bytes);
        if (staging.data == nullptr) return nullptr;
        std::memcpy(staging.data, pixels, static_cast<size_t>(bytes));
    }
    ensureRecording();
    endPass();
    VkCommandBuffer cmd = slot().cmd;
    const VkImageMemoryBarrier toGeneral = imageBarrier(image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL, 0,
                                                        VK_ACCESS_TRANSFER_WRITE_BIT, levels);
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0,
                         nullptr, 1, &toGeneral);
    if (pixels != nullptr) {
        VkBufferImageCopy copy{};
        copy.bufferOffset = staging.offset;
        copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.imageExtent = info.extent;
        vkCmdCopyBufferToImage(cmd, staging.buffer, image, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
        for (uint32_t level = 1; level < levels; ++level) {
            barrier();
            const auto size = [&](int32_t full, uint32_t l) { return std::max(1, full >> l); };
            VkImageBlit blit{};
            blit.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, level - 1, 0, 1};
            blit.srcOffsets[1] = {size(desc.width, level - 1), size(desc.height, level - 1), 1};
            blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, level, 0, 1};
            blit.dstOffsets[1] = {size(desc.width, level), size(desc.height, level), 1};
            vkCmdBlitImage(cmd, image, VK_IMAGE_LAYOUT_GENERAL, image, VK_IMAGE_LAYOUT_GENERAL, 1, &blit,
                           VK_FILTER_LINEAR);
        }
    } else {
        const VkClearColorValue zero{};
        const VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, levels, 0, 1};
        vkCmdClearColorImage(cmd, image, VK_IMAGE_LAYOUT_GENERAL, &zero, 1, &range);
    }
    barrier();
    return texture;
}

bool VulkanDevice::createDepth(VulkanTexture& texture) {
    VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = depthFormat_;
    info.extent = {static_cast<uint32_t>(texture.desc().width), static_cast<uint32_t>(texture.desc().height), 1};
    info.mipLevels = 1;
    info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.tiling = VK_IMAGE_TILING_OPTIMAL;
    info.usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
    info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vkCreateImage(device_, &info, nullptr, &texture.depthImage) != VK_SUCCESS) return false;
    VkMemoryRequirements req{};
    vkGetImageMemoryRequirements(device_, texture.depthImage, &req);
    VkMemoryAllocateInfo alloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    alloc.allocationSize = req.size;
    alloc.memoryTypeIndex = memoryType(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    if (alloc.memoryTypeIndex == UINT32_MAX ||
        vkAllocateMemory(device_, &alloc, nullptr, &texture.depthMemory) != VK_SUCCESS) {
        return false;
    }
    vkBindImageMemory(device_, texture.depthImage, texture.depthMemory, 0);
    VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    viewInfo.image = texture.depthImage;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = depthFormat_;
    viewInfo.subresourceRange = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1};
    if (vkCreateImageView(device_, &viewInfo, nullptr, &texture.depthView) != VK_SUCCESS) return false;
    ensureRecording();
    endPass();
    VkImageMemoryBarrier b = imageBarrier(texture.depthImage, VK_IMAGE_LAYOUT_UNDEFINED,
                                          VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, 0,
                                          VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, 1);
    b.subresourceRange.aspectMask = VK_IMAGE_ASPECT_DEPTH_BIT;
    vkCmdPipelineBarrier(slot().cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT, 0,
                         0, nullptr, 0, nullptr, 1, &b);
    return true;
}

std::unique_ptr<rhi::Mesh> VulkanDevice::createMesh(const rhi::MeshVertex* vertices, size_t vertexCount,
                                                    const uint32_t* indices, size_t indexCount) {
    if (vertexCount == 0 || indexCount == 0) return nullptr;
    const VkDeviceSize vertexBytes = vertexCount * sizeof(rhi::MeshVertex);
    const VkDeviceSize indexOffset = (vertexBytes + 15) & ~VkDeviceSize{15};
    const VkDeviceSize bytes = indexOffset + indexCount * sizeof(uint32_t);
    VkBuffer buffer = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    void* mapped = nullptr;
    if (!createBuffer(bytes, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, buffer, memory,
                      &mapped)) {
        return nullptr;
    }
    std::memcpy(mapped, vertices, static_cast<size_t>(vertexBytes));
    std::memcpy(static_cast<uint8_t*>(mapped) + indexOffset, indices, indexCount * sizeof(uint32_t));
    vkUnmapMemory(device_, memory);
    return std::make_unique<VulkanMesh>(this, buffer, memory, indexOffset, vertexCount, indexCount);
}

void VulkanDevice::drawMesh(const rhi::Mesh& mesh, const rhi::MeshDraw& draw) {
    if (target_ == nullptr || !target_->hasDepth() || draw.albedo == nullptr || draw.lights == nullptr ||
        draw.indexCount == 0) {
        return;
    }
    const auto& m = static_cast<const VulkanMesh&>(mesh);
    if (draw.firstIndex + draw.indexCount > m.indexCount()) return;
    if (!ensurePass()) return;
    MeshParams p{};
    std::memcpy(p.viewProjection, draw.viewProjection, sizeof(p.viewProjection));
    p.camera[0] = draw.camera[0];
    p.camera[1] = draw.camera[1];
    p.camera[2] = draw.camera[2];
    p.camera[3] = draw.exposure;
    p.material[0] = draw.metallic;
    p.material[1] = draw.roughness;
    p.material[2] = draw.highlight;
    p.material[3] = static_cast<float>(draw.lightCount);
    const auto* albedo = static_cast<const VulkanTexture*>(draw.albedo);
    const auto* lights = static_cast<const VulkanTexture*>(draw.lights);
    bindDraw(Program::Mesh, Blend::Replace, &p, sizeof(p), {albedo, lights, nullptr},
             {samplerFor(*albedo), sampler(false, false, false), VK_NULL_HANDLE});
    const VkBuffer buffer = m.buffer();
    const VkDeviceSize offset = 0;
    vkCmdBindVertexBuffers(slot().cmd, 0, 1, &buffer, &offset);
    vkCmdBindIndexBuffer(slot().cmd, buffer, m.indexOffset(), VK_INDEX_TYPE_UINT32);
    vkCmdDrawIndexed(slot().cmd, draw.indexCount, 1, draw.firstIndex, 0, 0);
}

bool VulkanDevice::validRegion(const VulkanTexture& t, rhi::Rect region, bool read) const {
    const auto x = static_cast<int32_t>(region.x);
    const auto y = static_cast<int32_t>(region.y);
    const auto w = static_cast<int32_t>(region.width);
    const auto h = static_cast<int32_t>(region.height);
    if (read && !t.desc().renderTarget) {
        LOGE("readRegion: Textur ist kein Render-Target");
        return false;
    }
    if (w <= 0 || h <= 0 || x < 0 || y < 0 || x + w > t.desc().width || y + h > t.desc().height) {
        LOGE("%s: Bereich außerhalb der Textur", read ? "readRegion" : "writeRegion");
        return false;
    }
    return true;
}

void VulkanDevice::writeImage(VulkanTexture& t, rhi::Rect region, const void* pixels) {
    if (!validRegion(t, region, false)) return;
    const auto w = static_cast<int32_t>(region.width);
    const auto h = static_cast<int32_t>(region.height);
    const VkDeviceSize bytes = static_cast<VkDeviceSize>(w) * static_cast<VkDeviceSize>(h) *
                               rhi::bytesPerPixel(t.desc().format);
    const Allocation staging = upload(bytes);
    if (staging.data == nullptr) {
        markLost("Hochladen", VK_ERROR_OUT_OF_DEVICE_MEMORY);  // die Textur behielte sonst unbemerkt alten Inhalt
        return;
    }
    std::memcpy(staging.data, pixels, static_cast<size_t>(bytes));
    endPass();
    VkBufferImageCopy copy{};
    copy.bufferOffset = staging.offset;
    copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    copy.imageOffset = {static_cast<int32_t>(region.x), static_cast<int32_t>(region.y), 0};
    copy.imageExtent = {static_cast<uint32_t>(w), static_cast<uint32_t>(h), 1};
    vkCmdCopyBufferToImage(slot().cmd, staging.buffer, t.image(), VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
    barrier();
}

void VulkanDevice::writeRegion(rhi::Texture& texture, rhi::Rect region, const void* pixels) {
    auto& t = static_cast<VulkanTexture&>(texture);
    if (t.format() == kRgba16f) {
        const size_t channels = static_cast<size_t>(std::max(0.0f, region.width)) *
                                static_cast<size_t>(std::max(0.0f, region.height)) * 4;
        std::vector<uint16_t> half(channels);
        unormToHalf(static_cast<const uint8_t*>(pixels), half.data(), channels);
        writeImage(t, region, half.data());
        return;
    }
    writeImage(t, region, pixels);
}

void VulkanDevice::writeRegionNative(rhi::Texture& texture, rhi::Rect region, const void* pixels) {
    writeImage(static_cast<VulkanTexture&>(texture), region, pixels);
}

bool VulkanDevice::readImage(const VulkanTexture& texture, int32_t x, int32_t y, int32_t width, int32_t height,
                             void* out) {
    const VkDeviceSize bytes = static_cast<VkDeviceSize>(width) * static_cast<VkDeviceSize>(height) *
                               rhi::bytesPerPixel(texture.desc().format);
    if (bytes > readbackSize_) {
        if (readback_ != VK_NULL_HANDLE) {
            vkDestroyBuffer(device_, readback_, nullptr);  // nur synchron benutzt: nichts mehr unterwegs
            vkFreeMemory(device_, readbackMemory_, nullptr);
            readback_ = VK_NULL_HANDLE;
            readbackSize_ = 0;
        }
        if (!createBuffer(bytes, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                          VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_CACHED_BIT,
                          VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, readback_,
                          readbackMemory_, &readbackMapped_)) {
            return false;
        }
        readbackSize_ = bytes;
        VkMemoryRequirements req{};
        vkGetBufferMemoryRequirements(device_, readback_, &req);
        const uint32_t type = memoryType(req.memoryTypeBits,
                                         VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_CACHED_BIT,
                                         VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        readbackCoherent_ = (memory_.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0;
    }
    ensureRecording();
    endPass();
    VkCommandBuffer cmd = slot().cmd;
    VkBufferImageCopy copy{};
    copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    copy.imageOffset = {x, y, 0};
    copy.imageExtent = {static_cast<uint32_t>(width), static_cast<uint32_t>(height), 1};
    vkCmdCopyImageToBuffer(cmd, texture.image(), VK_IMAGE_LAYOUT_GENERAL, readback_, 1, &copy);
    VkMemoryBarrier toHost{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    toHost.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    toHost.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &toHost, 0, nullptr, 0,
                         nullptr);
    if (!submit(VK_NULL_HANDLE, true)) return false;
    if (!readbackCoherent_) {
        VkMappedMemoryRange range{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE};
        range.memory = readbackMemory_;
        range.size = VK_WHOLE_SIZE;
        vkInvalidateMappedMemoryRanges(device_, 1, &range);
    }
    std::memcpy(out, readbackMapped_, static_cast<size_t>(bytes));
    return true;
}

bool VulkanDevice::readRegion(const rhi::Texture& texture, rhi::Rect region, void* out) {
    const auto& t = static_cast<const VulkanTexture&>(texture);
    if (!validRegion(t, region, true)) return false;
    const auto x = static_cast<int32_t>(region.x);
    const auto y = static_cast<int32_t>(region.y);
    const auto w = static_cast<int32_t>(region.width);
    const auto h = static_cast<int32_t>(region.height);
    if (t.format() == kRgba16f) {
        const size_t channels = static_cast<size_t>(w) * static_cast<size_t>(h) * 4;
        std::vector<uint16_t> half(channels);
        if (!readImage(t, x, y, w, h, half.data())) return false;
        halfToUnorm(half.data(), static_cast<uint8_t*>(out), channels);
        return true;
    }
    return readImage(t, x, y, w, h, out);
}

bool VulkanDevice::readRegionNative(const rhi::Texture& texture, rhi::Rect region, void* out) {
    const auto& t = static_cast<const VulkanTexture&>(texture);
    if (!validRegion(t, region, true)) return false;
    return readImage(t, static_cast<int32_t>(region.x), static_cast<int32_t>(region.y),
                     static_cast<int32_t>(region.width), static_cast<int32_t>(region.height), out);
}

bool VulkanDevice::readTexture(const rhi::Texture& texture, void* out) {
    const auto& d = texture.desc();
    return readRegion(texture, {0.0f, 0.0f, static_cast<float>(d.width), static_cast<float>(d.height)}, out);
}

// --- Frames ---

SurfaceSize VulkanDevice::beginFrame(SurfaceSize requested) {
    if (surface_ == VK_NULL_HANDLE) {
        // Ohne Fenster wie GLES mit 1×1-Pbuffer.
        surfaceTarget_ = {framebufferFor(*offscreenSurface_), renderPass(kRgba8, VK_IMAGE_LAYOUT_GENERAL), kRgba8,
                          offscreenSurface_->image(), {1, 1}};
        frameSize_ = {1, 1};
        inFrame_ = true;
        setRenderTarget(nullptr);
        return frameSize_;
    }

    // Maßgeblich ist die aktuelle Fenstergröße (siehe rhi::Device::beginFrame).
    VkSurfaceCapabilitiesKHR caps{};
    if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical_, surface_, &caps) != VK_SUCCESS) return {};
    VkExtent2D extent = caps.currentExtent;
    if (extent.width == UINT32_MAX) {
        extent = {static_cast<uint32_t>(std::max(0, requested.width)), static_cast<uint32_t>(std::max(0, requested.height))};
    }
    if (extent.width == 0 || extent.height == 0) return {};
    if (swapchain_ == VK_NULL_HANDLE || swapchainDirty_ || extent.width != swapExtent_.width ||
        extent.height != swapExtent_.height) {
        if (!createSwapchain(extent)) return {};
    }

    ensureRecording();
    uint32_t index = 0;
    if (!sharedPresent_ || !sharedAcquired_) {
        VkSemaphore acquired = takeSemaphore();
        const VkResult result = vkAcquireNextImageKHR(device_, swapchain_, UINT64_MAX, acquired, VK_NULL_HANDLE, &index);
        if (result == VK_ERROR_OUT_OF_DATE_KHR) {
            freeSemaphores_.push_back(acquired);
            swapchainDirty_ = true;
            return {};
        }
        if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR) {
            freeSemaphores_.push_back(acquired);
            LOGE("vkAcquireNextImageKHR fehlgeschlagen: %d", result);
            if (result == VK_ERROR_DEVICE_LOST) markLost("vkAcquireNextImageKHR", result);
            swapchainDirty_ = true;
            return {};
        }
        pendingWait_ = acquired;
        // Inhalt verwerfen (Wechselpuffer) bzw. das geteilte Bild einmalig in sein Dauer-Layout bringen.
        const VkImageLayout layout =
            sharedPresent_ ? VK_IMAGE_LAYOUT_SHARED_PRESENT_KHR : VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        const VkImageMemoryBarrier b = imageBarrier(
            swapImages_[index], VK_IMAGE_LAYOUT_UNDEFINED, layout, 0,
            VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 1);
        vkCmdPipelineBarrier(slot().cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                             VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, 0, nullptr, 0, nullptr, 1, &b);
        sharedAcquired_ = sharedPresent_;
    }
    imageIndex_ = index;
    const VkImageLayout layout =
        sharedPresent_ ? VK_IMAGE_LAYOUT_SHARED_PRESENT_KHR : VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    frameSize_ = {static_cast<int32_t>(extent.width), static_cast<int32_t>(extent.height)};
    surfaceTarget_ = {swapFramebuffers_[index], renderPass(swapFormat_, layout), swapFormat_, swapImages_[index],
                      frameSize_};
    inFrame_ = true;
    setRenderTarget(nullptr);
    return frameSize_;
}

void VulkanDevice::endFrame() {
    if (!inFrame_) return;
    inFrame_ = false;
    setRenderTarget(nullptr);
    surfaceTarget_ = {};
    // Zählt jeden beendeten Frame, auch wenn die Übergabe scheitert (rhi::Device::takeFrameTime).
    const struct Ending {
        VulkanDevice& device;
        explicit Ending(VulkanDevice& d) : device(d) { device.endingFrame_ = true; }
        ~Ending() {
            device.endingFrame_ = false;
            ++device.frameNumber_;
            // Der erste Frame ist übergeben: die geladenen Pipelines taugen. Später übersetzte gleich mit ablegen.
            device.pipelinesProven();
        }
    } ending(*this);
    if (surface_ == VK_NULL_HANDLE) {
        ensureRecording();
        submit(VK_NULL_HANDLE, false);
        lastFrameId_ = 0;
        return;
    }
    if (!imageIndex_) return;
    const uint32_t index = *imageIndex_;
    imageIndex_.reset();
    ensureRecording();
    VkSemaphore done = VK_NULL_HANDLE;
    if (sharedPresent_) {
        done = takeSemaphore();
        slot().semaphores.push_back(done);
    } else {
        done = presentSemaphores_[index];
        const VkImageMemoryBarrier b =
            imageBarrier(swapImages_[index], VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                         VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0, 1);
        vkCmdPipelineBarrier(slot().cmd, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                             VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, nullptr, 0, nullptr, 1, &b);
    }
    if (!submit(done, false)) {
        lastFrameId_ = 0;
        return;
    }

    VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    present.waitSemaphoreCount = 1;
    present.pWaitSemaphores = &done;
    present.swapchainCount = 1;
    present.pSwapchains = &swapchain_;
    present.pImageIndices = &index;
    VkPresentTimeGOOGLE time{++nextPresentId_, 0};
    VkPresentTimesInfoGOOGLE times{VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE};
    times.swapchainCount = 1;
    times.pTimes = &time;
    if (displayTiming_) present.pNext = &times;
    const VkResult result = vkQueuePresentKHR(queue_, &present);
    // VK_SUBOPTIMAL_KHR meldet Android auch bei abweichender Drehung; neu angelegt wird nur bei neuer Größe.
    if (result == VK_ERROR_OUT_OF_DATE_KHR) {
        swapchainDirty_ = true;
    } else if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR) {
        LOGE("vkQueuePresentKHR fehlgeschlagen: %d", result);
        if (result == VK_ERROR_DEVICE_LOST) markLost("vkQueuePresentKHR", result);
        swapchainDirty_ = true;
    }
    const bool presented = result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR;
    contentValid_ = presented;
    lastFrameId_ = presented && displayTiming_ ? time.presentID : 0;
}

void VulkanDevice::collectTime(size_t index) {
    Slot& s = slots_[index];
    if (!s.timed) return;
    s.timed = false;
    uint64_t stamps[2] = {0, 0};
    if (vkGetQueryPoolResults(device_, timestamps_, static_cast<uint32_t>(2 * index), 2, sizeof(stamps), stamps,
                              sizeof(uint64_t), VK_QUERY_RESULT_64_BIT) != VK_SUCCESS) {
        return;
    }
    // Der Anfang wird schon gestempelt, während die vorige Übergabe noch läuft: erst ab deren Ende zählen.
    const uint64_t end = stamps[1] & timestampMask_;
    uint64_t begin = stamps[0] & timestampMask_;
    if (lastEnd_ > begin && lastEnd_ <= end) begin = lastEnd_;
    lastEnd_ = end;
    if (s.frame != 0 && end >= begin) frameNanos_ += static_cast<int64_t>(static_cast<double>(end - begin) * timestampPeriod_);
    if (!s.endsFrame) return;
    if (frameTimes_.size() >= 16) frameTimes_.pop_front();
    frameTimes_.emplace_back(s.frame, frameNanos_);
    frameNanos_ = 0;
}

bool VulkanDevice::takeFrameTime(uint64_t& frame, int64_t& nanos) {
    if (!lost_) {
        // In der Reihenfolge der Übergabe: current_ ist der älteste Platz.
        for (size_t i = 0; i < kSlots; ++i) {
            const size_t index = (current_ + i) % kSlots;
            const Slot& s = slots_[index];
            if (!s.submitted || !s.timed) continue;
            if (vkGetFenceStatus(device_, s.fence) != VK_SUCCESS) break;
            collectTime(index);
        }
    }
    if (frameTimes_.empty()) return false;
    std::tie(frame, nanos) = frameTimes_.front();
    frameTimes_.pop_front();
    return true;
}

int VulkanDevice::framesInFlight() {
    if (lost_) return 0;
    int count = 0;
    for (const Slot& s : slots_) {
        if (s.submitted && s.endsFrame && vkGetFenceStatus(device_, s.fence) == VK_NOT_READY) ++count;
    }
    return count;
}

rhi::PresentStatus VulkanDevice::queryPresentTime(uint64_t frameId, int64_t& presentNanos) {
    if (!displayTiming_ || frameId == 0 || swapchain_ == VK_NULL_HANDLE) return rhi::PresentStatus::Unavailable;
    uint32_t count = 0;
    if (getPastTiming_(device_, swapchain_, &count, nullptr) == VK_SUCCESS && count > 0) {
        std::vector<VkPastPresentationTimingGOOGLE> timings(count);
        getPastTiming_(device_, swapchain_, &count, timings.data());
        for (uint32_t i = 0; i < count; ++i) {
            presentTimes_[timings[i].presentID] = static_cast<int64_t>(timings[i].actualPresentTime);
            newestTimingId_ = std::max(newestTimingId_, timings[i].presentID);
        }
        while (presentTimes_.size() > 64) presentTimes_.erase(presentTimes_.begin());
    }
    const auto id = static_cast<uint32_t>(frameId);
    if (const auto it = presentTimes_.find(id); it != presentTimes_.end()) {
        presentNanos = it->second;
        presentTimes_.erase(it);
        return rhi::PresentStatus::Available;
    }
    // Spätere Frames sind schon gemeldet oder der Frame ist sehr alt: kommt nicht mehr.
    if (id <= newestTimingId_ || nextPresentId_ - id > 120) return rhi::PresentStatus::Unavailable;
    return rhi::PresentStatus::Pending;
}

// --- Zeichnen ---

void VulkanDevice::setRenderTarget(rhi::Texture* target) {
    endPass();
    scissor_.reset();
    setQuadTransform(nullptr, false);
    target_ = static_cast<VulkanTexture*>(target);
    targetSize_ = target_ != nullptr ? SurfaceSize{target_->desc().width, target_->desc().height} : frameSize_;
}

void VulkanDevice::setScissor(const rhi::Rect* rect) {
    if (rect == nullptr) {
        scissor_.reset();
    } else {
        // Nach außen auf ganze Pixel runden und auf das Ziel begrenzen; Ursprung oben links wie die Rechtecke.
        const int32_t left = std::max(0, static_cast<int32_t>(std::floor(rect->x)));
        const int32_t top = std::max(0, static_cast<int32_t>(std::floor(rect->y)));
        const int32_t right = std::min(targetSize_.width, static_cast<int32_t>(std::ceil(rect->x + rect->width)));
        const int32_t bottom = std::min(targetSize_.height, static_cast<int32_t>(std::ceil(rect->y + rect->height)));
        scissor_ = VkRect2D{{left, top},
                            {static_cast<uint32_t>(std::max(0, right - left)),
                             static_cast<uint32_t>(std::max(0, bottom - top))}};
    }
    if (inPass_) {
        const VkRect2D r = scissor_.value_or(
            VkRect2D{{0, 0}, {static_cast<uint32_t>(targetSize_.width), static_cast<uint32_t>(targetSize_.height)}});
        vkCmdSetScissor(slot().cmd, 0, 1, &r);
    }
}

bool VulkanDevice::ensurePass() {
    if (inPass_) return true;
    VkFramebuffer framebuffer = VK_NULL_HANDLE;
    VkRenderPass pass = VK_NULL_HANDLE;
    if (target_ != nullptr) {
        framebuffer = framebufferFor(*target_);
        pass = renderPass(target_->format(), VK_IMAGE_LAYOUT_GENERAL, target_->hasDepth());
    } else if (inFrame_) {
        framebuffer = surfaceTarget_.framebuffer;
        pass = surfaceTarget_.renderPass;
    }
    if (framebuffer == VK_NULL_HANDLE || pass == VK_NULL_HANDLE || targetSize_.isEmpty()) return false;
    ensureRecording();
    VkCommandBuffer cmd = slot().cmd;
    const VkExtent2D extent{static_cast<uint32_t>(targetSize_.width), static_cast<uint32_t>(targetSize_.height)};
    VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    begin.renderPass = pass;
    begin.framebuffer = framebuffer;
    begin.renderArea = {{0, 0}, extent};
    vkCmdBeginRenderPass(cmd, &begin, VK_SUBPASS_CONTENTS_INLINE);
    const VkViewport viewport{0.0f, 0.0f, static_cast<float>(extent.width), static_cast<float>(extent.height),
                              0.0f, 1.0f};
    vkCmdSetViewport(cmd, 0, 1, &viewport);
    const VkRect2D r = scissor_.value_or(VkRect2D{{0, 0}, extent});
    vkCmdSetScissor(cmd, 0, 1, &r);
    inPass_ = true;
    return true;
}

VkFormat VulkanDevice::targetFormat() const {
    return target_ != nullptr ? target_->format() : surfaceTarget_.format;
}

void VulkanDevice::bindDraw(Program program, Blend blend, const void* params, uint32_t paramsSize,
                            std::array<const VulkanTexture*, kTextureSlots> textures,
                            std::array<VkSampler, kTextureSlots> samplers) {
    VkCommandBuffer cmd = slot().cmd;
    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline(program, blend, targetFormat()));

    Slot& s = slot();
    VkDescriptorSet set = VK_NULL_HANDLE;
    while (set == VK_NULL_HANDLE) {
        if (s.descriptorPoolInUse == s.descriptorPools.size()) {
            const VkDescriptorPoolSize size{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, kTextureSlots * kSetsPerPool};
            VkDescriptorPoolCreateInfo info{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
            info.maxSets = kSetsPerPool;
            info.poolSizeCount = 1;
            info.pPoolSizes = &size;
            VkDescriptorPool pool = VK_NULL_HANDLE;
            if (vkCreateDescriptorPool(device_, &info, nullptr, &pool) != VK_SUCCESS) {
                LOGE("Deskriptor-Pool nicht möglich");
                return;
            }
            s.descriptorPools.push_back(pool);
        }
        VkDescriptorSetAllocateInfo alloc{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        alloc.descriptorPool = s.descriptorPools[s.descriptorPoolInUse];
        alloc.descriptorSetCount = 1;
        alloc.pSetLayouts = &setLayout_;
        if (vkAllocateDescriptorSets(device_, &alloc, &set) != VK_SUCCESS) {
            set = VK_NULL_HANDLE;
            ++s.descriptorPoolInUse;  // voll: nächster Pool
        }
    }
    // Nicht belegte Plätze bekommen die leere Textur: Shader greifen statisch auf alle zu.
    VkDescriptorImageInfo images[kTextureSlots]{};
    VkWriteDescriptorSet writes[kTextureSlots]{};
    for (uint32_t i = 0; i < kTextureSlots; ++i) {
        const VulkanTexture* t = textures[i] != nullptr ? textures[i] : dummy_.get();
        images[i] = {textures[i] != nullptr ? samplers[i] : sampler(false, false, false), t->view(),
                     VK_IMAGE_LAYOUT_GENERAL};
        writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        writes[i].dstSet = set;
        writes[i].dstBinding = i;
        writes[i].descriptorCount = 1;
        writes[i].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        writes[i].pImageInfo = &images[i];
    }
    vkUpdateDescriptorSets(device_, kTextureSlots, writes, 0, nullptr);
    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout_, 0, 1, &set, 0, nullptr);
    vkCmdPushConstants(cmd, pipelineLayout_, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, paramsSize,
                       params);
}

VkSampler VulkanDevice::samplerFor(const rhi::Texture& texture) {
    const rhi::TextureDesc& d = texture.desc();
    return sampler(d.filter == rhi::TextureFilter::Linear, d.repeat, d.mipmaps);
}

void VulkanDevice::clear(rhi::Color color) {
    if (!ensurePass()) return;
    const VkRect2D rect = scissor_.value_or(
        VkRect2D{{0, 0}, {static_cast<uint32_t>(targetSize_.width), static_cast<uint32_t>(targetSize_.height)}});
    if (rect.extent.width == 0 || rect.extent.height == 0) return;
    VkClearAttachment attachments[2]{};
    attachments[0].aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    attachments[0].colorAttachment = 0;
    attachments[0].clearValue.color = {{color.r, color.g, color.b, color.a}};
    attachments[1].aspectMask = VK_IMAGE_ASPECT_DEPTH_BIT;
    attachments[1].clearValue.depthStencil = {1.0f, 0};
    const bool depth = target_ != nullptr && target_->hasDepth();
    const VkClearRect clearRect{rect, 0, 1};
    vkCmdClearAttachments(slot().cmd, depth ? 2 : 1, attachments, 1, &clearRect);
}

void VulkanDevice::setQuadTransform(const rhi::Transform2D* transform, bool nearest) {
    quadTransform_ = transform != nullptr ? *transform : rhi::Transform2D{};
    quadNearest_ = transform != nullptr && nearest;
}

void VulkanDevice::drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source,
                                    float opacity) {
    const auto& t = static_cast<const VulkanTexture&>(texture);
    if (!ensurePass()) return;
    const float tw = static_cast<float>(t.desc().width);
    const float th = static_cast<float>(t.desc().height);
    QuadParams p{};
    p.rect[0] = destination.x;
    p.rect[1] = destination.y;
    p.rect[2] = destination.width;
    p.rect[3] = destination.height;
    p.source[0] = source.x / tw;
    p.source[1] = source.y / th;
    p.source[2] = source.width / tw;
    p.source[3] = source.height / th;
    if (t.desc().repeat) {
        p.clamp[0] = p.clamp[1] = -1e6f;  // Wiederholung übernimmt der Sampler
        p.clamp[2] = p.clamp[3] = 1e6f;
    } else {
        const float halfU = 0.5f / tw;
        const float halfV = 0.5f / th;
        p.clamp[0] = source.x / tw + halfU;
        p.clamp[1] = source.y / th + halfV;
        p.clamp[2] = (source.x + source.width) / tw - halfU;
        p.clamp[3] = (source.y + source.height) / th - halfV;
    }
    const rhi::Transform2D& m = quadTransform_;
    setTransform(p.mapX, m.a, m.c, m.tx);
    setTransform(p.mapY, m.b, m.d, m.ty);
    p.opacity = opacity;
    p.ySign = 1.0f;  // Vulkan zählt Zeilen in allen Zielen von oben
    p.viewport[0] = static_cast<float>(targetSize_.width);
    p.viewport[1] = static_cast<float>(targetSize_.height);
    p.proof = static_cast<float>(colorProof_);
    p.value = valueView_;
    const bool nearest = quadNearest_ && t.desc().filter != rhi::TextureFilter::Nearest;
    const VkSampler s = nearest ? sampler(false, t.desc().repeat, false) : samplerFor(t);
    bindDraw(Program::Quad, Blend::Over, &p, sizeof(p), {&t, nullptr, nullptr}, {s, VK_NULL_HANDLE, VK_NULL_HANDLE});
    const VkDeviceSize offset = 0;
    vkCmdBindVertexBuffers(slot().cmd, 0, 1, &corners_, &offset);
    vkCmdDraw(slot().cmd, 4, 1, 0, 0);
}

void VulkanDevice::drawDabs(const rhi::DabInstance* dabs, size_t count, const rhi::DabStyle& style) {
    if (count == 0) return;
    const VkDeviceSize bytes = count * sizeof(rhi::DabInstance);
    const Allocation instances = upload(bytes);
    if (instances.data == nullptr) return;
    std::memcpy(instances.data, dabs, static_cast<size_t>(bytes));
    if (!ensurePass()) return;

    DabParams p{};
    p.color[0] = style.color.r;
    p.color[1] = style.color.g;
    p.color[2] = style.color.b;
    p.color[3] = style.color.a;
    p.hardness = style.hardness;
    p.margin = style.shape != nullptr ? 0.0f : 1.0f;
    const rhi::Transform2D& m = style.toCanvas;
    setTransform(p.toCanvasX, m.a, m.c, m.tx);
    setTransform(p.toCanvasY, m.b, m.d, m.ty);
    p.shapeMode = style.shape == nullptr ? 0 : (style.invertShape ? 2 : 1);
    p.harden = style.harden ? 1 : 0;
    p.grade = std::clamp(style.grade, 0.0f, 1.0f);
    p.hasGrain = style.grain != nullptr ? 1 : 0;
    p.hasPaper = style.paper != nullptr ? 1 : 0;
    if (style.grain != nullptr) {
        p.grainSize[0] = static_cast<float>(style.grain->desc().width) * style.grainScale;
        p.grainSize[1] = static_cast<float>(style.grain->desc().height) * style.grainScale;
    }
    const bool smudge = style.accumulate == rhi::DabAccumulate::Smudge && style.smudge != nullptr;
    p.smudgeSize[0] = 1.0f;
    p.smudgeSize[1] = 1.0f;
    if (smudge) {
        const rhi::Transform2D& s = style.toSmudge;
        setTransform(p.toSmudgeX, s.a, s.c, s.tx);
        setTransform(p.toSmudgeY, s.b, s.d, s.ty);
        p.smudgeSize[0] = static_cast<float>(style.smudge->desc().width);
        p.smudgeSize[1] = static_cast<float>(style.smudge->desc().height);
    }
    p.viewport[0] = static_cast<float>(targetSize_.width);
    p.viewport[1] = static_cast<float>(targetSize_.height);
    p.ySign = 1.0f;

    const auto* shape = static_cast<const VulkanTexture*>(style.shape);
    const auto* grain = static_cast<const VulkanTexture*>(style.grain);
    const auto* paper = static_cast<const VulkanTexture*>(style.paper);
    const auto* smudgeTexture = smudge ? static_cast<const VulkanTexture*>(style.smudge) : nullptr;
    const std::array<const VulkanTexture*, kTextureSlots> textures = {shape, grain, smudgeTexture, paper};
    const std::array<VkSampler, kTextureSlots> samplers = {shape != nullptr ? samplerFor(*shape) : VK_NULL_HANDLE,
                                               grain != nullptr ? samplerFor(*grain) : VK_NULL_HANDLE,
                                               smudgeTexture != nullptr ? samplerFor(*smudgeTexture) : VK_NULL_HANDLE,
                                               paper != nullptr ? samplerFor(*paper) : VK_NULL_HANDLE};
    Blend blend = Blend::Over;
    if (style.accumulate == rhi::DabAccumulate::Max) blend = Blend::Max;
    if (style.accumulate == rhi::DabAccumulate::Add) blend = Blend::Add;
    // Radieren und erster Wisch-Durchgang: Ziel · (1 − Deckung).
    if (style.accumulate == rhi::DabAccumulate::Erase || smudge) blend = Blend::Erase;

    const auto draw = [&](Blend b, int32_t pass) {
        p.pass = pass;
        bindDraw(Program::Dab, b, &p, sizeof(p), textures, samplers);
        const VkBuffer buffers[2] = {corners_, instances.buffer};
        const VkDeviceSize offsets[2] = {0, instances.offset};
        vkCmdBindVertexBuffers(slot().cmd, 0, 2, buffers, offsets);
        vkCmdDraw(slot().cmd, 4, static_cast<uint32_t>(count), 0, 0);
    };
    draw(blend, smudge ? 1 : 0);
    if (smudge) draw(Blend::Add, 2);  // zweiter Durchgang: Quelle · Deckung dazu
}

void VulkanDevice::drawComposite(rhi::Rect destination, rhi::CompositeInput source, rhi::CompositeInput backdrop,
                                 rhi::CompositeInput overlay, BlendMode mode, float opacity,
                                 const rhi::CompositeOptions& options) {
    if (!ensurePass()) return;
    CompositeParams p{};
    p.rect[0] = destination.x;
    p.rect[1] = destination.y;
    p.rect[2] = destination.width;
    p.rect[3] = destination.height;
    if (options.filter != nullptr) {
        source = {options.filter, {}};
        p.flags = 2048 | (options.filterKind & 15) << 12;
    }
    const rhi::CompositeInput inputs[kTextureSlots] = {source, backdrop, overlay, options.mask, options.clip,
                                                       options.selection};
    std::array<const VulkanTexture*, kTextureSlots> textures{};
    std::array<VkSampler, kTextureSlots> samplers{};
    for (size_t i = 0; i < kTextureSlots; ++i) {
        const auto* t = static_cast<const VulkanTexture*>(inputs[i].texture);
        textures[i] = t;
        if (t == nullptr) continue;
        p.flags |= i < 5 ? 1 << i : 256;
        samplers[i] = samplerFor(*t);
        p.at[i][0] = inputs[i].rect.x;
        p.at[i][1] = inputs[i].rect.y;
    }
    if (overlay.erase) p.flags |= 32;
    if (options.overlayKeepsAlpha) p.flags |= 64;
    if (options.clipReplacesAlpha) p.flags |= 128;
    if (options.selectionBlend) p.flags |= 512;
    if (options.tinted) p.flags |= 1024;
    p.tint[0] = options.tint[0];
    p.tint[1] = options.tint[1];
    p.tint[2] = options.tint[2];
    p.tint[3] = 1.0f;
    p.viewport[0] = static_cast<float>(targetSize_.width);
    p.viewport[1] = static_cast<float>(targetSize_.height);
    p.ySign = 1.0f;
    p.mode = static_cast<int32_t>(mode);
    p.opacity = opacity;
    p.overlayOpacity = overlay.opacity;
    // Das Ergebnis enthält den Hintergrund schon: ersetzen statt mischen.
    bindDraw(Program::Composite, Blend::Replace, &p, sizeof(p), textures, samplers);
    const VkDeviceSize offset = 0;
    vkCmdBindVertexBuffers(slot().cmd, 0, 1, &corners_, &offset);
    vkCmdDraw(slot().cmd, 4, 1, 0, 0);
}

}  // namespace atelier::vulkan
