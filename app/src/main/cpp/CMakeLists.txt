cmake_minimum_required(VERSION 3.22.1)
project(sonora_mp3 C)

file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)

add_library(sonora_mp3 SHARED sonora_mp3.c ${LAME_SOURCES})
target_include_directories(sonora_mp3 PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/lame/include
    ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame)
target_compile_definitions(sonora_mp3 PRIVATE HAVE_CONFIG_H)
target_compile_options(sonora_mp3 PRIVATE -O2 -w)
if(ANDROID)
    target_link_options(sonora_mp3 PRIVATE -Wl,-z,max-page-size=16384)
else()
    find_package(JNI REQUIRED)
    target_include_directories(sonora_mp3 PRIVATE ${JNI_INCLUDE_DIRS})
    target_link_libraries(sonora_mp3 PRIVATE m)
endif()
