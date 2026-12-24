#define DIRECTINPUT_VERSION 0x0800
#define INITGUID
#include "input.h"

#include <dinput.h>
#include <intrin.h>
#include <atomic>
#include <cstring>
#include <string>

#include "backends/imgui_impl_win32.h"
#include "detours.h"
#include "imgui.h"
#include "log.h"

extern LRESULT ImGui_ImplWin32_WndProcHandler(HWND window, UINT message, WPARAM wParam, LPARAM lParam);

namespace {
    using GetDeviceStateFn = HRESULT(WINAPI*)(void* device, DWORD size, void* data);
    using GetDeviceDataFn = HRESULT(WINAPI*)(void* device, DWORD objectSize, DIDEVICEOBJECTDATA* data, DWORD* count, DWORD flags);

    std::atomic<bool> open{false};
    unsigned openCount = 0;
    HWND gameWindow = nullptr;
    HHOOK messageHook = nullptr;
    DWORD hookedThread = 0;
    int toggle = VK_OEM_3;
    uintptr_t exeBegin = 0, exeEnd = 0;

    // keys and buttons whose press was withheld from the game, so that their release is withheld too
    bool withheldKeys[256] = {}, withheldButtons[5] = {};

    // This ImGui only looks at which keys are down once per frame. A press and release within one frame would be lost, so
    // such a release waits until the frame is done. Keys are 0 to 255, mouse buttons follow.
    constexpr int kFirstButton = 256;
    bool pressedThisFrame[kFirstButton + 5] = {}, releaseAfterFrame[kFirstButton + 5] = {};

    decltype(&GetAsyncKeyState) originalGetAsyncKeyState = GetAsyncKeyState;
    decltype(&GetKeyState) originalGetKeyState = GetKeyState;
    decltype(&GetKeyboardState) originalGetKeyboardState = GetKeyboardState;
    GetDeviceStateFn originalGetDeviceState = nullptr;
    GetDeviceDataFn originalGetDeviceData = nullptr;

    bool withholdFrom(const void* caller) {
        auto address = reinterpret_cast<uintptr_t>(caller);
        return open && address >= exeBegin && address < exeEnd;
    }

    SHORT WINAPI getAsyncKeyStateHook(int key) {
        return withholdFrom(_ReturnAddress()) ? 0 : originalGetAsyncKeyState(key);
    }

    SHORT WINAPI getKeyStateHook(int key) {
        return withholdFrom(_ReturnAddress()) ? 0 : originalGetKeyState(key);
    }

    BOOL WINAPI getKeyboardStateHook(BYTE* keys) {
        BOOL ok = originalGetKeyboardState(keys);
        if (ok && withholdFrom(_ReturnAddress())) memset(keys, 0, 256);
        return ok;
    }

    HRESULT WINAPI getDeviceStateHook(void* device, DWORD size, void* data) {
        HRESULT result = originalGetDeviceState(device, size, data);
        if (open && SUCCEEDED(result) && data) {
            memset(data, 0, size);
            if (size == sizeof(DIJOYSTATE) || size == sizeof(DIJOYSTATE2)) {
                // a point of view hat at 0 means up, -1 means centred
                memset(static_cast<DIJOYSTATE*>(data)->rgdwPOV, 0xFF, sizeof(DIJOYSTATE::rgdwPOV));
            }
        }
        return result;
    }

    HRESULT WINAPI getDeviceDataHook(void* device, DWORD objectSize, DIDEVICEOBJECTDATA* data, DWORD* count, DWORD flags) {
        HRESULT result = originalGetDeviceData(device, objectSize, data, count, flags);
        if (open && SUCCEEDED(result) && data && count) *count = 0; // read and thrown away, so nothing is left for later
        return result;
    }

    int mouseButton(UINT message, WPARAM wParam) {
        switch (message) {
            case WM_LBUTTONDOWN: case WM_LBUTTONUP: case WM_LBUTTONDBLCLK: return 0;
            case WM_RBUTTONDOWN: case WM_RBUTTONUP: case WM_RBUTTONDBLCLK: return 1;
            case WM_MBUTTONDOWN: case WM_MBUTTONUP: case WM_MBUTTONDBLCLK: return 2;
            default: return HIWORD(wParam) == XBUTTON1 ? 3 : 4;
        }
    }

