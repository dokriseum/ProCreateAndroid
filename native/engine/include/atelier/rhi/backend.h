#pragma once

// Auswahl des Grafik-Backends beim Start (Architektur §4.1): Vulkan, wenn der Treiber die Prüfung besteht und
// nicht auf der Blockliste steht, sonst GLES. Plattformunabhängig, damit die Regeln auf dem Host testbar sind.

#include <cstdint>
#include <optional>
#include <span>
#include <string>
#include <string_view>

namespace atelier::rhi {

enum class Backend : int32_t {
    None = 0,  ///< kein Gerät (z. B. Test-Attrappe)
    Gles = 1,
    Vulkan = 2,
};

const char* backendName(Backend backend);

/// Wunsch von außen (Systemeigenschaft debug.atelier.renderer); Auto entscheidet selbst.
enum class BackendPreference {
    Auto,
    Gles,
    Vulkan,
};

/// "gles"/"opengl", "vulkan"/"vk", sonst Auto (Groß-/Kleinschreibung egal).
BackendPreference parseBackendPreference(std::string_view text);

/// Was die Vulkan-Prüfung über das Gerät herausgefunden hat.
struct VulkanDriverInfo {
    uint32_t apiVersion = 0;     ///< VK_MAKE_API_VERSION-Kodierung
    uint32_t vendorId = 0;
    uint32_t deviceId = 0;
    uint32_t driverVersion = 0;  ///< herstellerspezifische Kodierung
    std::string deviceName;
    bool featuresOk = false;     ///< Grafik-Queue, Formate und Mischfunktionen wie gebraucht vorhanden
};

/// Eintrag der Blockliste: Treiber mit bekannten Fehlern, die Vulkan nicht nutzen sollen.
struct DriverBlock {
    uint32_t vendorId = 0;            ///< 0 = jeder Hersteller
    std::string_view nameContains;    ///< Teil des Gerätenamens; leer = jedes Gerät des Herstellers
    uint32_t maxDriverVersion = 0;    ///< betroffen bis einschließlich; 0 = alle Versionen
    std::string_view reason;
};

/// Mindestversion für das Vulkan-Backend.
inline constexpr uint32_t kMinVulkanApi = (1u << 22) | (1u << 12);  // 1.1.0

/// Blockliste des Builds. Neue Einträge kommen aus Gerätetests; jeder nennt den Grund.
std::span<const DriverBlock> defaultBlocklist();

/// Erster passender Eintrag oder nullptr.
const DriverBlock* findBlock(const VulkanDriverInfo& driver, std::span<const DriverBlock> blocklist);

/// Erfüllt der Treiber die Prüfung (Version und Funktionen), unabhängig von der Blockliste?
bool vulkanSupported(const VulkanDriverInfo& driver);

/// Entscheidung: GLES-Wunsch gilt immer; ein Vulkan-Wunsch übergeht die Blockliste, nicht aber fehlende
/// Unterstützung; Auto nimmt Vulkan nur ohne Blocklisten-Treffer. Ohne Vulkan-Treiber (nullopt) bleibt GLES.
Backend chooseBackend(BackendPreference preference, const std::optional<VulkanDriverInfo>& driver,
                      std::span<const DriverBlock> blocklist);

}  // namespace atelier::rhi
