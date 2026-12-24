#include "build_options.h"
#if WKEM_CONSOLE_CONNECTION

#include <winsock2.h>
#include <ws2tcpip.h>

#include "bridge.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <stdexcept>

#include "game.h"
#include "input.h"
#include "log.h"
#include "packet_log.h"

namespace {
    constexpr size_t kMaxLine = 64 * 1024;
    constexpr int kMaxClients = 8;
    std::atomic<int> clients{0};

    // a whole number within limits
    double number(const Json& params, const char* name, double low, double high) {
        const Json& v = params[name];
        if (v.type != Json::Number || v.number != std::floor(v.number) || v.number < low || v.number > high) {
            char text[128];
            snprintf(text, sizeof(text), "%s must be a whole number from %.0f to %.0f", name, low, high);
            throw std::runtime_error(text);
        }
        return v.number;
    }

    double number(const Json& params, const char* name, double low, double high, double fallback) {
        return params[name].isNull() ? fallback : number(params, name, low, high);
    }

    std::string string(const Json& params, const char* name, const char* fallback = nullptr) {
        const Json& v = params[name];
        if (v.isNull() && fallback) return fallback;
        if (v.type != Json::String) throw std::runtime_error(std::string(name) + " must be a string");
        return v.text;
    }

    // a number, or a string such as "0x9E3060"
    uintptr_t address(const Json& params) {
        const Json& v = params["address"];
        if (v.type == Json::String) {
            char* stop = nullptr;
            unsigned long long a = strtoull(v.text.c_str(), &stop, 0);
            if (v.text.empty() || v.text[0] == '-' || *stop || a > 0xFFFFFFFFull) throw std::runtime_error("address is not a 32-bit number");
            return static_cast<uintptr_t>(a);
        }
        return static_cast<uintptr_t>(number(params, "address", 0, 4294967295.0));
    }

    game::Server server(const Json& params) {
        std::string name = string(params, "server", "channel");
        if (name == "channel") return game::Channel;
        if (name == "login") return game::Login;
        throw std::runtime_error("server must be \"channel\" or \"login\"");
    }

    Json ping(const Json&) {
        Json hooks = Json::array();
        for (const game::Hook& h : game::hooks()) {
            hooks.push(Json::object().set("name", h.name).set("address", static_cast<unsigned>(h.address))
                .set("enabled", h.enabled).set("status", h.status));
        }
        return Json::object().set("pong", true).set("pid", GetCurrentProcessId()).set("gameAvailable", game::available())
            .set("consoleOpen", input::consoleOpen()).set("hooks", hooks);
    }

    void requireGame() {
        if (!game::available()) throw std::runtime_error("the game hooks are disabled, see get_log");
    }

    Json getState(const Json&) {
        requireGame();
        game::Player p = game::player();
        Json out = Json::object().set("inGame", p.inGame);
        if (!p.inGame) return out;
        Json fields = Json::object();
        for (size_t i = 0; i < p.fields.size(); i++) fields.set(game::playerFields()[i].name, p.fields[i]);
        return out.set("mapId", p.mapId).set("characterId", p.characterId).set("name", p.name).set("player", fields)
            .set("position", Json::object().set("x", static_cast<double>(p.x)).set("y", static_cast<double>(p.y)));
    }

    Json listNpcs(const Json&) {
        requireGame();
        Json list = Json::array();
        for (const game::Npc& n : game::npcs()) {
            list.push(Json::object().set("objectId", n.objectId).set("npcId", n.npcId).set("name", n.name)
                .set("x", static_cast<double>(n.x)).set("y", static_cast<double>(n.y)).set("hp", n.hp).set("maxHp", n.maxHp));
        }
        return Json::object().set("npcs", list);
    }

    Json getPackets(const Json& params) {
        PacketFilter filter;
        bool newest = params["since"].isNull();
        filter.since = static_cast<uint64_t>(number(params, "since", 0, 9e15, 0));
        auto limit = static_cast<size_t>(number(params, "limit", 1, 500, 100));
        filter.opcode = static_cast<int>(number(params, "opcode", 0, 65535, -1));
        std::string direction = string(params, "direction", "both");
        if (direction == "sent") filter.direction = 1;
        else if (direction == "received") filter.direction = 2;
        else if (direction != "both") throw std::runtime_error("direction must be \"sent\", \"received\" or \"both\"");

        uint64_t last = packets::lastSeq();
        std::vector<Packet> found = packets::find(filter, limit, newest);
        Json list = Json::array();
        for (const Packet& p : found) {
            list.push(Json::object().set("seq", p.seq).set("time", p.time).set("direction", p.sent ? "sent" : "received")
                .set("source", p.channel).set("opcode", p.opcode).set("name", packets::name(p.opcode)).set("size", p.size)
                .set("hex", toHex(p.body.data(), p.body.size())).set("truncated", static_cast<size_t>(p.size) > p.body.size()));
        }
        // pass this as since to continue; everything up to it has been returned or did not match
        uint64_t next = !newest && found.size() == limit ? found.back().seq : std::max(last, found.empty() ? 0 : found.back().seq);
        return Json::object().set("packets", list).set("next", next).set("paused", packets::paused());
    }

    Json sendPacket(const Json& params) {
        game::sendPacket(server(params), static_cast<int>(number(params, "opcode", 1, 499)), fromHex(string(params, "hex", ""), 8192));
        return Json::object().set("sent", true);
    }

    Json injectPacket(const Json& params) {
        game::injectPacket(server(params), static_cast<int>(number(params, "opcode", 1, 499)), fromHex(string(params, "hex", ""), 19992));
        return Json::object().set("injected", true);
    }

