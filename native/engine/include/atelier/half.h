#pragma once

// 16-Bit-Gleitkomma (IEEE 754 binary16) für 16-Bit-Leinwände (Spec 01 §2, Architektur §4): Ebenen liegen dort als
// RGBA16F auf der GPU. Umrechnung zwischen float, Halbfloat und den 8-Bit-Werten der übrigen Pfade.

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace atelier {

/// float → Halbfloat, auf die nächste darstellbare Zahl gerundet (gerade bei Gleichstand); NaN bleibt NaN.
inline uint16_t floatToHalf(float value) {
    uint32_t bits = 0;
    std::memcpy(&bits, &value, 4);
    const uint32_t sign = (bits >> 16) & 0x8000u;
    const uint32_t exponent = (bits >> 23) & 0xFFu;
    uint32_t mantissa = bits & 0x7FFFFFu;
    if (exponent == 0xFFu) return static_cast<uint16_t>(sign | 0x7C00u | (mantissa != 0 ? 0x200u : 0u));
    const int32_t e = static_cast<int32_t>(exponent) - 127 + 15;
    if (e >= 31) return static_cast<uint16_t>(sign | 0x7C00u);  // zu groß: unendlich
    if (e <= 0) {
        if (e < -10) return static_cast<uint16_t>(sign);  // zu klein: null
        mantissa |= 0x800000u;
        const uint32_t shift = static_cast<uint32_t>(14 - e);
        uint32_t half = mantissa >> shift;
        const uint32_t rest = mantissa & ((1u << shift) - 1u);
        const uint32_t middle = 1u << (shift - 1u);
        if (rest > middle || (rest == middle && (half & 1u) != 0)) ++half;
        return static_cast<uint16_t>(sign | half);
    }
    uint32_t half = (static_cast<uint32_t>(e) << 10) | (mantissa >> 13);
    const uint32_t rest = mantissa & 0x1FFFu;
    if (rest > 0x1000u || (rest == 0x1000u && (half & 1u) != 0)) ++half;  // Überlauf in den Exponenten ist richtig
    return static_cast<uint16_t>(sign | half);
}

/// Halbfloat → float (exakt).
inline float halfToFloat(uint16_t half) {
    const uint32_t sign = static_cast<uint32_t>(half & 0x8000u) << 16;
    const uint32_t exponent = (half >> 10) & 0x1Fu;
    uint32_t mantissa = half & 0x3FFu;
    uint32_t bits = 0;
    if (exponent == 0) {
        if (mantissa == 0) {
            bits = sign;
        } else {
            int32_t e = -1;
            do {
                ++e;
                mantissa <<= 1;
            } while ((mantissa & 0x400u) == 0);
            bits = sign | (static_cast<uint32_t>(127 - 15 - e) << 23) | ((mantissa & 0x3FFu) << 13);
        }
    } else if (exponent == 0x1Fu) {
        bits = sign | 0x7F800000u | (mantissa << 13);
    } else {
        bits = sign | ((exponent + 127 - 15) << 23) | (mantissa << 13);
    }
    float value = 0.0f;
    std::memcpy(&value, &bits, 4);
    return value;
}

/// 8-Bit-Kanal (0…255) → Halbfloat (0…1).
inline uint16_t unormToHalf(uint8_t value) { return floatToHalf(static_cast<float>(value) / 255.0f); }

/// Halbfloat → 8-Bit-Kanal, auf 0…1 begrenzt und gerundet.
inline uint8_t halfToUnorm(uint16_t half) {
    const float v = halfToFloat(half);
    if (!(v > 0.0f)) return 0;  // auch NaN
    return static_cast<uint8_t>(std::lround(std::min(v, 1.0f) * 255.0f));
}

/// count Kanäle RGBA8 → Halbfloat (out: 2 Byte je Kanal, Maschinenreihenfolge).
inline void unormToHalf(const uint8_t* in, uint16_t* out, size_t count) {
    for (size_t i = 0; i < count; ++i) out[i] = unormToHalf(in[i]);
}

/// count Kanäle Halbfloat → RGBA8.
inline void halfToUnorm(const uint16_t* in, uint8_t* out, size_t count) {
    for (size_t i = 0; i < count; ++i) out[i] = halfToUnorm(in[i]);
}

}  // namespace atelier
