#pragma once

#include <string>

struct Config {
    bool discordEnabled = true;
    std::string discordClientId = "671910991755214869";
    std::string discordLargeImage = "icon";
    std::string discordLargeText = "by izarooni!";

    // missing files or keys leave the defaults
    static Config load(const std::string& iniPath);
};
