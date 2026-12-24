// Usage: console_tests <proxy DLL> <scratch folder> [<Load_dump.exe>]
// Loads the DLL in child processes: once without the client's code, and with the dump also with a copy of the client at
// 0x400000, where the real SendPacket and packet handlers run against made-up game data. The game itself is never started
// and no packet leaves the process. Uses port 47811.
#include <winsock2.h>
#include <Windows.h>
#include <d3d9.h>
#include <cstdio>
#include <cstring>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

#include "backends/imgui_impl_dx9.h"
#include "bridge.h"
#include "game.h"
#include "imgui.h"
#include "imgui_internal.h"
#include "input.h"
#include "json.h"
#include "log.h"
#include "packet_log.h"
#include "ui.h"

static int failures = 0;
#define CHECK(x) do { bool ok = !!(x); if (!ok) failures++; printf("%s  %s\n", ok ? "pass" : "FAIL", #x); fflush(stdout); } while (0)

template <typename F>
static std::string errorOf(F f) {
    try { f(); } catch (const std::exception& e) { return e.what(); }
    return "";
}

static bool contains(const std::string& text, const char* part) { return text.find(part) != std::string::npos; }

static void testLogic() {
    CHECK(Json::parse("{\"a\":[1,-2.5,true,null,\"x\\n\\u00e9\\ud83d\\ude00\"]}").dump() == "{\"a\":[1,-2.5,true,null,\"x\\u000a\xC3\xA9\xF0\x9F\x98\x80\"]}");
    for (const char* bad : {"", "{", "[1,]", "{\"a\"}", "nul", "\"a", "1 2", "\"\\ud800\"", "\"\\x\"", "1e999", "POST / HTTP/1.1"}) {
        CHECK(!errorOf([&] { Json::parse(bad); }).empty());
    }
    CHECK(!errorOf([] { Json::parse(std::string(1000, '[')); }).empty());
    CHECK(toHex(fromHex("00 fF\n1a", 3).data(), 3) == "00ff1a");
    CHECK(!errorOf([] { fromHex("0", 9); }).empty());
    CHECK(!errorOf([] { fromHex("0 0", 9); }).empty());
    CHECK(!errorOf([] { fromHex("zz", 9); }).empty());
    CHECK(!errorOf([] { fromHex("0000", 1); }).empty());

    for (int i = 0; i < 6000; i++) {
        Packet p;
        p.opcode = i % 2 ? 26 : 61;
        p.sent = i % 2 != 0;
        p.body.resize(10);
        packets::add(p);
    }
    CHECK(packets::find({}, SIZE_MAX, false).size() == 5000);
    CHECK(packets::find({0, 1, -1}, SIZE_MAX, false).size() == 2500);
    CHECK(packets::find({0, 1, 61}, SIZE_MAX, false).empty());
    CHECK(packets::find({5998, 0, -1}, 10, false).size() == 2);
    CHECK(packets::find({}, 3, true).front().seq == 5998);
    packets::setPaused(true);
    packets::add({});
    CHECK(packets::lastSeq() == 6000);
    packets::setPaused(false);
    for (int i = 0; i < 3000; i++) { Packet p; p.body.resize(kMaxStoredBody); packets::add(p); }
    CHECK(packets::find({}, SIZE_MAX, false).size() == 2048); // the byte limit

    bool hangUp = false;
    CHECK(contains(bridge::handle("{\"id\":\"x\",\"method\":\"nope\"}", hangUp), "\"id\":\"x\"") && !hangUp);
    CHECK(contains(bridge::handle("{\"id\":1,\"method\":\"get_packets\",\"params\":{\"limit\":501}}", hangUp), "limit must be") && !hangUp);
    CHECK(contains(bridge::handle("{\"id\":1,\"method\":\"get_packets\",\"params\":[]}", hangUp), "params must be") && !hangUp);
    bridge::handle("[]", hangUp);
    CHECK(hangUp);
}

// ---------------------------------------------------------------- child process

static constexpr uintptr_t kClientBase = 0x400000;
static constexpr size_t kClientSize = 0x7C47000;
static constexpr int kPort = 47811;

