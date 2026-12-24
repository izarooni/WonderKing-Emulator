#pragma once

#include <cstdint>
#include <string>
#include <vector>

struct Packet {
    uint64_t seq = 0;
    std::string time;
    bool sent = false;        // client to server
    std::string channel;      // "login", "game" or "injected"
    int opcode = 0;
    int size = 0;             // size of the body, which may be more than was kept
    std::vector<uint8_t> body;
};

struct PacketFilter {
    uint64_t since = 0;
    int direction = 0; // 0 both, 1 sent, 2 received
    int opcode = -1;   // -1 all
};

constexpr int kMaxStoredBody = 4096;

namespace packets {
    void add(Packet packet); // fills in seq and time; does nothing while paused
    // the newest `limit` matches if newest is set, else the oldest ones; always in ascending order
    std::vector<Packet> find(const PacketFilter& filter, size_t limit, bool newest);
    uint64_t lastSeq();
    void clear();
    void setPaused(bool paused);
    bool paused();

    // lines of "<opcode> <name>"; returns the number of names
    int loadNames(const std::string& path);
    const char* name(int opcode); // "" if unknown
}

std::string toHex(const uint8_t* data, size_t size);
// accepts spaces between bytes; throws std::runtime_error
std::vector<uint8_t> fromHex(const std::string& hex, size_t maxBytes);