    Json runCommand(const Json& params) {
        std::string text = string(params, "text");
        game::sendChat(text);
        logLine("> %s", text.c_str());
        return Json::object().set("sent", true);
    }

    Json readMemory(const Json& params) {
        uintptr_t a = address(params);
        auto length = static_cast<size_t>(number(params, "length", 1, 4096));
        std::vector<uint8_t> bytes = game::readMemory(a, length);
        return Json::object().set("address", static_cast<unsigned>(a)).set("hex", toHex(bytes.data(), bytes.size()));
    }

    Json getLog(const Json& params) {
        auto since = static_cast<uint64_t>(number(params, "since", 0, 9e15, 0));
        Json lines = Json::array();
        uint64_t next = since;
        for (const LogLine& l : logSince(since, 500)) {
            lines.push(Json::object().set("seq", l.seq).set("time", l.time).set("text", l.text));
            next = l.seq;
        }
        return Json::object().set("lines", lines).set("next", next);
    }

    struct Method {
        const char* name;
        Json (*run)(const Json& params);
        bool onGameThread;
    };

    const Method methods[] = {
        {"ping", ping, false},
        {"get_log", getLog, false},
        {"get_packets", getPackets, false},
        {"get_state", getState, true},
        {"list_npcs", listNpcs, true},
        {"send_packet", sendPacket, true},
        {"inject_packet", injectPacket, true},
        {"run_command", runCommand, true},
        {"read_memory", readMemory, true},
    };

    bool sendAll(SOCKET s, const std::string& text) {
        for (size_t done = 0; done < text.size();) {
            int n = send(s, text.data() + done, static_cast<int>(text.size() - done), 0);
            if (n <= 0) return false;
            done += n;
        }
        return true;
    }

    DWORD WINAPI clientThread(void* parameter) {
        auto s = reinterpret_cast<SOCKET>(parameter);
        std::string pending;
        char buffer[4096];
        bool hangUp = false;
        for (int n; !hangUp && (n = recv(s, buffer, sizeof(buffer), 0)) > 0;) {
            pending.append(buffer, n);
            size_t end;
            while (!hangUp && (end = pending.find('\n')) != std::string::npos) {
                std::string line = pending.substr(0, end);
                pending.erase(0, end + 1);
                if (line.find_first_not_of(" \t\r") == std::string::npos) continue;
                if (!sendAll(s, bridge::handle(line, hangUp) + "\n")) hangUp = true;
            }
            if (pending.size() > kMaxLine) {
                sendAll(s, "{\"id\":null,\"error\":\"the request is too long\"}\n");
                hangUp = true;
            }
        }
        shutdown(s, SD_SEND);
        closesocket(s);
        clients--;
        return 0;
    }

    DWORD WINAPI listenThread(void* parameter) {
        auto listener = reinterpret_cast<SOCKET>(parameter);
        for (;;) {
            SOCKET s = accept(listener, nullptr, nullptr);
            if (s == INVALID_SOCKET) {
                logLine("bridge: accept failed with error %d, stopped", WSAGetLastError());
                closesocket(listener);
                return 0;
            }
            if (++clients > kMaxClients) {
                clients--;
                closesocket(s);
                continue;
            }
            HANDLE thread = CreateThread(nullptr, 0, clientThread, reinterpret_cast<void*>(s), 0, nullptr);
            if (thread) {
                CloseHandle(thread);
            } else {
                clients--;
                closesocket(s);
            }
        }
    }
}

std::string bridge::handle(const std::string& line, bool& hangUp) {
    Json reply = Json::object();
    Json request;
    try {
        request = Json::parse(line);
        if (request.type != Json::Object) throw std::runtime_error("the request is not a JSON object");
    } catch (const std::exception& e) {
        // Also what stops a web page from reaching the bridge: the first line of an HTTP request ends the connection
        hangUp = true;
        return reply.set("id", Json()).set("error", e.what()).dump();
    }
    const Json& id = request["id"];
    reply.set("id", id.type == Json::Number || id.type == Json::String ? id : Json());
    try {
        std::string name = string(request, "method");
        Json params = request["params"];
        if (!params.isNull() && params.type != Json::Object) throw std::runtime_error("params must be an object");
        for (const Method& m : methods) {
            if (name != m.name) continue;
            auto run = m.run;
            reply.set("result", m.onGameThread ? game::runOnGameThread([run, params] { return run(params); }) : run(params));
            return reply.dump();
        }
        throw std::runtime_error("unknown method " + name);
    } catch (const std::exception& e) {
        return reply.set("error", e.what()).dump();
    }
}

void bridge::start(int port) {
    WSADATA data;
    if (WSAStartup(MAKEWORD(2, 2), &data) != 0) return logLine("bridge: no Winsock");
    SOCKET listener = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    BOOL exclusive = TRUE;
    setsockopt(listener, SOL_SOCKET, SO_EXCLUSIVEADDRUSE, reinterpret_cast<const char*>(&exclusive), sizeof(exclusive));
    sockaddr_in address{};
    address.sin_family = AF_INET;
    address.sin_port = htons(static_cast<u_short>(port));
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (listener == INVALID_SOCKET || bind(listener, reinterpret_cast<sockaddr*>(&address), sizeof(address)) != 0 || listen(listener, 4) != 0) {
        logLine("bridge: cannot listen on 127.0.0.1:%d, error %d (a second client?)", port, WSAGetLastError());
        if (listener != INVALID_SOCKET) closesocket(listener);
        return;
    }
    if (HANDLE thread = CreateThread(nullptr, 0, listenThread, reinterpret_cast<void*>(listener), 0, nullptr)) CloseHandle(thread);
    logLine("bridge: listening on 127.0.0.1:%d", port);
}

#endif
