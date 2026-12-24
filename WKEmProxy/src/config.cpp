#include "config.h"

#include <Windows.h>

static std::string readString(const std::string& path, const char* section, const char* key, const std::string& fallback) {
    char value[256];
    GetPrivateProfileStringA(section, key, fallback.c_str(), value, sizeof(value), path.c_str());
    return value;
}

Config Config::load(const std::string& iniPath) {
    Config c;
    c.discordEnabled = GetPrivateProfileIntA("Discord", "enabled", c.discordEnabled, iniPath.c_str()) != 0;
    c.discordClientId = readString(iniPath, "Discord", "client_id", c.discordClientId);
    c.discordLargeImage = readString(iniPath, "Discord", "large_image", c.discordLargeImage);
    c.discordLargeText = readString(iniPath, "Discord", "large_text", c.discordLargeText);
    return c;
}
