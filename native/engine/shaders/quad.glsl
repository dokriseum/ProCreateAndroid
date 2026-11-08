// Texturiertes Rechteck (Device::drawTexturedQuad).
// aCorner läuft über die Ecken des Einheitsquadrats; uRect positioniert in Pixeln, uMapX/uMapY bilden es ab
// (Ansicht), uSource wählt den Texturausschnitt (UV: Ursprung, Größe). uClamp (UV min, max) liegt einen halben
// Texel innerhalb des Ausschnitts: die lineare Filterung greift so nie auf benachbarte Atlasplätze zu.

PARAMS
    PARAM vec4 uRect;
    PARAM vec4 uSource;
    PARAM vec4 uClamp;
    PARAM vec3 uMapX;
    PARAM float uOpacity;
    PARAM vec3 uMapY;
    PARAM float uYSign;
    PARAM vec2 uViewport;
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
void main() {
    vec4 c = texture(uTexture, clamp(vUv, uClamp.xy, uClamp.zw));
    outColor = c / max(c.a, 1.0) * uOpacity;  // additiv gesammelte Puffer auf Alpha 1 begrenzen
}
#endif
