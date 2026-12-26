# SPDX-License-Identifier: MIT
cmake_minimum_required(VERSION 3.22.1)
project(sonora_oboe LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(sonora_oboe SHARED
    OboeAudioEngine.cpp
    HiResDspProcessor.cpp
    SpectrogramAnalyzer.cpp
    NativeAudioBridge.cpp
)

target_include_directories(sonora_oboe PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_compile_options(sonora_oboe PRIVATE
    -Wall
    -Wextra
    -O3
    -ffast-math
    -fvisibility=hidden
)

target_link_options(sonora_oboe PRIVATE
    -Wl,--exclude-libs,ALL
)

target_link_libraries(sonora_oboe
    oboe::oboe
    log
    android
)
