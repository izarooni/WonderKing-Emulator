#pragma once

#include <d3d9.h>

namespace render {
    // Hooks CreateDevice of this interface, and Reset and Present of the devices it creates
    void hook(IDirect3D9* d3d, int toggleKey);
}
