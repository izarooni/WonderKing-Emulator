#pragma once

#include <string>

namespace bridge {
    // Serves newline-delimited JSON on 127.0.0.1 from its own threads
    void start(int port);
    // Handles one request line; exposed for tests. Sets hangUp if the line is not a JSON request.
    std::string handle(const std::string& line, bool& hangUp);
}