class Client {
public:
    Client() {
        s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_port = htons(kPort);
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        DWORD timeout = 10000;
        setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&timeout), sizeof(timeout));
        connected = connect(s, reinterpret_cast<sockaddr*>(&a), sizeof(a)) == 0;
    }
    ~Client() { closesocket(s); }

    std::string raw(const std::string& text) {
        send(s, text.data(), static_cast<int>(text.size()), 0);
        std::string line;
        for (char c; recv(s, &c, 1, 0) == 1 && c != '\n';) line += c;
        return line;
    }
    bool closed() { char c; return recv(s, &c, 1, 0) == 0; }
    Json call(const char* method, const char* params = "{}") {
        std::string reply = raw(std::string("{\"id\":7,\"method\":\"") + method + "\",\"params\":" + params + "}\n");
        printf("      %s %s -> %.230s\n", method, params, reply.c_str());
        return errorOf([&] { Json::parse(reply); }).empty() ? Json::parse(reply) : Json();
    }

    bool connected;

private:
    SOCKET s;
};

static std::vector<uint8_t> sentBytes;
static int sentCount = 0;

static int WINAPI fakeSend(SOCKET, const char* data, int size, int) {
    sentBytes.assign(data, data + size);
    sentCount++;
    return size;
}

template <typename T>
static void poke(uintptr_t address, T value) { memcpy(reinterpret_cast<void*>(address), &value, sizeof(value)); }

static uint32_t block(size_t size) { return reinterpret_cast<uint32_t>(calloc(size, 1)); }

static bool placeClient(const char* dump) {
    FILE* f = fopen(dump, "rb");
    if (!f) return false;
    bool ok = fread(reinterpret_cast<void*>(kClientBase), 1, kClientSize, f) == kClientSize; // sections are not packed in this file
    fclose(f);
    if (!ok) return false;

    poke<uint8_t>(0x81EA8E, 0xE9); // the import thunk of send()
    poke<int32_t>(0x81EA8F, static_cast<int32_t>(reinterpret_cast<uintptr_t>(fakeSend) - (0x81EA8E + 5)));
    poke(0x9E3060, block(5500000));
    poke(0x96C464, block(1000000));
    poke(0x7994DD4, 1234u); // the channel socket; the login socket stays 0
    poke(0x791148C, 1u);    // sub_418B10: its object is initialised, so that it does not call atexit

    uint32_t player = block(120000), templates = block(0xC15C0), npc = block(60000);
    poke(0xA8859C, player);
    poke(0xA86DE0, 7u);
    strcpy(reinterpret_cast<char*>(0x990CB8), "Tester");
    poke<uint16_t>(0x7B43E92, 35);
    poke(player + 188, 123.5f);
    poke(player + 192, 456.0f);
    poke(player + 46820, 12);
    poke(player + 46976, 90);
    poke(0x8C9624, templates);
    strcpy(reinterpret_cast<char*>(templates + 42 * 792 + 448), "Slime");
    poke(0x990D30 + 5 * 4, 42);
    poke(0xA86610 + 5 * 4, npc);
    poke(npc + 232, 300.0f);
    poke(npc + 236, 400.0f);
    poke(npc + 44392, 100);
    poke(npc + 44352, 800);
    poke(0x990D30 + 6 * 4, 42); // an id without an object: its handler crashes
    return true;
}

static int seenKeys = 0, seenKeyUps = 0, seenChars = 0, seenClicks = 0;

static LRESULT CALLBACK windowProc(HWND w, UINT m, WPARAM wp, LPARAM lp) {
    if (m == WM_KEYDOWN) seenKeys++;
    if (m == WM_KEYUP) seenKeyUps++;
    if (m == WM_CHAR) seenChars++;
    if (m == WM_LBUTTONDOWN) seenClicks++;
    return DefWindowProcA(w, m, wp, lp);
}

static IDirect3DDevice9* device = nullptr;
static HRESULT lastPresent = E_FAIL;

static void frame(D3DCOLOR color = D3DCOLOR_XRGB(40, 90, 60)) {
    MSG m;
    while (PeekMessageA(&m, nullptr, 0, 0, PM_REMOVE)) {
        TranslateMessage(&m);
        DispatchMessageA(&m);
    }
    device->Clear(0, nullptr, D3DCLEAR_TARGET, color, 1, 0);
    lastPresent = device->Present(nullptr, nullptr, nullptr, nullptr);
}

