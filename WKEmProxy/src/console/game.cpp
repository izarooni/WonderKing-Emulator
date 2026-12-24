#include "game.h"

#include <Windows.h>
#include <chrono>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <stdexcept>

#include "detours.h"
#include "discord_presence.h"
#include "log.h"
#include "packet_log.h"

namespace {
    // Addresses are for the image at 0x400000; the client has no relocations
    constexpr uintptr_t kSendPacket = 0x427480;   // CGame::SendPacket(isChannelServer, opcode, body, size, a5)
    constexpr uintptr_t kDispatch = 0x418B70;     // (opcode, size); calls sub_4BEA00, CGame::OnPacket and CWvs::OnPacket
    constexpr uintptr_t kLoginOnPacket = 0x4D7FC0; // CLogin::OnPacket(opcode)

    constexpr uintptr_t kPacket = 0x9E3060;       // char*, body of the packet being handled, 5500000 bytes [00407310]
    constexpr uintptr_t kReceiveHeader = 0x7993E1C; // u16 size, u16 opcode of the packet being handled [00426F80]
    constexpr uintptr_t kSendBuffer = 0x96C464;   // char*, the packet as it was given to send() [00427480]
    constexpr uintptr_t kSockets = 0x7994DD0;     // SOCKET[], 0 login server, 1 channel server [00427480]

    constexpr uintptr_t kPlayer = 0xA8859C;
    constexpr uintptr_t kCharacterId = 0xA86DE0;
    constexpr uintptr_t kCharacterName = 0x990CB8; // char[20], first byte 0 or 1 before entering the game
    constexpr uintptr_t kMapId = 0x7B43E92;        // u16, set by CGame::OnGameEnter [00446B10] and OnMapTransfer [00455320]
    constexpr uintptr_t kCameraX = 0x7BB6B6C, kCameraY = 0x7BB6B70; // subtracted from positions to draw [00486CB0]

    constexpr int kNpcCount = 500;
    constexpr uintptr_t kNpcIds = 0x990D30;        // int[500], template id or 0
    constexpr uintptr_t kNpcObjects = 0xA86610;    // void*[500]
    constexpr uintptr_t kNpcTemplates = 0x8C9624;  // char*, records of basenpcstatdata.dat by id
    constexpr int kNpcTemplateSize = 792, kNpcTemplateCount = 1000;

    constexpr int kMaxOpcode = 499; // the client drops received packets from 500 on [00426C10]
    constexpr int kMaxSendBody = 8192;
    constexpr int kMaxInjectBody = 19992; // [00426C10] accepts less than 20000 with the 8 byte header

    using SendPacketFn = int(__cdecl*)(int server, int opcode, void* body, int size, int a5);
    using DispatchFn = int(__cdecl*)(int opcode, int size);
    using LoginOnPacketFn = int(__cdecl*)(int opcode);

    SendPacketFn originalSendPacket = reinterpret_cast<SendPacketFn>(kSendPacket);
    DispatchFn originalDispatch = reinterpret_cast<DispatchFn>(kDispatch);
    LoginOnPacketFn originalLoginOnPacket = reinterpret_cast<LoginOnPacketFn>(kLoginOnPacket);

    std::vector<game::Hook> installed;
    bool ready = false;
    bool injecting = false;
    int handlerDepth = 0; // above 0 while the client is inside one of the hooked functions

    bool copyMemory(void* out, uintptr_t address, size_t size) {
        __try {
            memcpy(out, reinterpret_cast<const void*>(address), size);
            return true;
        } __except (EXCEPTION_EXECUTE_HANDLER) {
            return false;
        }
    }

    template <typename T>
    T read(uintptr_t address) {
        T value{};
        copyMemory(&value, address, sizeof(value));
        return value;
    }

    std::string readText(uintptr_t address, size_t size) {
        std::vector<char> text(size + 1);
        copyMemory(text.data(), address, size);
        text[size] = 0;
        return toUtf8(text.data());
    }

