#include "console.h"

#include <string>

#include "game.h"
#include "log.h"
#include "packet_log.h"
#include "render.h"
#include "settings.h"
#if WKEM_CONSOLE_CONNECTION
#include "bridge.h"
#endif

ConsoleSettings ConsoleSettings::load(const std::string& iniPath) {
    ConsoleSettings s;
    const char* ini = iniPath.c_str();
    s.enabled = GetPrivateProfileIntA("Console", "enabled", s.enabled, ini) != 0;
    char key[16];
    GetPrivateProfileStringA("Console", "toggle_key", "0xC0", key, sizeof(key), ini);
    int code = strtol(key, nullptr, 0);
    if (code > 0 && code < 256) s.toggleKey = code;
    s.logFile = GetPrivateProfileIntA("Console", "log_file", s.logFile, ini) != 0;
#if WKEM_CONSOLE_CONNECTION
    s.bridgeEnabled = GetPrivateProfileIntA("Bridge", "enabled", s.bridgeEnabled, ini) != 0;
    int port = GetPrivateProfileIntA("Bridge", "port", s.bridgePort, ini);
    if (port > 0 && port < 65536) s.bridgePort = port;
#endif
    return s;
}

void attachConsole(HMODULE self, IDirect3D9* d3d) {
    static ConsoleSettings settings;
    static bool started = false;
    if (!started) {
        started = true;
        char path[MAX_PATH] = {};
        GetModuleFileNameA(self, path, MAX_PATH);
        std::string folder(path);
        folder.resize(folder.find_last_of('\\') + 1);
        settings = ConsoleSettings::load(folder + "wkemproxy.ini");
        if (settings.enabled) {
            // hooks point into this DLL, so it must never be unloaded
            HMODULE pinned;
            GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_PIN, reinterpret_cast<LPCSTR>(&attachConsole), &pinned);
            if (settings.logFile) logToFile(folder + "wkemproxy.log");
            logLine("WKEmProxy built %s %s", __DATE__, __TIME__);
            logLine("%d packet names loaded", packets::loadNames(folder + "wkemproxy_packets.txt"));
            game::installHooks();
#if WKEM_CONSOLE_CONNECTION
            if (settings.bridgeEnabled) bridge::start(settings.bridgePort);
            else logLine("bridge: off, see [Bridge] in wkemproxy.ini");
#endif
        }
    }
    if (settings.enabled && d3d) render::hook(d3d, settings.toggleKey);
}