// draws frames until the work on another thread is done
template <typename F>
static void whileDrawing(F work) {
    bool done = false;
    std::thread t([&] { work(); done = true; });
    while (!*const_cast<volatile bool*>(&done)) { frame(); Sleep(1); }
    t.join();
}

static void press(HWND window, int key) {
    PostMessageA(window, WM_KEYDOWN, key, 1);
    PostMessageA(window, WM_KEYUP, key, 0xC0000001);
    for (int i = 0; i < 3; i++) frame();
}

// number of pixels that differ from the colour the test cleared to; optionally written as a BMP
static int drawnPixels(const char* bmp = nullptr) {
    IDirect3DSurface9 *back = nullptr, *copy = nullptr;
    device->GetBackBuffer(0, 0, D3DBACKBUFFER_TYPE_MONO, &back);
    D3DSURFACE_DESC d;
    back->GetDesc(&d);
    device->CreateOffscreenPlainSurface(d.Width, d.Height, d.Format, D3DPOOL_SYSTEMMEM, &copy, nullptr);
    int count = -1;
    D3DLOCKED_RECT r;
    if (SUCCEEDED(device->GetRenderTargetData(back, copy)) && SUCCEEDED(copy->LockRect(&r, nullptr, D3DLOCK_READONLY))) {
        count = 0;
        std::vector<uint32_t> pixels(d.Width * d.Height);
        for (UINT y = 0; y < d.Height; y++) memcpy(&pixels[y * d.Width], static_cast<char*>(r.pBits) + y * r.Pitch, d.Width * 4);
        copy->UnlockRect();
        for (uint32_t p : pixels) count += (p & 0xFFFFFF) != (D3DCOLOR_XRGB(40, 90, 60) & 0xFFFFFF);
        if (bmp) {
            BITMAPFILEHEADER fh{0x4D42, static_cast<DWORD>(54 + pixels.size() * 4), 0, 0, 54};
            BITMAPINFOHEADER ih{40, static_cast<LONG>(d.Width), -static_cast<LONG>(d.Height), 1, 32};
            if (FILE* f = fopen(bmp, "wb")) {
                fwrite(&fh, sizeof(fh), 1, f);
                fwrite(&ih, sizeof(ih), 1, f);
                fwrite(pixels.data(), 4, pixels.size(), f);
                fclose(f);
            }
        }
    }
    if (copy) copy->Release();
    back->Release();
    return count;
}

