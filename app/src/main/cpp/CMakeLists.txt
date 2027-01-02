cmake_minimum_required(VERSION 3.4.1)
project(mixin)
set(CMAKE_CXX_STANDARD 14)

set(distribution_OPUS_DIR ${CMAKE_SOURCE_DIR}/opus)

add_library(lib_opus STATIC IMPORTED)
set_target_properties(lib_opus PROPERTIES IMPORTED_LOCATION
        ${distribution_OPUS_DIR}/lib/${ANDROID_ABI}/libopus.a)

add_library(lib_ogg STATIC IMPORTED)
set_target_properties(lib_ogg PROPERTIES IMPORTED_LOCATION
        ${distribution_OPUS_DIR}/lib/${ANDROID_ABI}/libogg.a)

add_library(lib_opusenc STATIC IMPORTED)
set_target_properties(lib_opusenc PROPERTIES IMPORTED_LOCATION
        ${distribution_OPUS_DIR}/lib/${ANDROID_ABI}/libopusenc.a)

add_library(mixin SHARED
            audio.c)
target_link_options(mixin PRIVATE
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
)

target_include_directories(mixin PRIVATE
        ${distribution_OPUS_DIR}/include)

target_link_libraries(mixin
                      android
                      lib_opusenc
                      lib_opus
                      lib_ogg
                      log)


add_library(lib_tlottie STATIC IMPORTED)
set_target_properties(lib_tlottie PROPERTIES IMPORTED_LOCATION
        ${CMAKE_SOURCE_DIR}/tlottie/lib/${ANDROID_ABI}/libtlottie.a)

add_library(rlottie
        SHARED
        ${CMAKE_SOURCE_DIR}/lottie.cpp
        )
target_link_options(rlottie PRIVATE
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
        -Wl,--gc-sections
        -Wl,--exclude-libs,ALL
)

target_include_directories(rlottie PRIVATE
        ${CMAKE_SOURCE_DIR}/tlottie/inc)

target_link_libraries(
        rlottie
        lib_tlottie
        jnigraphics
        log)
