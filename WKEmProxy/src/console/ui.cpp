#include "ui.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>

#include "game.h"
#include "imgui.h"
#include "input.h"
#include "log.h"
#include "packet_log.h"

namespace {
    bool overlay = false;

    // Nothing is drawn while the console is closed, so ImGui does not notice that it reappears
    unsigned drawnOpening = 0;
    bool focusCommand = false;

    bool followLog = true;
    ImVec2 logSize;
    // of the lines in logTops, which has where each line starts and the end of the last one
    float logWidth = 0;
    uint64_t logFirst = 0, logLast = 0;
    std::vector<float> logTops{0.0f};

    char command[256];
    std::deque<std::string> history;
    int historyIndex = -1; // -1 is the line being typed

    PacketFilter filter;
    char filterOpcode[8];
    char filterName[32];
    std::vector<Packet> shown;
    uint64_t shownUpTo = 0;
    bool refilter = true, followPackets = true;
    Packet selected;

    char sendOpcode[8];
    std::vector<char> sendHex(3 * kMaxStoredBody + 1);
    int sendServer = 1;

    int recallHistory(ImGuiInputTextCallbackData* data) {
        int step = data->EventKey == ImGuiKey_UpArrow ? 1 : -1;
        int next = historyIndex + step;
        if (next < -1 || next >= static_cast<int>(history.size())) return 0;
        historyIndex = next;
        data->DeleteChars(0, data->BufTextLen);
        if (next >= 0) data->InsertChars(0, history[next].c_str());
        return 0;
    }

    // Lines wrap at the edge of the window, so each has its own height and ImGuiListClipper can't be used
    void drawLog() {
        ImGui::BeginChild("log", ImVec2(0, -ImGui::GetFrameHeightWithSpacing()), true);
        std::vector<LogLine> lines = logSince(0, SIZE_MAX);
        uint64_t first = lines.empty() ? 0 : lines.front().seq, last = lines.empty() ? 0 : lines.back().seq;

        ImVec2 size = ImGui::GetWindowSize();
        bool resized = size.x != logSize.x || size.y != logSize.y;
        logSize = size;
        // resizing moves the end of the log, which is not the same as scrolling away from it
        if (!resized) followLog = ImGui::GetScrollY() >= ImGui::GetScrollMaxY() - 1;
        if (last > logLast) followLog = true;

        const float spacing = ImGui::GetStyle().ItemSpacing.y;
        float textX = ImGui::CalcTextSize("00:00:00.000").x + ImGui::GetStyle().ItemSpacing.x;
        float width = std::max(ImGui::GetContentRegionAvail().x - textX, 1.0f);
        if (width != logWidth || first != logFirst || last != logLast || lines.size() + 1 != logTops.size()) {
            logWidth = width;
            logFirst = first;
            logLast = std::max(last, logLast); // stays when the log is cleared
            logTops.assign(1, 0.0f);
            for (const LogLine& line : lines) {
                logTops.push_back(logTops.back() + ImGui::CalcTextSize(line.text.c_str(), nullptr, false, width).y + spacing);
            }
        }

        ImVec2 start = ImGui::GetCursorPos();
        float from = ImGui::GetScrollY() - start.y, to = from + size.y;
        size_t i = std::upper_bound(logTops.begin(), logTops.end(), from) - logTops.begin();
        for (i = i > 0 ? i - 1 : 0; i < lines.size() && logTops[i] < to; i++) {
            ImGui::SetCursorPos(ImVec2(start.x, start.y + logTops[i]));
            ImGui::TextDisabled("%s", lines[i].time.c_str());
            ImGui::SetCursorPos(ImVec2(start.x + textX, start.y + logTops[i]));
            ImGui::PushTextWrapPos(start.x + textX + width);
            ImGui::TextUnformatted(lines[i].text.c_str());
            ImGui::PopTextWrapPos();
        }
        ImGui::SetCursorPos(ImVec2(start.x, start.y + logTops.back()));
        ImGui::Dummy(ImVec2(0, 0));
        if (followLog) ImGui::SetScrollHereY(1.0f);
        ImGui::EndChild();

        if (focusCommand) ImGui::SetKeyboardFocusHere();
        focusCommand = false;
        ImGui::SetNextItemWidth(-60);
        if (ImGui::InputTextWithHint("##command", "chat text or server command, for example /whereami", command, sizeof(command),
                ImGuiInputTextFlags_EnterReturnsTrue | ImGuiInputTextFlags_CallbackHistory, recallHistory)) {
            if (command[0]) {
                std::string text = command;
                logLine("> %s", command);
                game::post("send", [text] { game::sendChat(text); });
                history.push_front(text);
                if (history.size() > 50) history.pop_back();
                historyIndex = -1;
                command[0] = 0;
            }
            ImGui::SetKeyboardFocusHere(-1);
        }
        ImGui::SameLine();
        if (ImGui::Button("Clear")) logClear();
    }