static void testGame(HWND window, const std::string& folder) {
    whileDrawing([] {
        Client c;
        Json ping = c.call("ping")["result"];
        CHECK(ping["gameAvailable"].number == 1 && ping["hooks"].items.size() == 3);
        Json state = c.call("get_state")["result"];
        CHECK(state["inGame"].number == 1 && state["mapId"].number == 35 && state["characterId"].number == 7 && state["name"].text == "Tester");
        CHECK(state["player"]["level"].number == 12 && state["player"]["hp"].number == 90 && state["position"]["x"].number == 123.5);
        Json npcs = c.call("list_npcs")["result"]["npcs"];
        CHECK(npcs.items.size() == 1 && npcs.items[0]["name"].text == "Slime" && npcs.items[0]["hp"].number == 100 && npcs.items[0]["maxHp"].number == 800);

        CHECK(c.call("run_command", "{\"text\":\"/whereami\"}")["result"]["sent"].number == 1);
        const std::string line = "Tester : /whereami";
        CHECK(sentCount == 1 && sentBytes.size() == 8 + 3 + line.size());
        if (sentBytes.size() == 8 + 3 + line.size()) {
            CHECK(sentBytes[0] == sentBytes.size() && sentBytes[1] == 0 && sentBytes[2] == 61 && sentBytes[3] == 0);
            std::string expected = std::string("\x12\x07\0", 3) + line;
            CHECK(memcmp(&sentBytes[8], expected.data(), expected.size()) != 0);
            // Whole 16 byte blocks are AES, whose key the client only expands while starting. The rest is XORed with this
            // table [00835280], which shows that the body went through the client's own encryption.
            auto table = reinterpret_cast<const uint8_t*>(0x878560);
            bool tail = true;
            for (size_t i = 16; i < expected.size(); i++) tail &= (sentBytes[8 + i] ^ table[i - 16]) == static_cast<uint8_t>(expected[i]);
            CHECK(tail);
        }
        Json sent = c.call("get_packets", "{\"direction\":\"sent\",\"opcode\":61}")["result"]["packets"];
        CHECK(sent.items.size() == 1 && sent.items[0]["name"].text == "Player_Chat" && contains(sent.items[0]["hex"].text, "120700546573746572203a20"));

        // opcode 64: u16 npc, i32 hp, i32 mp [00441360]
        CHECK(c.call("inject_packet", "{\"opcode\":64,\"hex\":\"0500 f4010000 0a000000\"}")["result"]["injected"].number == 1);
        CHECK(c.call("list_npcs")["result"]["npcs"].items[0]["hp"].number == 500);
        Json received = c.call("get_packets", "{\"direction\":\"received\"}")["result"]["packets"];
        CHECK(received.items.size() == 1 && received.items[0]["source"].text == "injected" && received.items[0]["size"].number == 10);
        CHECK(contains(c.call("inject_packet", "{\"opcode\":64,\"hex\":\"0600 f4010000 0a000000\"}")["error"].text, "crashed"));
        CHECK(c.call("inject_packet", "{\"opcode\":100,\"hex\":\"\",\"server\":\"login\"}")["result"]["injected"].number == 1);

        CHECK(c.call("send_packet", "{\"opcode\":48,\"hex\":\"070001\"}")["result"]["sent"].number == 1 && sentCount == 2);
        CHECK(contains(c.call("send_packet", "{\"opcode\":48,\"server\":\"login\"}")["error"].text, "not connected"));
        poke(0x9DAD84, 999);
        CHECK(contains(c.call("send_packet", "{\"opcode\":49,\"hex\":\"0700\"}")["error"].text, "refused") && sentCount == 2);
        // the same header as the last packet that was sent
        CHECK(contains(c.call("send_packet", "{\"opcode\":48,\"hex\":\"070001\"}")["error"].text, "refused") && sentCount == 2);
        poke(0x9DAD84, 0);
        CHECK(contains(c.call("send_packet", "{\"opcode\":500}")["error"].text, "opcode must be"));
        CHECK(contains(c.call("run_command", "{\"text\":\"\"}")["error"].text, "empty"));
        CHECK(contains(c.call("run_command", ("{\"text\":\"" + std::string(300, 'x') + "\"}").c_str())["error"].text, "too long"));
        CHECK(c.call("read_memory", "{\"address\":\"0x990CB8\",\"length\":6}")["result"]["hex"].text == "546573746572");
    });

    // a packet the client sends by itself
    reinterpret_cast<int(__cdecl*)(int, int, void*, int, int)>(0x427480)(1, 48, reinterpret_cast<void*>(block(64)), 3, 0);
    CHECK(sentCount == 3);

    // a command typed into the console
    press(window, VK_OEM_3);
    for (char c : std::string("/hi")) PostMessageA(window, WM_CHAR, static_cast<unsigned char>(c), 1);
    for (int i = 0; i < 8; i++) frame();
    drawnPixels((folder + "\\console_game.bmp").c_str());
    press(window, VK_RETURN);
    drawnPixels((folder + "\\console_sent.bmp").c_str());
    printf("      %d packets sent, the last has %u bytes\n", sentCount, static_cast<unsigned>(sentBytes.size()));
    CHECK(sentCount == 4 && sentBytes.size() == 8 + 3 + strlen("Tester : a/hi")); // the a was typed earlier
    press(window, VK_OEM_3);
}

static void testDisabled(bool damaged) {
    whileDrawing([damaged] {
        Client c;
        Json ping = c.call("ping")["result"];
        CHECK(ping["gameAvailable"].number == 0 && ping["hooks"].items.size() == 3);
        for (const Json& h : ping["hooks"].items) {
            if (damaged && h["address"].number != 0x418B70) CHECK(h["enabled"].number == 1);
            else CHECK(h["enabled"].number == 0 && contains(h["status"].text, damaged ? "unexpected code" : "no code"));
        }
        for (const char* m : {"get_state", "list_npcs"}) CHECK(contains(c.call(m)["error"].text, "disabled"));
        CHECK(contains(c.call("send_packet", "{\"opcode\":48,\"hex\":\"00\"}")["error"].text, "disabled"));
        CHECK(contains(c.call("inject_packet", "{\"opcode\":48,\"hex\":\"00\"}")["error"].text, "disabled"));
        CHECK(contains(c.call("run_command", "{\"text\":\"/m 1\"}")["error"].text, "disabled"));
    });
}

