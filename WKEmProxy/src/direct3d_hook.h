#pragma once

#include <Windows.h>

// Starts the console with the first IDirect3D9 the game creates. Call it from DllMain: Load.exe imports d3d9.dll before
// dinput8.dll, so the system's Direct3D is mapped by then and no game code has run.
void hookDirect3D(HMODULE self);
