
# For more information about using CMake with Android Studio, read the
# documentation: https://d.android.com/studio/projects/add-native-code.html.
# For more examples on how to use CMake, see https://github.com/android/ndk-samples.

# Sets the minimum CMake version required for this project.
cmake_minimum_required(VERSION 3.22.1)

# Declares the project name. The project name can be accessed via ${ PROJECT_NAME},
# Since this is the top level CMakeLists.txt, the project name is also accessible
# with ${CMAKE_PROJECT_NAME} (both CMake variables are in-sync within the top level
# build script scope).
project("voiceinput")

set(CMAKE_CXX_FLAGS "-O3 -Wall -Wextra -g3")

# Creates and names a library, sets it as either STATIC
# or SHARED, and provides the relative paths to its source code.
# You can define multiple libraries, and CMake builds them for you.
# Gradle automatically packages shared libraries with your APK.
#
# In this top level CMakeLists.txt, ${CMAKE_PROJECT_NAME} is used to define
# the target library name; in the sub-module's CMakeLists.txt, ${PROJECT_NAME}
# is preferred for the same purpose.
#
# In order to load a library into your app from Java/Kotlin, you must call
# System.loadLibrary() and pass the name of the library defined here;
# for GameActivity/NativeActivity derived applications, the same library name must be
# used in the AndroidManifest.xml file.
add_library(${CMAKE_PROJECT_NAME} SHARED
    # List C/C++ source files with relative paths to this CMakeLists.txt.
    voiceinput.cpp
        ggml/whisper.cpp
        ggml/ggml.c
        ggml/ggml-alloc.c
        ggml/ggml-backend.c
        ggml/ggml-quants.c
        jni_common.cpp)

if(ANDROID_ABI STREQUAL armeabi-v7a)
    set_target_properties(${CMAKE_PROJECT_NAME} PROPERTIES COMPILE_FLAGS -mfpu=neon)
endif()


# Specifies libraries CMake should link to your target library. You
# can link libraries from various origins, such as libraries defined in this
# build script, prebuilt third-party libraries, or Android system libraries.
target_link_libraries(${CMAKE_PROJECT_NAME}
    # List libraries link to the target library
    android
    log)

