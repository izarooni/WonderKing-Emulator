#pragma once

#include <cstdint>
#include <string>

struct GameState {
    bool inGame = false;
    std::string name; // as stored by the client, in the system code page
    int level = 0;    // 0 if unknown
    int server = 0;   // from 0
    int channel = 0;  // from 1
};

// false for the login server and anything that is not a channel port
bool channelFromPort(uint16_t port, int& server, int& channel);

// Safe to call from any thread and at any time, including before the client has unpacked itself
GameState readGameState();
