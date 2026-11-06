#include "atelier/json.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace atelier {

namespace {

const std::string kEmptyString;
const Json::Array kEmptyArray;
const Json::Object kEmptyObject;
const Json kNull;

void writeString(std::string& out, const std::string& s) {
    out += '"';
    for (const char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    char buffer[8];
                    std::snprintf(buffer, sizeof(buffer), "\\u%04x", c);
                    out += buffer;
                } else {
                    out += c;
                }
        }
    }
    out += '"';
}

void writeNumber(std::string& out, double v) {
    if (!std::isfinite(v)) {
        out += "null";
        return;
    }
    char buffer[32];
    if (v == std::floor(v) && std::abs(v) < 9.007199254740992e15) {
        std::snprintf(buffer, sizeof(buffer), "%lld", static_cast<long long>(v));
    } else {
        // 9 Stellen genügen, damit float exakt zurückkommt; Werte stammen aus float.
        std::snprintf(buffer, sizeof(buffer), "%.9g", v);
    }
    out += buffer;
}

class Parser {
public:
    explicit Parser(const std::string& text) : s_(text) {}

    bool parse(Json& out, std::string* error) {
        skip();
        if (!value(out, 0)) return fail(error);
        skip();
        if (pos_ != s_.size()) {
            reason_ = "Zeichen nach dem Ende";
            return fail(error);
        }
        return true;
    }

private:
    static constexpr int kMaxDepth = 64;

    bool fail(std::string* error) const {
        if (error) *error = reason_ + " bei Zeichen " + std::to_string(pos_);
        return false;
    }
    void skip() {
        while (pos_ < s_.size() && (s_[pos_] == ' ' || s_[pos_] == '\n' || s_[pos_] == '\r' || s_[pos_] == '\t')) ++pos_;
    }
    bool literal(const char* word) {
        const std::string w(word);
        if (s_.compare(pos_, w.size(), w) != 0) {
            reason_ = "unbekanntes Wort";
            return false;
        }
        pos_ += w.size();
        return true;
    }
    bool value(Json& out, int depth) {
        if (depth > kMaxDepth) {
            reason_ = "zu tief verschachtelt";
            return false;
        }
        if (pos_ >= s_.size()) {
            reason_ = "unerwartetes Ende";
            return false;
        }
        const char c = s_[pos_];
        if (c == '{') return object(out, depth);
        if (c == '[') return array(out, depth);
        if (c == '"') {
            std::string text;
            if (!string(text)) return false;
            out = Json(std::move(text));
            return true;
        }
        if (c == 't') { out = Json(true); return literal("true"); }
        if (c == 'f') { out = Json(false); return literal("false"); }
        if (c == 'n') { out = Json(); return literal("null"); }
        return number(out);
    }
    bool number(Json& out) {
        const char* begin = s_.c_str() + pos_;
        char* end = nullptr;
        const double v = std::strtod(begin, &end);
        if (end == begin) {
            reason_ = "Zahl erwartet";
            return false;
        }
        pos_ += static_cast<size_t>(end - begin);
        out = Json(v);
        return true;
    }
    bool string(std::string& out) {
        ++pos_;  // "
        while (pos_ < s_.size()) {
            const char c = s_[pos_++];
            if (c == '"') return true;
            if (c != '\\') {
                out += c;
                continue;
            }
            if (pos_ >= s_.size()) break;
            const char e = s_[pos_++];
            switch (e) {
                case '"': out += '"'; break;
                case '\\': out += '\\'; break;
                case '/': out += '/'; break;
                case 'n': out += '\n'; break;
                case 'r': out += '\r'; break;
                case 't': out += '\t'; break;
                case 'b': out += '\b'; break;
                case 'f': out += '\f'; break;
                case 'u': {
                    if (pos_ + 4 > s_.size()) break;
                    const unsigned code = static_cast<unsigned>(std::strtoul(s_.substr(pos_, 4).c_str(), nullptr, 16));
                    pos_ += 4;
                    // Nur die Basisebene als UTF-8 (Aufzeichnungen enthalten sonst nur ASCII).
                    if (code < 0x80) {
                        out += static_cast<char>(code);
                    } else if (code < 0x800) {
                        out += static_cast<char>(0xC0 | (code >> 6));
                        out += static_cast<char>(0x80 | (code & 0x3F));
                    } else {
                        out += static_cast<char>(0xE0 | (code >> 12));
                        out += static_cast<char>(0x80 | ((code >> 6) & 0x3F));
                        out += static_cast<char>(0x80 | (code & 0x3F));
                    }
                    break;
                }
                default:
                    reason_ = "ungültige Escape-Folge";
                    return false;
            }
        }
        reason_ = "Text nicht abgeschlossen";
        return false;
    }
    bool array(Json& out, int depth) {
        ++pos_;  // [
        Json::Array items;
        skip();
        if (pos_ < s_.size() && s_[pos_] == ']') {
            ++pos_;
            out = Json(std::move(items));
            return true;
        }
        while (true) {
            skip();
            Json item;
            if (!value(item, depth + 1)) return false;
            items.push_back(std::move(item));
            skip();
            if (pos_ < s_.size() && s_[pos_] == ',') {
                ++pos_;
                continue;
            }
            if (pos_ < s_.size() && s_[pos_] == ']') {
                ++pos_;
                out = Json(std::move(items));
                return true;
            }
            reason_ = "',' oder ']' erwartet";
            return false;
        }
    }
    bool object(Json& out, int depth) {
        ++pos_;  // {
        Json::Object fields;
        skip();
        if (pos_ < s_.size() && s_[pos_] == '}') {
            ++pos_;
            out = Json(std::move(fields));
            return true;
        }
        while (true) {
            skip();
            if (pos_ >= s_.size() || s_[pos_] != '"') {
                reason_ = "Feldname erwartet";
                return false;
            }
            std::string key;
            if (!string(key)) return false;
            skip();
            if (pos_ >= s_.size() || s_[pos_] != ':') {
                reason_ = "':' erwartet";
                return false;
            }
            ++pos_;
            skip();
            Json item;
            if (!value(item, depth + 1)) return false;
            fields[key] = std::move(item);
            skip();
            if (pos_ < s_.size() && s_[pos_] == ',') {
                ++pos_;
                continue;
            }
            if (pos_ < s_.size() && s_[pos_] == '}') {
                ++pos_;
                out = Json(std::move(fields));
                return true;
            }
            reason_ = "',' oder '}' erwartet";
            return false;
        }
    }

