#include "json.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <stdexcept>

namespace {
    const Json kNull;
    constexpr int kMaxDepth = 16;

    class Parser {
    public:
        explicit Parser(const std::string& s) : p(s.c_str()), end(p + s.size()) {}

        Json document() {
            Json v = value(0);
            skipSpace();
            if (p != end) fail("text after the JSON value");
            return v;
        }

    private:
        const char *p, *end;

        [[noreturn]] static void fail(const char* why) { throw std::runtime_error(std::string("invalid JSON: ") + why); }

        void skipSpace() {
            while (p != end && (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n')) p++;
        }

        void word(const char* w) {
            size_t n = strlen(w);
            if (static_cast<size_t>(end - p) < n || memcmp(p, w, n) != 0) fail("unknown word");
            p += n;
        }

        Json value(int depth) {
            if (depth > kMaxDepth) fail("nested too deeply");
            skipSpace();
            if (p == end) fail("unexpected end");
            switch (*p) {
                case '{': return object(depth);
                case '[': return array(depth);
                case '"': return Json(string());
                case 't': word("true"); return Json(true);
                case 'f': word("false"); return Json(false);
                case 'n': word("null"); return Json();
                default: return number();
            }
        }

        Json number() {
            if (*p != '-' && (*p < '0' || *p > '9')) fail("unexpected character");
            char* stop = nullptr;
            double v = strtod(p, &stop); // the text is null-terminated
            if (stop == p || !std::isfinite(v)) fail("bad number");
            p = stop;
            return Json(v);
        }

        unsigned hex4() {
            if (end - p < 4) fail("bad \\u escape");
            unsigned v = 0;
            for (int i = 0; i < 4; i++) {
                char c = *p++;
                v <<= 4;
                if (c >= '0' && c <= '9') v |= c - '0';
                else if (c >= 'a' && c <= 'f') v |= c - 'a' + 10;
                else if (c >= 'A' && c <= 'F') v |= c - 'A' + 10;
                else fail("bad \\u escape");
            }
            return v;
        }

        static void utf8(std::string& out, unsigned c) {
            if (c < 0x80) {
                out += static_cast<char>(c);
            } else if (c < 0x800) {
                out += static_cast<char>(0xC0 | c >> 6);
                out += static_cast<char>(0x80 | (c & 0x3F));
            } else if (c < 0x10000) {
                out += static_cast<char>(0xE0 | c >> 12);
                out += static_cast<char>(0x80 | (c >> 6 & 0x3F));
                out += static_cast<char>(0x80 | (c & 0x3F));
            } else {
                out += static_cast<char>(0xF0 | c >> 18);
                out += static_cast<char>(0x80 | (c >> 12 & 0x3F));
                out += static_cast<char>(0x80 | (c >> 6 & 0x3F));
                out += static_cast<char>(0x80 | (c & 0x3F));
            }
        }

        std::string string() {
            std::string out;
            for (p++;; ) {
                if (p == end) fail("unterminated string");
                char c = *p++;
                if (c == '"') return out;
                if (static_cast<unsigned char>(c) < 0x20) fail("control character in a string");
                if (c != '\\') {
                    out += c;
                    continue;
                }
                if (p == end) fail("unterminated string");
                switch (c = *p++) {
                    case '"': case '\\': case '/': out += c; break;
                    case 'b': out += '\b'; break;
                    case 'f': out += '\f'; break;
                    case 'n': out += '\n'; break;
                    case 'r': out += '\r'; break;
                    case 't': out += '\t'; break;
                    case 'u': {
                        unsigned u = hex4();
                        if (u >= 0xD800 && u < 0xDC00) {
                            if (end - p < 2 || p[0] != '\\' || p[1] != 'u') fail("lone surrogate");
                            p += 2;
                            unsigned low = hex4();
                            if (low < 0xDC00 || low > 0xDFFF) fail("lone surrogate");
                            u = 0x10000 + ((u - 0xD800) << 10) + (low - 0xDC00);
                        } else if (u >= 0xDC00 && u < 0xE000) {
                            fail("lone surrogate");
                        }
                        utf8(out, u);
                        break;
                    }
                    default: fail("bad escape");
                }
            }
        }

        Json array(int depth) {
            Json out = Json::array();
            p++;
            skipSpace();
            if (p != end && *p == ']') { p++; return out; }
            for (;;) {
                out.push(value(depth + 1));
                skipSpace();
                if (p == end) fail("unterminated array");
                char c = *p++;
                if (c == ']') return out;
                if (c != ',') fail("expected , or ]");
            }
        }

        Json object(int depth) {
            Json out = Json::object();
            p++;
            skipSpace();
            if (p != end && *p == '}') { p++; return out; }
            for (;;) {
                skipSpace();
                if (p == end || *p != '"') fail("expected a member name");
                std::string key = string();
                skipSpace();
                if (p == end || *p++ != ':') fail("expected :");
                out.set(key, value(depth + 1));
                skipSpace();
                if (p == end) fail("unterminated object");
                char c = *p++;
                if (c == '}') return out;
                if (c != ',') fail("expected , or }");
            }
        }
    };

    void quote(std::string& out, const std::string& s) {
        out += '"';
        for (char c : s) {
            if (c == '"' || c == '\\') {
                out += '\\';
                out += c;
            } else if (static_cast<unsigned char>(c) < 0x20) {
                char hex[8];
                snprintf(hex, sizeof(hex), "\\u%04x", c);
                out += hex;
            } else {
                out += c;
            }
        }
        out += '"';
    }

    void write(std::string& out, const Json& j) {
        switch (j.type) {
            case Json::Null: out += "null"; break;
            case Json::Bool: out += j.number != 0 ? "true" : "false"; break;
            case Json::Number: {
                char n[32];
                if (!std::isfinite(j.number)) snprintf(n, sizeof(n), "null");
                else snprintf(n, sizeof(n), j.number == std::floor(j.number) && std::fabs(j.number) < 1e15 ? "%.0f" : "%.9g", j.number);
                out += n;
                break;
            }
            case Json::String: quote(out, j.text); break;
            case Json::Array: {
                out += '[';
                const char* separator = "";
                for (const Json& v : j.items) { out += separator; write(out, v); separator = ","; }
                out += ']';
                break;
            }
            case Json::Object: {
                out += '{';
                const char* separator = "";
                for (const auto& m : j.members) {
                    out += separator;
                    quote(out, m.first);
                    out += ':';
                    write(out, m.second);
                    separator = ",";
                }
                out += '}';
                break;
            }
        }
    }
}

Json Json::parse(const std::string& text) {
    return Parser(text).document();
}

std::string Json::dump() const {
    std::string out;
    write(out, *this);
    return out;
}

const Json& Json::operator[](const std::string& key) const {
    auto it = members.find(key);
    return it == members.end() ? kNull : it->second;
}
