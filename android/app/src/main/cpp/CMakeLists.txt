cmake_minimum_required(VERSION 3.22.1)
project(hybrid3dswap LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(hybrid_swap_jni SHARED
    engine/face_mesh_3d.cpp
    engine/hybrid_aligner.cpp
    engine/pose_solver_3d.cpp
    engine/relight_and_blend.cpp
    engine/swap_engine.cpp
    gpu/gl_renderer.cpp
    jni/native_bridge.cpp
)

target_compile_options(hybrid_swap_jni PRIVATE
    -O3
    -ffast-math
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
)

target_link_options(hybrid_swap_jni PRIVATE
    -Wl,--gc-sections
    -Wl,--strip-all
)

target_link_libraries(hybrid_swap_jni
    EGL
    GLESv3
    jnigraphics
    android
    log
)