    void record(bool sent, const char* channel, int opcode, uintptr_t body, int size) {
        if (packets::paused()) return;
        Packet p;
        p.sent = sent;
        p.channel = channel;
        p.opcode = opcode;
        p.size = size < 0 ? 0 : size;
        p.body.resize(p.size < kMaxStoredBody ? p.size : kMaxStoredBody);
        if (!p.body.empty() && !copyMemory(p.body.data(), body, p.body.size())) p.body.clear();
        packets::add(std::move(p));
    }

    void recordReceived(const char* channel, int opcode, int size) {
        auto body = read<uint32_t>(kPacket);
        record(false, injecting ? "injected" : channel, opcode, body, size);
        if (opcode == 61 && size >= 3) { // Player_Chat: u8 length, u16 character id, text [00448EB0]
            int length = read<uint8_t>(body);
            if (length > size - 3) length = size - 3;
            logLine("[chat] %s", readText(body + 3, length).c_str());
        }
    }

    int __cdecl sendPacketHook(int server, int opcode, void* body, int size, int a5) {
        // SendPacket encrypts the body in place, so it is only readable here
        record(true, server ? "game" : "login", opcode, reinterpret_cast<uintptr_t>(body), size);
        int result = 0;
        handlerDepth++;
        __try {
            result = originalSendPacket(server, opcode, body, size, a5);
        } __finally {
            handlerDepth--;
        }
        return result;
    }

    int __cdecl dispatchHook(int opcode, int size) {
        recordReceived("game", opcode, size);
        int result = 0;
        handlerDepth++;
        __try {
            result = originalDispatch(opcode, size);
        } __finally {
            handlerDepth--;
        }
        return result;
    }

    int __cdecl loginOnPacketHook(int opcode) {
        auto header = read<uint32_t>(kReceiveHeader);
        int size = static_cast<int>(header & 0xFFFF) - 8;
        recordReceived("login", opcode, static_cast<int>(header >> 16) == opcode ? size : 0);
        int result = 0;
        handlerDepth++;
        __try {
            result = originalLoginOnPacket(opcode);
        } __finally {
            handlerDepth--;
        }
        return result;
    }

    bool isExecutable(uintptr_t address, size_t size) {
        MEMORY_BASIC_INFORMATION info;
        if (!VirtualQuery(reinterpret_cast<const void*>(address), &info, sizeof(info)) || info.State != MEM_COMMIT) return false;
        constexpr DWORD executable = PAGE_EXECUTE | PAGE_EXECUTE_READ | PAGE_EXECUTE_READWRITE | PAGE_EXECUTE_WRITECOPY;
        return (info.Protect & executable) && !(info.Protect & PAGE_GUARD)
            && address + size <= reinterpret_cast<uintptr_t>(info.BaseAddress) + info.RegionSize;
    }

    bool install(const char* name, uintptr_t address, const uint8_t (&expected)[16], void** original, void* replacement) {
        game::Hook hook{name, address, false, ""};
        uint8_t code[16] = {};
        if (!isExecutable(address, sizeof(code)) || !copyMemory(code, address, sizeof(code))) {
            hook.status = "disabled: no code at this address";
        } else if (memcmp(code, expected, sizeof(code)) != 0) {
            hook.status = "disabled: unexpected code " + toHex(code, sizeof(code));
        } else {
            DetourTransactionBegin();
            DetourUpdateThread(GetCurrentThread());
            LONG error = DetourAttach(original, replacement);
            if (error == NO_ERROR) error = DetourTransactionCommit();
            else DetourTransactionAbort();
            hook.enabled = error == NO_ERROR;
            hook.status = hook.enabled ? "enabled" : "disabled: Detours error " + std::to_string(error);
        }
        logLine("hook %s at 0x%X: %s", name, static_cast<unsigned>(address), hook.status.c_str());
        installed.push_back(hook);
        return hook.enabled;
    }

    // The client's handlers may crash on input they do not expect; report that instead of ending the game
    DWORD guardedCall(int (*call)(void*), void* context) {
        __try {
            call(context);
            return 0;
        } __except (GetExceptionCode() == EXCEPTION_ACCESS_VIOLATION ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
            return EXCEPTION_ACCESS_VIOLATION;
        }
    }

