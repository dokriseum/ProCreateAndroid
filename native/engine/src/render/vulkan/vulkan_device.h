#pragma once

#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <android/native_window.h>
#include <vulkan/vulkan.h>

#include <array>
#include <cstdint>
#include <deque>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <tuple>
#include <utility>
#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier::vulkan {

class VulkanTexture;

/// RHI-Gerät auf Basis von Vulkan 1.1 (Standard-Backend, Architektur §4.1). Lebt vollständig auf dem Render-Thread.
///
/// Aufbau: Befehle werden in einen Command Buffer aufgezeichnet und beim Frame-Ende bzw. vor dem Zurücklesen
/// übergeben (bis zu kSlots Übergaben gleichzeitig unterwegs). Texturen liegen dauerhaft im Layout GENERAL;
/// zwischen Render-Passes und Kopien steht jeweils eine globale Speicherbarriere. Das ist einfacher als
/// Layout-Verfolgung je Textur und entspricht der Reihenfolge-Garantie von GLES, auf die der Renderer baut.
class VulkanDevice final : public rhi::Device {
public:
    /// nullptr, wenn Vulkan, Swapchain oder Pipelines nicht eingerichtet werden konnten (Grund im Log).
    static std::unique_ptr<VulkanDevice> create(ANativeWindow* window);

    /// Gerät ohne Fenster zum Zeichnen in Texturen (GPU-Tests, Pinselvorschau). Wie bei GLES (Pbuffer 1×1)
    /// zeichnen Frames in eine interne 1×1-Oberfläche.
    static std::unique_ptr<VulkanDevice> createOffscreen();

    /// Treiberdaten für die Backend-Auswahl, ohne ein Gerät anzulegen; nullopt ohne Vulkan-Treiber.
    static std::optional<rhi::VulkanDriverInfo> probe();
    /// Ausgefallene Geräte in diesem Prozess (device_factory weicht nach wiederholtem Ausfall auf GLES aus).
    static int losses();
    bool lost() const override { return lost_; }

    ~VulkanDevice() override;
    VulkanDevice(const VulkanDevice&) = delete;
    VulkanDevice& operator=(const VulkanDevice&) = delete;

    rhi::Backend backend() const override { return rhi::Backend::Vulkan; }
    std::string gpuName() const override;
    std::unique_ptr<rhi::Texture> createTexture(const rhi::TextureDesc& desc, const void* pixels) override;
    SurfaceSize beginFrame(SurfaceSize requested) override;
    /// Geteiltes Bild: Inhalt bleibt erhalten, sobald es einmal vollständig präsentiert wurde.
    bool frameContentsPreserved() const override { return sharedPresent_ && contentValid_; }
    void setScissor(const rhi::Rect* rect) override;
    void setRenderTarget(rhi::Texture* target) override;
    void clear(rhi::Color color) override;
    void setQuadTransform(const rhi::Transform2D* transform, bool nearest) override;
    using rhi::Device::drawTexturedQuad;
    void drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source, float opacity) override;
    using rhi::Device::drawDabs;
    void drawDabs(const rhi::DabInstance* dabs, size_t count, const rhi::DabStyle& style) override;
    using rhi::Device::drawComposite;
    void drawComposite(rhi::Rect destination, rhi::CompositeInput source, rhi::CompositeInput backdrop,
                       rhi::CompositeInput overlay, BlendMode mode, float opacity,
                       const rhi::CompositeOptions& options) override;
    std::unique_ptr<rhi::Mesh> createMesh(const rhi::MeshVertex* vertices, size_t vertexCount, const uint32_t* indices,
                                           size_t indexCount) override;
    void drawMesh(const rhi::Mesh& mesh, const rhi::MeshDraw& draw) override;
    void endFrame() override;
    uint64_t lastFrameId() const override { return lastFrameId_; }
    rhi::PresentStatus queryPresentTime(uint64_t frameId, int64_t& presentNanos) override;
    bool takeFrameTime(uint64_t& frame, int64_t& nanos) override;
    int framesInFlight() override;
    bool readRegion(const rhi::Texture& texture, rhi::Rect region, void* out) override;
    void writeRegion(rhi::Texture& texture, rhi::Rect region, const void* pixels) override;
    bool readRegionNative(const rhi::Texture& texture, rhi::Rect region, void* out) override;
    void writeRegionNative(rhi::Texture& texture, rhi::Rect region, const void* pixels) override;
    void setColorProof(int32_t model) override { colorProof_ = model; }
    void setValueView(float contrast) override { valueView_ = contrast; }
    bool readTexture(const rhi::Texture& texture, void* out) override;

    /// Von VulkanTexture: Objekte erst freigeben, wenn die GPU sie nicht mehr benutzt.
    void retire(VkImage image, VkDeviceMemory memory, VkImageView view, VkFramebuffer framebuffer);
    /// Von VulkanMesh: Puffer erst freigeben, wenn die GPU ihn nicht mehr benutzt.
    void retireBuffer(VkBuffer buffer, VkDeviceMemory memory);