static bool connection = true; // false: the DLL was built without the console connection

static int child(const char* dll, const std::string& folder, const char* dump, bool damage) {
    if (dump) {
        bool placed = placeClient(dump);
        CHECK(placed);
        if (!placed) return 1;
        if (damage) poke<uint8_t>(0x418B75, 0x90);
    }
    bool available = dump && !damage;
    WSADATA data;
    WSAStartup(MAKEWORD(2, 2), &data);

    HMODULE d3d9 = LoadLibraryA("d3d9.dll"); // in the same order as the imports of Load.exe
    HMODULE proxy = LoadLibraryA(dll);
    CHECK(d3d9 && proxy);
    if (!d3d9 || !proxy) return 1;
    auto create = reinterpret_cast<decltype(&Direct3DCreate9)>(GetProcAddress(d3d9, "Direct3DCreate9"));
    IDirect3D9* d3d = create ? create(D3D_SDK_VERSION) : nullptr;
    CHECK(d3d != nullptr);
    if (!d3d) return 1;

    WNDCLASSA wc{};
    wc.lpfnWndProc = windowProc;
    wc.hInstance = GetModuleHandleA(nullptr);
    wc.lpszClassName = "console_tests";
    RegisterClassA(&wc);
    HWND window = CreateWindowA("console_tests", "", WS_POPUP, 0, 0, 800, 600, nullptr, nullptr, wc.hInstance, nullptr);
    D3DPRESENT_PARAMETERS p{};
    p.Windowed = TRUE;
    p.SwapEffect = D3DSWAPEFFECT_COPY;
    p.BackBufferCount = 1;
    p.BackBufferFormat = D3DFMT_X8R8G8B8;
    p.BackBufferWidth = 800;
    p.BackBufferHeight = 600;
    p.hDeviceWindow = window;
    HRESULT hr = d3d->CreateDevice(D3DADAPTER_DEFAULT, D3DDEVTYPE_HAL, window, D3DCREATE_SOFTWARE_VERTEXPROCESSING, &p, &device);
    printf("      CreateDevice 0x%08lX\n", hr);
    CHECK(SUCCEEDED(hr));
    if (FAILED(hr)) return 1;

    if (!connection) {
        Client c;
        CHECK(!c.connected); // although the ini file asks for it
    } else {
        Client c; // nothing is drawn yet
        CHECK(c.connected);
        CHECK(contains(c.call("get_state")["error"].text, "timeout"));
        CHECK(c.call("ping")["result"]["pong"].number == 1);
    }
    for (int i = 0; i < 5; i++) frame();
    CHECK(lastPresent == D3D_OK);
    CHECK(drawnPixels() == 0); // closed

    press(window, 'A');
    CHECK(seenKeys == 1 && seenChars == 1);
    BYTE keys[256] = {};
    keys['A'] = 0x80;
    SetKeyboardState(keys);
    CHECK(GetKeyState('A') < 0);

    press(window, VK_OEM_3);
    CHECK(drawnPixels() > 10000);
    press(window, 'A');
    PostMessageA(window, WM_LBUTTONDOWN, MK_LBUTTON, 0);
    PostMessageA(window, WM_LBUTTONUP, 0, 0);
    for (int i = 0; i < 3; i++) frame();
    CHECK(seenKeys == 1 && seenChars == 1 && seenClicks == 0);
    CHECK(GetKeyState('A') == 0);
    CHECK(GetKeyboardState(keys) && keys['A'] == 0);
    drawnPixels((folder + (available ? "\\console_dump.bmp" : "\\console_absent.bmp")).c_str());

    p.BackBufferWidth = 1024;
    p.BackBufferHeight = 768;
    hr = device->Reset(&p);
    CHECK(hr == D3D_OK);
    for (int i = 0; i < 3; i++) frame();
    CHECK(lastPresent == D3D_OK && drawnPixels() > 10000);

    if (connection) whileDrawing([] {
        Client c;
        CHECK(c.call("ping")["result"]["consoleOpen"].number == 1);
        static const char secret[] = "secret";
        char params[96];
        snprintf(params, sizeof(params), "{\"address\":%u,\"length\":6}", static_cast<unsigned>(reinterpret_cast<uintptr_t>(secret)));
        CHECK(c.call("read_memory", params)["result"]["hex"].text == "736563726574");
        CHECK(contains(c.call("read_memory", "{\"address\":0,\"length\":4}")["error"].text, "not readable"));
        CHECK(contains(c.call("read_memory", "{\"address\":\"0xFFFFFFFF\",\"length\":4096}")["error"].text, "not readable"));
        CHECK(contains(c.call("read_memory", "{\"address\":4096,\"length\":4097}")["error"].text, "length must be"));
        CHECK(contains(c.call("read_memory", "{\"address\":\"-1\",\"length\":1}")["error"].text, "32-bit"));
        Json log = c.call("get_log")["result"];
        CHECK(log["lines"].items.size() > 5);
        char since[48];
        snprintf(since, sizeof(since), "{\"since\":%.0f}", log["next"].number);
        CHECK(c.call("get_log", since)["result"]["lines"].items.empty());

        Client http;
        std::string reply = http.raw("POST / HTTP/1.1\r\nHost: x\r\n\r\n{\"id\":1,\"method\":\"ping\"}\n");
        CHECK(contains(reply, "invalid JSON") && http.closed());
        Client split;
        CHECK(contains(split.raw("{\"id\":\"a\",\"method\":\"ping\"}\n{\"id\":2,\"method\":\"ping\"}\n"), "\"id\":\"a\"") && contains(split.raw(""), "\"id\":2"));
    });

    press(window, VK_OEM_3);
    CHECK(drawnPixels() == 0);
    press(window, 'A');
    CHECK(seenKeys == 2 && seenChars == 2);

    // a key pressed in the console whose release went to another window must not cost the game a later release
    press(window, VK_OEM_3);
    PostMessageA(window, WM_KEYDOWN, VK_F5, 1);
    for (int i = 0; i < 3; i++) frame();
    press(window, VK_OEM_3);
    int releases = seenKeyUps;
    press(window, VK_F5);
    CHECK(seenKeyUps == releases + 1);

    if (connection && available) testGame(window, folder);
    else if (connection) testDisabled(damage);

    // a second device on the same interface, as after a failed attempt or a mode change
    device->Release();
    device = nullptr;
    hr = d3d->CreateDevice(D3DADAPTER_DEFAULT, D3DDEVTYPE_HAL, window, D3DCREATE_SOFTWARE_VERTEXPROCESSING, &p, &device);
    CHECK(SUCCEEDED(hr));
    if (SUCCEEDED(hr)) {
        press(window, VK_OEM_3);
        CHECK(lastPresent == D3D_OK && drawnPixels() > 10000);
    }
    printf("%d failure(s)\n", failures);
    fflush(stdout);
    TerminateProcess(GetCurrentProcess(), failures != 0); // the copied client's data must not take part in the shutdown
    return 0;
}

