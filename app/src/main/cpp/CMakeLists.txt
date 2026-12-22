cmake_minimum_required(VERSION 3.22.1)
project(offlinevoice C CXX)

# ---------------------------------------------------------------------------
# transcribe.cpp: a patched copy in the build folder, so the submodule stays
# exactly what upstream published.
# ---------------------------------------------------------------------------
get_filename_component(ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(UPSTREAM "${ROOT}/third_party/transcribe.cpp")
set(PATCH_FILE "${ROOT}/third_party/patches/transcribe.cpp.patch")
set(ENGINE "${CMAKE_BINARY_DIR}/transcribe.cpp")

if(NOT EXISTS "${UPSTREAM}/CMakeLists.txt")
    message(FATAL_ERROR "transcribe.cpp is missing. Run: git submodule update --init")
endif()
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS
    "${PATCH_FILE}" "${UPSTREAM}/include/transcribe.h")

file(SHA256 "${PATCH_FILE}" PATCH_HASH)
file(SHA256 "${UPSTREAM}/include/transcribe.h" HEADER_HASH)
file(SHA256 "${UPSTREAM}/src/transcribe.cpp" SOURCE_HASH)
set(WANTED "${PATCH_HASH} ${HEADER_HASH} ${SOURCE_HASH}")
set(STAMP "${CMAKE_BINARY_DIR}/engine.stamp")
set(PRESENT "")
if(EXISTS "${STAMP}")
    file(READ "${STAMP}" PRESENT)
endif()
if(NOT PRESENT STREQUAL WANTED)
    file(REMOVE_RECURSE "${ENGINE}")
    file(COPY "${UPSTREAM}/CMakeLists.txt" "${UPSTREAM}/cmake" "${UPSTREAM}/include"
              "${UPSTREAM}/src" "${UPSTREAM}/ggml"
         DESTINATION "${ENGINE}")
    find_program(PATCH_TOOL patch REQUIRED)
    execute_process(
        COMMAND "${PATCH_TOOL}" -p1 --batch --no-backup-if-mismatch -i "${PATCH_FILE}"
        WORKING_DIRECTORY "${ENGINE}"
        RESULT_VARIABLE PATCH_RESULT)
    if(NOT PATCH_RESULT EQUAL 0)
        message(FATAL_ERROR "transcribe.cpp.patch does not apply")
    endif()
    file(WRITE "${STAMP}" "${WANTED}")
endif()

# One CPU module per instruction set; the app picks the best one at run time.
set(TRANSCRIBE_BUILD_SHARED ON CACHE BOOL "" FORCE)
set(TRANSCRIBE_GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_VARIANTS android_armv8.0_1 android_armv8.2_1 android_armv8.2_2 android_armv8.6_1)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(GGML_CPU_VARIANTS sse42 haswell)
else()
    message(FATAL_ERROR "unsupported ABI ${ANDROID_ABI}")
endif()
set(TRANSCRIBE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_INSTALL OFF CACHE BOOL "" FORCE)
# Otherwise ggml writes the abbreviated commit of this repository into its library. How long
# that is depends on the clone, and F-Droid compares its build with the published APK.
set(GIT_EXE "" CACHE FILEPATH "" FORCE)

# Debug builds of the engine are far too slow to use, so it is always optimized.
set(CMAKE_C_FLAGS_DEBUG "-O2 -DNDEBUG")
set(CMAKE_CXX_FLAGS_DEBUG "-O2 -DNDEBUG")
set(CMAKE_C_FLAGS_RELWITHDEBINFO "-O3 -DNDEBUG -g")
set(CMAKE_CXX_FLAGS_RELWITHDEBINFO "-O3 -DNDEBUG -g")
# No absolute build paths in the libraries: builds are reproducible.
add_compile_options("-ffile-prefix-map=${CMAKE_BINARY_DIR}=." "-ffile-prefix-map=${ROOT}=.")
add_link_options(-Wl,--build-id=none -Wl,--gc-sections)

add_subdirectory("${ENGINE}" "${CMAKE_BINARY_DIR}/engine" EXCLUDE_FROM_ALL)
# Upstream derives this from the top-level project, which is us.
target_include_directories(transcribe PUBLIC "${ENGINE}/include")

add_library(offlinevoice SHARED native.cpp)
target_compile_features(offlinevoice PRIVATE cxx_std_17)
target_compile_options(offlinevoice PRIVATE -Wall -Wextra -fvisibility=hidden)
target_link_libraries(offlinevoice PRIVATE transcribe log dl)

foreach(VARIANT ${GGML_CPU_VARIANTS})
    add_dependencies(offlinevoice ggml-cpu-${VARIANT})
    # Next to the other libraries, where the Android build looks for them.
    set_target_properties(ggml-cpu-${VARIANT} PROPERTIES
        LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
endforeach()
