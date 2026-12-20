cmake_minimum_required(VERSION 3.22.1)
project(michi_wave2_usbfs LANGUAGES CXX)
add_library(michi_wave2_usbfs SHARED wave2_usbfs_ring.cpp wave2_usbfs_jni.cpp)
# 16 KB page-size ELF alignment (required for 16 KB devices):
# https://developer.android.com/guide/practices/page-sizes
target_link_options(michi_wave2_usbfs PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384")
target_compile_features(michi_wave2_usbfs PRIVATE cxx_std_17)
target_compile_options(michi_wave2_usbfs PRIVATE
    -Wall -Wextra -Werror -fvisibility=hidden
    "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=/michi/player/cpp"
    "-fdebug-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=/michi/player/cpp"
    "-ffile-prefix-map=${CMAKE_BINARY_DIR}=/michi/build")
target_link_options(michi_wave2_usbfs PRIVATE "-Wl,--build-id=none")

# Explicit locally provisioned experimental dependencies, never fetched by normal builds.
if(DEFINED WAVE2_NATIVE_LOSSLESS_ROOT AND NOT WAVE2_NATIVE_LOSSLESS_ROOT STREQUAL "")
  file(REAL_PATH "${WAVE2_NATIVE_LOSSLESS_ROOT}" lossless_root)
  if(NOT ANDROID_ABI MATCHES "^(arm64-v8a|armeabi-v7a|x86_64|x86)$")
    message(FATAL_ERROR "Unsupported lossless ABI: ${ANDROID_ABI}")
  endif()
  set(lossless_prefix "${lossless_root}/${ANDROID_ABI}")
  if(NOT IS_DIRECTORY "${lossless_prefix}" OR IS_SYMLINK "${lossless_prefix}")
    message(FATAL_ERROR "Missing or linked lossless ABI directory")
  endif()
  # Local, pinned dependency root; reject incomplete staging or ABI/header mismatch.
  foreach(meta complete.txt source-pins.txt source-provenance.txt FLAC-COPYING.Xiph FFmpeg-COPYING.LGPLv2.1)
    if(NOT EXISTS "${lossless_root}/${meta}" OR IS_DIRECTORY "${lossless_root}/${meta}" OR IS_SYMLINK "${lossless_root}/${meta}")
      message(FATAL_ERROR "Incomplete native lossless root: ${meta}")
    endif()
  endforeach()
  file(READ "${WAVE2_NATIVE_LOSSLESS_ROOT}/complete.txt" lossless_complete)
  file(READ "${WAVE2_NATIVE_LOSSLESS_ROOT}/source-pins.txt" lossless_pins)
  if(NOT lossless_complete STREQUAL "michi-wave2-lossless-v1\n" OR NOT lossless_pins STREQUAL "FLAC 1507800de4b70e21be71f38caa0d9079d0bc6e45\nFFmpeg db69d06eeeab4f46da15030a80d539efb4503ca8\nAPI 31\n")
    message(FATAL_ERROR "Native lossless candidate source pins differ")
  endif()
  include("${CMAKE_CURRENT_LIST_DIR}/wave2_verify_native_archive.cmake")
  function(wave2_verify_manifest manifest category)
    if(NOT EXISTS "${lossless_prefix}/${manifest}" OR IS_DIRECTORY "${lossless_prefix}/${manifest}" OR IS_SYMLINK "${lossless_prefix}/${manifest}")
      message(FATAL_ERROR "Missing or linked native manifest: ${manifest}")
    endif()
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${lossless_prefix}/${manifest}")
    file(STRINGS "${lossless_prefix}/${manifest}" entries)
    set(paths "")
    foreach(entry IN LISTS entries)
      if(NOT entry MATCHES "^([0-9a-f]+)  (${category}/[A-Za-z0-9_./+-]+)$")
        message(FATAL_ERROR "Invalid native lossless hash record")
      endif()
      set(expected "${CMAKE_MATCH_1}")
      set(rel "${CMAKE_MATCH_2}")
      string(LENGTH "${expected}" hash_length)
      if(NOT hash_length EQUAL 64 OR rel MATCHES "(^|/)\\.\\.(/|$)" OR rel IN_LIST paths OR NOT EXISTS "${lossless_prefix}/${rel}" OR IS_DIRECTORY "${lossless_prefix}/${rel}" OR IS_SYMLINK "${lossless_prefix}/${rel}")
        message(FATAL_ERROR "Invalid native lossless manifest path ${rel}")
      endif()
      file(REAL_PATH "${lossless_prefix}/${rel}" resolved)
      if(NOT resolved STREQUAL "${lossless_prefix}/${rel}")
        message(FATAL_ERROR "Linked or noncanonical native input ${rel}")
      endif()
      set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${lossless_prefix}/${rel}")
      file(SHA256 "${lossless_prefix}/${rel}" actual)
      if(NOT actual STREQUAL expected)
        message(FATAL_ERROR "Native lossless digest mismatch ${rel}")
      endif()
      list(APPEND paths "${rel}")
    endforeach()
    list(SORT paths)
    if(category STREQUAL "lib")
      if(NOT paths STREQUAL "lib/libFLAC.a;lib/libavcodec.a;lib/libavutil.a")
        message(FATAL_ERROR "Unexpected archive set")
      endif()
    else()
      file(GLOB_RECURSE headers RELATIVE "${lossless_prefix}" "${lossless_prefix}/include/*")
      list(SORT headers)
      if(NOT paths OR NOT paths STREQUAL headers)
        message(FATAL_ERROR "Incomplete header inventory")
      endif()
    endif()
  endfunction()
  wave2_verify_manifest(archives.sha256 lib)
  wave2_verify_manifest(headers.sha256 include)
  foreach(header FLAC/stream_decoder.h libavcodec/avcodec.h libavutil/samplefmt.h libavutil/mem.h)
    if(NOT EXISTS "${lossless_prefix}/include/${header}")
      message(FATAL_ERROR "Required lossless header missing: ${header}")
    endif()
  endforeach()
  foreach(archive libFLAC.a libavcodec.a libavutil.a)
    wave2_verify_native_archive("${lossless_prefix}/lib/${archive}" "${ANDROID_ABI}")
  endforeach()
  add_library(michi_wave2_lossless SHARED wave2_lossless_jni.cpp)
  # 16 KB page-size ELF alignment (required for 16 KB devices):
  # https://developer.android.com/guide/practices/page-sizes
  target_link_options(michi_wave2_lossless PRIVATE
      "-Wl,-z,max-page-size=16384"
      "-Wl,-z,common-page-size=16384")
  target_compile_features(michi_wave2_lossless PRIVATE cxx_std_17)
  target_include_directories(michi_wave2_lossless PRIVATE "${lossless_prefix}/include")
  target_compile_options(michi_wave2_lossless PRIVATE
      -Wall -Wextra -fvisibility=hidden
      "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=/michi/player/cpp"
      "-fdebug-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=/michi/player/cpp"
      "-ffile-prefix-map=${CMAKE_BINARY_DIR}=/michi/build")
  target_link_options(michi_wave2_lossless PRIVATE "-Wl,--build-id=none")
  target_link_libraries(michi_wave2_lossless PRIVATE
    "${lossless_prefix}/lib/libFLAC.a" "${lossless_prefix}/lib/libavcodec.a"
    "${lossless_prefix}/lib/libavutil.a" m z log)
endif()
