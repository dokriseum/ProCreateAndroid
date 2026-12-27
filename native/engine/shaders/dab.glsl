// Dabs als instanzierte Quads (Device::drawDabs).
// Eine Instanz pro Dab (rhi::DabInstance): aDab = (x, y, Radius, Deckkraft), aShape = (Drehung, scaleX, scaleY,
// Körnungstiefe), aGrain = (Körnung x, y, Drehung, Weichzeichnung der Wisch-Quelle in Pixeln), aTint = (Farbe, ob
// eigene Farbe), aWet.x/y = Anteil der Wisch-Quelle an Farbton bzw. Deckung in Durchgang 2 (beide 1 = reines Wischen). vLocal ist die ungedrehte Lage im Dab-Quadrat; die runde Form
// bekommt uMargin = 1 px Rand, damit die Kantenglättung nicht abgeschnitten wird. Die Körnungskoordinate ist affin
// in der Fläche und wird daher pro Ecke gerechnet. vSmudge ist die Lage in der Wisch-Quelle (Texturkoordinaten).
//
// uShapeMode: 0 = rund mit weichem Rand ab uHardness des Radius (mindestens 1 px, Kantenglättung), 1 = Formbild,
// 2 = Formbild umgekehrt. Körnung wirkt als mix(1, Körnung, Tiefe), uGrade macht die Deckung klumpiger.
// uHasPaper: die Deckung wird zuletzt mit dem Alpha von uPaper abgeschwächt, ein Texel je Leinwandpixel.
// Ausgabe premultiplied. uPass beim Wischen:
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
    PARAM float uGrade;
    PARAM int uHasPaper;
END_PARAMS

LOC(0) VARYING vec2 vLocal;
LOC(1) VARYING vec2 vSmudge;
LOC(2) VARYING vec2 vGrain;
LOC(3) VARYING float vRadius;
LOC(4) VARYING float vOpacity;
LOC(5) VARYING float vDepth;
LOC(6) VARYING vec4 vTint;
LOC(7) VARYING float vBlur;
LOC(8) VARYING vec2 vMix;
LOC(9) VARYING vec2 vCanvas;

#ifdef VERTEX
layout(location = 0) in vec2 aCorner;
layout(location = 1) in vec4 aDab;
layout(location = 2) in vec4 aShape;
layout(location = 3) in vec4 aGrain;
layout(location = 4) in vec4 aTint;
layout(location = 5) in vec4 aWet;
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
    vTint = aTint;
    vBlur = aGrain.w;
    vMix = aWet.xy;
    vCanvas = vec2(dot(uToCanvasX, vec3(p, 1.0)), dot(uToCanvasY, vec3(p, 1.0)));
    vSmudge = vec2(dot(uToSmudgeX, vec3(p, 1.0)), dot(uToSmudgeY, vec3(p, 1.0))) / uSmudgeSize;
}
#else
SAMPLER(0) uniform sampler2D uShape;
SAMPLER(1) uniform sampler2D uGrain;
SAMPLER(2) uniform sampler2D uSmudge;
SAMPLER(3) uniform sampler2D uPaper;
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
    if (uGrade > 0.0) coverage = smoothstep(0.4 * uGrade, 1.0 - 0.4 * uGrade, coverage);
    if (uHarden != 0) coverage = smoothstep(0.0, 1.0, coverage);
    if (uHasPaper != 0) coverage *= texture(uPaper, vCanvas / vec2(textureSize(uPaper, 0))).a;
    float alpha = coverage * vOpacity * uColor.a;
    vec3 rgb = vTint.w > 0.5 ? vTint.rgb : uColor.rgb;
    if (uPass == 2) {
        vec4 picked = texture(uSmudge, vSmudge);
        if (vBlur > 0.0) {
            vec2 d = vec2(vBlur) / uSmudgeSize;
            picked = (picked + texture(uSmudge, vSmudge + vec2(d.x, 0.0)) + texture(uSmudge, vSmudge - vec2(d.x, 0.0)) +
                      texture(uSmudge, vSmudge + vec2(0.0, d.y)) + texture(uSmudge, vSmudge - vec2(0.0, d.y))) * 0.2;
        }
        // Farbton und Deckung getrennt mischen: leere Stellen färben die Farbe nicht, sie nehmen nur mit vMix.y Deckung.
        vec3 pickedRgb = picked.a > 0.0 ? picked.rgb / picked.a : rgb;
        vec3 c = mix(rgb, pickedRgb, clamp(vMix.x, 0.0, 1.0));
        float a = mix(1.0, picked.a, clamp(vMix.y, 0.0, 1.0));
        outColor = vec4(c * a, a) * alpha;
    } else {
        outColor = vec4(rgb * alpha, alpha);
    }
}
#endif
