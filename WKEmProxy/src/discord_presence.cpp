#include "discord_presence.h"

#include <cstdio>
#include <cstring>
#include <ctime>
#include <memory>
#include <vector>

#include "config.h"

namespace {
    enum Opcode : uint32_t { Handshake = 0, Frame = 1, Close = 2, Ping = 3, Pong = 4 };

    constexpr uint32_t kMaxFrame = 64 * 1024;
    constexpr DWORD kPollInterval = 5000;
}

Presence describe(const GameState& game) {
    if (!game.inGame) return {"WonderKing", "Waiting to login"};
    Presence p;
    p.details = toUtf8(game.name);
    if (game.level > 0) p.details += " - Lv." + std::to_string(game.level);
    p.state = "In game channel " + std::to_string(game.channel);
    if (game.server > 0) p.state += " (server " + std::to_string(game.server + 1) + ")";
    return p;
}

std::string toUtf8(const std::string& text) {
    if (text.empty()) return text;
    wchar_t wide[256];
    int n = MultiByteToWideChar(CP_ACP, 0, text.data(), static_cast<int>(text.size()), wide, 256);
    char utf8[1024];
    n = WideCharToMultiByte(CP_UTF8, 0, wide, n, utf8, sizeof(utf8), nullptr, nullptr);
    return std::string(utf8, n);
}

std::string jsonEscape(const std::string& utf8) {
    std::string out;
    for (unsigned char c : utf8) {
        if (c == '"' || c == '\\') {
            out += '\\';
            out += static_cast<char>(c);
        } else if (c < 0x20) {
            char hex[8];
            snprintf(hex, sizeof(hex), "\\u%04x", c);
            out += hex;
        } else {
            out += static_cast<char>(c);
        }
    }
    return out;
}

DiscordClient::DiscordClient(std::string clientId, std::string pipePrefix)
    : clientId(std::move(clientId)), pipePrefix(std::move(pipePrefix)) {
}

DiscordClient::~DiscordClient() {
    close();
}

void DiscordClient::close() {
    if (connected()) CloseHandle(pipe);
    pipe = INVALID_HANDLE_VALUE;
}

bool DiscordClient::connect() {
    close();
    for (int i = 0; i < 10 && !connected(); i++) {
        pipe = CreateFileA((pipePrefix + std::to_string(i)).c_str(), GENERIC_READ | GENERIC_WRITE, 0, nullptr, OPEN_EXISTING, 0, nullptr);
    }
    return connected() && write(Handshake, "{\"v\":1,\"client_id\":\"" + jsonEscape(clientId) + "\"}");
}

bool DiscordClient::write(uint32_t opcode, const std::string& json) {
    if (!connected()) return false;
    uint32_t header[2] = {opcode, static_cast<uint32_t>(json.size())};
    std::vector<char> frame(sizeof(header) + json.size());
    memcpy(frame.data(), header, sizeof(header));
    memcpy(frame.data() + sizeof(header), json.data(), json.size());
    DWORD written = 0;
    if (!WriteFile(pipe, frame.data(), static_cast<DWORD>(frame.size()), &written, nullptr) || written != frame.size()) {
        close();
        return false;
    }
    return true;
}

bool DiscordClient::read(void* out, uint32_t size) {
    auto p = static_cast<char*>(out);
    while (size > 0) {
        DWORD n = 0;
        if (!ReadFile(pipe, p, size, &n, nullptr) || n == 0) {
            close();
            return false;
        }
        p += n;
        size -= n;
    }
    return true;
}

void DiscordClient::poll() {
    while (connected()) {
        DWORD available = 0;
        if (!PeekNamedPipe(pipe, nullptr, 0, nullptr, &available, nullptr)) return close();
        if (available < 8) return;
        uint32_t header[2];
        if (!read(header, sizeof(header))) return;
        if (header[1] > kMaxFrame) return close();
        std::string body(header[1], '\0');
        if (header[1] > 0 && !read(&body[0], header[1])) return;
        if (header[0] == Close) return close();
        if (header[0] == Ping) write(Pong, body);
    }
}

bool DiscordClient::setActivity(const Presence& p, int64_t startTime, const std::string& image, const std::string& imageText) {
    std::string json = "{\"cmd\":\"SET_ACTIVITY\",\"nonce\":\"" + std::to_string(++nonce)
        + "\",\"args\":{\"pid\":" + std::to_string(GetCurrentProcessId())
        + ",\"activity\":{\"details\":\"" + jsonEscape(p.details)
        + "\",\"state\":\"" + jsonEscape(p.state)
        + "\",\"timestamps\":{\"start\":" + std::to_string(startTime)
        + "},\"assets\":{\"large_image\":\"" + jsonEscape(image)
        + "\",\"large_text\":\"" + jsonEscape(toUtf8(imageText)) + "\"}}}}";
    return write(Frame, json);
}

static DWORD WINAPI presenceThread(LPVOID module) {
    char path[MAX_PATH] = {};
    GetModuleFileNameA(static_cast<HMODULE>(module), path, MAX_PATH);
    if (char* slash = strrchr(path, '\\')) slash[1] = '\0';
    Config config = Config::load(std::string(path) + "wkemproxy.ini");
    if (!config.discordEnabled || config.discordClientId.empty()) return 0;

    int64_t startTime = time(nullptr);
    DiscordClient discord(config.discordClientId);
    Presence shown;
    for (;; Sleep(kPollInterval)) {
        discord.poll();
        if (!discord.connected()) {
            shown = {};
            if (!discord.connect()) continue;
        }
        Presence now = describe(readGameState());
        if (!(now == shown) && discord.setActivity(now, startTime, config.discordLargeImage, config.discordLargeText)) shown = now;
    }
}

void startDiscordPresence(HMODULE self) {
    if (HANDLE thread = CreateThread(nullptr, 0, presenceThread, self, 0, nullptr)) CloseHandle(thread);
}