    void forwardPress(int index, const MSG& m) {
        pressedThisFrame[index] = true;
        releaseAfterFrame[index] = false;
        ImGui_ImplWin32_WndProcHandler(gameWindow, m.message, m.wParam, m.lParam);
    }

    void forwardRelease(int index, const MSG& m) {
        if (pressedThisFrame[index]) releaseAfterFrame[index] = true;
        else ImGui_ImplWin32_WndProcHandler(gameWindow, m.message, m.wParam, m.lParam);
    }

    // true if the game must not see the message
    bool handle(MSG& m) {
        switch (m.message) {
            case WM_KEYDOWN:
            case WM_SYSKEYDOWN: {
                bool isToggle = static_cast<int>(m.wParam) == toggle;
                if (isToggle && !(m.lParam & 0x40000000)) input::setConsoleOpen(!open); // not on auto-repeat
                if (!open && !isToggle) {
                    // the game sees this press, so also its release, even if an earlier one was lost to another window
                    if (m.wParam < 256) withheldKeys[m.wParam] = false;
                    return false;
                }
                if (m.wParam >= 256) return true;
                withheldKeys[m.wParam] = true;
                if (isToggle) return true;
                forwardPress(static_cast<int>(m.wParam), m);
                TranslateMessage(&m); // the game's own call comes too late; this posts WM_CHAR
                return !(m.message == WM_SYSKEYDOWN && m.wParam == VK_F4);
            }
            case WM_KEYUP:
            case WM_SYSKEYUP: {
                if (m.wParam >= 256) return false;
                if (open) forwardRelease(static_cast<int>(m.wParam), m);
                if (!withheldKeys[m.wParam]) return false;
                withheldKeys[m.wParam] = false;
                return true;
            }
            case WM_CHAR:
            case WM_SYSCHAR:
            case WM_DEADCHAR:
                if (!open) return false;
                if (m.message == WM_CHAR) ImGui_ImplWin32_WndProcHandler(gameWindow, m.message, m.wParam, m.lParam);
                return true;
            case WM_LBUTTONDOWN: case WM_LBUTTONDBLCLK:
            case WM_RBUTTONDOWN: case WM_RBUTTONDBLCLK:
            case WM_MBUTTONDOWN: case WM_MBUTTONDBLCLK:
            case WM_XBUTTONDOWN: case WM_XBUTTONDBLCLK:
                withheldButtons[mouseButton(m.message, m.wParam)] = open;
                if (!open) return false;
                forwardPress(kFirstButton + mouseButton(m.message, m.wParam), m);
                return true;
            case WM_LBUTTONUP: case WM_RBUTTONUP: case WM_MBUTTONUP: case WM_XBUTTONUP: {
                bool& withheld = withheldButtons[mouseButton(m.message, m.wParam)];
                if (open || withheld) forwardRelease(kFirstButton + mouseButton(m.message, m.wParam), m);
                if (!withheld) return false;
                withheld = false;
                return true;
            }
            case WM_MOUSEWHEEL:
            case WM_MOUSEHWHEEL:
                if (open) ImGui_ImplWin32_WndProcHandler(gameWindow, m.message, m.wParam, m.lParam);
                return open;
            case WM_MOUSEMOVE:
                return open;
            default:
                return false;
        }
    }

    // The client's chat box is an EDIT control inside its window, so keys do not always go to the main window. This sees
    // the posted messages of every window of the thread, before TranslateMessage.
    LRESULT CALLBACK messageHookProc(int code, WPARAM wParam, LPARAM lParam) {
        if (code == HC_ACTION && wParam == PM_REMOVE && ImGui::GetCurrentContext()) {
            MSG& m = *reinterpret_cast<MSG*>(lParam);
            if (handle(m)) m.message = WM_NULL;
        }
        return CallNextHookEx(messageHook, code, wParam, lParam);
    }

    void hookKeyState() {
        auto exe = reinterpret_cast<uintptr_t>(GetModuleHandleA(nullptr));
        auto nt = reinterpret_cast<const IMAGE_NT_HEADERS*>(exe + reinterpret_cast<const IMAGE_DOS_HEADER*>(exe)->e_lfanew);
        exeBegin = exe;
        exeEnd = exe + nt->OptionalHeader.SizeOfImage;
        DetourTransactionBegin();
        DetourUpdateThread(GetCurrentThread());
        DetourAttach(reinterpret_cast<void**>(&originalGetAsyncKeyState), reinterpret_cast<void*>(getAsyncKeyStateHook));
        DetourAttach(reinterpret_cast<void**>(&originalGetKeyState), reinterpret_cast<void*>(getKeyStateHook));
        DetourAttach(reinterpret_cast<void**>(&originalGetKeyboardState), reinterpret_cast<void*>(getKeyboardStateHook));
        LONG error = DetourTransactionCommit();
        logLine("key state hooks: %s", error == NO_ERROR ? "enabled" : ("Detours error " + std::to_string(error)).c_str());
    }

