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
target_link_libraries(proxy_tests PRIVATE wkemproxy_core user32 "$ENV{WindowsSdkDir}Lib/$ENV{WindowsSDKLibVersion}um/x86/dinput8.lib")

add_library(dinput8 SHARED src/dllmain.cpp src/dinput8_exports.cpp src/dinput8.def)
target_link_libraries(dinput8 PRIVATE wkemproxy_core)

configure_file(wkemproxy.ini ${CMAKE_BINARY_DIR}/wkemproxy.ini COPYONLY)