    const std::string& s_;
    size_t pos_ = 0;
    std::string reason_;
};

constexpr char kBase64[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

}  // namespace

const std::string& Json::string() const { return type_ == Type::String ? string_ : kEmptyString; }
const Json::Array& Json::array() const { return type_ == Type::Array ? array_ : kEmptyArray; }
const Json::Object& Json::object() const { return type_ == Type::Object ? object_ : kEmptyObject; }

const Json& Json::operator[](const std::string& key) const {
    if (type_ != Type::Object) return kNull;
    const auto it = object_.find(key);
    return it == object_.end() ? kNull : it->second;
}

std::string Json::dump() const {
    std::string out;
    write(out, 0);
    out += '\n';
    return out;
}

void Json::write(std::string& out, int depth) const {
    switch (type_) {
        case Type::Null: out += "null"; break;
        case Type::Bool: out += bool_ ? "true" : "false"; break;
        case Type::Number: writeNumber(out, number_); break;
        case Type::String: writeString(out, string_); break;
        case Type::Array: {
            // Listen direkt in Objekten (z. B. die Ereignisse) bekommen eine Zeile pro Eintrag.
            const bool lines = depth == 1;
            out += '[';
            for (size_t i = 0; i < array_.size(); ++i) {
                if (i > 0) out += ',';
                if (lines) out += "\n  ";
                array_[i].write(out, depth + 1);
            }
            if (lines && !array_.empty()) out += '\n';
            out += ']';
            break;
        }
        case Type::Object: {
            out += '{';
            bool first = true;
            for (const auto& [key, value] : object_) {
                if (!first) out += ',';
                first = false;
                if (depth == 0) out += '\n';
                writeString(out, key);
                out += ':';
                value.write(out, depth + 1);
            }
            if (depth == 0 && !object_.empty()) out += '\n';
            out += '}';
            break;
        }
    }
}

bool Json::parse(const std::string& text, Json& out, std::string* error) {
    return Parser(text).parse(out, error);
}

std::string base64Encode(const std::vector<uint8_t>& data) {
    std::string out;
    out.reserve((data.size() + 2) / 3 * 4);
    for (size_t i = 0; i < data.size(); i += 3) {
        const uint32_t n = (static_cast<uint32_t>(data[i]) << 16) |
                           (i + 1 < data.size() ? static_cast<uint32_t>(data[i + 1]) << 8 : 0u) |
                           (i + 2 < data.size() ? static_cast<uint32_t>(data[i + 2]) : 0u);
        out += kBase64[(n >> 18) & 63];
        out += kBase64[(n >> 12) & 63];
        out += i + 1 < data.size() ? kBase64[(n >> 6) & 63] : '=';
        out += i + 2 < data.size() ? kBase64[n & 63] : '=';
    }
    return out;
}

bool base64Decode(const std::string& text, std::vector<uint8_t>& out) {
    out.clear();
    uint32_t buffer = 0;
    int bits = 0;
    for (const char c : text) {
        if (c == '=') break;
        const char* p = std::strchr(kBase64, c);
        if (p == nullptr || c == '\0') return false;
        buffer = (buffer << 6) | static_cast<uint32_t>(p - kBase64);
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            out.push_back(static_cast<uint8_t>((buffer >> bits) & 0xFF));
        }
    }
    return true;
}

}  // namespace atelier