    // Hooks the system's implementation, found through a device of our own. Whatever wraps the game's devices ends there.
    void hookDirectInput() {
        char path[MAX_PATH] = {};
        GetSystemDirectoryA(path, MAX_PATH);
        HMODULE module = LoadLibraryA((std::string(path) + "\\dinput8.dll").c_str());
        auto create = module ? reinterpret_cast<decltype(&DirectInput8Create)>(GetProcAddress(module, "DirectInput8Create")) : nullptr;
        IDirectInput8A* directInput = nullptr;
        IDirectInputDevice8A* device = nullptr;
        LONG error = -1;
        if (create && SUCCEEDED(create(GetModuleHandleA(nullptr), DIRECTINPUT_VERSION, IID_IDirectInput8A, reinterpret_cast<void**>(&directInput), nullptr))
            && SUCCEEDED(directInput->CreateDevice(GUID_SysMouse, &device, nullptr))) {
            void** methods = *reinterpret_cast<void***>(device);
            originalGetDeviceState = reinterpret_cast<GetDeviceStateFn>(methods[9]);
            originalGetDeviceData = reinterpret_cast<GetDeviceDataFn>(methods[10]);
            DetourTransactionBegin();
            DetourUpdateThread(GetCurrentThread());
            DetourAttach(reinterpret_cast<void**>(&originalGetDeviceState), reinterpret_cast<void*>(getDeviceStateHook));
            DetourAttach(reinterpret_cast<void**>(&originalGetDeviceData), reinterpret_cast<void*>(getDeviceDataHook));
            error = DetourTransactionCommit();
        }
        if (device) device->Release();
        if (directInput) directInput->Release();
        logLine("DirectInput hooks: %s", error == NO_ERROR ? "enabled" : "failed; the game will also react to the mouse while the console is open");
    }
}

void input::install(HWND window, int toggleKey) {
    static bool once = false;
    gameWindow = window;
    toggle = toggleKey;
    if (!once) {
        once = true;
        hookKeyState();
        hookDirectInput();
    }
    DWORD thread = GetWindowThreadProcessId(window, nullptr);
    if (thread == hookedThread) return;
    if (messageHook) UnhookWindowsHookEx(messageHook);
    messageHook = SetWindowsHookExA(WH_GETMESSAGE, messageHookProc, nullptr, thread);
    hookedThread = messageHook ? thread : 0;
    logLine("window message hook: %s", messageHook ? "enabled" : "failed; the console cannot be opened");
}

bool input::consoleOpen() {
    return open;
}

unsigned input::openings() {
    return openCount;
}

void input::setConsoleOpen(bool value) {
    if (value && !open) openCount++;
    open = value;
    if (!ImGui::GetCurrentContext()) return;
    ImGuiIO& io = ImGui::GetIO();
    bool captured = ImGui::IsAnyMouseDown();
    memset(io.KeysDown, 0, sizeof(io.KeysDown));
    memset(io.MouseDown, 0, sizeof(io.MouseDown));
    memset(pressedThisFrame, 0, sizeof(pressedThisFrame));
    memset(releaseAfterFrame, 0, sizeof(releaseAfterFrame));
    if (captured && GetCapture() == gameWindow) ReleaseCapture();
}

void input::frameDone() {
    ImGuiIO& io = ImGui::GetIO();
    bool buttonReleased = false;
    for (int i = 0; i < kFirstButton + 5; i++) {
        pressedThisFrame[i] = false;
        if (!releaseAfterFrame[i]) continue;
        releaseAfterFrame[i] = false;
        if (i < kFirstButton) {
            io.KeysDown[i] = false;
        } else {
            io.MouseDown[i - kFirstButton] = false;
            buttonReleased = true;
        }
    }
    if (buttonReleased && !ImGui::IsAnyMouseDown() && GetCapture() == gameWindow) ReleaseCapture();
}