    void requireAvailable() {
        if (!ready) throw std::runtime_error("the game hooks are disabled, see the log");
        if (handlerDepth > 0) throw std::runtime_error("the client is busy handling another packet");
    }

    void requireOpcode(int opcode) {
        if (opcode < 1 || opcode > kMaxOpcode) throw std::runtime_error("opcode must be from 1 to 499");
    }

    struct Work {
        enum State { Queued, Running, Done, Cancelled } state = Queued;
        std::function<Json()> function;
        Json result;
        std::string error;
    };

    struct Queue {
        std::mutex mutex;
        std::condition_variable finished;
        std::deque<std::shared_ptr<Work>> work;
    };

    Queue& queue() {
        static Queue& q = *new Queue;
        return q;
    }
}

void game::installHooks() {
    if (!installed.empty()) return;
    static const uint8_t sendCode[16] = {0x55, 0x8B, 0x6C, 0x24, 0x0C, 0x56, 0x8B, 0x74, 0x24, 0x14, 0x57, 0x8B, 0x7C, 0x24, 0x1C, 0x57};
    static const uint8_t dispatchCode[16] = {0x8B, 0x44, 0x24, 0x08, 0x8B, 0x4C, 0x24, 0x04, 0x50, 0x51, 0xE8, 0x11, 0x9A, 0x3B, 0x00, 0x83};
    static const uint8_t loginCode[16] = {0x8B, 0x44, 0x24, 0x04, 0x3D, 0xB9, 0x00, 0x00, 0x00, 0x7F, 0x66, 0x74, 0x57, 0x8D, 0x48, 0xF4};
    bool send = install("CGame::SendPacket", kSendPacket, sendCode, reinterpret_cast<void**>(&originalSendPacket), reinterpret_cast<void*>(sendPacketHook));
    bool dispatch = install("packet dispatcher", kDispatch, dispatchCode, reinterpret_cast<void**>(&originalDispatch), reinterpret_cast<void*>(dispatchHook));
    install("CLogin::OnPacket", kLoginOnPacket, loginCode, reinterpret_cast<void**>(&originalLoginOnPacket), reinterpret_cast<void*>(loginOnPacketHook));
    ready = send && dispatch;
    if (!ready) logLine("this is not the expected client: game features are off");
}

const std::vector<game::Hook>& game::hooks() { return installed; }
bool game::available() { return ready; }

const std::vector<game::PlayerField>& game::playerFields() {
    // offsets in the player object, filled from Game_Enter by sub_4454C0 [004454C0]
    static const std::vector<PlayerField> fields = {
        {"level", 46820},
        {"job1", 46828}, {"job2", 46832}, {"job3", 46836}, {"job4", 46840},
        {"hp", 46976}, {"maxHp", 46936}, {"mp", 46980}, {"maxMp", 46944},
        {"str", 46844}, {"dex", 46848}, {"int", 46852}, {"vit", 46856}, {"luk", 46864}, {"wis", 46868},
        {"hitRate", 46908},
        {"minWeaponAttack", 46920}, {"maxWeaponAttack", 46924},
        {"minRangeAttack", 46928}, {"maxRangeAttack", 46932},
        {"magicAttack", 46940},
    };
    return fields;
}

game::Player game::player() {
    Player p;
    if (!ready) return p;
    auto object = read<uint32_t>(kPlayer);
    if (!object || read<uint8_t>(kCharacterName) <= 1) return p;
    p.inGame = true;
    p.name = readText(kCharacterName, 20);
    p.characterId = read<int>(kCharacterId);
    p.mapId = read<uint16_t>(kMapId);
    p.x = read<float>(object + 188); // what Player_Move sends [0043F890]
    p.y = read<float>(object + 192);
    for (const PlayerField& f : playerFields()) p.fields.push_back(read<int>(object + f.offset));
    return p;
}