    std::string hexView(const Packet& p) {
        std::string out;
        char text[16];
        for (size_t row = 0; row < p.body.size(); row += 16) {
            snprintf(text, sizeof(text), "%04X  ", static_cast<unsigned>(row));
            out += text;
            for (size_t i = row; i < row + 16; i++) {
                if (i < p.body.size()) snprintf(text, sizeof(text), "%02X ", p.body[i]);
                out += i < p.body.size() ? text : "   ";
                if (i % 8 == 7) out += ' ';
            }
            for (size_t i = row; i < row + 16 && i < p.body.size(); i++) out += p.body[i] >= 32 && p.body[i] < 127 ? static_cast<char>(p.body[i]) : '.';
            out += '\n';
        }
        return out;
    }

    // Keeps only what is new since the last frame, so that a full log costs nothing while nothing arrives
    void updatePackets() {
        if (refilter) {
            shown.clear();
            shownUpTo = 0;
            refilter = false;
        }
        uint64_t last = packets::lastSeq();
        if (last == shownUpTo) return;
        PacketFilter fresh = filter;
        fresh.since = shownUpTo;
        for (Packet& p : packets::find(fresh, SIZE_MAX, false)) {
            if (filterName[0]) {
                std::string name = packets::name(p.opcode), wanted = filterName;
                auto lower = [](std::string& s) { for (char& c : s) if (c >= 'A' && c <= 'Z') c += 32; };
                lower(name);
                lower(wanted);
                if (name.find(wanted) == std::string::npos) continue;
            }
            shown.push_back(std::move(p));
        }
        if (shown.size() > 5000) shown.erase(shown.begin(), shown.end() - 5000);
        shownUpTo = last;
    }

    void drawPackets() {
        bool paused = packets::paused();
        if (ImGui::Checkbox("Pause", &paused)) packets::setPaused(paused);
        ImGui::SameLine();
        if (ImGui::Button("Clear")) {
            packets::clear();
            refilter = true;
        }
        ImGui::SameLine();
        ImGui::Checkbox("Follow", &followPackets);
        ImGui::SameLine();
        ImGui::SetNextItemWidth(100);
        if (ImGui::Combo("##direction", &filter.direction, "both\0sent\0received\0")) refilter = true;
        ImGui::SameLine();
        ImGui::SetNextItemWidth(60);
        if (ImGui::InputTextWithHint("##opcode", "opcode", filterOpcode, sizeof(filterOpcode), ImGuiInputTextFlags_CharsDecimal)) {
            filter.opcode = filterOpcode[0] ? atoi(filterOpcode) : -1;
            refilter = true;
        }
        ImGui::SameLine();
        ImGui::SetNextItemWidth(130);
        if (ImGui::InputTextWithHint("##name", "name contains", filterName, sizeof(filterName))) refilter = true;

        updatePackets();
        if (ImGui::BeginTable("packets", 6, ImGuiTableFlags_ScrollY | ImGuiTableFlags_RowBg | ImGuiTableFlags_BordersInnerV | ImGuiTableFlags_Resizable,
                ImVec2(0, ImGui::GetContentRegionAvail().y * 0.55f))) {
            ImGui::TableSetupScrollFreeze(0, 1);
            ImGui::TableSetupColumn("time", ImGuiTableColumnFlags_WidthFixed, 90);
            ImGui::TableSetupColumn("", ImGuiTableColumnFlags_WidthFixed, 40);
            ImGui::TableSetupColumn("source", ImGuiTableColumnFlags_WidthFixed, 60);
            ImGui::TableSetupColumn("opcode", ImGuiTableColumnFlags_WidthFixed, 50);
            ImGui::TableSetupColumn("name", ImGuiTableColumnFlags_WidthStretch);
            ImGui::TableSetupColumn("size", ImGuiTableColumnFlags_WidthFixed, 50);
            ImGui::TableHeadersRow();
            ImGuiListClipper clipper;
            clipper.Begin(static_cast<int>(shown.size()));
            while (clipper.Step()) {
                for (int i = clipper.DisplayStart; i < clipper.DisplayEnd; i++) {
                    const Packet& p = shown[i];
                    ImGui::PushID(i);
                    ImGui::TableNextRow();
                    ImGui::TableNextColumn();
                    if (ImGui::Selectable(p.time.c_str(), p.seq == selected.seq, ImGuiSelectableFlags_SpanAllColumns)) {
                        selected = p;
                        followPackets = false;
                    }
                    ImGui::TableNextColumn();
                    ImGui::TextColored(p.sent ? ImVec4(0.5f, 0.8f, 1, 1) : ImVec4(0.6f, 1, 0.6f, 1), p.sent ? "sent" : "recv");
                    ImGui::TableNextColumn();
                    ImGui::TextUnformatted(p.channel.c_str());
                    ImGui::TableNextColumn();
                    ImGui::Text("%d", p.opcode);
                    ImGui::TableNextColumn();
                    ImGui::TextUnformatted(packets::name(p.opcode));
                    ImGui::TableNextColumn();
                    ImGui::Text("%d", p.size);
                    ImGui::PopID();
                }
            }
            if (followPackets) ImGui::SetScrollHereY(1.0f);
            ImGui::EndTable();
        }

        if (!selected.seq) {
            ImGui::TextDisabled("select a packet to see its body; offset 0 is the first byte after the header");
            return;
        }
        ImGui::Text("%s %d %s, %d bytes", selected.sent ? "sent" : "received", selected.opcode, packets::name(selected.opcode), selected.size);
        ImGui::SameLine();
        if (ImGui::SmallButton("Copy hex")) ImGui::SetClipboardText(toHex(selected.body.data(), selected.body.size()).c_str());
        ImGui::SameLine();
        if (ImGui::SmallButton("Edit in Send")) {
            snprintf(sendOpcode, sizeof(sendOpcode), "%d", selected.opcode);
            std::string hex;
            for (uint8_t b : selected.body) hex += toHex(&b, 1) + " ";
            snprintf(sendHex.data(), sendHex.size(), "%s", hex.c_str());
            sendServer = selected.channel == "login" ? 0 : 1;
        }
        ImGui::BeginChild("hex", ImVec2(0, 0), true, ImGuiWindowFlags_HorizontalScrollbar);
        ImGui::TextUnformatted(hexView(selected).c_str());
        if (selected.size > static_cast<int>(selected.body.size())) ImGui::TextDisabled("(only the first %d bytes were kept)", static_cast<int>(selected.body.size()));
        ImGui::EndChild();
    }

