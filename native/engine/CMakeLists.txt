cmake_minimum_required(VERSION 3.22.1)

project(atelier_engine VERSION 0.1.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Plattformunabhängiger Kern: wird für Android und für die Host-Tests gebaut.
add_library(atelier_core STATIC
    src/core/blend.cpp
    src/core/brush.cpp
    src/core/latency.cpp
    src/core/tiles.cpp
    src/core/engine.cpp
    src/core/renderer.cpp
    src/core/version.cpp
)
target_include_directories(atelier_core PUBLIC include)
find_package(Threads REQUIRED)
target_link_libraries(atelier_core PUBLIC Threads::Threads)
target_compile_definitions(atelier_core PRIVATE ATELIER_ENGINE_VERSION="${PROJECT_VERSION}")
if(MSVC)
    target_compile_options(atelier_core PRIVATE /W4)
else()
    target_compile_options(atelier_core PRIVATE -Wall -Wextra -Wpedantic)
endif()

# JNI-Brücke, nur im Android-Build.
if(ANDROID)
    add_library(atelier_engine SHARED
        src/jni/engine_jni.cpp
        src/jni/android_window_surface.cpp
        src/render/gles/gles_device.cpp
    )
    target_include_directories(atelier_engine PRIVATE src)
    target_link_libraries(atelier_engine PRIVATE atelier_core android log EGL GLESv3)
endif()

# Unit-Tests (GoogleTest), z. B. auf dem Host:
#   cmake -S native/engine -B native/engine/build-host -DATELIER_BUILD_TESTS=ON
#   cmake --build native/engine/build-host && ctest --test-dir native/engine/build-host
# Für Gerät oder Emulator siehe tools/run-native-tests-on-device.sh.
option(ATELIER_BUILD_TESTS "Unit-Tests bauen" OFF)
if(ATELIER_BUILD_TESTS)
    include(FetchContent)
    # DOWNLOAD_EXTRACT_TIMESTAMP gibt es erst ab CMake 3.24 (SDK-CMake ist 3.22).
    set(gtest_timestamp_option)
    if(CMAKE_VERSION VERSION_GREATER_EQUAL 3.24)
        set(gtest_timestamp_option DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
    endif()
    FetchContent_Declare(
        googletest
        URL https://github.com/google/googletest/archive/refs/tags/v1.17.0.tar.gz
        ${gtest_timestamp_option}
    )
    set(gtest_force_shared_crt ON CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(googletest)

    enable_testing()
    add_executable(atelier_core_tests
        tests/blend_test.cpp
        tests/brush_test.cpp
        tests/engine_test.cpp
        tests/latency_test.cpp
        tests/renderer_test.cpp
        tests/spsc_ring_buffer_test.cpp
        tests/tiles_test.cpp
        tests/version_test.cpp
    )
    target_link_libraries(atelier_core_tests PRIVATE atelier_core GTest::gtest_main)
    if(NOT CMAKE_CROSSCOMPILING)
        include(GoogleTest)
        gtest_discover_tests(atelier_core_tests)
    endif()

    # GPU-Tests mit echtem GLES-Kontext, nur für Gerät oder Emulator.
    if(ANDROID)
        add_executable(atelier_gpu_tests
            tests/gpu_blend_test.cpp
            src/render/gles/gles_device.cpp
        )
        target_include_directories(atelier_gpu_tests PRIVATE src)
        target_link_libraries(atelier_gpu_tests PRIVATE atelier_core GTest::gtest_main android log EGL GLESv3)
    endif()
endif()
