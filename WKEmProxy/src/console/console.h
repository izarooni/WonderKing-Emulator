#pragma once

#include <Windows.h>

struct IDirect3D9;

// The one attach point of the console and bridge. Whichever proxy DLL hosts them calls this with every IDirect3D9 the
// game gets from Direct3DCreate9, before returning it to the game. That is after the client has unpacked itself, and
// outside DllMain. The first call reads wkemproxy.ini next to `self` and starts everything.
void attachConsole(HMODULE self, IDirect3D9* d3d);
