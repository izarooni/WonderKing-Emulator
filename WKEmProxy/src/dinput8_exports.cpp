#include <Windows.h>
#include <Unknwn.h>
#include <string>

// Loaded on first use because LoadLibrary is not allowed in DllMain
static FARPROC systemExport(const char* name) {
    static HMODULE module = [] {
        char path[MAX_PATH] = {};
        GetSystemDirectoryA(path, MAX_PATH); // SysWOW64 for this 32-bit process
        return LoadLibraryA((std::string(path) + "\\dinput8.dll").c_str());
    }();
    return module ? GetProcAddress(module, name) : nullptr;
}

extern "C" HRESULT WINAPI DirectInput8Create(HINSTANCE instance, DWORD version, REFIID riid, LPVOID* out, IUnknown* outer) {
    auto create = reinterpret_cast<decltype(&DirectInput8Create)>(systemExport("DirectInput8Create"));
    return create ? create(instance, version, riid, out, outer) : E_FAIL;
}

extern "C" const void* WINAPI GetdfDIJoystick() {
    auto f = reinterpret_cast<decltype(&GetdfDIJoystick)>(systemExport("GetdfDIJoystick"));
    return f ? f() : nullptr;
}

extern "C" HRESULT WINAPI DllCanUnloadNow() {
    return S_FALSE;
}

extern "C" HRESULT WINAPI DllGetClassObject(REFCLSID clsid, REFIID riid, LPVOID* out) {
    auto f = reinterpret_cast<HRESULT(WINAPI*)(REFCLSID, REFIID, LPVOID*)>(systemExport("DllGetClassObject"));
    return f ? f(clsid, riid, out) : E_FAIL;
}

extern "C" HRESULT WINAPI DllRegisterServer() {
    return E_NOTIMPL;
}

extern "C" HRESULT WINAPI DllUnregisterServer() {
    return E_NOTIMPL;
}
