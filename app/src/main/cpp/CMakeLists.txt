cmake_minimum_required(VERSION 3.22.1)
project(zapret_native LANGUAGES C ASM)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_EXTENSIONS ON)

# Android 15/16 16 KB page-size alignment for all shared libraries
set(PAGE_ALIGN_LDFLAGS "-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384")

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(ABI_EXTRA_CFLAGS "-mfpu=neon")
else()
    set(ABI_EXTRA_CFLAGS "")
endif()

# ==============================================================================
# 1. hev-socks5-tunnel (libhev-socks5-tunnel.so)
#    Includes vendored yaml, lwip, hev-task-system, hev-socks5-core
# ==============================================================================
set(HEV_DIR "${CMAKE_CURRENT_SOURCE_DIR}/hev-socks5-tunnel")

# --- libyaml (static) ---
file(GLOB_RECURSE YAML_SRCS "${HEV_DIR}/third-part/yaml/src/*.c")
add_library(hev_yaml STATIC ${YAML_SRCS})
target_include_directories(hev_yaml PUBLIC
    "${HEV_DIR}/third-part/yaml/src"
    "${HEV_DIR}/third-part/yaml/include"
)
target_compile_definitions(hev_yaml PRIVATE
    YAML_VERSION_MAJOR=0
    YAML_VERSION_MINOR=2
    YAML_VERSION_PATCH=5
    YAML_VERSION_STRING="0.2.5"
)
target_compile_options(hev_yaml PRIVATE -O2 -fno-stack-clash-protection -Wno-unused-parameter ${ABI_EXTRA_CFLAGS})

# --- liblwip (static) ---
file(GLOB_RECURSE LWIP_SRCS "${HEV_DIR}/third-part/lwip/src/*.c")
list(FILTER LWIP_SRCS EXCLUDE REGEX ".*/ports/win32/.*")
add_library(hev_lwip STATIC ${LWIP_SRCS})
target_include_directories(hev_lwip PUBLIC
    "${HEV_DIR}/third-part/lwip/src/include"
    "${HEV_DIR}/third-part/lwip/src/ports/include"
)
target_compile_definitions(hev_lwip PRIVATE
    FD_SET_DEFINED
    SOCKLEN_T_DEFINED
)
target_compile_options(hev_lwip PRIVATE -O2 -fno-stack-clash-protection -Wno-unused-parameter ${ABI_EXTRA_CFLAGS})

# --- libhev-task-system (static) ---
# Note: Only compile *.c and the single top-level assembly wrapper hev-task-execute.S
# (arch/*/*.s are #included by hev-task-execute.S and must not be compiled standalone).
file(GLOB_RECURSE HEV_TASK_C_SRCS "${HEV_DIR}/third-part/hev-task-system/src/*.c")
list(FILTER HEV_TASK_C_SRCS EXCLUDE REGEX ".*/sys/windows/.*")
set(HEV_TASK_ASM_SRCS "${HEV_DIR}/third-part/hev-task-system/src/kern/task/hev-task-execute.S")
add_library(hev_task_system STATIC ${HEV_TASK_C_SRCS} ${HEV_TASK_ASM_SRCS})
target_include_directories(hev_task_system PUBLIC
    "${HEV_DIR}/third-part/hev-task-system/src"
    "${HEV_DIR}/third-part/hev-task-system/include"
)
target_compile_definitions(hev_task_system PRIVATE
    ENABLE_STACK_OVERFLOW_DETECTION
    ENABLE_IO_SPLICE_SYSCALL
    CONFIG_STACK_BACKEND=STACK_MMAP
    CONFIG_STACK_OVERFLOW_DETECTION=1
    CONFIG_MEMALLOC_SLICE_ALIGN=16
    CONFIG_MEMALLOC_SLICE_MAX_SIZE=4096
    CONFIG_MEMALLOC_SLICE_MAX_COUNT=1000
    CONFIG_SCHED_CLOCK=CLOCK_NONE
    CONFIG_SCHED_IO_POLL_INTERVAL=50000
)
target_compile_options(hev_task_system PRIVATE -O2 -fno-stack-clash-protection -fvisibility=hidden ${ABI_EXTRA_CFLAGS})

