cmake_minimum_required(VERSION 3.22.1)
project(cryp_vault_native LANGUAGES C)

if(NOT DEFINED CRYP_LIBSODIUM_DIR)
    set(CRYP_LIBSODIUM_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../native/libsodium/src/libsodium-1.0.20")
endif()

set(SODIUM_SRC_ROOT "${CRYP_LIBSODIUM_DIR}/src/libsodium")
set(SODIUM_INC_DIR "${SODIUM_SRC_ROOT}/include")

if(NOT EXISTS "${SODIUM_INC_DIR}/sodium.h")
    message(FATAL_ERROR
            "libsodium 1.0.20 nao encontrada em '${CRYP_LIBSODIUM_DIR}'. "
            "Execute ./scripts/fetch_libsodium.ps1 (Windows) ou ./scripts/fetch_libsodium.sh (Linux/macOS) "
            "para baixar e validar o SHA-256 oficial antes de compilar.")
endif()

# Gera sodium/version.h deterministico para libsodium 1.0.20 (sem depender de autoconf)
set(GENERATED_INC_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated_include")
file(MAKE_DIRECTORY "${GENERATED_INC_DIR}/sodium")
set(VERSION "1.0.20")
set(SODIUM_LIBRARY_VERSION_MAJOR 26)
set(SODIUM_LIBRARY_VERSION_MINOR 2)
set(SODIUM_LIBRARY_MINIMAL_DEF "/* #undef SODIUM_LIBRARY_MINIMAL */")
configure_file(
        "${SODIUM_INC_DIR}/sodium/version.h.in"
        "${GENERATED_INC_DIR}/sodium/version.h"
        @ONLY
)

# Coleta todos os fontes C oficiais da libsodium 1.0.20 (guards #ifdef internos por arquitetura).
# O linker com --gc-sections remove automaticamente todas as funcoes nao usadas do .so final.
file(GLOB_RECURSE SODIUM_SOURCES CONFIGURE_DEPENDS "${SODIUM_SRC_ROOT}/*.c")

if(NOT SODIUM_SOURCES)
    message(FATAL_ERROR "Nenhum arquivo .c da libsodium encontrado em '${SODIUM_SRC_ROOT}'.")
endif()

add_library(sodium_static STATIC ${SODIUM_SOURCES})
target_include_directories(sodium_static
        PUBLIC
        "${GENERATED_INC_DIR}"
        "${GENERATED_INC_DIR}/sodium"
        "${SODIUM_INC_DIR}"
        "${SODIUM_INC_DIR}/sodium"
)
target_compile_definitions(sodium_static PRIVATE
        CONFIGURED=1
        SODIUM_STATIC=1
        NATIVE_LITTLE_ENDIAN=1
        HAVE_PTHREAD=1
        HAVE_ATOMIC_OPS=1
        HAVE_POSIX_MEMALIGN=1
        HAVE_SYS_MMAN_H=1
        HAVE_MMAP=1
        HAVE_MPROTECT=1
        HAVE_MLOCK=1
        HAVE_MADVISE=1
        HAVE_GETPID=1
        HAVE_RAISE=1
        HAVE_SYS_RANDOM_H=1
        HAVE_GETRANDOM=1
        HAVE_WEAK_SYMBOLS=1
        HAVE_STDINT_H=1
        HAVE_INTTYPES_H=1
        HAVE_UNISTD_H=1
)
target_compile_options(sodium_static PRIVATE
        -O2
        -fPIC
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
        -fstack-protector-strong
        -D_FORTIFY_SOURCE=2
        -Wno-unused-function
        -Wno-unused-variable
        -Wno-unknown-pragmas
)

add_library(cryp_vault_jni SHARED
        cryp_vault_jni.c
)
target_include_directories(cryp_vault_jni PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}"
)
target_compile_definitions(cryp_vault_jni PRIVATE
        SODIUM_STATIC=1
)
target_compile_options(cryp_vault_jni PRIVATE
        -std=c99
        -O2
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
        -fstack-protector-strong
        -D_FORTIFY_SOURCE=2
        -Wall
        -Wextra
        -Werror
        -Wconversion
)
target_link_options(cryp_vault_jni PRIVATE
        -Wl,--gc-sections
        -Wl,-z,relro
        -Wl,-z,now
        -Wl,-z,noexecstack
        -Wl,-z,max-page-size=16384
)
target_link_libraries(cryp_vault_jni PRIVATE
        sodium_static
)
