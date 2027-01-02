// Zusammensetzen mit Füllmethode (Device::drawComposite): dieselben Formeln wie die CPU-Referenz in
// src/core/blend.cpp. Änderungen nur paarweise; tests/gpu_blend_test.cpp vergleicht beide pixelweise.
// Ziel in Pixeln (uRect); sechs gleich große Texturausschnitte, je mit ihrer Lage in der Textur (Pixel).
// uFlags: Bits 0–4 = source, backdrop, overlay, mask, clip vorhanden; 8 = Auswahl vorhanden; 5 = overlay radiert;
// 6 = Alpha-Sperre (overlay ändert nur die Farbe); 7 = Alpha von clip übernehmen statt damit abzuschwächen;
// 9 = Ergebnis zwischen backdrop und source nach der Auswahl mischen (ohne Füllmethode);
// 10 = source in uTint.rgb einfärben, Deckung bleibt (Zwiebelhaut);
// 11 = Filterebene: uSource hält statt Pixeln die Werte der Anpassung (Art in den Bits 12–15, Aufbau siehe
// filterTexels in src/core/adjust.cpp). Gerechnet wird wie dort auf der CPU, Änderungen nur paarweise.

PARAMS
    PARAM vec4 uRect;
    PARAM vec2 uViewport;
    PARAM vec2 uSourceAt;
    PARAM vec2 uBackdropAt;
    PARAM vec2 uOverlayAt;
    PARAM vec2 uMaskAt;
    PARAM vec2 uClipAt;
    PARAM vec2 uSelectionAt;
    PARAM float uYSign;
    PARAM float uOpacity;
    PARAM float uOverlayOpacity;
    PARAM int uMode;
    PARAM int uFlags;
    PARAM vec4 uTint;
END_PARAMS

LOC(0) VARYING vec2 vLocal;

#ifdef VERTEX
layout(location = 0) in vec2 aCorner;
void main() {
    vec2 p = uRect.xy + aCorner * uRect.zw;
    gl_Position = TO_NDC(p);
    vLocal = aCorner * uRect.zw;
}
#else
SAMPLER(0) uniform sampler2D uSource;
SAMPLER(1) uniform sampler2D uBackdrop;
SAMPLER(2) uniform sampler2D uOverlay;
SAMPLER(3) uniform sampler2D uMask;
SAMPLER(4) uniform sampler2D uClip;
SAMPLER(5) uniform sampler2D uSelection;
layout(location = 0) out vec4 outColor;

bool hasFlag(int bit) { return (uFlags & bit) != 0; }
// Additiv gesammelte Puffer (Alpha über 1, z. B. Dual Brush) auf Alpha 1 begrenzen; Ebenen bleiben unverändert.
vec4 fetch(sampler2D t, vec2 at) {
    vec4 c = texture(t, (at + vLocal) / vec2(textureSize(t, 0)));
    return c / max(c.a, 1.0);
}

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

// --- Filterebene (Spec 13 §5.2) ---

float filterValue(int i) { return texelFetch(uSource, ivec2(i / 4, 1), 0)[i % 4]; }
float filterLut(float x, int channel) {
    float pos = clamp(x, 0.0, 1.0) * 255.0;
    int i = int(pos);
    return mix(texelFetch(uSource, ivec2(i, 0), 0)[channel], texelFetch(uSource, ivec2(min(i + 1, 255), 0), 0)[channel],
               pos - float(i));
}

vec3 hueSaturationBrightness(vec3 c) {
    float mx = max(max(c.r, c.g), c.b);
    float d = mx - min(min(c.r, c.g), c.b);
    float h = 0.0;  // 0…6
    if (d > 0.0) {
        if (mx == c.r) h = mod((c.g - c.b) / d + 6.0, 6.0);
        else if (mx == c.g) h = (c.b - c.r) / d + 2.0;
        else h = (c.r - c.g) / d + 4.0;
    }
    float s = mx > 0.0 ? d / mx : 0.0;
    float sat = clamp(filterValue(1), -1.0, 1.0);
    float bright = clamp(filterValue(2), -1.0, 1.0);
    h = mod(h + filterValue(0) * 3.0 + 12.0, 6.0);  // ±1 = ±180°
    s = clamp(sat >= 0.0 ? s + (1.0 - s) * sat * s : s * (1.0 + sat), 0.0, 1.0);
    float v = clamp(bright >= 0.0 ? mx + (1.0 - mx) * bright : mx * (1.0 + bright), 0.0, 1.0);
    int i = int(h) % 6;
    float f = h - floor(h);
    float p = v * (1.0 - s);
    float q = v * (1.0 - s * f);
    float t = v * (1.0 - s * (1.0 - f));
    if (i == 0) return vec3(v, t, p);
    if (i == 1) return vec3(q, v, p);
    if (i == 2) return vec3(p, v, t);
    if (i == 3) return vec3(p, q, v);
    if (i == 4) return vec3(t, p, v);
    return vec3(v, p, q);
}

