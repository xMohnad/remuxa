cmake_minimum_required(VERSION 3.22)
project(mkmedia C)

if(NOT ANDROID)
  message(FATAL_ERROR "mkmedia builds only through the Android Gradle plugin")
endif()

include(ExternalProject)
if(POLICY CMP0135)
  cmake_policy(SET CMP0135 NEW)
endif()

set(FFMPEG_VERSION "9.1")
set(FFMPEG_SHA256 "1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433")
set(FFMPEG_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party")

# ---- Per-ABI FFmpeg settings ----
if(ANDROID_ABI STREQUAL "arm64-v8a")
  set(FF_ARCH aarch64)
  set(FF_CPU armv8-a)
  set(NDK_TRIPLE aarch64-linux-android)
  set(FF_ARCH_FLAGS --enable-neon)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
  set(FF_ARCH arm)
  set(FF_CPU armv7-a)
  set(NDK_TRIPLE armv7a-linux-androideabi)
  set(FF_ARCH_FLAGS --enable-neon)
elseif(ANDROID_ABI STREQUAL "x86")
  set(FF_ARCH x86)
  set(FF_CPU i686)
  set(NDK_TRIPLE i686-linux-android)
  set(FF_ARCH_FLAGS --disable-asm)
elseif(ANDROID_ABI STREQUAL "x86_64")
  set(FF_ARCH x86_64)
  set(FF_CPU x86-64)
  set(NDK_TRIPLE x86_64-linux-android)
  set(FF_ARCH_FLAGS --disable-x86asm)
else()
  message(FATAL_ERROR "Unsupported ANDROID_ABI: ${ANDROID_ABI}")
endif()

# ---- Components kept in FFmpeg (everything else is disabled) ----
set(FF_PROTOCOLS file)
set(FF_MUXERS matroska h264 hevc vvc ivf m4v mpeg1video mpeg2video vc1 mjpeg
              adts ac3 eac3 dts flac mp3 mp2 ogg opus truehd mlp tta wv wav
              srt ass webvtt sup)
set(FF_DEMUXERS matroska mov srt ass webvtt aac ac3 eac3 dts flac mp3 ogg wav h264 hevc)
set(FF_PARSERS h264 hevc aac aac_latm ac3 dca flac mpegaudio opus vorbis vp8 vp9 av1
               mpeg4video mpegvideo)
set(FF_BSFS aac_adtstoasc extract_extradata vp9_superframe av1_frame_merge
            h264_mp4toannexb hevc_mp4toannexb vvc_mp4toannexb av1_metadata)

# Joins a list with commas: a;b;c -> a,b,c
function(join_commas out)
  set(items ${ARGN})
  list(JOIN items "," joined)
  set(${out} "${joined}" PARENT_SCOPE)
endfunction()
join_commas(FF_PROTOCOLS_ARG ${FF_PROTOCOLS})
join_commas(FF_MUXERS_ARG ${FF_MUXERS})
join_commas(FF_DEMUXERS_ARG ${FF_DEMUXERS})
join_commas(FF_PARSERS_ARG ${FF_PARSERS})
join_commas(FF_BSFS_ARG ${FF_BSFS})

# ---- FFmpeg build (LGPL-3.0+)
get_filename_component(NDK_BIN "${CMAKE_C_COMPILER}" DIRECTORY)
set(FF_CC "${NDK_BIN}/${NDK_TRIPLE}${ANDROID_PLATFORM_LEVEL}-clang")

set(FF_DIR "${FFMPEG_ROOT}/${FF_ARCH}")
set(FF_PREFIX "${FF_DIR}/install")
set(FF_LIBS
    "${FF_PREFIX}/lib/libavformat.a"
    "${FF_PREFIX}/lib/libavcodec.a"
    "${FF_PREFIX}/lib/libavutil.a")

find_program(MAKE_PROGRAM NAMES gmake make REQUIRED)
if(DEFINED ENV{FFMPEG_JOBS})
  set(DEFAULT_FFMPEG_JOBS "$ENV{FFMPEG_JOBS}")
else()
  cmake_host_system_information(RESULT DEFAULT_FFMPEG_JOBS QUERY NUMBER_OF_LOGICAL_CORES)
endif()
set(FFMPEG_JOBS "${DEFAULT_FFMPEG_JOBS}" CACHE STRING "Parallel jobs for building FFmpeg")

set(FF_URL "https://ffmpeg.org/releases/ffmpeg-${FFMPEG_VERSION}.tar.xz")
set(FF_HASH URL_HASH SHA256=${FFMPEG_SHA256})

ExternalProject_Add(ffmpeg
  URL "${FF_URL}"
  ${FF_HASH}
  DOWNLOAD_DIR "${FFMPEG_ROOT}/download"
  SOURCE_DIR "${FF_DIR}/src"
  BINARY_DIR "${FF_DIR}/obj"
  INSTALL_DIR "${FF_PREFIX}"
  STAMP_DIR "${FF_DIR}/stamp"
  CONFIGURE_COMMAND
    ${CMAKE_COMMAND} -E env PKG_CONFIG_PATH= "PKG_CONFIG_LIBDIR=${FF_DIR}/.no-pkgconfig"
    <SOURCE_DIR>/configure
      --prefix=<INSTALL_DIR>
      --target-os=android
      --arch=${FF_ARCH}
      --cpu=${FF_CPU}
      --enable-cross-compile
      --cc=${FF_CC}
      --ar=${NDK_BIN}/llvm-ar
      --nm=${NDK_BIN}/llvm-nm
      --ranlib=${NDK_BIN}/llvm-ranlib
      --strip=${NDK_BIN}/llvm-strip
      --enable-static
      --disable-shared
      --enable-version3
      --enable-pic
      --disable-autodetect
      --disable-debug
      --disable-doc
      --disable-programs
      --disable-network
      --disable-avdevice
      --disable-avfilter
      --disable-swscale
      --enable-avutil
      --enable-avcodec
      --enable-avformat
      --disable-swresample
      --enable-zlib
      --disable-everything
      --enable-protocol=${FF_PROTOCOLS_ARG}
      --enable-muxer=${FF_MUXERS_ARG}
      --enable-demuxer=${FF_DEMUXERS_ARG}
      --enable-parser=${FF_PARSERS_ARG}
      --enable-bsf=${FF_BSFS_ARG}
      ${FF_ARCH_FLAGS}
  BUILD_COMMAND ${MAKE_PROGRAM} -j${FFMPEG_JOBS}
  INSTALL_COMMAND ${MAKE_PROGRAM} install
  BUILD_BYPRODUCTS ${FF_LIBS}
  USES_TERMINAL_BUILD TRUE
)

# ---- Single shared library: mkmedia core + JNI ----
add_library(mkmedia SHARED mkmedia_io.c mkmedia_edit.c mkmedia_mux.c mkmedia_jni.c)
add_dependencies(mkmedia ffmpeg)

target_include_directories(mkmedia PRIVATE "${FF_PREFIX}/include")
target_compile_definitions(mkmedia PRIVATE _FILE_OFFSET_BITS=64)
target_compile_options(mkmedia PRIVATE
  -Wall -Wextra -Wno-unused-parameter -Werror=implicit-function-declaration -fvisibility=hidden)
set_target_properties(mkmedia PROPERTIES C_STANDARD 11 C_STANDARD_REQUIRED ON)

target_link_libraries(mkmedia PRIVATE ${FF_LIBS} z m log)
target_link_options(mkmedia PRIVATE
  -Wl,--exclude-libs,ALL
  -Wl,-z,max-page-size=16384)