# S1-mini by Superwhisper: pinned llama.cpp with Android CPU variants and Adreno OpenCL.
set(S1_THIRD_PARTY "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
set(S1_OPENCL_HEADERS_DIR "${S1_THIRD_PARTY}/OpenCL-Headers" CACHE PATH "" FORCE)
list(PREPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake")

set(OPENCL_ICD_LOADER_HEADERS_DIR "${S1_OPENCL_HEADERS_DIR}" CACHE PATH "" FORCE)
set(OPENCL_ICD_LOADER_BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(ENABLE_OPENCL_LAYERS OFF CACHE BOOL "" FORCE)
set(ENABLE_OPENCL_LAYERINFO OFF CACHE BOOL "" FORCE)
add_subdirectory("${S1_THIRD_PARTY}/OpenCL-ICD-Loader" "${CMAKE_CURRENT_BINARY_DIR}/opencl-loader")
# The loader is only linked against, never packaged: at run time libOpenCL.so is the phone's driver.
# Drop its version script, or the plugin below would require OPENCL_x.y symbol versions from the driver.
set_target_properties(OpenCL PROPERTIES LINK_FLAGS "")

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_OPENCL ON CACHE BOOL "" FORCE)
set(GGML_OPENCL_EMBED_KERNELS ON CACHE BOOL "" FORCE)
set(GGML_OPENCL_USE_ADRENO_KERNELS ON CACHE BOOL "" FORCE)
add_subdirectory("${S1_THIRD_PARTY}/llama.cpp" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")
# A name ggml does not load by itself, so CPU cleanup never opens the phone's GPU driver.
set_target_properties(ggml-opencl PROPERTIES OUTPUT_NAME s1-opencl)

add_library(s1mini SHARED s1mini_jni.cpp s1mini_fast.cpp)
option(S1_NGRAM_SPECULATION "Experimental S1 ngram-mod target verification" OFF)
if(S1_NGRAM_SPECULATION)
    target_sources(s1mini PRIVATE s1mini_ngram.cpp "${S1_THIRD_PARTY}/llama.cpp/common/ngram-mod.cpp")
    target_include_directories(s1mini PRIVATE "${S1_THIRD_PARTY}/llama.cpp/common")
    target_compile_definitions(s1mini PRIVATE S1_NGRAM_SPECULATION=1)
endif()
target_include_directories(s1mini PRIVATE
    "${S1_THIRD_PARTY}/llama.cpp/include"
    "${S1_THIRD_PARTY}/llama.cpp/ggml/include")
target_link_libraries(s1mini PRIVATE llama ggml android log dl)

# Harper 3.5.0: pinned Rust static library and a UTF-8 JNI boundary.
find_program(HARPER_CARGO cargo HINTS "$ENV{HOME}/.cargo/bin" REQUIRED)
set(HARPER_CRATE "${CMAKE_CURRENT_SOURCE_DIR}/../rust/harper_android")
set(HARPER_TARGET "${CMAKE_CURRENT_BINARY_DIR}/harper-cargo")
set(HARPER_ARCHIVE "${HARPER_TARGET}/aarch64-linux-android/release/libharper_android.a")
get_filename_component(HARPER_NDK_BIN "${CMAKE_C_COMPILER}" DIRECTORY)
add_custom_command(
    OUTPUT "${HARPER_ARCHIVE}"
    COMMAND ${CMAKE_COMMAND} -E env
        "CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=${HARPER_NDK_BIN}/aarch64-linux-android26-clang"
        "CC_aarch64_linux_android=${HARPER_NDK_BIN}/aarch64-linux-android26-clang"
        "AR_aarch64_linux_android=${CMAKE_AR}"
        "CARGO_TARGET_DIR=${HARPER_TARGET}"
        ${HARPER_CARGO} build --locked --release --target aarch64-linux-android
        --manifest-path "${HARPER_CRATE}/Cargo.toml"
    WORKING_DIRECTORY "${HARPER_CRATE}"
    DEPENDS "${HARPER_CRATE}/src/lib.rs" "${HARPER_CRATE}/Cargo.toml"
        "${HARPER_CRATE}/Cargo.lock" "${HARPER_CRATE}/rust-toolchain.toml"
    VERBATIM)
add_custom_target(harper_rust DEPENDS "${HARPER_ARCHIVE}")
add_library(harper_core_android STATIC IMPORTED)
set_target_properties(harper_core_android PROPERTIES IMPORTED_LOCATION "${HARPER_ARCHIVE}")
add_dependencies(harper_core_android harper_rust)
add_library(harper SHARED harper_jni.cpp)
target_link_libraries(harper PRIVATE harper_core_android android log dl m)
# Support Android's 16 KiB page-size devices.
target_link_options(harper PRIVATE "-Wl,-z,max-page-size=16384")
# Redux has a separate static ggml build to avoid ABI/symbol collisions with S1.
include(ExternalProject)
set(REDUX_BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/redux")
ExternalProject_Add(redux_native
    SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/redux"
    BINARY_DIR "${REDUX_BINARY_DIR}"
    CMAKE_ARGS
        "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
        "-DANDROID_ABI=${ANDROID_ABI}"
        "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
        "-DCMAKE_BUILD_TYPE=Release"
        "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
    INSTALL_COMMAND ""
    BUILD_ALWAYS ON
    BUILD_BYPRODUCTS "${REDUX_BINARY_DIR}/libparakeet_redux.so")
add_library(parakeet_redux SHARED IMPORTED)
set_target_properties(parakeet_redux PROPERTIES
    IMPORTED_LOCATION "${REDUX_BINARY_DIR}/libparakeet_redux.so")
add_dependencies(parakeet_redux redux_native)
target_link_libraries(voiceinput parakeet_redux)
add_subdirectory(phonon)

# GGUF speech models: transcribe.cpp brings its own ggml, so it builds as a
# separate project per CPU tier. Kotlin picks the tier before loading a library.
set(TRANSCRIBE_SOURCE "${S1_THIRD_PARTY}/transcribe.cpp")
set(TRANSCRIBE_ARCH_baseline "armv8-a")
# Without i8mm: ggml then drops its faster tinyBLAS kernels.
set(TRANSCRIBE_ARCH_dotprod "armv8.2-a+dotprod+fp16")
foreach(tier baseline dotprod)
    set(TRANSCRIBE_BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/transcribe-${tier}")
    set(TRANSCRIBE_ARCHIVES)
    foreach(archive transcribe ggml ggml-cpu ggml-base)
        list(APPEND TRANSCRIBE_ARCHIVES "${TRANSCRIBE_BINARY_DIR}/lib/lib${archive}.a")
    endforeach()
    ExternalProject_Add(transcribe_${tier}
        SOURCE_DIR "${TRANSCRIBE_SOURCE}"
        BINARY_DIR "${TRANSCRIBE_BINARY_DIR}"
        CMAKE_ARGS
            "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
            "-DANDROID_ABI=${ANDROID_ABI}"
            "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
            "-DCMAKE_BUILD_TYPE=Release"
            "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
            "-DCMAKE_ARCHIVE_OUTPUT_DIRECTORY=${TRANSCRIBE_BINARY_DIR}/lib"
            "-DCMAKE_POSITION_INDEPENDENT_CODE=ON"
            "-DGGML_NATIVE=OFF"
            "-DGGML_CPU_ARM_ARCH=${TRANSCRIBE_ARCH_${tier}}"
            "-DTRANSCRIBE_BUILD_TESTS=OFF"
            "-DTRANSCRIBE_BUILD_EXAMPLES=OFF"
            "-DTRANSCRIBE_INSTALL=OFF"
        INSTALL_COMMAND ""
        BUILD_BYPRODUCTS ${TRANSCRIBE_ARCHIVES})
    add_library(transcribe_cpp_${tier} SHARED transcribe_cpp_jni.cpp)
    add_dependencies(transcribe_cpp_${tier} transcribe_${tier})
    target_include_directories(transcribe_cpp_${tier} PRIVATE "${TRANSCRIBE_SOURCE}/include")
    target_link_libraries(transcribe_cpp_${tier} PRIVATE
        -Wl,--start-group ${TRANSCRIBE_ARCHIVES} -Wl,--end-group android log dl m)
    target_link_options(transcribe_cpp_${tier} PRIVATE
        "-Wl,--exclude-libs,ALL" "-Wl,-Bsymbolic" "-Wl,-z,max-page-size=16384")
endforeach()

# TinyASR: dependency-free Rust library behind its own C API.
set(TINYASR_CRATE "${S1_THIRD_PARTY}/tinyasr")
set(TINYASR_TARGET "${CMAKE_CURRENT_BINARY_DIR}/tinyasr-cargo")
set(TINYASR_ARCHIVE "${TINYASR_TARGET}/aarch64-linux-android/release/libtinyasr.a")
file(GLOB_RECURSE TINYASR_SOURCES CONFIGURE_DEPENDS "${TINYASR_CRATE}/src/*.rs")
add_custom_command(
    OUTPUT "${TINYASR_ARCHIVE}"
    COMMAND ${CMAKE_COMMAND} -E env
        "CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=${HARPER_NDK_BIN}/aarch64-linux-android26-clang"
        "CARGO_TARGET_DIR=${TINYASR_TARGET}"
        ${HARPER_CARGO} build --locked --release --target aarch64-linux-android
        --features c-api --manifest-path "${TINYASR_CRATE}/Cargo.toml"
    # Harper's folder pins the Rust version (rust-toolchain.toml) for both libraries.
    WORKING_DIRECTORY "${HARPER_CRATE}"
    DEPENDS ${TINYASR_SOURCES} "${TINYASR_CRATE}/Cargo.toml" "${TINYASR_CRATE}/Cargo.lock"
        "${HARPER_CRATE}/rust-toolchain.toml"
    VERBATIM)
add_custom_target(tinyasr_rust DEPENDS "${TINYASR_ARCHIVE}")
add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION "${TINYASR_ARCHIVE}")
add_dependencies(tinyasr tinyasr_rust)
add_library(tinyasr_jni SHARED tinyasr_jni.cpp)
target_include_directories(tinyasr_jni PRIVATE "${TINYASR_CRATE}/include")
target_link_libraries(tinyasr_jni PRIVATE tinyasr android log dl m)
target_link_options(tinyasr_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")
