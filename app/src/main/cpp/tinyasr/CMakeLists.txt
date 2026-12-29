# Builds the vendored Rust library with cargo and wraps it in libtinyasr_jni.so
find_program(CARGO_EXECUTABLE cargo HINTS "$ENV{CARGO_HOME}/bin" "$ENV{HOME}/.cargo/bin" "$ENV{USERPROFILE}/.cargo/bin"
    NO_CMAKE_FIND_ROOT_PATH)
if (NOT CARGO_EXECUTABLE)
    message(FATAL_ERROR "cargo not found: tinyasr needs Rust 1.85 or newer (https://rustup.rs)")
endif ()

set(TINYASR_CARGO_ARGS build --release --locked --offline --lib --features c-api)
set(TINYASR_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/cargo")
if (ANDROID)
    if (ANDROID_ABI STREQUAL "arm64-v8a")
        set(TINYASR_TRIPLE aarch64-linux-android)
    elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
        # The 32-bit kernels are NEON assembly, which the plain armv7 target does not enable
        set(TINYASR_TRIPLE thumbv7neon-linux-androideabi)
    elseif (ANDROID_ABI STREQUAL "x86_64")
        set(TINYASR_TRIPLE x86_64-linux-android)
    else ()
        message(FATAL_ERROR "tinyasr: unsupported ABI ${ANDROID_ABI}")
    endif ()
    list(APPEND TINYASR_CARGO_ARGS --target ${TINYASR_TRIPLE})

    # Without rustup (e.g. a distribution's Rust) the target must already be there
    find_program(RUSTUP_EXECUTABLE rustup HINTS "$ENV{CARGO_HOME}/bin" "$ENV{HOME}/.cargo/bin" "$ENV{USERPROFILE}/.cargo/bin"
        NO_CMAKE_FIND_ROOT_PATH)
    if (RUSTUP_EXECUTABLE)
        # Gradle configures the ABIs in parallel, but rustup must install one target at a time
        file(LOCK "${CMAKE_CURRENT_LIST_DIR}/rust/.rustup.lock" GUARD FILE TIMEOUT 600)
        execute_process(
            COMMAND "${RUSTUP_EXECUTABLE}" target list --installed
            WORKING_DIRECTORY "${CMAKE_CURRENT_LIST_DIR}/rust"
            OUTPUT_VARIABLE TINYASR_INSTALLED_TARGETS
        )
        if (NOT TINYASR_INSTALLED_TARGETS MATCHES "(^|\n)${TINYASR_TRIPLE}(\n|$)")
            execute_process(
                COMMAND "${RUSTUP_EXECUTABLE}" target add ${TINYASR_TRIPLE}
                WORKING_DIRECTORY "${CMAKE_CURRENT_LIST_DIR}/rust"
                RESULT_VARIABLE TINYASR_RUSTUP_RESULT
            )
            if (NOT TINYASR_RUSTUP_RESULT EQUAL 0)
                message(FATAL_ERROR "Cannot install the Rust target ${TINYASR_TRIPLE}")
            endif ()
        endif ()
    endif ()
endif ()
set(TINYASR_LIB "${TINYASR_TARGET_DIR}/${TINYASR_TRIPLE}/release/libtinyasr.a")

file(GLOB_RECURSE TINYASR_RUST_SOURCES CONFIGURE_DEPENDS "${CMAKE_CURRENT_LIST_DIR}/rust/src/*.rs")
add_custom_command(
    OUTPUT "${TINYASR_LIB}"
    COMMAND "${CARGO_EXECUTABLE}" ${TINYASR_CARGO_ARGS} --target-dir "${TINYASR_TARGET_DIR}"
    WORKING_DIRECTORY "${CMAKE_CURRENT_LIST_DIR}/rust"
    DEPENDS ${TINYASR_RUST_SOURCES} rust/Cargo.toml rust/Cargo.lock
    COMMENT "Building tinyasr ${TINYASR_TRIPLE} (if it fails: rustup target add ${TINYASR_TRIPLE})"
    VERBATIM
)
add_custom_target(tinyasr_rust DEPENDS "${TINYASR_LIB}")

add_library(tinyasr_jni SHARED tinyasr_jni.cpp)
add_dependencies(tinyasr_jni tinyasr_rust)
target_include_directories(tinyasr_jni PRIVATE rust/include)
target_compile_features(tinyasr_jni PRIVATE cxx_std_17)
target_compile_options(tinyasr_jni PRIVATE -fvisibility=hidden)
target_link_libraries(tinyasr_jni PRIVATE "${TINYASR_LIB}" ${CMAKE_DL_LIBS} m)
if (ANDROID)
    target_link_libraries(tinyasr_jni PRIVATE log)
endif ()
target_link_options(tinyasr_jni PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
