#pragma once

#include <Windows.h>
#include <cstdint>
#include <string>

#include "game_state.h"

struct Presence {
    std::string details, state;

    bool operator==(const Presence& o) const { return details == o.details && state == o.state; }
};

Presence describe(const GameState& game);

std::string toUtf8(const std::string& text);
std::string jsonEscape(const std::string& utf8);

// Speaks Discord's local IPC protocol: frames of u32 opcode, u32 length, JSON
class DiscordClient {
public:
    explicit DiscordClient(std::string clientId, std::string pipePrefix = "\\\\.\\pipe\\discord-ipc-");
    ~DiscordClient();

    DiscordClient(const DiscordClient&) = delete;
    DiscordClient& operator=(const DiscordClient&) = delete;

    bool connected() const { return pipe != INVALID_HANDLE_VALUE; }
    bool connect();
    // answers pings and notices a closed connection
    void poll();
    bool setActivity(const Presence& presence, int64_t startTime, const std::string& image, const std::string& imageText);

private:
    bool write(uint32_t opcode, const std::string& json);
    bool read(void* out, uint32_t size);
    void close();

    std::string clientId, pipePrefix;
    HANDLE pipe = INVALID_HANDLE_VALUE;
    uint32_t nonce = 0;
};

// Started once from DllMain; runs until the process ends
void startDiscordPresence(HMODULE self);
