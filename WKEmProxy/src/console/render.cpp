#include "render.h"

#include <mutex>
#include <string>

#include "backends/imgui_impl_dx9.h"
#include "backends/imgui_impl_win32.h"
#include "detours.h"
#include "game.h"
#include "imgui.h"
#include "input.h"
#include "log.h"
#include "ui.h"

namespace {
    using CreateDeviceFn = HRESULT(WINAPI*)(IDirect3D9*, UINT, D3DDEVTYPE, HWND, DWORD, D3DPRESENT_PARAMETERS*, IDirect3DDevice9**);
    using ResetFn = HRESULT(WINAPI*)(IDirect3DDevice9*, D3DPRESENT_PARAMETERS*);
    using PresentFn = HRESULT(WINAPI*)(IDirect3DDevice9*, const RECT*, const RECT*, HWND, const RGNDATA*);

    CreateDeviceFn originalCreateDevice = nullptr;
    ResetFn originalReset = nullptr;
    PresentFn originalPresent = nullptr;

    int toggle = 0;
    IDirect3DDevice9* active = nullptr; // the device ImGui is set up for; ImGui holds references to it
    HWND window = nullptr;
    bool drawing = false;

    void releaseDevice() {
        if (!active) return;
        ImGui_ImplDX9_Shutdown();
        ImGui_ImplWin32_Shutdown();
        active = nullptr;
    }

    void useDevice(IDirect3DDevice9* device, HWND target) {
        releaseDevice();
        if (!ImGui::GetCurrentContext()) {
            ImGui::CreateContext();
            ImGuiIO& io = ImGui::GetIO();
            io.IniFilename = nullptr;
            io.ConfigFlags |= ImGuiConfigFlags_NoMouseCursorChange; // the game hides the system cursor itself
            ui::applyStyle();
        }
        window = target;
        ImGui_ImplWin32_Init(window);
        ImGui_ImplDX9_Init(device);
        active = device;
        input::install(window, toggle);
    }

    void drawFrame(IDirect3DDevice9* device, const RECT* source) {
        bool open = input::consoleOpen();
        if ((!open && !ui::overlayEnabled()) || device->TestCooperativeLevel() != D3D_OK) return;

        IDirect3DSurface9 *backBuffer = nullptr, *target = nullptr;
        if (FAILED(device->GetBackBuffer(0, 0, D3DBACKBUFFER_TYPE_MONO, &backBuffer))) return;
        D3DSURFACE_DESC size;
        backBuffer->GetDesc(&size);

        ImGui_ImplDX9_NewFrame();
        ImGui_ImplWin32_NewFrame();
        ImGuiIO& io = ImGui::GetIO();
        // The visible part of the back buffer may be stretched to the window
        ImVec2 client = io.DisplaySize;
        io.DisplaySize = source ? ImVec2(static_cast<float>(source->right), static_cast<float>(source->bottom))
                                : ImVec2(static_cast<float>(size.Width), static_cast<float>(size.Height));
        if (client.x > 0 && client.y > 0 && io.MousePos.x > -1e6f) {
            io.MousePos.x *= io.DisplaySize.x / client.x;
            io.MousePos.y *= io.DisplaySize.y / client.y;
        }
        io.MouseDrawCursor = open;
        ImGui::NewFrame();
        ui::draw(open);
        ImGui::Render();
        input::frameDone();

        device->GetRenderTarget(0, &target);
        D3DVIEWPORT9 viewport;
        RECT scissor;
        device->GetViewport(&viewport);
        device->GetScissorRect(&scissor);
        if (target != backBuffer) device->SetRenderTarget(0, backBuffer);
        if (SUCCEEDED(device->BeginScene())) {
            ImGui_ImplDX9_RenderDrawData(ImGui::GetDrawData());
            device->EndScene();
        }
        if (target != backBuffer) {
            device->SetRenderTarget(0, target); // resets the viewport and scissor rectangle
            device->SetViewport(&viewport);
            device->SetScissorRect(&scissor);
        }
        if (target) target->Release();
        backBuffer->Release();
    }

    HRESULT WINAPI presentHook(IDirect3DDevice9* device, const RECT* source, const RECT* destination, HWND override, const RGNDATA* dirty) {
        // not while a frame of ours is being built: queued work or a dialog may present as well
        if (device == active && !drawing) {
            drawing = true;
            game::runQueuedWork();
            drawFrame(device, source);
            drawing = false;
        }
        return originalPresent(device, source, destination, override, dirty);
    }

    HRESULT WINAPI resetHook(IDirect3DDevice9* device, D3DPRESENT_PARAMETERS* parameters) {
        if (device == active) ImGui_ImplDX9_InvalidateDeviceObjects(); // Reset fails while these exist
        HRESULT result = originalReset(device, parameters);
        logLine("device reset: 0x%08lX", result);
        return result;
    }

    bool attach(void** original, void* target, void* replacement) {
        if (*original) return true;
        *original = target;
        DetourTransactionBegin();
        DetourUpdateThread(GetCurrentThread());
        LONG error = DetourAttach(original, replacement);
        if (error == NO_ERROR) error = DetourTransactionCommit();
        else DetourTransactionAbort();
        return error == NO_ERROR;
    }

    HRESULT WINAPI createDeviceHook(IDirect3D9* d3d, UINT adapter, D3DDEVTYPE type, HWND focus, DWORD flags,
                                    D3DPRESENT_PARAMETERS* parameters, IDirect3DDevice9** out) {
        releaseDevice(); // our references would keep an old full screen device alive
        HRESULT result = originalCreateDevice(d3d, adapter, type, focus, flags, parameters, out);
        logLine("device created: 0x%08lX", result);
        if (FAILED(result) || !out || !*out) return result;
        HWND target = parameters && parameters->hDeviceWindow ? parameters->hDeviceWindow : focus;
        void** methods = *reinterpret_cast<void***>(*out);
        bool hooked = attach(reinterpret_cast<void**>(&originalReset), methods[16], reinterpret_cast<void*>(resetHook))
            && attach(reinterpret_cast<void**>(&originalPresent), methods[17], reinterpret_cast<void*>(presentHook));
        logLine("device hooks: %s", hooked ? "enabled" : "failed; no console");
        if (hooked && target) useDevice(*out, target);
        return result;
    }
}

void render::hook(IDirect3D9* d3d, int toggleKey) {
    toggle = toggleKey;
    void** methods = *reinterpret_cast<void***>(d3d);
    bool ok = attach(reinterpret_cast<void**>(&originalCreateDevice), methods[16], reinterpret_cast<void*>(createDeviceHook));
    if (!ok) logLine("CreateDevice could not be hooked; no console");
}
