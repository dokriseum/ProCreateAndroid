# Shader-Quellen (Architektur §4.1): dieselben GLSL-Dateien aus shaders/ für beide Backends.
# - GLES: als Text in shaders_gles.h; das Gerät stellt zur Laufzeit "#version 300 es" und VERTEX/FRAGMENT voran.
# - Vulkan: zur Build-Zeit mit glslc aus dem NDK zu SPIR-V, eingebettet über shaders_spirv.h.
# Ergebnis: Ziel atelier_shaders (Abhängigkeit) und ATELIER_SHADER_INCLUDE_DIR (Include-Pfad der Header).

set(atelier_shader_dir ${CMAKE_CURRENT_LIST_DIR}/../shaders)
set(atelier_shader_programs quad dab composite mesh)
set(ATELIER_SHADER_INCLUDE_DIR ${CMAKE_CURRENT_BINARY_DIR}/generated)
set(atelier_shader_out ${ATELIER_SHADER_INCLUDE_DIR}/shaders)
file(MAKE_DIRECTORY ${atelier_shader_out})

file(GLOB atelier_glslc_candidates "${ANDROID_NDK}/shader-tools/*/glslc*")
list(FILTER atelier_glslc_candidates EXCLUDE REGEX "\.(sh|txt)$")
if(NOT atelier_glslc_candidates)
    message(FATAL_ERROR "glslc nicht gefunden unter ${ANDROID_NDK}/shader-tools")
endif()
list(GET atelier_glslc_candidates 0 ATELIER_GLSLC)

# Schreibt nur bei geändertem Inhalt, damit ein erneutes Konfigurieren nichts neu baut.
function(atelier_write_if_changed path content)
    file(WRITE ${path}.tmp "${content}")
    configure_file(${path}.tmp ${path} COPYONLY)
    file(REMOVE ${path}.tmp)
endfunction()

file(READ ${atelier_shader_dir}/common.glsl atelier_common)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${atelier_shader_dir}/common.glsl)
set(atelier_gles "// Erzeugt aus native/engine/shaders (cmake/shaders.cmake), nicht bearbeiten.\n#pragma once\n\n")
string(APPEND atelier_gles "namespace atelier::shaders {\n\n")
set(atelier_spirv "// Erzeugt aus native/engine/shaders (cmake/shaders.cmake), nicht bearbeiten.\n#pragma once\n\n")
string(APPEND atelier_spirv "#include <cstdint>\n\nnamespace atelier::shaders {\n\n")
set(atelier_spirv_outputs)
foreach(program ${atelier_shader_programs})
    file(READ ${atelier_shader_dir}/${program}.glsl body)
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${atelier_shader_dir}/${program}.glsl)
    string(APPEND atelier_gles "inline constexpr const char* k_${program} = R\"atelier(${atelier_common}${body})atelier\";\n\n")
    foreach(stage vert frag)
        if(stage STREQUAL "vert")
            set(define VERTEX)
        else()
            set(define FRAGMENT)
        endif()
        set(source ${atelier_shader_out}/${program}.${stage})
        atelier_write_if_changed(${source} "#version 450\n#define ${define} 1\n${atelier_common}${body}")
        add_custom_command(
            OUTPUT ${source}.inc
            COMMAND ${ATELIER_GLSLC} --target-env=vulkan1.1 -fshader-stage=${stage} -O -mfmt=c -o ${source}.inc ${source}
            DEPENDS ${source}
            COMMENT "SPIR-V: ${program}.${stage}"
            VERBATIM)
        list(APPEND atelier_spirv_outputs ${source}.inc)
        string(APPEND atelier_spirv "inline constexpr uint32_t k_${program}_${stage}[] =\n#include \"shaders/${program}.${stage}.inc\"\n;\n\n")
    endforeach()
endforeach()
string(APPEND atelier_gles "}  // namespace atelier::shaders\n")
string(APPEND atelier_spirv "}  // namespace atelier::shaders\n")
atelier_write_if_changed(${ATELIER_SHADER_INCLUDE_DIR}/shaders_gles.h "${atelier_gles}")
atelier_write_if_changed(${ATELIER_SHADER_INCLUDE_DIR}/shaders_spirv.h "${atelier_spirv}")
add_custom_target(atelier_shaders DEPENDS ${atelier_spirv_outputs})
