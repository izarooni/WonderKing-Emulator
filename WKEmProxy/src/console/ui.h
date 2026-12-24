#pragma once

namespace ui {
    void applyStyle();
    // Between ImGui::NewFrame and ImGui::Render. The overlay is drawn even while the console is closed.
    void draw(bool consoleOpen);
    bool overlayEnabled();
}