std::vector<game::Npc> game::npcs() {
    std::vector<Npc> out;
    if (!ready) return out;
    auto templates = read<uint32_t>(kNpcTemplates);
    for (int i = 0; i < kNpcCount; i++) {
        int id = read<int>(kNpcIds + i * 4);
        auto object = read<uint32_t>(kNpcObjects + i * 4);
        if (id <= 0 || !object) continue;
        Npc n;
        n.objectId = i;
        n.npcId = id;
        if (templates && id < kNpcTemplateCount) n.name = readText(templates + id * kNpcTemplateSize + 448, 20);
        n.x = read<float>(object + 232); // [00486CB0]
        n.y = read<float>(object + 236);
        n.hp = read<int>(object + 44392);
        n.maxHp = read<int>(object + 44352); // hp of the template [00443C50]
        out.push_back(std::move(n));
    }
    return out;
}

bool game::camera(int& x, int& y) {
    return ready && copyMemory(&x, kCameraX, 4) && copyMemory(&y, kCameraY, 4);
}

void game::sendPacket(Server server, int opcode, const std::vector<uint8_t>& body) {
    requireAvailable();
    requireOpcode(opcode);
    if (body.size() > kMaxSendBody) throw std::runtime_error("the body is too large");
    auto socket = read<uint32_t>(kSockets + server * 4);
    if (socket == 0 || socket == 0xFFFFFFFF) throw std::runtime_error("not connected to that server");

    struct Call { int server, opcode, size; std::vector<uint8_t> body; } call{server, opcode, static_cast<int>(body.size()), body};
    call.body.resize(body.size() + 32); // encrypted in place; room for a whole cipher block
    // SendPacket leaves the previous header there if it refuses, which would look like success for an equal packet
    auto sendBuffer = read<uint32_t>(kSendBuffer);
    uint32_t none = 0;
    if (!sendBuffer || !WriteProcessMemory(GetCurrentProcess(), reinterpret_cast<void*>(sendBuffer), &none, sizeof(none), nullptr)) {
        throw std::runtime_error("the client has no send buffer yet");
    }
    DWORD error = guardedCall([](void* p) {
        auto c = static_cast<Call*>(p);
        // through the hook, so that it appears in the packet log
        return reinterpret_cast<SendPacketFn>(kSendPacket)(c->server, c->opcode, c->body.data(), c->size, 0);
    }, &call);
    if (error) throw std::runtime_error("the client crashed while sending; restart it");

    // SendPacket always returns 0. The header it builds shows whether it got past its own checks.
    uint32_t header = static_cast<uint32_t>(opcode) << 16 | static_cast<uint32_t>(body.size() + 8);
    if (read<uint32_t>(sendBuffer) != header) {
        throw std::runtime_error("the client refused to send this now (changing maps, stunned or waiting for a reply)");
    }
}

void game::injectPacket(Server server, int opcode, const std::vector<uint8_t>& body) {
    requireAvailable();
    requireOpcode(opcode);
    if (body.size() > kMaxInjectBody) throw std::runtime_error("the body is too large");
    if (server == Login && !installed.back().enabled) throw std::runtime_error("the login hook is disabled, see the log");
    auto buffer = read<uint32_t>(kPacket);
    // zeros after the body, so that a handler that reads too far does not see an earlier packet
    std::vector<uint8_t> padded(body);
    padded.resize(body.size() + 4096);
    SIZE_T written = 0;
    if (!buffer || !WriteProcessMemory(GetCurrentProcess(), reinterpret_cast<void*>(buffer), padded.data(), padded.size(), &written)) {
        throw std::runtime_error("the client has no packet buffer yet");
    }
    struct Call { int server, opcode, size; } call{server, opcode, static_cast<int>(body.size())};
    if (server == Login) {
        uint32_t header = static_cast<uint32_t>(opcode) << 16 | static_cast<uint32_t>(body.size() + 8);
        memcpy(reinterpret_cast<void*>(kReceiveHeader), &header, sizeof(header));
    }
    injecting = true;
    DWORD error = guardedCall([](void* p) {
        auto c = static_cast<Call*>(p);
        return c->server == Login ? reinterpret_cast<LoginOnPacketFn>(kLoginOnPacket)(c->opcode)
                                  : reinterpret_cast<DispatchFn>(kDispatch)(c->opcode, c->size);
    }, &call);
    injecting = false;
    if (error) throw std::runtime_error("the client's handler crashed on this packet; its state may be damaged");
}