private:
    static constexpr size_t kSlots = 3;

    enum class Program { Quad, Dab, Composite, Mesh };
    /// Texturplätze im Deskriptorsatz (composite.glsl braucht sechs).
    static constexpr uint32_t kTextureSlots = 6;
    /// Mischfunktion der Pipeline (premultiplied).
    enum class Blend { Over, Max, Add, Erase, Replace };

    /// Host-sichtbarer Puffer, aus dem linear zugeteilt wird (Uploads, Dab-Instanzen).
    struct Chunk {
        VkBuffer buffer = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        uint8_t* mapped = nullptr;
        VkDeviceSize size = 0;
        VkDeviceSize used = 0;
    };
    struct Allocation {
        VkBuffer buffer = VK_NULL_HANDLE;
        VkDeviceSize offset = 0;
        uint8_t* data = nullptr;
    };
    struct Garbage {
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        VkFramebuffer framebuffer = VK_NULL_HANDLE;
        VkBuffer buffer = VK_NULL_HANDLE;
    };
    /// Eine Übergabe: Command Buffer mit allem, was bis zu ihrem Abschluss leben muss.
    struct Slot {
        VkCommandPool pool = VK_NULL_HANDLE;
        VkCommandBuffer cmd = VK_NULL_HANDLE;
        VkFence fence = VK_NULL_HANDLE;
        bool submitted = false;
        uint64_t frame = 0;      ///< Frame, zu dem diese Übergabe gehört; 0 = Arbeit zwischen Frames (Speichern)
        bool endsFrame = false;  ///< letzte Übergabe ihres Frames
        bool timed = false;      ///< Zeitstempel noch nicht abgeholt
        std::vector<VkDescriptorPool> descriptorPools;
        size_t descriptorPoolInUse = 0;
        std::vector<Chunk> chunks;
        VkDeviceSize uploadBytes = 0;
        std::vector<Garbage> garbage;
        std::vector<VkSemaphore> semaphores;  ///< nach Abschluss wieder frei
    };
    /// Oberflächenziel: Swapchain-Bild bzw. die 1×1-Oberfläche ohne Fenster.
    struct Target {
        VkFramebuffer framebuffer = VK_NULL_HANDLE;
        VkRenderPass renderPass = VK_NULL_HANDLE;
        VkFormat format = VK_FORMAT_UNDEFINED;
        VkImage image = VK_NULL_HANDLE;
        SurfaceSize size;
    };

    VulkanDevice() = default;
    bool initInstance(bool window);
    bool pickPhysicalDevice();
    bool initDevice();
    bool initResources();
    bool initSurface(ANativeWindow* window);
    bool createSwapchain(VkExtent2D extent);
    void releaseSwapchainImages();

    uint32_t memoryType(uint32_t typeBits, VkMemoryPropertyFlags wanted, VkMemoryPropertyFlags fallback) const;
    bool createBuffer(VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags wanted,
                      VkMemoryPropertyFlags fallback, VkBuffer& buffer, VkDeviceMemory& memory, void** mapped);
    VkRenderPass renderPass(VkFormat format, VkImageLayout layout, bool depth = false);
    VkPipeline pipeline(Program program, Blend blend, VkFormat format);
    /// Alle Pipelines für ein Zielformat anlegen.
    void prewarm(VkFormat format);
    VkSampler sampler(bool linear, bool repeat, bool mipmaps);
    VkFramebuffer framebufferFor(VulkanTexture& texture);
    /// Tiefenpuffer einer Zieltextur anlegen (TextureDesc::depth).
    bool createDepth(VulkanTexture& texture);
    VkSampler samplerFor(const rhi::Texture& texture);
    VkFormat targetFormat() const;

    Slot& slot() { return slots_[current_]; }
    void ensureRecording();
    void barrier();
    void endPass();
    bool ensurePass();
    void bindDraw(Program program, Blend blend, const void* params, uint32_t paramsSize,
                  std::array<const VulkanTexture*, kTextureSlots> textures, std::array<VkSampler, kTextureSlots> samplers);
    /// Platz im Upload-Puffer der laufenden Übergabe (Quelle für Kopien und Vertex-Puffer).
    Allocation upload(VkDeviceSize size);
    /// Übergibt den laufenden Command Buffer. waitForCompletion: danach auf die GPU warten (Zurücklesen).
    bool submit(VkSemaphore signal, bool waitForCompletion);
    VkSemaphore takeSemaphore();
    /// Ausschnitt im Speicherformat der Textur (RGBA8 oder RGBA16F) nach out.
    bool readImage(const VulkanTexture& texture, int32_t x, int32_t y, int32_t width, int32_t height, void* out);
    /// Ausschnitt prüfen; false (mit Meldung) außerhalb der Textur oder ohne Render-Target.
    bool validRegion(const VulkanTexture& texture, rhi::Rect region, bool read) const;
    /// Pixel im Speicherformat ersetzend schreiben.
    void writeImage(VulkanTexture& texture, rhi::Rect region, const void* pixels);

    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice physical_ = VK_NULL_HANDLE;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queueFamily_ = 0;
    VkPhysicalDeviceMemoryProperties memory_{};
    bool surfaceCaps2_ = false;     ///< VK_KHR_get_surface_capabilities2 (Prüfung des geteilten Bildes)
    bool sharedImageExt_ = false;   ///< VK_KHR_shared_presentable_image
    bool displayTiming_ = false;    ///< VK_GOOGLE_display_timing
    bool halfFloatTargets_ = false;
    bool destroying_ = false;       ///< im Destruktor: retire gibt sofort frei

    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout_ = VK_NULL_HANDLE;
    // Kompilierte Pipelines zwischen Starts (atelier/pipeline_store.h).
    void openPipelineCache();
    void savePipelineCache();
    void pipelinesProven();
    VkPipelineCache pipelineCache_ = VK_NULL_HANDLE;
    std::string pipelineKey_;
    bool pipelinesUnproven_ = false;  ///< geladene Daten, mit denen noch kein Frame gelang
    bool pipelinesChanged_ = false;   ///< seit dem letzten Ablegen kamen Pipelines dazu
    std::array<VkShaderModule, 8> modules_{};
    std::map<std::tuple<VkFormat, VkImageLayout, bool>, VkRenderPass> renderPasses_;
    VkFormat depthFormat_ = VK_FORMAT_D16_UNORM;  ///< Tiefenpuffer der 3D-Ansicht
    std::map<std::tuple<Program, Blend, VkFormat>, VkPipeline> pipelines_;
    std::map<int, VkSampler> samplers_;
    VkBuffer corners_ = VK_NULL_HANDLE;
    VkDeviceMemory cornersMemory_ = VK_NULL_HANDLE;
    std::unique_ptr<VulkanTexture> dummy_;  ///< 1×1 transparent für nicht belegte Texturplätze

    std::array<Slot, kSlots> slots_{};
    // GPU-Zeit je Frame: Zeitstempel am Anfang und Ende jeder Übergabe.
    void collectTime(size_t index);
    VkQueryPool timestamps_ = VK_NULL_HANDLE;
    double timestampPeriod_ = 0.0;
    uint64_t timestampMask_ = 0;
    uint64_t lastEnd_ = 0;       ///< Ende der vorigen Übergabe (Zeitstempel)
    uint64_t frameNumber_ = 0;   ///< beendete Frames
    bool endingFrame_ = false;   ///< die laufende Übergabe kommt aus endFrame
    int64_t frameNanos_ = 0;     ///< bisher summierte Übergaben des Frames, der gerade gemessen wird
    std::deque<std::pair<uint64_t, int64_t>> frameTimes_;
    size_t current_ = 0;
    bool recording_ = false;
    std::vector<VkSemaphore> freeSemaphores_;
    VkBuffer readback_ = VK_NULL_HANDLE;
    VkDeviceMemory readbackMemory_ = VK_NULL_HANDLE;
    void* readbackMapped_ = nullptr;
    VkDeviceSize readbackSize_ = 0;
    bool readbackCoherent_ = true;

    // Oberfläche
    VkSurfaceKHR surface_ = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    VkFormat swapFormat_ = VK_FORMAT_UNDEFINED;
    VkExtent2D swapExtent_{};
    std::vector<VkImage> swapImages_;
    std::vector<VkImageView> swapViews_;
    std::vector<VkFramebuffer> swapFramebuffers_;
    std::vector<VkSemaphore> presentSemaphores_;  ///< je Bild; wieder frei, sobald das Bild erneut erworben ist
    bool sharedPresent_ = false;    ///< VK_KHR_shared_presentable_image aktiv: Bildinhalt bleibt erhalten
    bool sharedAcquired_ = false;
    bool contentValid_ = false;     ///< seit dem Anlegen mindestens einmal präsentiert
    bool swapchainDirty_ = false;
    /// Merkt den Ausfall; true, wenn result kein Erfolg war.
    bool markLost(const char* where, VkResult result);
    bool lost_ = false;
    std::optional<uint32_t> imageIndex_;
    VkSemaphore pendingWait_ = VK_NULL_HANDLE;  ///< Erwerb des Bildes; die nächste Übergabe wartet darauf
    std::unique_ptr<VulkanTexture> offscreenSurface_;
    PFN_vkGetPastPresentationTimingGOOGLE getPastTiming_ = nullptr;
    uint32_t nextPresentId_ = 0;
    uint64_t lastFrameId_ = 0;
    uint32_t newestTimingId_ = 0;
    std::map<uint32_t, int64_t> presentTimes_;

    // Zeichenzustand
    bool inFrame_ = false;
    SurfaceSize frameSize_;
    Target surfaceTarget_;
    VulkanTexture* target_ = nullptr;  ///< nullptr = Oberfläche
    SurfaceSize targetSize_;
    bool inPass_ = false;
    std::optional<VkRect2D> scissor_;
    rhi::Transform2D quadTransform_;
    bool quadNearest_ = false;
    int32_t colorProof_ = 0;
    float valueView_ = 0.0f;
};

}  // namespace atelier::vulkan
