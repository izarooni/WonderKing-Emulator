#pragma once

#include <Windows.h>

// Gives mouse and keyboard to the console while it is open, and to the game otherwise
namespace input {
    // Call on any thread once the game window exists; hooks messages, key state functions and DirectInput
    void install(HWND window, int toggleKey);
    bool consoleOpen();
    void setConsoleOpen(bool open);
    // how often the console has been opened
    unsigned openings();
    // Call after ImGui has processed a frame
    void frameDone();
}