    void drawSend() {
        ImGui::SetNextItemWidth(80);
        ImGui::InputText("opcode", sendOpcode, sizeof(sendOpcode), ImGuiInputTextFlags_CharsDecimal);
        int opcode = atoi(sendOpcode);
        ImGui::SameLine();
        ImGui::TextDisabled("%s", packets::name(opcode));
        ImGui::RadioButton("login server", &sendServer, 0);
        ImGui::SameLine();
        ImGui::RadioButton("channel server", &sendServer, 1);
        ImGui::TextUnformatted("body in hex, without the header");
        ImGui::InputTextMultiline("##hex", sendHex.data(), sendHex.size(), ImVec2(-1, ImGui::GetContentRegionAvail().y - ImGui::GetFrameHeightWithSpacing()));

        bool send = ImGui::Button("Send to server");
        ImGui::SameLine();
        bool inject = ImGui::Button("Inject as received");
        if (!send && !inject) return;
        std::string hex = sendHex.data();
        auto server = sendServer ? game::Channel : game::Login;
        game::post(send ? "send packet" : "inject packet", [=] {
            std::vector<uint8_t> body = fromHex(hex, 19992);
            if (send) game::sendPacket(server, opcode, body);
            else game::injectPacket(server, opcode, body);
            logLine("%s %d %s, %u bytes", send ? "sent" : "injected", opcode, packets::name(opcode), static_cast<unsigned>(body.size()));
        });
    }

    void drawPlayer(const game::Player& p) {
        if (!p.inGame) {
            ImGui::TextUnformatted(game::available() ? "no character is in the game" : "the game hooks are disabled, see Hooks");
            return;
        }
        ImGui::Text("%s, id %d, map %d, position %.1f, %.1f", p.name.c_str(), p.characterId, p.mapId, p.x, p.y);
        if (ImGui::BeginTable("player", 4, ImGuiTableFlags_RowBg | ImGuiTableFlags_BordersInnerV)) {
            for (size_t i = 0; i < p.fields.size(); i++) {
                ImGui::TableNextColumn();
                ImGui::TextUnformatted(game::playerFields()[i].name);
                ImGui::TableNextColumn();
                ImGui::Text("%d", p.fields[i]);
            }
            ImGui::EndTable();
        }
    }

