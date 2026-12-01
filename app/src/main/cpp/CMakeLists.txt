cmake_minimum_required(VERSION 3.22)
project(endpixcore LANGUAGES C CXX)

add_library(endpixcore SHARED
    jni_bridge.cpp
    canvas/canvas.cpp
    canvas/mip.cpp
    raster/raster.cpp
    display/gl_display.cpp
    engine/engine.cpp
    engine/selection.cpp
    engine/png_export.cpp
    engine/psd_export.cpp
    engine/gif_writer.cpp
    map/map_doc.cpp
    map/map_renderer.cpp
    bench/canvas_bench.cpp
    sam/reciter.c
    sam/render.c
    sam/sam.c
    sam/debug.c)

# SAM 是 C 源码, 不能套 C++ 的 -std=c++20; 单独给 C 编译选项
set_source_files_properties(sam/reciter.c sam/render.c sam/sam.c sam/debug.c
    PROPERTIES COMPILE_OPTIONS "-O3;-funroll-loops;-march=armv8.2-a+dotprod")

target_compile_options(endpixcore PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-std=c++20>
    -O3 -funroll-loops -march=armv8.2-a+dotprod)
target_link_libraries(endpixcore EGL GLESv3 GLESv2 android log z)
