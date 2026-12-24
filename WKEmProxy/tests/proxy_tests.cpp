// Usage: proxy_tests <path to dinput8.dll>. Uses its own pipe name and never talks to a running Discord.
#define INITGUID
#define DIRECTINPUT_VERSION 0x0800
#define _WINSOCK_DEPRECATED_NO_WARNINGS
#include <winsock2.h>
#include <Windows.h>
#include <dinput.h>
#include <cstdio>
#include <cstring>
#include <string>
#include <thread>

#include "config.h"
#include "discord_presence.h"

static int failures = 0;
#define CHECK(x) do { bool ok = !!(x); if (!ok) failures++; printf("%s  %s\n", ok ? "pass" : "FAIL", #x); } while (0)

struct Message { uint32_t opcode = 99; std::string body; };

static Message readMessage(HANDLE pipe) {
    Message m;
    uint32_t header[2];
    DWORD n;
    if (!ReadFile(pipe, header, 8, &n, nullptr) || n != 8) return m;
    m.opcode = header[0];
    m.body.resize(header[1]);
    if (header[1]) ReadFile(pipe, &m.body[0], header[1], &n, nullptr);
    return m;
}

static void sendMessage(HANDLE pipe, uint32_t opcode, const std::string& body) {
    uint32_t header[2] = {opcode, static_cast<uint32_t>(body.size())};
    DWORD n;
    WriteFile(pipe, header, 8, &n, nullptr);
    WriteFile(pipe, body.data(), header[1], &n, nullptr);
}

static void testLogic() {
    int server = -1, channel = -1;
    CHECK(!channelFromPort(0, server, channel));
    CHECK(!channelFromPort(10001, server, channel));
    CHECK(channelFromPort(10002, server, channel) && server == 0 && channel == 1);
    CHECK(channelFromPort(10016, server, channel) && server == 0 && channel == 15);
    CHECK(channelFromPort(10017, server, channel) && server == 1 && channel == 1);

    GameState g;
    CHECK((describe(g) == Presence{"WonderKing", "Waiting to login"}));
    g.inGame = true; g.name = "Tester"; g.level = 12; g.channel = 3;
    CHECK((describe(g) == Presence{"Tester - Lv.12", "In game channel 3"}));
    g.level = 0; g.server = 1;
    CHECK((describe(g) == Presence{"Tester", "In game channel 3 (server 2)"}));
    CHECK(!readGameState().inGame); // this process is not the client
    CHECK(jsonEscape("a\"b\\c\n") == "a\\\"b\\\\c\\u000a");

    Config c = Config::load("C:\\does\\not\\exist.ini");
    CHECK(c.discordEnabled && c.discordClientId == "671910991755214869" && c.discordLargeText == "by izarooni!");
}

static void testDiscord() {
    std::string prefix = "\\\\.\\pipe\\wkemproxy-test-" + std::to_string(GetCurrentProcessId()) + "-";
    DiscordClient absent("1", prefix);
    CHECK(!absent.connect());

    HANDLE server = CreateNamedPipeA((prefix + "0").c_str(), PIPE_ACCESS_DUPLEX, PIPE_TYPE_BYTE | PIPE_WAIT, 1, 65536, 65536, 0, nullptr);
    Message hello, activity, pong;
    std::thread peer([&] {
        ConnectNamedPipe(server, nullptr);
        hello = readMessage(server);
        sendMessage(server, 1, "{\"evt\":\"READY\"}");
        activity = readMessage(server);
        sendMessage(server, 3, "{\"ping\":1}");
        pong = readMessage(server);
        FlushFileBuffers(server);
        DisconnectNamedPipe(server);
    });
    DiscordClient client("42", prefix);
    CHECK(client.connect());
    CHECK(client.setActivity({"A \"b\"", "In game channel 1"}, 1700000000, "icon", "by izarooni!"));
    for (int i = 0; i < 100 && client.connected(); i++) { client.poll(); Sleep(20); }
    peer.join();
    CloseHandle(server);
    CHECK(hello.opcode == 0 && hello.body == "{\"v\":1,\"client_id\":\"42\"}");
    CHECK(activity.opcode == 1);
    printf("      %s\n", activity.body.c_str());
    CHECK(activity.body.find("\"details\":\"A \\\"b\\\"\",\"state\":\"In game channel 1\",\"timestamps\":{\"start\":1700000000}") != std::string::npos);
    CHECK(pong.opcode == 4 && pong.body == "{\"ping\":1}");
    CHECK(!client.connected()); // noticed the disconnect
    CHECK(!client.setActivity({"a", "b"}, 0, "", ""));
}

static void testDirectInput(const char* path) {
    HMODULE dll = LoadLibraryA(path);
    CHECK(dll != nullptr);
    if (!dll) return;
    auto create = reinterpret_cast<decltype(&DirectInput8Create)>(GetProcAddress(dll, "DirectInput8Create"));
    CHECK(create != nullptr);
    if (!create) return;
    IDirectInput8A* input = nullptr;
    CHECK(create(GetModuleHandleA(nullptr), DIRECTINPUT_VERSION, IID_IDirectInput8A, reinterpret_cast<void**>(&input), nullptr) == DI_OK);
    if (!input) return;
    HWND window = CreateWindowA("STATIC", "", WS_OVERLAPPEDWINDOW, 0, 0, 100, 100, nullptr, nullptr, nullptr, nullptr);
    const GUID* ids[] = {&GUID_SysKeyboard, &GUID_SysMouse};
    for (int i = 0; i < 2; i++) {
        IDirectInputDevice8A* device = nullptr;
        CHECK(input->CreateDevice(*ids[i], &device, nullptr) == DI_OK);
        if (!device) continue;
        CHECK(SUCCEEDED(device->SetDataFormat(i ? &c_dfDIMouse : &c_dfDIKeyboard)));
        CHECK(SUCCEEDED(device->SetCooperativeLevel(window, DISCL_BACKGROUND | DISCL_NONEXCLUSIVE)));
        CHECK(SUCCEEDED(device->Acquire()));
        BYTE state[256] = {};
        CHECK(SUCCEEDED(device->GetDeviceState(i ? sizeof(DIMOUSESTATE) : 256, state)));
        device->Unacquire();
        device->Release();
    }
    CHECK(input->Release() == 0);
}

// The DLL must be loaded. This program is the "game" whose calls it changes.
static void testDomains() {
    const unsigned long local = htonl(INADDR_LOOPBACK);
    CHECK(inet_addr("localhost") == local);
    CHECK(inet_addr("127.0.0.1") == local);
    CHECK(inet_addr("8.26.67.83") == htonl(0x081A4353));
    CHECK(inet_addr("255.255.255.255") == INADDR_NONE);
    CHECK(inet_addr("missing.invalid") == INADDR_NONE); // .invalid never exists
}

int main(int argc, char** argv) {
    testLogic();
    testDiscord();
    if (argc > 1) {
        CHECK(inet_addr("localhost") == INADDR_NONE); // Windows alone does not look up names
        testDirectInput(argv[1]);
        testDomains();
    }
    printf("%d failure(s)\n", failures);
    return failures != 0;
}
