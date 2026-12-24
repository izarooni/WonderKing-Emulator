#pragma once

#include <cstdint>
#include <string>
#include <vector>

struct LogLine {
    uint64_t seq;
    std::string time; // HH:MM:SS.mmm
    std::string text; // UTF-8
};

// Safe from any thread
void logLine(const char* format, ...);
// lines with seq > since, oldest first
std::vector<LogLine> logSince(uint64_t since, size_t limit);
void logClear();
// also appends every following line to this file, which is started anew
void logToFile(const std::string& path);

std::string timeNow();
