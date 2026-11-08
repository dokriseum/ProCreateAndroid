// Gemeinsamer Vorspann aller Shader (Architektur §4.1): dieselben Quellen für GLES 3.0 und Vulkan 1.1.
// Das Build-System stellt ihn jedem Programm voran; davor stehen #version und VERTEX bzw. FRAGMENT.
// Ein Programm liegt in einer Datei; #ifdef VERTEX trennt die Stufen, die Parameter gelten für beide.
precision highp float;
precision highp int;

#ifdef VULKAN
// Parameter als Push-Konstanten (std430, höchstens 128 Byte), Texturen im Deskriptorsatz 0,
// Varyings mit fester Location. Die Strukturen in vulkan_device.cpp spiegeln die Blöcke.
#define PARAMS layout(push_constant) uniform Params {
#define END_PARAMS };
#define PARAM
#define SAMPLER(n) layout(set = 0, binding = n)
#define LOC(n) layout(location = n)
#else
// GLES: lose Uniforms; die Textureinheiten setzt das Gerät.
#define PARAMS
#define END_PARAMS
#define PARAM uniform
#define SAMPLER(n)
#define LOC(n)
#endif

#ifdef VERTEX
#define VARYING out
#else
#define VARYING in
#endif

// Pixel (Ursprung oben links) in normierte Gerätekoordinaten. uYSign wählt die Zeilenrichtung des Ziels:
// GLES zählt Zeilen der Oberfläche von unten (−1), Texturziele und Vulkan von oben (+1).
#define TO_NDC(p) vec4((p).x / uViewport.x * 2.0 - 1.0, ((p).y / uViewport.y * 2.0 - 1.0) * uYSign, 0.0, 1.0)

