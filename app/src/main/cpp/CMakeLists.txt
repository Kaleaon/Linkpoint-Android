cmake_minimum_required(VERSION 3.22.1)
project(linkpoint_voice_apm LANGUAGES CXX)

add_library(
    linkpoint_voice_apm
    SHARED
    linkpoint_voice_apm.cpp
)

target_compile_features(linkpoint_voice_apm PRIVATE cxx_std_17)
target_compile_options(linkpoint_voice_apm PRIVATE -Wall -Wextra -fvisibility=hidden)

find_library(log-lib log)

target_link_libraries(
    linkpoint_voice_apm
    ${log-lib}
    dl
)
