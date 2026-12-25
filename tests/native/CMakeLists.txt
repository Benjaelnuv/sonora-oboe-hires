# SPDX-License-Identifier: MIT
cmake_minimum_required(VERSION 3.16)
project(sonora_native_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

enable_testing()

set(CPP_SRC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/cpp)

add_library(sonora_engine_host STATIC
    ${CPP_SRC_DIR}/OboeAudioEngine.cpp
    ${CPP_SRC_DIR}/HiResDspProcessor.cpp
    ${CPP_SRC_DIR}/SpectrogramAnalyzer.cpp
)

target_include_directories(sonora_engine_host PUBLIC
    ${CPP_SRC_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_compile_definitions(sonora_engine_host PUBLIC OBOE_HOST_TEST)
target_compile_options(sonora_engine_host PRIVATE -Wall -Wextra -O2)

add_executable(test_oboe_engine test_oboe_engine.cpp)
target_link_libraries(test_oboe_engine PRIVATE sonora_engine_host)
add_test(NAME OboeEngineBaseTests COMMAND test_oboe_engine)

add_executable(test_persona_29_34_oboe_hires test_persona_29_34_oboe_hires.cpp)
target_link_libraries(test_persona_29_34_oboe_hires PRIVATE sonora_engine_host)
add_test(NAME Persona29to34OboeHiResTests COMMAND test_persona_29_34_oboe_hires)

