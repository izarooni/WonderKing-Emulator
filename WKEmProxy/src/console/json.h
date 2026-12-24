#pragma once

#include <map>
#include <string>
#include <vector>

// Just enough JSON for the bridge. Strings are UTF-8.
class Json {
public:
    enum Type { Null, Bool, Number, String, Array, Object };

    Json() = default;
    Json(bool v) : type(Bool), number(v) {}
    Json(int v) : type(Number), number(v) {}
    Json(unsigned v) : type(Number), number(v) {}
    Json(unsigned long v) : type(Number), number(v) {}
    Json(unsigned long long v) : type(Number), number(static_cast<double>(v)) {}
    Json(double v) : type(Number), number(v) {}
    Json(const char* v) : type(String), text(v) {}
    Json(std::string v) : type(String), text(std::move(v)) {}

    static Json array() { Json j; j.type = Array; return j; }
    static Json object() { Json j; j.type = Object; return j; }

    // throws std::runtime_error if the text is not exactly one JSON value
    static Json parse(const std::string& text);
    std::string dump() const;

    Json& set(const std::string& key, Json value) { type = Object; members[key] = std::move(value); return *this; }
    Json& push(Json value) { type = Array; items.push_back(std::move(value)); return *this; }

    // null if this is not an object or has no such member
    const Json& operator[](const std::string& key) const;

    bool isNull() const { return type == Null; }

    Type type = Null;
    double number = 0; // also holds a Bool
    std::string text;
    std::vector<Json> items;
    std::map<std::string, Json> members;
};
