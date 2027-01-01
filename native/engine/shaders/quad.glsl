// Texturiertes Rechteck (Device::drawTexturedQuad).
// aCorner läuft über die Ecken des Einheitsquadrats; uRect positioniert in Pixeln, uMapX/uMapY bilden es ab
// (Ansicht), uSource wählt den Texturausschnitt (UV: Ursprung, Größe). uClamp (UV min, max) liegt einen halben
// Texel innerhalb des Ausschnitts: die lineare Filterung greift so nie auf benachbarte Atlasplätze zu.
// uProof > 0: Druckvorschau einer CMYK-Leinwand (atelier/color_proof.h, dieselben Formeln und Zahlen).
// uValue > 0: Werteansicht, Helligkeit statt Farbe mit diesem Kontrast (atelier/value_view.h).

PARAMS
    PARAM vec4 uRect;
    PARAM vec4 uSource;
    PARAM vec4 uClamp;
    PARAM vec3 uMapX;
    PARAM float uOpacity;
    PARAM vec3 uMapY;
    PARAM float uYSign;
    PARAM vec2 uViewport;
    PARAM float uProof;
    PARAM float uValue;
END_PARAMS

LOC(0) VARYING vec2 vUv;

#ifdef VERTEX
layout(location = 0) in vec2 aCorner;
void main() {
    vec3 q = vec3(uRect.xy + aCorner * uRect.zw, 1.0);
    vec2 p = vec2(dot(uMapX, q), dot(uMapY, q));
    gl_Position = TO_NDC(p);
    vUv = uSource.xy + aCorner * uSource.zw;
}
#else
SAMPLER(0) uniform sampler2D uTexture;
layout(location = 0) out vec4 outColor;

vec3 toLinear(vec3 v) {
    return mix(v / 12.92, pow((v + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), v));
}
vec3 toSrgb(vec3 v) {
    return mix(v * 12.92, 1.055 * pow(v, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), v));
}

// Separation und Druck (color_proof.h); rgb nicht premultiplied.
vec3 proof(vec3 rgb, bool uncoated) {
    vec3 p[8];
    vec3 black;
    float n;
    float maxInk;
    if (uncoated) {
        p[0] = vec3(1.0); p[1] = vec3(0.188, 0.592, 0.796); p[2] = vec3(0.824, 0.235, 0.502);
        p[3] = vec3(0.306, 0.282, 0.549); p[4] = vec3(0.980, 0.898, 0.235); p[5] = vec3(0.220, 0.569, 0.345);
        p[6] = vec3(0.831, 0.294, 0.243); p[7] = vec3(0.333, 0.306, 0.306);
        black = vec3(0.235, 0.224, 0.227); n = 2.4; maxInk = 2.6;
    } else {
        p[0] = vec3(1.0); p[1] = vec3(0.0, 0.620, 0.878); p[2] = vec3(0.886, 0.0, 0.478);
        p[3] = vec3(0.180, 0.192, 0.573); p[4] = vec3(1.0, 0.929, 0.0); p[5] = vec3(0.0, 0.588, 0.251);
        p[6] = vec3(0.886, 0.137, 0.102); p[7] = vec3(0.212, 0.200, 0.204);
        black = vec3(0.137, 0.122, 0.125); n = 1.8; maxInk = 3.0;
    }
    float inv = 1.0 / n;
    vec3 u = pow(toLinear(clamp(rgb, 0.0, 1.0)), vec3(inv));
    vec3 kb = pow(toLinear(black), vec3(inv));
    float k = clamp((1.0 - max(u.r, max(u.g, u.b))) / (1.0 - (kb.r + kb.g + kb.b) / 3.0), 0.0, 1.0);
    vec3 solid = pow(toLinear(vec3(p[1].r, p[2].g, p[4].b)), vec3(inv));
    vec3 rest = clamp(u / (1.0 + k * (kb - 1.0)), 0.0, 1.0);
    vec3 cmy = clamp((1.0 - rest) / (1.0 - solid), 0.0, 1.0);
    float sum = cmy.x + cmy.y + cmy.z;
    if (sum + k > maxInk && sum > 0.0) cmy *= max(0.0, maxInk - k) / sum;
    vec3 q = vec3(0.0);
    for (int i = 0; i < 8; ++i) {
        float w = ((i & 1) != 0 ? cmy.x : 1.0 - cmy.x) * ((i & 2) != 0 ? cmy.y : 1.0 - cmy.y) *
                  ((i & 4) != 0 ? cmy.z : 1.0 - cmy.z);
        q += w * pow(toLinear(p[i]), vec3(inv));
    }
    vec3 filt = 1.0 + k * (kb - 1.0);
    return toSrgb(pow(q * filt, vec3(n)));
}

void main() {
    vec4 c = texture(uTexture, clamp(vUv, uClamp.xy, uClamp.zw));
    c = c / max(c.a, 1.0);  // additiv gesammelte Puffer auf Alpha 1 begrenzen
    if (uProof > 0.5 && c.a > 0.0) c.rgb = proof(c.rgb / c.a, uProof > 1.5) * c.a;
    if (uValue > 0.0 && c.a > 0.0) {
        float y = dot(toLinear(clamp(c.rgb / c.a, 0.0, 1.0)), vec3(0.2126, 0.7152, 0.0722));
        c.rgb = vec3(clamp((toSrgb(vec3(y)).r - 0.5) * uValue + 0.5, 0.0, 1.0)) * c.a;
    }
    outColor = c * uOpacity;
}
#endif
