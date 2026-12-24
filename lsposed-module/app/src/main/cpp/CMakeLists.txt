cmake_minimum_required(VERSION 3.22.1)
project(lhdc_qti_native LANGUAGES CXX)

add_library(lhdc_qti_native SHARED
    lhdc_qti_patch.cpp
)

target_compile_features(lhdc_qti_native PRIVATE cxx_std_17)
target_compile_options(lhdc_qti_native PRIVATE
    -Wall
    -Wextra
    -fvisibility=hidden
)

find_library(log_lib log)
find_library(dl_lib dl)

target_link_libraries(lhdc_qti_native
    ${log_lib}
    ${dl_lib}
)