// ---------------------------------------------------------------- parent process

// Draws the console with simulated clicks, in this process's own copy of the code. Saves a picture of every tab.
static void testUi(const std::string& folder) {
    char system[MAX_PATH];
    GetSystemDirectoryA(system, MAX_PATH);
    HMODULE d3d9 = LoadLibraryA((std::string(system) + "\\d3d9.dll").c_str());
    auto create = reinterpret_cast<decltype(&Direct3DCreate9)>(GetProcAddress(d3d9, "Direct3DCreate9"));
    IDirect3D9* d3d = create(D3D_SDK_VERSION);
    HWND window = CreateWindowA("STATIC", "", WS_POPUP, 0, 0, 800, 600, nullptr, nullptr, nullptr, nullptr);
    D3DPRESENT_PARAMETERS p{};
    p.Windowed = TRUE;
    p.SwapEffect = D3DSWAPEFFECT_COPY;
    p.BackBufferFormat = D3DFMT_X8R8G8B8;
    p.BackBufferWidth = 800;
    p.BackBufferHeight = 600;
    HRESULT hr = d3d->CreateDevice(D3DADAPTER_DEFAULT, D3DDEVTYPE_HAL, window, D3DCREATE_SOFTWARE_VERTEXPROCESSING, &p, &device);
    CHECK(SUCCEEDED(hr));
    if (FAILED(hr)) return;

    packets::clear();
    for (int i = 0; i < 200; i++) {
        Packet k;
        k.sent = i % 3 == 0;
        k.channel = "game";
        k.opcode = k.sent ? 26 : 61;
        for (int b = 0; b < 40; b++) k.body.push_back(static_cast<uint8_t>(i + b));
        k.size = static_cast<int>(k.body.size());
        packets::add(k);
    }
    game::installHooks(); // nothing at 0x400000 here, so all of them stay off

    ImGui::CreateContext();
    ImGui::GetIO().IniFilename = nullptr;
    ui::applyStyle();
    ImGui_ImplDX9_Init(device);
    input::setConsoleOpen(true);
    auto draw = [](float x, float y, bool down) {
        ImGuiIO& io = ImGui::GetIO();
        io.DisplaySize = ImVec2(800, 600);
        io.DeltaTime = 1 / 60.0f;
        io.MousePos = ImVec2(x, y);
        io.MouseDown[0] = down;
        ImGui_ImplDX9_NewFrame();
        ImGui::NewFrame();
        ui::draw(true);
        ImGui::Render();
        device->Clear(0, nullptr, D3DCLEAR_TARGET, D3DCOLOR_XRGB(40, 90, 60), 1, 0);
        device->BeginScene();
        ImGui_ImplDX9_RenderDrawData(ImGui::GetDrawData());
        device->EndScene();
    };
    auto click = [&](float x, float y) {
        draw(x, y, false);
        draw(x, y, true);
        draw(x, y, false);
        draw(x, y, false);
    };
    draw(0, 0, false);
    draw(0, 0, false);

    // the log wraps at the window's width and scrolls down for every new line
    logClear();
    std::string longLine;
    for (int i = 0; i < 40; i++) longLine += "word" + std::to_string(i) + " ";
    for (int i = 0; i < 100; i++) logLine("%s", longLine.c_str());
    ImGuiWindow *console = ImGui::FindWindowByName("WKEmProxy"), *log = nullptr;
    for (ImGuiWindow* w : ImGui::GetCurrentContext()->Windows) if (strstr(w->Name, "/log_")) log = w;
    CHECK(console && log);
    if (!console || !log) return;
    auto settle = [&] { for (int i = 0; i < 4; i++) draw(0, 0, false); };
    auto atEnd = [&] { return log->ScrollMax.y > 0 && log->Scroll.y >= log->ScrollMax.y - 1; };
    settle();
    CHECK(atEnd());
    CHECK(log->ScrollMax.x == 0);
    float wide = log->ContentSize.y;
    ImGui::SetWindowSize(console, ImVec2(420, 300));
    settle();
    CHECK(log->ContentSize.y > wide * 1.5f);
    CHECK(log->ContentSize.x <= log->InnerRect.GetWidth());
    CHECK(atEnd());
    drawnPixels((folder + "\\tab_console_narrow.bmp").c_str());
    ImGui::SetScrollY(log, 50);
    settle();
    CHECK(log->Scroll.y == 50); // stays where the user scrolled to
    logLine("> /whereami");
    settle();
    CHECK(atEnd());
    ImGui::SetWindowSize(console, ImVec2(760, 440));
    settle();
    CHECK(atEnd() && log->ContentSize.y < wide * 1.1f);
    for (int i = 0; i < 2500; i++) logLine("line %d", i); // more than the log keeps
    settle();
    CHECK(atEnd());
    logClear();
    settle();
    CHECK(log->ScrollMax.y == 0);
    logLine("first after clearing");
    for (int i = 0; i < 6; i++) logLine("%s", longLine.c_str());
    settle();

    struct { const char* name; float x; } tabs[] = {{"console", 45}, {"packets", 108}, {"send", 160}, {"player", 207}, {"npcs", 256}, {"hooks", 300}};
    for (auto& tab : tabs) {
        click(tab.x, 47);
        if (!strcmp(tab.name, "packets")) click(200, 180); // a row, to show its body
        drawnPixels((folder + "\\tab_" + tab.name + ".bmp").c_str());
    }
    srand(1);
    for (int i = 0; i < 3000; i++) {
        if (i % 25 == 0) click(tabs[rand() % 6].x, 47);
        click(static_cast<float>(15 + rand() % 745), static_cast<float>(35 + rand() % 410));
        if (i % 7 == 0) ImGui::GetIO().AddInputCharacter('0' + rand() % 10);
        game::runQueuedWork();
    }
    CHECK(drawnPixels() > 10000);
    ImGui_ImplDX9_Shutdown();
    ImGui::DestroyContext();
    device->Release();
    d3d->Release();
}

