cmake_minimum_required(VERSION 3.22)
project(kothika_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)

set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp)

# whisper.cpp as shared libraries. ggml builds one CPU backend per Android CPU generation
# (libggml-cpu-android_armv8.0_1.so, ..._armv8.2_2.so, ...) and picks the best one at runtime,
# so old phones get a safe build and newer ones get the fast instructions.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)

# Always optimise. whisper.cpp is unusably slow at -O0, and AGP builds debug variants with
# CMAKE_BUILD_TYPE=Debug whatever we pass, so set the flags directly (last -O wins).
add_compile_options(-O3)
add_compile_definitions(NDEBUG)

add_subdirectory(${WHISPER_DIR} whisper.cpp)

add_library(kothika_whisper SHARED whisper_jni.cpp)
target_link_libraries(kothika_whisper PRIVATE whisper ggml log)
