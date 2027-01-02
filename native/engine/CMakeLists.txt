cmake_minimum_required(VERSION 3.22.1)

project(atelier_engine VERSION 0.1.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# LZ4 (BSD-2) für komprimierte Undo-Snapshots; gebraucht wird nur lib/lz4.c.
include(FetchContent)
set(atelier_timestamp_option)
if(CMAKE_VERSION VERSION_GREATER_EQUAL 3.24)
    set(atelier_timestamp_option DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
endif()
FetchContent_Declare(
    lz4
    URL https://github.com/lz4/lz4/archive/refs/tags/v1.10.0.tar.gz
    URL_HASH SHA256=537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b
    ${atelier_timestamp_option}
)
FetchContent_GetProperties(lz4)
if(NOT lz4_POPULATED)
    FetchContent_Populate(lz4)
endif()
add_library(atelier_lz4 STATIC ${lz4_SOURCE_DIR}/lib/lz4.c)
target_include_directories(atelier_lz4 PUBLIC ${lz4_SOURCE_DIR}/lib)
set_target_properties(atelier_lz4 PROPERTIES POSITION_INDEPENDENT_CODE ON)

# Flächensuche über Millionen Pixel: auch im Debug-Build optimiert, sonst ruckelt die Vorschau beim Ausprobieren.
set_source_files_properties(src/core/flood_fill.cpp PROPERTIES COMPILE_OPTIONS "$<$<CONFIG:Debug>:-O2>")

# Plattformunabhängiger Kern: wird für Android und für die Host-Tests gebaut.
add_library(atelier_core STATIC
    src/core/backend.cpp
    src/core/blend.cpp
    src/core/brush.cpp
    src/core/brush_preview.cpp
    src/core/flood_fill.cpp
    src/core/lasso_fill.cpp
    src/core/paper.cpp
    src/core/modulation.cpp
    src/core/latency.cpp
    src/core/tiles.cpp
    src/core/undo.cpp
    src/core/engine.cpp
    src/core/frame_budget.cpp
    src/core/pipeline_store.cpp
    src/core/json.cpp
    src/core/recording.cpp
    src/core/renderer.cpp
    src/core/stroke_filter.cpp
    src/core/tile_codec.cpp
    src/core/tile_store.cpp
    src/core/canvas_resize.cpp
    src/core/adjust.cpp
    src/core/quickshape.cpp
    src/core/model3d.cpp
    src/core/guides.cpp
    src/core/version.cpp
)
target_include_directories(atelier_core PUBLIC include)
find_package(Threads REQUIRED)
target_link_libraries(atelier_core PUBLIC Threads::Threads PRIVATE atelier_lz4)
if(ANDROID)
    target_link_libraries(atelier_core PUBLIC android)  # ATrace für die Frame-Spur
endif()
target_compile_definitions(atelier_core PRIVATE ATELIER_ENGINE_VERSION="${PROJECT_VERSION}")
if(MSVC)
    target_compile_options(atelier_core PRIVATE /W4)
else()
    target_compile_options(atelier_core PRIVATE -Wall -Wextra -Wpedantic)
endif()

# Grafik-Backends (Vulkan, GLES) und JNI-Brücke, nur im Android-Build.
if(ANDROID)
    include(cmake/shaders.cmake)
    set(atelier_render_sources
        src/render/device_factory.cpp
        src/render/gles/gles_device.cpp
        src/render/vulkan/vulkan_device.cpp
    )
    add_library(atelier_engine SHARED
        src/jni/engine_jni.cpp
        src/jni/android_window_surface.cpp
        src/jni/frame_timeline.cpp
        ${atelier_render_sources}
    )
    target_include_directories(atelier_engine PRIVATE src ${ATELIER_SHADER_INCLUDE_DIR})
    target_link_libraries(atelier_engine PRIVATE atelier_core android log EGL GLESv3 vulkan)
    add_dependencies(atelier_engine atelier_shaders)
endif()

# Unit-Tests (GoogleTest), z. B. auf dem Host:
#   cmake -S native/engine -B native/engine/build-host -DATELIER_BUILD_TESTS=ON
#   cmake --build native/engine/build-host && ctest --test-dir native/engine/build-host
# Für Gerät oder Emulator siehe tools/run-native-tests-on-device.sh.
option(ATELIER_BUILD_TESTS "Unit-Tests bauen" OFF)
if(ATELIER_BUILD_TESTS)
    # DOWNLOAD_EXTRACT_TIMESTAMP gibt es erst ab CMake 3.24 (SDK-CMake ist 3.22).
    FetchContent_Declare(
        googletest
        URL https://github.com/google/googletest/archive/refs/tags/v1.17.0.tar.gz
        ${atelier_timestamp_option}
    )
    set(gtest_force_shared_crt ON CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(googletest)

    enable_testing()
    add_executable(atelier_core_tests
        tests/backend_test.cpp
        tests/blend_test.cpp
        tests/brush_test.cpp
        tests/modulation_test.cpp
        tests/flood_fill_test.cpp
        tests/lasso_fill_test.cpp
        tests/paper_test.cpp
        tests/tile_codec_test.cpp
        tests/tile_store_test.cpp
        tests/half_test.cpp
        tests/canvas_resize_test.cpp
        tests/adjust_test.cpp
        tests/quickshape_test.cpp
        tests/model3d_test.cpp
        tests/guides_test.cpp
        tests/stroke_filter_test.cpp
        tests/recording_test.cpp
        tests/engine_test.cpp
        tests/frame_budget_test.cpp
        tests/pipeline_store_test.cpp
        tests/latency_test.cpp
        tests/renderer_test.cpp
        tests/spsc_ring_buffer_test.cpp
        tests/tiles_test.cpp
        tests/undo_test.cpp
        tests/version_test.cpp
    )
    target_link_libraries(atelier_core_tests PRIVATE atelier_core GTest::gtest_main)
    if(NOT CMAKE_CROSSCOMPILING)
        include(GoogleTest)
        gtest_discover_tests(atelier_core_tests)
    endif()

    # GPU-Tests mit echtem Gerät (GLES oder Vulkan, siehe tests/gpu_device.h), nur für Gerät oder Emulator.
    if(ANDROID)
        add_executable(atelier_gpu_tests
            tests/gpu_backend_test.cpp
            tests/gpu_blend_test.cpp
            tests/gpu_brush_test.cpp
            tests/gpu_color_test.cpp
            tests/gpu_fill_test.cpp
            tests/gpu_filter_test.cpp
            tests/gpu_lasso_test.cpp
            tests/gpu_paper_test.cpp
            tests/gpu_save_test.cpp
            tests/gpu_deep_color_test.cpp
            tests/gpu_erase_smudge_test.cpp
            tests/gpu_golden_test.cpp
            tests/gpu_layers_test.cpp
            tests/gpu_memory_test.cpp
            tests/gpu_selection_test.cpp
            tests/gpu_transform_test.cpp
            tests/gpu_adjust_test.cpp
            tests/gpu_preview_test.cpp
            tests/gpu_undo_test.cpp
            tests/gpu_work_limit_test.cpp
            tests/gpu_pipeline_store_test.cpp
            tests/gpu_quickshape_test.cpp
            tests/gpu_mesh_test.cpp
            tests/gpu_guides_test.cpp
            tests/gpu_view_aids_test.cpp
            tests/golden_image.cpp
            ${atelier_render_sources}
        )
        target_include_directories(atelier_gpu_tests PRIVATE src ${ATELIER_SHADER_INCLUDE_DIR})
        # zlib aus dem NDK für PNG der Golden-Images.
        target_link_libraries(atelier_gpu_tests PRIVATE atelier_core GTest::gtest_main android log EGL GLESv3 vulkan z)
        add_dependencies(atelier_gpu_tests atelier_shaders)
    endif()
endif()
