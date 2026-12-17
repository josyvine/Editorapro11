cmake_minimum_required(VERSION 3.22.1)
project("editorapro_native")

add_library(
    editorapro_native
    SHARED
    native-lib.cpp
)

find_library(
    log-lib
    log
)

target_compile_options(editorapro_native PRIVATE
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -O3
)

target_link_options(editorapro_native PRIVATE
    -Wl,--gc-sections
    -Wl,-z,max-page-size=16384
    $<$<CONFIG:Release>:-s>
)

target_link_libraries(
    editorapro_native
    ${log-lib}
)