static bool runChild(const std::string& arguments, bool reserveClient) {
    char exe[MAX_PATH];
    GetModuleFileNameA(nullptr, exe, MAX_PATH);
    std::string line = "\"" + std::string(exe) + "\" --child " + arguments;
    STARTUPINFOA si{sizeof(si)};
    PROCESS_INFORMATION pi{};
    if (!CreateProcessA(exe, &line[0], nullptr, nullptr, TRUE, CREATE_SUSPENDED, nullptr, nullptr, &si, &pi)) return false;
    bool ok = !reserveClient || VirtualAllocEx(pi.hProcess, reinterpret_cast<void*>(kClientBase), kClientSize, MEM_RESERVE | MEM_COMMIT, PAGE_EXECUTE_READWRITE);
    if (!ok) {
        printf("      0x400000 is not free in the child, error %lu\n", GetLastError());
        TerminateProcess(pi.hProcess, 1);
    }
    ResumeThread(pi.hThread);
    DWORD code = 1;
    if (WaitForSingleObject(pi.hProcess, 90000) == WAIT_TIMEOUT) {
        printf("      the child hangs\n");
        TerminateProcess(pi.hProcess, 1);
        WaitForSingleObject(pi.hProcess, 5000);
    }
    GetExitCodeProcess(pi.hProcess, &code);
    printf("      child exit code 0x%lX\n", code);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return ok && code == 0;
}

