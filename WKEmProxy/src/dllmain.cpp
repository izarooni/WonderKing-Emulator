#include <Windows.h>

#include "direct3d_hook.h"
#include "discord_presence.h"
#include "domain_hook.h"

BOOL WINAPI DllMain(HINSTANCE self, DWORD reason, LPVOID) {
    if (reason == DLL_PROCESS_ATTACH) {
        DisableThreadLibraryCalls(self);
        // the thread first runs after the loader has finished, so it may load files
        startDiscordPresence(self);
        hookDirect3D(self);
        hookDomains();
    }
    return TRUE;
}
