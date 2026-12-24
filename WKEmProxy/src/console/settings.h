#pragma once

#include <string>

#include "build_options.h"

struct ConsoleSettings {
    bool enabled = true;
    int toggleKey = 0xC0; // VK_OEM_3, the ~ key on US keyboards
    bool logFile = true;
#if WKEM_CONSOLE_CONNECTION
    bool bridgeEnabled = false;
    int bridgePort = 47800;
#endif

    // missing files or keys leave the defaults
    static ConsoleSettings load(const std::string& iniPath);
};
