#pragma once

// Kleines JSON-Modell für Aufzeichnungen (Spec 10 §4 „Stroke-Replay"): Objekte, Listen, Zahlen, Text, Wahrheitswerte,
// null. Zahlen als double; ganze Zahlen bis 2⁵³ (z. B. Zeitstempel in ns) bleiben exakt.

#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace atelier {

class Json {
public:
    enum class Type { Null, Bool, Number, String, Array, Object };
    using Array = std::vector<Json>;
    using Object = std::map<std::string, Json>;

    Json() = default;
    Json(bool value) : type_(Type::Bool), bool_(value) {}
    Json(double value) : type_(Type::Number), number_(value) {}
    Json(float value) : Json(static_cast<double>(value)) {}
    Json(int32_t value) : Json(static_cast<double>(value)) {}
    Json(int64_t value) : Json(static_cast<double>(value)) {}
    Json(uint64_t value) : Json(static_cast<double>(value)) {}
    Json(const char* value) : type_(Type::String), string_(value) {}
    Json(std::string value) : type_(Type::String), string_(std::move(value)) {}
    Json(Array value) : type_(Type::Array), array_(std::move(value)) {}
    Json(Object value) : type_(Type::Object), object_(std::move(value)) {}

    Type type() const { return type_; }
    bool isNull() const { return type_ == Type::Null; }
    bool isNumber() const { return type_ == Type::Number; }
    bool isString() const { return type_ == Type::String; }
    bool isArray() const { return type_ == Type::Array; }
    bool isObject() const { return type_ == Type::Object; }

    /// Werte mit Ersatz, wenn der Typ nicht passt.
    double number(double fallback = 0.0) const { return type_ == Type::Number ? number_ : fallback; }
    bool boolean(bool fallback = false) const { return type_ == Type::Bool ? bool_ : fallback; }
    const std::string& string() const;
    const Array& array() const;
    const Object& object() const;
    Array& array() { return array_; }
    Object& object() { return object_; }

    /// Feld eines Objekts; null, wenn es fehlt oder dies kein Objekt ist.
    const Json& operator[](const std::string& key) const;
    /// Zahl im Feld key oder fallback.
    double get(const std::string& key, double fallback) const { return (*this)[key].number(fallback); }
    bool has(const std::string& key) const { return isObject() && object_.count(key) > 0; }

    /// Kompakt, mit Zeilenumbruch nach jedem Listeneintrag der obersten Ebene in Objekten (lesbare Diffs).
    std::string dump() const;
    /// false bei Syntaxfehler; error beschreibt dann Stelle und Grund.
    static bool parse(const std::string& text, Json& out, std::string* error = nullptr);

private:
    void write(std::string& out, int depth) const;

    Type type_ = Type::Null;
    bool bool_ = false;
    double number_ = 0.0;
    std::string string_;
    Array array_;
    Object object_;
};

/// Base64 (RFC 4648) für Binärdaten in Aufzeichnungen.
std::string base64Encode(const std::vector<uint8_t>& data);
/// false bei ungültigen Zeichen.
bool base64Decode(const std::string& text, std::vector<uint8_t>& out);

}  // namespace atelier
