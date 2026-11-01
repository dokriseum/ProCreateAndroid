cmake_minimum_required(VERSION 3.22.1)

project(atelier_engine VERSION 0.1.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Plattformunabhängiger Kern: wird für Android und für die Host-Tests gebaut.
add_library(atelier_core STATIC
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

# Host-Tests (GoogleTest), z. B.:
#   cmake -S native/engine -B native/engine/build-host -DATELIER_BUILD_TESTS=ON
#   cmake --build native/engine/build-host && ctest --test-dir native/engine/build-host
option(ATELIER_BUILD_TESTS "Host-Unit-Tests bauen" OFF)
if(ATELIER_BUILD_TESTS AND NOT ANDROID)
    include(FetchContent)
    FetchContent_Declare(
        googletest
        URL https://github.com/google/googletest/archive/refs/tags/v1.17.0.tar.gz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    set(gtest_force_shared_crt ON CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(googletest)

    enable_testing()
    add_executable(atelier_core_tests
        tests/engine_test.cpp
        tests/renderer_test.cpp
        tests/version_test.cpp
    )
    target_link_libraries(atelier_core_tests PRIVATE atelier_core GTest::gtest_main)
    include(GoogleTest)
    gtest_discover_tests(atelier_core_tests)
endif()
