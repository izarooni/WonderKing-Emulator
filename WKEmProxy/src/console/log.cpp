#include "log.h"

#include <Windows.h>
#include <cstdarg>
#include <cstdio>
#include <deque>
#include <mutex>
#include <share.h>

namespace {
    constexpr size_t kMaxLines = 2000;

    struct State {
        std::mutex mutex;
        std::deque<LogLine> lines;
        uint64_t seq = 0;
        FILE* file = nullptr;
    };

    // never destroyed: other threads may still log while the process ends
    State& state() {
        static State& s = *new State;
        return s;
    }
}

std::string timeNow() {
    SYSTEMTIME t;
    GetLocalTime(&t);
    char text[16];
    snprintf(text, sizeof(text), "%02u:%02u:%02u.%03u", t.wHour, t.wMinute, t.wSecond, t.wMilliseconds);
    return text;
}

void logLine(const char* format, ...) {
    char text[1024];
    va_list args;
    va_start(args, format);
    vsnprintf(text, sizeof(text), format, args);
    va_end(args);

    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    s.lines.push_back({++s.seq, timeNow(), text});
    if (s.lines.size() > kMaxLines) s.lines.pop_front();
    if (s.file) {
        fprintf(s.file, "%s %s\n", s.lines.back().time.c_str(), text);
        fflush(s.file);
    }
}

std::vector<LogLine> logSince(uint64_t since, size_t limit) {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    std::vector<LogLine> out;
    for (const LogLine& line : s.lines) {
        if (out.size() >= limit) break;
        if (line.seq > since) out.push_back(line);
    }
    return out;
}

void logClear() {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    s.lines.clear();
}

void logToFile(const std::string& path) {
    State& s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    if (!s.file) s.file = _fsopen(path.c_str(), "w", _SH_DENYWR);
}