    void drawNpcs(const game::Player& p, const std::vector<game::Npc>& npcs) {
        ImGui::Checkbox("Labels over NPCs", &overlay);
        ImGui::SameLine();
        ImGui::TextDisabled("%u in this map", static_cast<unsigned>(npcs.size()));
        if (!ImGui::BeginTable("npcs", 7, ImGuiTableFlags_ScrollY | ImGuiTableFlags_RowBg | ImGuiTableFlags_BordersInnerV)) return;
        ImGui::TableSetupScrollFreeze(0, 1);
        for (const char* title : {"object", "npc", "name", "x", "y", "hp", "distance"}) ImGui::TableSetupColumn(title);
        ImGui::TableHeadersRow();
        for (const game::Npc& n : npcs) {
            ImGui::TableNextColumn();
            ImGui::Text("%d", n.objectId);
            ImGui::TableNextColumn();
            ImGui::Text("%d", n.npcId);
            ImGui::TableNextColumn();
            ImGui::TextUnformatted(n.name.c_str());
            ImGui::TableNextColumn();
            ImGui::Text("%.0f", n.x);
            ImGui::TableNextColumn();
            ImGui::Text("%.0f", n.y);
            ImGui::TableNextColumn();
            ImGui::Text("%d / %d", n.hp, n.maxHp);
            ImGui::TableNextColumn();
            if (p.inGame) ImGui::Text("%.0f", std::hypot(n.x - p.x, n.y - p.y));
        }
        ImGui::EndTable();
    }

    void drawHooks() {
        for (const game::Hook& h : game::hooks()) {
            ImGui::TextColored(h.enabled ? ImVec4(0.6f, 1, 0.6f, 1) : ImVec4(1, 0.5f, 0.4f, 1), "%s", h.enabled ? "on " : "off");
            ImGui::SameLine();
            ImGui::TextWrapped("%s at 0x%X: %s", h.name, static_cast<unsigned>(h.address), h.status.c_str());
        }
    }

    void drawOverlay(const std::vector<game::Npc>& npcs) {
        int cameraX, cameraY;
        if (!game::camera(cameraX, cameraY)) return;
        ImDrawList* list = ImGui::GetBackgroundDrawList();
        char text[96];
        for (const game::Npc& n : npcs) {
            snprintf(text, sizeof(text), "%d: %s (%d) %d/%d", n.objectId, n.name.c_str(), n.npcId, n.hp, n.maxHp);
            ImVec2 at(n.x - cameraX, n.y - cameraY);
            list->AddCircleFilled(at, 3, IM_COL32(255, 220, 60, 255));
            list->AddText(ImVec2(at.x + 6, at.y - 6), IM_COL32(0, 0, 0, 255), text);
            list->AddText(ImVec2(at.x + 5, at.y - 7), IM_COL32(255, 220, 60, 255), text);
        }
    }
}

bool ui::overlayEnabled() {
    return overlay;
}

void ui::applyStyle() {
    ImGui::StyleColorsDark();
    ImGuiStyle& style = ImGui::GetStyle();
    style.WindowRounding = 3;
    style.Colors[ImGuiCol_WindowBg].w = 0.93f;
}

void ui::draw(bool consoleOpen) {
    game::Player player;
    std::vector<game::Npc> npcs;
    if (overlay || consoleOpen) {
        player = game::player();
        npcs = game::npcs();
    }
    if (overlay) drawOverlay(npcs);
    if (!consoleOpen) return;

    if (drawnOpening != input::openings()) {
        drawnOpening = input::openings();
        ImGui::SetNextWindowFocus();
        focusCommand = true;
    }
    ImVec2 screen = ImGui::GetIO().DisplaySize;
    ImGui::SetNextWindowPos(ImVec2(10, 10), ImGuiCond_FirstUseEver);
    ImGui::SetNextWindowSize(ImVec2(std::min(760.0f, screen.x - 20), std::min(440.0f, screen.y - 20)), ImGuiCond_FirstUseEver);
    if (ImGui::Begin("WKEmProxy", nullptr, ImGuiWindowFlags_NoCollapse) && ImGui::BeginTabBar("tabs")) {
        if (ImGui::BeginTabItem("Console")) { drawLog(); ImGui::EndTabItem(); }
        if (ImGui::BeginTabItem("Packets")) { drawPackets(); ImGui::EndTabItem(); }
        if (ImGui::BeginTabItem("Send")) { drawSend(); ImGui::EndTabItem(); }
        if (ImGui::BeginTabItem("Player")) { drawPlayer(player); ImGui::EndTabItem(); }
        if (ImGui::BeginTabItem("NPCs")) { drawNpcs(player, npcs); ImGui::EndTabItem(); }
        if (ImGui::BeginTabItem("Hooks")) { drawHooks(); ImGui::EndTabItem(); }
        ImGui::EndTabBar();
    }
    ImGui::End();
}