# --- libhev-socks5-tunnel (shared JNI) ---
file(GLOB_RECURSE HEV_TUN_SRCS "${HEV_DIR}/src/*.c")
list(FILTER HEV_TUN_SRCS EXCLUDE REGEX ".*/hev-wintun\\.c$")
list(FILTER HEV_TUN_SRCS EXCLUDE REGEX ".*/hev-tunnel-windows\\.c$")
add_library(hev-socks5-tunnel SHARED ${HEV_TUN_SRCS})
target_include_directories(hev-socks5-tunnel PRIVATE
    "${HEV_DIR}/src"
    "${HEV_DIR}/src/misc"
    "${HEV_DIR}/src/core/include"
    "${HEV_DIR}/third-part/yaml/include"
    "${HEV_DIR}/third-part/lwip/src/include"
    "${HEV_DIR}/third-part/lwip/src/ports/include"
    "${HEV_DIR}/third-part/hev-task-system/include"
)
target_compile_definitions(hev-socks5-tunnel PRIVATE
    ANDROID
    ENABLE_LIBRARY
    FD_SET_DEFINED
    SOCKLEN_T_DEFINED
    COMMIT_ID="7e0a318"
    PKGNAME=com/zapretmobile/app/nativebridge
    CLSNAME=HevTunnelNative
)
target_compile_options(hev-socks5-tunnel PRIVATE -O2 -fno-stack-clash-protection -Wno-unused-parameter ${ABI_EXTRA_CFLAGS})
target_link_libraries(hev-socks5-tunnel PRIVATE hev_yaml hev_lwip hev_task_system log)
set_target_properties(hev-socks5-tunnel PROPERTIES LINK_FLAGS "${PAGE_ALIGN_LDFLAGS}")

# ==============================================================================
# 2. ByeDPI / ciadpi (libbyedpi.so for VPN + libbyedpi_tester.so for StrategyTester)
#    Isolated global state via -fvisibility=hidden and -Wl,-Bsymbolic so
#    StrategyTester can probe presets without disturbing the active VPN instance.
# ==============================================================================
set(BYEDPI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/byedpi")
set(BYEDPI_SRCS
    "${BYEDPI_DIR}/packets.c"
    "${BYEDPI_DIR}/main.c"
    "${BYEDPI_DIR}/conev.c"
    "${BYEDPI_DIR}/proxy.c"
    "${BYEDPI_DIR}/desync.c"
    "${BYEDPI_DIR}/mpool.c"
    "${BYEDPI_DIR}/extend.c"
    "${CMAKE_CURRENT_SOURCE_DIR}/byedpi_jni.c"
)

# --- Main VPN ciadpi library ---
add_library(byedpi SHARED ${BYEDPI_SRCS})
target_include_directories(byedpi PRIVATE "${BYEDPI_DIR}")
target_compile_definitions(byedpi PRIVATE
    _DEFAULT_SOURCE
    ZAPRET_MOBILE_JNI
)
target_compile_options(byedpi PRIVATE
    -O2 -std=gnu11 -fvisibility=hidden -Wall -Wno-unused -Wno-unused-parameter ${ABI_EXTRA_CFLAGS}
)
target_link_libraries(byedpi PRIVATE log)
set_target_properties(byedpi PROPERTIES
    LINK_FLAGS "${PAGE_ALIGN_LDFLAGS} -Wl,-Bsymbolic"
)

# --- Isolated StrategyTester ciadpi library ---
add_library(byedpi_tester SHARED ${BYEDPI_SRCS})
target_include_directories(byedpi_tester PRIVATE "${BYEDPI_DIR}")
target_compile_definitions(byedpi_tester PRIVATE
    _DEFAULT_SOURCE
    ZAPRET_MOBILE_JNI
    BYEDPI_JNI_CLASS_TESTER
)
target_compile_options(byedpi_tester PRIVATE
    -O2 -std=gnu11 -fvisibility=hidden -Wall -Wno-unused -Wno-unused-parameter ${ABI_EXTRA_CFLAGS}
)
target_link_libraries(byedpi_tester PRIVATE log)
set_target_properties(byedpi_tester PROPERTIES
    LINK_FLAGS "${PAGE_ALIGN_LDFLAGS} -Wl,-Bsymbolic"
)