void game::sendChat(const std::string& utf8) {
    requireAvailable();
    if (!player().inGame) throw std::runtime_error("no character is in the game");
    wchar_t wide[256];
    int n = MultiByteToWideChar(CP_UTF8, 0, utf8.c_str(), -1, wide, 256);
    char text[512];
    if (!n || !WideCharToMultiByte(CP_ACP, 0, wide, n, text, sizeof(text), nullptr, nullptr)) throw std::runtime_error("the text is too long");
    if (!text[0]) throw std::runtime_error("the text is empty");
    for (const char* c = text; *c; c++) {
        if (static_cast<unsigned char>(*c) < 0x20) throw std::runtime_error("the text contains control characters");
    }
    char name[21] = {};
    copyMemory(name, kCharacterName, 20);
    // the client's own chat line: "<name> : <text>" [004F7170]
    std::string line = std::string(name) + " : " + text;
    if (line.size() > 255) throw std::runtime_error("the text is too long");
    int id = read<int>(kCharacterId);
    std::vector<uint8_t> body = {static_cast<uint8_t>(line.size()), static_cast<uint8_t>(id), static_cast<uint8_t>(id >> 8)};
    body.insert(body.end(), line.begin(), line.end());
    sendPacket(Channel, 61, body);
}

std::vector<uint8_t> game::readMemory(uintptr_t address, size_t size) {
    std::vector<uint8_t> out(size);
    // unlike a plain copy, this does not trigger guard pages
    SIZE_T done = 0;
    if (!ReadProcessMemory(GetCurrentProcess(), reinterpret_cast<const void*>(address), out.data(), size, &done) || done != size) {
        throw std::runtime_error("that memory is not readable");
    }
    return out;
}

Json game::runOnGameThread(std::function<Json()> function, unsigned timeoutMs) {
    auto work = std::make_shared<Work>();
    work->function = std::move(function);
    Queue& q = queue();
    std::unique_lock<std::mutex> lock(q.mutex);
    if (q.work.size() >= 64) throw std::runtime_error("too many requests are waiting for the game");
    q.work.push_back(work);
    auto done = [&] { return work->state == Work::Done; };
    if (!q.finished.wait_for(lock, std::chrono::milliseconds(timeoutMs), done)) {
        if (work->state == Work::Queued) {
            work->state = Work::Cancelled;
            throw std::runtime_error("timeout: the game is not drawing frames");
        }
        if (!q.finished.wait_for(lock, std::chrono::milliseconds(timeoutMs), done)) {
            throw std::runtime_error("timeout: the request started but has not finished");
        }
    }
    if (!work->error.empty()) throw std::runtime_error(work->error);
    return work->result;
}

void game::post(const char* what, std::function<void()> function) {
    auto work = std::make_shared<Work>();
    work->function = [what, function] {
        try {
            function();
        } catch (const std::exception& e) {
            logLine("%s: %s", what, e.what());
        }
        return Json();
    };
    Queue& q = queue();
    std::lock_guard<std::mutex> lock(q.mutex);
    q.work.push_back(work);
}

void game::runQueuedWork() {
    if (handlerDepth > 0) return; // a handler that draws; wait until it is finished
    Queue& q = queue();
    std::unique_lock<std::mutex> lock(q.mutex);
    // only what is waiting now, so that a busy socket cannot hold up the frame
    for (size_t i = q.work.size(); i > 0 && !q.work.empty(); i--) {
        auto work = q.work.front();
        q.work.pop_front();
        if (work->state == Work::Cancelled) continue;
        work->state = Work::Running;
        lock.unlock();
        Json result;
        std::string error;
        try {
            result = work->function();
        } catch (const std::exception& e) {
            error = *e.what() ? e.what() : "failed";
        }
        lock.lock();
        work->result = std::move(result);
        work->error = std::move(error);
        work->state = Work::Done;
        q.finished.notify_all();
    }
}
