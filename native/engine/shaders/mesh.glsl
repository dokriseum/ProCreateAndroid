// Beleuchtetes 3D-Netz (Device::drawMesh, Spec 08 §8): Farbe aus der Textur des Textursatzes, Metallisch und
// Rauheit je Aufruf, Halbkugel-Umgebung (Himmel, Horizont, Boden) und bis zu vier gerichtete Lichter aus der
// Lichttextur (siehe rhi::MeshDraw). Gezeichnet wird nur in Texturziele (Zeile 0 oben): y wird gespiegelt, Vulkan
// bekommt zusätzlich die Tiefe 0..1. Ohne Rückseiten-Culling; Rückseiten bekommen die umgedrehte Normale.

PARAMS
    PARAM mat4 uViewProjection;
    PARAM vec4 uCamera;    // xyz Kamera, w Belichtung
    PARAM vec4 uMaterial;  // Metallisch, Rauheit, Hervorhebung, Lichter
END_PARAMS

LOC(0) VARYING vec3 vWorld;
LOC(1) VARYING vec3 vNormal;
LOC(2) VARYING vec2 vUv;

#ifdef VERTEX
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
void main() {
    vWorld = aPosition;
    vNormal = aNormal;
    vUv = aUv;
    vec4 p = uViewProjection * vec4(aPosition, 1.0);
    p.y = -p.y;
#ifdef VULKAN
    p.z = (p.z + p.w) * 0.5;
#endif
    gl_Position = p;
}
#else
SAMPLER(0) uniform sampler2D uAlbedo;
SAMPLER(1) uniform sampler2D uLights;
layout(location = 0) out vec4 outColor;

vec3 lightTexel(int x, int y) { return texelFetch(uLights, ivec2(x, y), 0).rgb; }

vec3 environment(vec3 dir, vec3 sky, vec3 horizon, vec3 ground) {
    return dir.y >= 0.0 ? mix(horizon, sky, dir.y) : mix(horizon, ground, -dir.y);
}

void main() {
    vec4 c = texture(uAlbedo, vUv);
    vec3 albedo = c.a > 0.0 ? c.rgb / c.a : vec3(0.0);
    albedo = mix(vec3(0.8), albedo, c.a);
    albedo = mix(albedo, vec3(0.25, 0.55, 1.0), uMaterial.z);

    vec3 n = normalize(vNormal);
    vec3 v = normalize(uCamera.xyz - vWorld);
    if (dot(n, v) < 0.0) n = -n;
    float metallic = clamp(uMaterial.x, 0.0, 1.0);
    float rough = clamp(uMaterial.y, 0.04, 1.0);
    vec3 f0 = mix(vec3(0.04), albedo, metallic);
    vec3 diffuse = albedo * (1.0 - metallic);
    float nv = max(dot(n, v), 0.0);
    vec3 fresnel = f0 + (vec3(1.0) - f0) * pow(1.0 - nv, 5.0) * (1.0 - rough);

    vec3 sky = lightTexel(4, 0) * 4.0;
    vec3 horizon = lightTexel(5, 0) * 4.0;
    vec3 ground = lightTexel(6, 0) * 4.0;
    vec3 color = diffuse * environment(n, sky, horizon, ground);
    color += fresnel * environment(reflect(-v, n), sky, horizon, ground) * mix(1.0, 0.15, rough);

    float shininess = mix(512.0, 6.0, rough);
    int count = int(uMaterial.w + 0.5);
    for (int i = 0; i < 4; ++i) {
        if (i >= count) break;
        vec3 l = normalize(lightTexel(i, 0) * 2.0 - 1.0);
        vec3 lc = lightTexel(i, 1) * 4.0;
        float nl = max(dot(n, l), 0.0);
        vec3 h = normalize(l + v);
        float spec = pow(max(dot(n, h), 0.0), shininess) * (shininess + 8.0) / 25.0;
        color += lc * nl * (diffuse + f0 * spec);
    }
    outColor = vec4(clamp(color * uCamera.w, 0.0, 1.0), 1.0);
}
#endif