vec3 colorBalance(vec3 c) {
    float l = lum(c);
    float shadows = clamp(1.0 - l * 2.5, 0.0, 1.0);
    float highlights = clamp((l - 0.6) * 2.5, 0.0, 1.0);
    float midtones = clamp(1.0 - abs(l - 0.5) * 3.0, 0.0, 1.0);
    vec3 shift;
    for (int k = 0; k < 3; ++k) {
        shift[k] = (filterValue(k) * shadows + filterValue(3 + k) * midtones + filterValue(6 + k) * highlights) * 0.5;
    }
    return c + shift - 0.5 * (shift.brg + shift.gbr);
}

vec3 filterColor(int kind, vec3 c) {
    if (kind == 0) return hueSaturationBrightness(c);
    if (kind == 1) return colorBalance(c);
    if (kind == 2) return vec3(filterLut(filterLut(c.r, 0), 1), filterLut(filterLut(c.g, 0), 2), filterLut(filterLut(c.b, 0), 3));
    if (kind == 3) {
        float l = lum(c);
        return mix(c, vec3(filterLut(l, 0), filterLut(l, 1), filterLut(l, 2)), clamp(filterValue(0), 0.0, 1.0));
    }
    return c;
}

/// Das Bild darunter durch die Anpassung, nach Füllmethode, Maske und Deckkraft; seine Deckung bleibt.
vec4 filterBackdrop() {
    vec4 b = hasFlag(2) ? fetch(uBackdrop, uBackdropAt) : vec4(0.0);
    if (b.a <= 0.0) return vec4(0.0);
    vec3 c = clamp(b.rgb / b.a, 0.0, 1.0);
    vec3 m = clamp(blendColors(uMode, c, clamp(filterColor((uFlags >> 12) & 15, c), 0.0, 1.0)), 0.0, 1.0);
    float weight = clamp(uOpacity, 0.0, 1.0);
    if (hasFlag(8)) {
        vec4 k = fetch(uMask, uMaskAt);
        weight *= clamp(1.0 - k.a + lum(k.rgb), 0.0, 1.0);
    }
    return vec4(mix(b.rgb, m * b.a, weight), b.a);
}

void main() {
    if (hasFlag(2048)) {
        outColor = filterBackdrop();
        return;
    }
    vec4 s = hasFlag(1) ? fetch(uSource, uSourceAt) : vec4(0.0);
    if (hasFlag(4)) {
        vec4 o = fetch(uOverlay, uOverlayAt) * clamp(uOverlayOpacity, 0.0, 1.0);
        if (hasFlag(256)) o *= clamp(fetch(uSelection, uSelectionAt).a, 0.0, 1.0);  // nur in der Auswahl
        if (hasFlag(32)) {
            if (!hasFlag(64)) s *= 1.0 - o.a;  // Radieren: Destination-out (mit Alpha-Sperre wirkungslos)
        } else {
            vec4 n = o + s * (1.0 - o.a);
            s = hasFlag(64) ? (n.a > 0.0 ? vec4(n.rgb / n.a * s.a, s.a) : s) : n;
        }
    }
    if (hasFlag(8)) {
        vec4 m = fetch(uMask, uMaskAt);
        s *= clamp(1.0 - m.a + lum(m.rgb), 0.0, 1.0);
    }
    if (hasFlag(16)) {
        float c = clamp(fetch(uClip, uClipAt).a, 0.0, 1.0);
        s = hasFlag(128) ? (s.a > 0.0 ? vec4(s.rgb / s.a * c, c) : vec4(0.0)) : s * c;
    }
    if (hasFlag(1024)) s = vec4(uTint.rgb * s.a, s.a);
    s *= clamp(uOpacity, 0.0, 1.0);
    vec4 b = hasFlag(2) ? fetch(uBackdrop, uBackdropAt) : vec4(0.0);
    if (hasFlag(512)) {
        float a = hasFlag(256) ? clamp(fetch(uSelection, uSelectionAt).a, 0.0, 1.0) : 1.0;
        outColor = mix(b, s, a);
        return;
    }
    vec3 cs = s.a > 0.0 ? s.rgb / s.a : vec3(0.0);
    vec3 cb = b.a > 0.0 ? b.rgb / b.a : vec3(0.0);
    vec3 m = s.a > 0.0 && b.a > 0.0 ? blendColors(uMode, cb, cs) : vec3(0.0);
    vec3 co = s.rgb * (1.0 - b.a) + b.rgb * (1.0 - s.a) + s.a * b.a * m;
    outColor = vec4(co, s.a + b.a * (1.0 - s.a));
}
#endif
