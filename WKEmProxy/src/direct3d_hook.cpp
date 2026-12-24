#include "direct3d_hook.h"

#include <d3d9.h>
#include <detours.h>

#include "console/console.h"

namespace {
    HMODULE proxy = nullptr;
    decltype(&Direct3DCreate9) originalCreate = nullptr;

    IDirect3D9* WINAPI createHook(UINT version) {
        IDirect3D9* d3d = originalCreate(version);
        attachConsole(proxy, d3d);
        return d3d;
    }
}

void hookDirect3D(HMODULE self) {
    HMODULE d3d9 = GetModuleHandleA("d3d9.dll");
    if (!d3d9) return; // not the game
    proxy = self;
    originalCreate = reinterpret_cast<decltype(&Direct3DCreate9)>(GetProcAddress(d3d9, "Direct3DCreate9"));
    if (!originalCreate) return;
    DetourTransactionBegin();
    DetourUpdateThread(GetCurrentThread());
    DetourAttach(reinterpret_cast<void**>(&originalCreate), reinterpret_cast<void*>(createHook));
    DetourTransactionCommit();
}