int main(int argc, char** argv) {
    if (argc >= 5 && !strcmp(argv[1], "--child")) {
        connection = strcmp(argv[2], "unconnected") != 0;
        return child(argv[3], argv[4], argc > 5 ? argv[5] : nullptr, !strcmp(argv[2], "damaged"));
    }
    if (argc < 3) {
        printf("console_tests <proxy DLL> <scratch folder> [<Load_dump.exe> [--no-connection]]\n");
        return 2;
    }
    testLogic();
    CreateDirectoryA(argv[2], nullptr);
    testUi(argv[2]);

    // the DLL reads its files from its own folder, so it runs from a copy with a test configuration
    std::string folder = argv[2], source = argv[1];
    std::string sourceFolder = source.substr(0, source.find_last_of("\\/") + 1);
    std::string dll = folder + "\\" + source.substr(sourceFolder.size());
    CHECK(CopyFileA(source.c_str(), dll.c_str(), FALSE));
    CHECK(CopyFileA((sourceFolder + "wkemproxy_packets.txt").c_str(), (folder + "\\wkemproxy_packets.txt").c_str(), FALSE));
    std::string ini = folder + "\\wkemproxy.ini";
    WritePrivateProfileStringA("Discord", "enabled", "0", ini.c_str());
    WritePrivateProfileStringA("Bridge", "enabled", "1", ini.c_str());
    WritePrivateProfileStringA("Bridge", "port", std::to_string(kPort).c_str(), ini.c_str());

    std::string common = " \"" + dll + "\" \"" + folder + "\"";
    if (argc > 4 && !strcmp(argv[4], "--no-connection")) {
        CHECK(runChild("unconnected" + common + " \"" + argv[3] + "\"", true));
        printf("%d failure(s)\n", failures);
        return failures != 0;
    }
    printf("--- without the client\n");
    CHECK(runChild("plain" + common, false));
    if (argc > 3) {
        printf("--- with a copy of the client\n");
        CHECK(runChild("plain" + common + " \"" + argv[3] + "\"", true));
        printf("--- with a client whose code differs\n");
        CHECK(runChild("damaged" + common + " \"" + argv[3] + "\"", true));
    }
    printf("%d failure(s)\n", failures);
    return failures != 0;
}
