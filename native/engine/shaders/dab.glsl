// Dabs als instanzierte Quads (Device::drawDabs).
// Eine Instanz pro Dab (rhi::DabInstance): aDab = (x, y, Radius, Deckkraft), aShape = (Drehung, scaleX, scaleY,
// Körnungstiefe), aGrain = (Körnung x, y, Drehung). vLocal ist die ungedrehte Lage im Dab-Quadrat; die runde Form
// bekommt uMargin = 1 px Rand, damit die Kantenglättung nicht abgeschnitten wird. Die Körnungskoordinate ist affin
// in der Fläche und wird daher pro Ecke gerechnet. vSmudge ist die Lage in der Wisch-Quelle (Texturkoordinaten).
//
// uShapeMode: 0 = rund mit weichem Rand ab uHardness des Radius (mindestens 1 px, Kantenglättung), 1 = Formbild,
// 2 = Formbild umgekehrt. Körnung wirkt als mix(1, Körnung, Tiefe). Ausgabe premultiplied. uPass beim Wischen:
// 1 = nur Deckung (Ziel wird abgeschwächt), 2 = Wisch-Quelle mal Deckung (wird addiert).

PARAMS
    PARAM vec4 uColor;
    PARAM vec3 uToCanvasX;
    PARAM float uHardness;
    PARAM vec3 uToCanvasY;
    PARAM float uMargin;
    PARAM vec3 uToSmudgeX;
    PARAM int uShapeMode;
    PARAM vec3 uToSmudgeY;
    PARAM int uHasGrain;
    PARAM vec2 uViewport;
    PARAM vec2 uGrainSize;
    PARAM vec2 uSmudgeSize;
    PARAM float uYSign;
    PARAM int uHarden;
    PARAM int uPass;
END_PARAMS

LOC(0) VARYING vec2 vLocal;
LOC(1) VARYING vec2 vSmudge;
LOC(2) VARYING vec2 vGrain;
LOC(3) VARYING float vRadius;
LOC(4) VARYING float vOpacity;
LOC(5) VARYING float vDepth;

#ifdef VERTEX
layout(location = 0) in vec2 aCorner;
layout(location = 1) in vec4 aDab;
layout(location = 2) in vec4 aShape;
layout(location = 3) in vec4 aGrain;
vec2 rotate(vec2 v, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return vec2(c * v.x - s * v.y, s * v.x + c * v.y);
}
void main() {
    vLocal = (aCorner * 2.0 - 1.0) * (aDab.z + uMargin);
    vec2 offset = rotate(vLocal * aShape.yz, aShape.x);
    vec2 p = aDab.xy + offset;
    gl_Position = TO_NDC(p);
    vec2 canvasOffset = vec2(dot(uToCanvasX.xy, offset), dot(uToCanvasY.xy, offset));
    vGrain = aGrain.xy + rotate(canvasOffset, aGrain.z);
    vRadius = aDab.z;
    vOpacity = aDab.w;
    vDepth = aShape.w;
    vSmudge = vec2(dot(uToSmudgeX, vec3(p, 1.0)), dot(uToSmudgeY, vec3(p, 1.0))) / uSmudgeSize;
}
#else
SAMPLER(0) uniform sampler2D uShape;
SAMPLER(1) uniform sampler2D uGrain;
SAMPLER(2) uniform sampler2D uSmudge;
layout(location = 0) out vec4 outColor;
void main() {
    float coverage;
    if (uShapeMode == 0) {
        float edge = max(vRadius * (1.0 - uHardness), 1.0);
        coverage = 1.0 - smoothstep(vRadius - edge, vRadius, length(vLocal));
    } else {
        coverage = texture(uShape, vLocal / (2.0 * vRadius) + 0.5).r;
        if (uShapeMode == 2) coverage = 1.0 - coverage;
    }
    if (uHasGrain != 0) {
        coverage *= mix(1.0, texture(uGrain, vGrain / uGrainSize).r, vDepth);
    }
    if (uHarden != 0) coverage = smoothstep(0.0, 1.0, coverage);
    float alpha = coverage * vOpacity * uColor.a;
    if (uPass == 2) {
        outColor = texture(uSmudge, vSmudge) * alpha;
    } else {
        outColor = vec4(uColor.rgb * alpha, alpha);
    }
}
#endif
