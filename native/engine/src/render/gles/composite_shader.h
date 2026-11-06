#pragma once

// Shader für Device::drawComposite: dieselben Formeln wie die CPU-Referenz in src/core/blend.cpp.
// Änderungen nur paarweise; der Golden-Test (tests/gpu_blend_test.cpp) vergleicht beide pixelweise.

namespace atelier::gles {

// Ziel in Pixeln (uRect), drei Texturausschnitte als UV (Ursprung, Größe).
inline constexpr const char* kCompositeVertexShader = R"(#version 300 es
layout(location = 0) in vec2 aCorner;
uniform vec4 uRect;
uniform vec2 uViewport;
uniform float uYSign;
uniform vec4 uSourceUv;
uniform vec4 uBackdropUv;
uniform vec4 uOverlayUv;
out vec2 vSource;
out vec2 vBackdrop;
out vec2 vOverlay;
void main() {
    vec2 p = uRect.xy + aCorner * uRect.zw;
    gl_Position = vec4(p.x / uViewport.x * 2.0 - 1.0, (p.y / uViewport.y * 2.0 - 1.0) * uYSign, 0.0, 1.0);
    vSource = uSourceUv.xy + aCorner * uSourceUv.zw;
    vBackdrop = uBackdropUv.xy + aCorner * uBackdropUv.zw;
    vOverlay = uOverlayUv.xy + aCorner * uOverlayUv.zw;
}
)";

inline constexpr const char* kCompositeFragmentShader = R"(#version 300 es
precision highp float;
precision highp int;
in vec2 vSource;
in vec2 vBackdrop;
in vec2 vOverlay;
uniform sampler2D uSource;
uniform sampler2D uBackdrop;
uniform sampler2D uOverlay;
uniform int uHasSource;
uniform int uHasBackdrop;
uniform int uHasOverlay;
uniform int uMode;
uniform float uOpacity;
uniform float uOverlayOpacity;
uniform int uOverlayErase;
out vec4 outColor;

float colorBurn(float cb, float cs) {
    if (cb >= 1.0) return 1.0;
    if (cs <= 0.0) return 0.0;
    return 1.0 - min(1.0, (1.0 - cb) / cs);
}
float colorDodge(float cb, float cs) {
    if (cb <= 0.0) return 0.0;
    if (cs >= 1.0) return 1.0;
    return min(1.0, cb / (1.0 - cs));
}
float screenC(float cb, float cs) { return cb + cs - cb * cs; }
float hardLight(float cb, float cs) { return cs <= 0.5 ? cb * 2.0 * cs : screenC(cb, 2.0 * cs - 1.0); }
float softLight(float cb, float cs) {
    if (cs <= 0.5) return cb - (1.0 - 2.0 * cs) * cb * (1.0 - cb);
    float d = cb <= 0.25 ? ((16.0 * cb - 12.0) * cb + 4.0) * cb : sqrt(cb);
    return cb + (2.0 * cs - 1.0) * (d - cb);
}
float vividLight(float cb, float cs) { return cs <= 0.5 ? colorBurn(cb, 2.0 * cs) : colorDodge(cb, 2.0 * (cs - 0.5)); }
float pinLight(float cb, float cs) { return cs <= 0.5 ? min(cb, 2.0 * cs) : max(cb, 2.0 * cs - 1.0); }
float divideC(float cb, float cs) {
    if (cs <= 0.0) return cb <= 0.0 ? 0.0 : 1.0;
    return min(1.0, cb / cs);
}

float separable(int mode, float cb, float cs) {
    switch (mode) {
        case 1: return cb * cs;
        case 2: case 3: return min(cb, cs);
        case 4: return colorBurn(cb, cs);
        case 5: return max(0.0, cb + cs - 1.0);
        case 7: return max(cb, cs);
        case 8: return screenC(cb, cs);
        case 9: return colorDodge(cb, cs);
        case 10: return min(1.0, cb + cs);
        case 12: return hardLight(cs, cb);
        case 13: return softLight(cb, cs);
        case 14: return hardLight(cb, cs);
        case 15: return vividLight(cb, cs);
        case 16: return clamp(cb + 2.0 * cs - 1.0, 0.0, 1.0);
        case 17: return pinLight(cb, cs);
        case 18: return cb + cs >= 1.0 ? 1.0 : 0.0;
        case 19: return abs(cb - cs);
        case 20: return cb + cs - 2.0 * cb * cs;
        case 21: return max(0.0, cb - cs);
        case 22: return divideC(cb, cs);
        default: return cs;
    }
}

float lum(vec3 c) { return 0.3 * c.r + 0.59 * c.g + 0.11 * c.b; }
vec3 clipColor(vec3 c) {
    float l = lum(c);
    float n = min(min(c.r, c.g), c.b);
    float x = max(max(c.r, c.g), c.b);
    for (int i = 0; i < 3; ++i) {
        float v = c[i];
        if (n < 0.0) v = l - n > 1e-6 ? l + (v - l) * l / (l - n) : l;
        if (x > 1.0) v = x - l > 1e-6 ? l + (v - l) * (1.0 - l) / (x - l) : l;
        c[i] = v;
    }
    return c;
}
vec3 setLum(vec3 c, float l) { float d = l - lum(c); return clipColor(c + vec3(d)); }
float sat(vec3 c) { return max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b); }
vec3 setSat(vec3 c, float s) {
    float mx = max(max(c.r, c.g), c.b);
    float mn = min(min(c.r, c.g), c.b);
    return mx > mn ? (c - vec3(mn)) * s / (mx - mn) : vec3(0.0);
}

vec3 blendColors(int mode, vec3 cb, vec3 cs) {
    if (mode == 6) return lum(cs) < lum(cb) ? cs : cb;
    if (mode == 11) return lum(cs) > lum(cb) ? cs : cb;
    if (mode == 23) return setLum(setSat(cs, sat(cb)), lum(cb));
    if (mode == 24) return setLum(setSat(cb, sat(cs)), lum(cb));
    if (mode == 25) return setLum(cs, lum(cb));
    if (mode == 26) return setLum(cb, lum(cs));
    return vec3(separable(mode, cb.r, cs.r), separable(mode, cb.g, cs.g), separable(mode, cb.b, cs.b));
}

void main() {
    vec4 s = uHasSource != 0 ? texture(uSource, vSource) : vec4(0.0);
    if (uHasOverlay != 0) {
        vec4 o = texture(uOverlay, vOverlay);
        o = o / max(o.a, 1.0) * clamp(uOverlayOpacity, 0.0, 1.0);  // additiv gesammelte Puffer begrenzen
        s = uOverlayErase != 0 ? s * (1.0 - o.a) : o + s * (1.0 - o.a);  // Radieren: Destination-out
    }
    s *= clamp(uOpacity, 0.0, 1.0);
    vec4 b = uHasBackdrop != 0 ? texture(uBackdrop, vBackdrop) : vec4(0.0);
    vec3 cs = s.a > 0.0 ? s.rgb / s.a : vec3(0.0);
    vec3 cb = b.a > 0.0 ? b.rgb / b.a : vec3(0.0);
    vec3 m = s.a > 0.0 && b.a > 0.0 ? blendColors(uMode, cb, cs) : vec3(0.0);
    vec3 co = s.rgb * (1.0 - b.a) + b.rgb * (1.0 - s.a) + s.a * b.a * m;
    outColor = vec4(co, s.a + b.a * (1.0 - s.a));
}
)";

}  // namespace atelier::gles
