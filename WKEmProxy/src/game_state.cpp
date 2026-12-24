#include "game_state.h"

#include <Windows.h>
#include <cstring>

namespace {
    constexpr uintptr_t kImageBase = 0x400000;
    constexpr uintptr_t kCharacterName = 0x990CB8; // char[20]
    constexpr uintptr_t kPort = 0x94B468;          // u16, [004C24F0]
    constexpr uintptr_t kPlayer = 0xA8859C;        // local player object pointer
    constexpr uintptr_t kPlayerLevel = 46820;

    constexpr int kFirstChannelPort = 10002;
    constexpr int kChannelsPerServer = 15;

    bool copyMemory(void* out, uintptr_t address, size_t size) {
        __try {
            memcpy(out, reinterpret_cast<const void*>(address), size);
            return true;
        } __except (EXCEPTION_EXECUTE_HANDLER) {
            return false;
        }
    }

    // only the client's image is large enough to contain the addresses above
    bool isClient() {
        auto base = reinterpret_cast<uintptr_t>(GetModuleHandleA(nullptr));
        if (base != kImageBase) return false;
        auto dos = reinterpret_cast<const IMAGE_DOS_HEADER*>(base);
        auto nt = reinterpret_cast<const IMAGE_NT_HEADERS*>(base + dos->e_lfanew);
        return base + nt->OptionalHeader.SizeOfImage > kPlayer + sizeof(uint32_t);
    }
}

bool channelFromPort(uint16_t port, int& server, int& channel) {
    if (port < kFirstChannelPort) return false;
    int index = port - kFirstChannelPort;
    server = index / kChannelsPerServer;
    channel = index % kChannelsPerServer + 1;
    return true;
}

GameState readGameState() {
    GameState state;
    if (!isClient()) return state;

    char name[21] = {};
    uint16_t port = 0;
    if (!copyMemory(name, kCharacterName, 20) || !copyMemory(&port, kPort, sizeof(port))) return state;
    // the first byte is 0 or 1 until a character has entered the game
    if (static_cast<unsigned char>(name[0]) <= 1) return state;
    if (!channelFromPort(port, state.server, state.channel)) return state;

    state.inGame = true;
    state.name = name;
    uint32_t player = 0;
    int level = 0;
    if (copyMemory(&player, kPlayer, sizeof(player)) && player
        && copyMemory(&level, player + kPlayerLevel, sizeof(level)) && level > 0 && level < 1000) {
        state.level = level;
    }
    return state;
}
