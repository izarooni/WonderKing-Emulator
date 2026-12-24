#include "packet_log.h"

#include <algorithm>
#include <atomic>
#include <deque>
#include <fstream>
#include <map>
#include <mutex>
#include <stdexcept>

#include "log.h"

namespace {
    constexpr size_t kMaxPackets = 5000;
    constexpr size_t kMaxBytes = 8 * 1024 * 1024;

    struct State {
        std::mutex mutex;
        std::deque<Packet> packets;
        size_t bytes = 0;
        uint64_t seq = 0;
        std::atomic<bool> paused{false};
        std::map<int, std::string> names; // only written while starting
    };

    State& state() {
        static State& s = *new State;
        return s;
    }

    bool matches(const Packet& p, const PacketFilter& f) {
        return p.seq > f.since && (f.direction == 0 || p.sent == (f.direction == 1)) && (f.opcode < 0 || p.opcode == f.opcode);
    }
}

void packets::add(Packet packet) {
    State& s = state();
    if (s.paused) return;
    std::lock_guard<std::mutex> lock(s.mutex);
    packet.seq = ++s.seq;
    packet.time = timeNow();
    s.bytes += packet.body.size();
    s.packets.push_back(std::move(packet));
    while (s.packets.size() > kMaxPackets || s.bytes > kMaxBytes) {
        s.bytes -= s.packets.front().body.size();
        s.packets.pop_front();
    }
}

std::vector<Packet> packets::find(const PacketFilter& filter, size_t limit, bool newest) {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    std::vector<Packet> out;
    if (newest) {
        for (auto it = s.packets.rbegin(); it != s.packets.rend() && out.size() < limit; ++it) {
            if (matches(*it, filter)) out.push_back(*it);
        }
        std::reverse(out.begin(), out.end());
    } else {
        for (auto it = s.packets.begin(); it != s.packets.end() && out.size() < limit; ++it) {
            if (matches(*it, filter)) out.push_back(*it);
        }
    }
    return out;
}

uint64_t packets::lastSeq() {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    return s.seq;
}

void packets::clear() {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    s.packets.clear();
    s.bytes = 0;
}

void packets::setPaused(bool paused) { state().paused = paused; }
bool packets::paused() { return state().paused; }

int packets::loadNames(const std::string& path) {
    std::ifstream in(path);
    std::string line;
    State& s = state();
    while (std::getline(in, line)) {
        if (line.empty() || line[0] == '#') continue;
        size_t space = line.find(' ');
        if (space == std::string::npos) continue;
        size_t stop = line.find_last_not_of(" \r\t");
        s.names[atoi(line.c_str())] = line.substr(space + 1, stop - space);
    }
    return static_cast<int>(s.names.size());
}

const char* packets::name(int opcode) {
    auto it = state().names.find(opcode);
    return it == state().names.end() ? "" : it->second.c_str();
}

std::string toHex(const uint8_t* data, size_t size) {
    static const char digits[] = "0123456789abcdef";
    std::string out(size * 2, '0');
    for (size_t i = 0; i < size; i++) {
        out[i * 2] = digits[data[i] >> 4];
        out[i * 2 + 1] = digits[data[i] & 15];
    }
    return out;
}

std::vector<uint8_t> fromHex(const std::string& hex, size_t maxBytes) {
    std::vector<uint8_t> out;
    int high = -1;
    for (char c : hex) {
        int v;
        if (c >= '0' && c <= '9') v = c - '0';
        else if (c >= 'a' && c <= 'f') v = c - 'a' + 10;
        else if (c >= 'A' && c <= 'F') v = c - 'A' + 10;
        else if ((c == ' ' || c == '\n' || c == '\r' || c == '\t') && high < 0) continue;
        else throw std::runtime_error("invalid hex text");
        if (high < 0) {
            high = v;
            continue;
        }
        if (out.size() >= maxBytes) throw std::runtime_error("more than " + std::to_string(maxBytes) + " bytes");
        out.push_back(static_cast<uint8_t>(high << 4 | v));
        high = -1;
    }
    if (high >= 0) throw std::runtime_error("odd number of hex digits");
    return out;
}
