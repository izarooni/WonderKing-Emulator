#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

#include "json.h"

// Everything that knows addresses of the client. All functions except runOnGameThread must be called on the thread that
// presents frames, which is the client's only game thread (its sockets use WSAAsyncSelect on that window).
namespace game {
    struct Hook {
        const char* name;
        uintptr_t address;
        bool enabled;
        std::string status;
    };

    struct PlayerField {
        const char* name;
        int offset;
    };

    struct Player {
        bool inGame = false;
        std::string name; // UTF-8
        int characterId = 0, mapId = 0;
        float x = 0, y = 0;
        std::vector<int> fields; // in the order of playerFields()
    };

    struct Npc {
        int objectId, npcId;
        std::string name; // UTF-8
        float x, y;
        int hp, maxHp;
    };

    // Compares the code at each address first; a hook that does not match stays disabled. Call once the client has
    // unpacked itself.
    void installHooks();
    const std::vector<Hook>& hooks();
    // true if the hooks that prove this is the expected client are active
    bool available();

    const std::vector<PlayerField>& playerFields();
    Player player();
    std::vector<Npc> npcs();
    // scroll position of the map, for drawing over objects
    bool camera(int& x, int& y);

    // These throw std::runtime_error if the request is invalid or the client is not in a state to do it.
    enum Server { Login = 0, Channel = 1 };
    void sendPacket(Server server, int opcode, const std::vector<uint8_t>& body);
    void injectPacket(Server server, int opcode, const std::vector<uint8_t>& body);
    void sendChat(const std::string& utf8);
    std::vector<uint8_t> readMemory(uintptr_t address, size_t size);

    // Queues work for the next presented frame and waits for its result. Throws what the work throws, or a
    // std::runtime_error after the timeout, in which case work that has not started never will.
    Json runOnGameThread(std::function<Json()> work, unsigned timeoutMs = 2000);
    // Queues work without waiting; errors go to the log. The console uses it so that no client code runs inside a frame.
    void post(const char* what, std::function<void()> work);
    // Called on the game thread before each frame is presented
    void runQueuedWork();
}
