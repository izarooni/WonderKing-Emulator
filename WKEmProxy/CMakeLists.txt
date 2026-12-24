cmake_minimum_required(VERSION 3.20)
project(WKEmProxy LANGUAGES CXX)

if(NOT CMAKE_SIZEOF_VOID_P EQUAL 4)
    message(FATAL_ERROR "The client is 32-bit: configure with the x86 tools (see build.bat)")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
add_compile_definitions(WIN32_LEAN_AND_MEAN NOMINMAX _CRT_SECURE_NO_WARNINGS)
add_compile_options(/W4 /utf-8)

add_library(wkemproxy_core STATIC
    src/config.cpp
    src/discord_presence.cpp
    src/game_state.cpp)
target_include_directories(wkemproxy_core PUBLIC src)

# c_dfDIMouse and c_dfDIKeyboard come from the SDK's static data
add_executable(proxy_tests tests/proxy_tests.cpp)
target_link_libraries(proxy_tests PRIVATE wkemproxy_core user32 ws2_32 "$ENV{WindowsSdkDir}Lib/$ENV{WindowsSDKLibVersion}um/x86/dinput8.lib")

# --- console and bridge ---
option(CONSOLE_CONNECTION "Compile the console connection, see src/build_options.h" ON)
add_library(wkemproxy_third_party STATIC
    third_party/imgui/imgui.cpp
    third_party/imgui/imgui_draw.cpp
    third_party/imgui/imgui_tables.cpp
    third_party/imgui/imgui_widgets.cpp
    third_party/imgui/backends/imgui_impl_dx9.cpp
    third_party/imgui/backends/imgui_impl_win32.cpp
    third_party/detours/detours.cpp
    third_party/detours/disasm.cpp
    third_party/detours/modules.cpp)
target_include_directories(wkemproxy_third_party SYSTEM PUBLIC third_party/imgui third_party/detours)
target_compile_definitions(wkemproxy_third_party PUBLIC IMGUI_DISABLE_OBSOLETE_FUNCTIONS IMGUI_IMPL_WIN32_DISABLE_GAMEPAD)
set_target_properties(wkemproxy_third_party PROPERTIES COMPILE_OPTIONS "/W0")

add_library(wkemproxy_console STATIC
    src/console/bridge.cpp
    src/console/console.cpp
    src/console/game.cpp
    src/console/input.cpp
    src/console/json.cpp
    src/console/log.cpp
    src/console/packet_log.cpp
    src/console/render.cpp
    src/console/ui.cpp)
target_include_directories(wkemproxy_console PUBLIC src src/console)
target_compile_definitions(wkemproxy_console PUBLIC WKEM_CONSOLE_CONNECTION=$<BOOL:${CONSOLE_CONNECTION}>)
target_link_libraries(wkemproxy_console PUBLIC wkemproxy_core wkemproxy_third_party user32 gdi32 imm32 ws2_32)

# --- the DLL ---
add_library(dinput8 SHARED src/dllmain.cpp src/dinput8_exports.cpp src/direct3d_hook.cpp src/domain_hook.cpp src/dinput8.def)
target_link_libraries(dinput8 PRIVATE wkemproxy_core wkemproxy_console ws2_32)

# Runs the DLL in a process of its own that never touches the game. Fixed at an address away from 0x400000, where the
# tests can put a copy of the unpacked client.
add_executable(console_tests tests/console_tests.cpp)
target_link_libraries(console_tests PRIVATE wkemproxy_console)
target_link_options(console_tests PRIVATE /BASE:0x20000000 /FIXED /DYNAMICBASE:NO)

# everything that belongs next to the DLL
foreach(file wkemproxy.ini wkemproxy_packets.txt)
    configure_file(${file} ${CMAKE_BINARY_DIR}/${file} COPYONLY)
endforeach()
