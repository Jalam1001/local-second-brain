# Native part of Local Second Brain: llama.cpp for the local language model (answers and photo descriptions).
cmake_minimum_required(VERSION 3.22.1)
project(lsb_llm C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)
# llama.cpp is pinned to one release tag, and the build stops if that tag ever points at another commit.
set(LLAMA_CPP_TAG "b13468")
set(LLAMA_CPP_COMMIT "87a9305f08205364d0b1c3fcee77ef72f6477501")
FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        ${LLAMA_CPP_TAG}
    GIT_SHALLOW    TRUE
)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
# The image part of vision models (mtmd), built on its own without the rest of the tools.
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Dot-product instructions: every phone this release targets has them (Cortex-A55/A76/A77 and newer).
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

FetchContent_MakeAvailable(llama_cpp)
find_package(Git REQUIRED)
execute_process(COMMAND ${GIT_EXECUTABLE} rev-parse HEAD WORKING_DIRECTORY ${llama_cpp_SOURCE_DIR}
    OUTPUT_VARIABLE LLAMA_CPP_HEAD OUTPUT_STRIP_TRAILING_WHITESPACE)
if(NOT LLAMA_CPP_HEAD STREQUAL LLAMA_CPP_COMMIT)
    message(FATAL_ERROR "llama.cpp ${LLAMA_CPP_TAG} is at ${LLAMA_CPP_HEAD}, expected ${LLAMA_CPP_COMMIT}")
endif()

add_library(lsb_llm SHARED lsb_llm.cpp lsb_core.cpp lsb_av.cpp)
# lsb_av.cpp: WeMM's sound and video steps (wemm/, from Tencent's runner) and llama.cpp's bundled JSON reader.
target_include_directories(lsb_llm PRIVATE ${llama_cpp_SOURCE_DIR}/tools/mtmd ${CMAKE_CURRENT_SOURCE_DIR}/wemm ${llama_cpp_SOURCE_DIR}/vendor)
target_link_libraries(lsb_llm PRIVATE mtmd llama ggml android log)
target_compile_options(lsb_llm PRIVATE -Wno-deprecated-declarations)

# TinyASR (v0.5.0): Telegram's speech-to-text library (Rust, Apache-2.0), built with cargo for this phone type from the
# sources Gradle fetched and checked (app/android/tinyasr/sources.txt), and linked into its own small library.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(TINYASR_RUST_TARGET "aarch64-linux-android")
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(TINYASR_RUST_TARGET "x86_64-linux-android")
else()
    message(FATAL_ERROR "TinyASR: no Rust target for ${ANDROID_ABI}")
endif()
if(NOT TINYASR_SRC OR NOT EXISTS "${TINYASR_SRC}/Cargo.toml")
    message(FATAL_ERROR "TinyASR sources not found at '${TINYASR_SRC}' (Gradle's fetchTinyasr task puts them there)")
endif()
find_program(CARGO_EXE cargo HINTS "$ENV{CARGO_HOME}/bin" "$ENV{HOME}/.cargo/bin" REQUIRED)
find_program(RUSTUP_EXE rustup HINTS "$ENV{CARGO_HOME}/bin" "$ENV{HOME}/.cargo/bin")
set(TINYASR_TARGET_DIR "${CMAKE_BINARY_DIR}/tinyasr-cargo")
set(TINYASR_LIB "${TINYASR_TARGET_DIR}/${TINYASR_RUST_TARGET}/release/libtinyasr.a")
if(RUSTUP_EXE)
    execute_process(COMMAND ${RUSTUP_EXE} target add ${TINYASR_RUST_TARGET} RESULT_VARIABLE TINYASR_RUSTUP_RC)
endif()
file(GLOB_RECURSE TINYASR_RS "${TINYASR_SRC}/src/*.rs")
add_custom_command(
    OUTPUT ${TINYASR_LIB}
    COMMAND ${CMAKE_COMMAND} -E env --unset=RUSTFLAGS ${CARGO_EXE} build --release --locked --features c-api
            --target ${TINYASR_RUST_TARGET} --manifest-path ${TINYASR_SRC}/Cargo.toml --target-dir ${TINYASR_TARGET_DIR}
    DEPENDS ${TINYASR_RS} ${TINYASR_SRC}/Cargo.toml
    COMMENT "cargo build tinyasr for ${TINYASR_RUST_TARGET}"
    VERBATIM)
add_custom_target(tinyasr_rust DEPENDS ${TINYASR_LIB})
add_library(tinyasr_static STATIC IMPORTED)
set_target_properties(tinyasr_static PROPERTIES IMPORTED_LOCATION ${TINYASR_LIB})
add_dependencies(tinyasr_static tinyasr_rust)

add_library(lsb_asr SHARED lsb_asr.cpp)
target_include_directories(lsb_asr PRIVATE ${TINYASR_SRC}/include)
add_dependencies(lsb_asr tinyasr_rust)
target_link_libraries(lsb_asr PRIVATE tinyasr_static android log dl m)
