#include "json.hpp"

#include <cmath>
#include <cstdio>
#include <cstdlib>

namespace jm {

Json Json::boolean(bool value) { Json j; j.type_ = Type::Bool; j.bool_ = value; return j; }
Json Json::number(double value) { Json j; j.type_ = Type::Number; j.number_ = value; return j; }
Json Json::string(std::string value) { Json j; j.type_ = Type::String; j.string_ = std::move(value); return j; }
Json Json::array(std::vector<Json> items) { Json j; j.type_ = Type::Array; j.items_ = std::move(items); return j; }
Json Json::object(std::map<std::string, Json> members) { Json j; j.type_ = Type::Object; j.members_ = std::move(members); return j; }

const Json* Json::find(const std::string& key) const {
    if (type_ != Type::Object) return nullptr;
    auto it = members_.find(key);
    return it == members_.end() ? nullptr : &it->second;
}

bool Json::operator==(const Json& other) const {
    if (type_ != other.type_) return false;
    switch (type_) {
    case Type::Null: return true;
    case Type::Bool: return bool_ == other.bool_;
    case Type::Number: return number_ == other.number_;
    case Type::String: return string_ == other.string_;
    case Type::Array: return items_ == other.items_;
    case Type::Object: return members_ == other.members_;
    }
    return false;
}

std::string jsonQuote(std::string_view utf8) {
    std::string out = "\"";
    for (unsigned char c : utf8) {
        switch (c) {
        case '"': out += "\\\""; break;
        case '\\': out += "\\\\"; break;
        case '\n': out += "\\n"; break;
        case '\r': out += "\\r"; break;
        case '\t': out += "\\t"; break;
        default:
            if (c < 0x20 || c == 0x7f) {
                char buffer[8];
                std::snprintf(buffer, sizeof buffer, "\\u%04x", c);
                out += buffer;
            } else {
                out += static_cast<char>(c);
            }
        }
    }
    return out + "\"";
}

std::string Json::dump() const {
    switch (type_) {
    case Type::Null: return "null";
    case Type::Bool: return bool_ ? "true" : "false";
    case Type::Number: {
        if (std::floor(number_) == number_ && std::fabs(number_) < 1e15) {
            char buffer[32];
            std::snprintf(buffer, sizeof buffer, "%.0f", number_);
            return buffer;
        }
        char buffer[32];
        std::snprintf(buffer, sizeof buffer, "%.17g", number_);
        return buffer;
    }
    case Type::String: return jsonQuote(string_);
    case Type::Array: {
        std::string out = "[";
        for (size_t i = 0; i < items_.size(); ++i) {
            if (i) out += ",";
            out += items_[i].dump();
        }
        return out + "]";
    }
    case Type::Object: {
        std::string out = "{";
        bool first = true;
        for (const auto& [key, value] : members_) {
            if (!first) out += ",";
            first = false;
            out += jsonQuote(key) + ":" + value.dump();
        }
        return out + "}";
    }
    }
    return "null";
}

bool decodeUtf8(std::string_view text, std::vector<char32_t>& out) {
    size_t i = 0;
    while (i < text.size()) {
        unsigned char c = static_cast<unsigned char>(text[i]);
        char32_t cp;
        size_t extra;
        if (c < 0x80) { cp = c; extra = 0; }
        else if (c >= 0xc2 && c <= 0xdf) { cp = c & 0x1f; extra = 1; }
        else if (c >= 0xe0 && c <= 0xef) { cp = c & 0x0f; extra = 2; }
        else if (c >= 0xf0 && c <= 0xf4) { cp = c & 0x07; extra = 3; }
        else return false;
        for (size_t k = 1; k <= extra; ++k) {
            if (i + k >= text.size()) return false;
            unsigned char next = static_cast<unsigned char>(text[i + k]);
            if ((next & 0xc0) != 0x80) return false;
            cp = (cp << 6) | (next & 0x3f);
        }
        // Formes trop longues, substituts et points de code hors Unicode.
        if ((extra == 2 && cp < 0x800) || (extra == 3 && (cp < 0x10000 || cp > 0x10ffff)) ||
            (cp >= 0xd800 && cp <= 0xdfff)) return false;
        out.push_back(cp);
        i += extra + 1;
    }
    return true;
}

namespace {

void appendUtf8(std::string& out, char32_t cp) {
    if (cp < 0x80) out += static_cast<char>(cp);
    else if (cp < 0x800) { out += static_cast<char>(0xc0 | (cp >> 6)); out += static_cast<char>(0x80 | (cp & 0x3f)); }
    else if (cp < 0x10000) {
        out += static_cast<char>(0xe0 | (cp >> 12));
        out += static_cast<char>(0x80 | ((cp >> 6) & 0x3f));
        out += static_cast<char>(0x80 | (cp & 0x3f));
    } else {
        out += static_cast<char>(0xf0 | (cp >> 18));
        out += static_cast<char>(0x80 | ((cp >> 12) & 0x3f));
        out += static_cast<char>(0x80 | ((cp >> 6) & 0x3f));
        out += static_cast<char>(0x80 | (cp & 0x3f));
    }
}

class Parser {
public:
    explicit Parser(std::string_view text) : text_(text) {}

    std::optional<Json> parseDocument() {
        skipSpace();
        auto value = parseValue(0);
        if (!value) return std::nullopt;
        skipSpace();
        if (pos_ != text_.size()) return std::nullopt;
        return value;
    }

private:
    static constexpr int maxDepth = 64;
    std::string_view text_;
    size_t pos_ = 0;

    bool atEnd() const { return pos_ >= text_.size(); }
    char peek() const { return atEnd() ? '\0' : text_[pos_]; }

    void skipSpace() {
        while (!atEnd() && (peek() == ' ' || peek() == '\t' || peek() == '\n' || peek() == '\r')) ++pos_;
    }

    bool consume(std::string_view word) {
        if (text_.substr(pos_, word.size()) != word) return false;
        pos_ += word.size();
        return true;
    }

    std::optional<Json> parseValue(int depth) {
        if (depth > maxDepth || atEnd()) return std::nullopt;
        char c = peek();
        if (c == '{') return parseObject(depth);
        if (c == '[') return parseArray(depth);
        if (c == '"') {
            auto s = parseString();
            if (!s) return std::nullopt;
            return Json::string(std::move(*s));
        }
        if (consume("true")) return Json::boolean(true);
        if (consume("false")) return Json::boolean(false);
        if (consume("null")) return Json::null();
        return parseNumber();
    }

    std::optional<Json> parseObject(int depth) {
        ++pos_;
        std::map<std::string, Json> members;
        skipSpace();
        if (peek() == '}') { ++pos_; return Json::object(std::move(members)); }
        while (true) {
            skipSpace();
            if (peek() != '"') return std::nullopt;
            auto key = parseString();
            if (!key) return std::nullopt;
            skipSpace();
            if (peek() != ':') return std::nullopt;
            ++pos_;
            skipSpace();
            auto value = parseValue(depth + 1);
            if (!value) return std::nullopt;
            if (!members.emplace(std::move(*key), std::move(*value)).second) return std::nullopt;
            skipSpace();
            if (peek() == ',') { ++pos_; continue; }
            if (peek() == '}') { ++pos_; return Json::object(std::move(members)); }
            return std::nullopt;
        }
    }

    std::optional<Json> parseArray(int depth) {
        ++pos_;
        std::vector<Json> items;
        skipSpace();
        if (peek() == ']') { ++pos_; return Json::array(std::move(items)); }
        while (true) {
            skipSpace();
            auto value = parseValue(depth + 1);
            if (!value) return std::nullopt;
            items.push_back(std::move(*value));
            skipSpace();
            if (peek() == ',') { ++pos_; continue; }
            if (peek() == ']') { ++pos_; return Json::array(std::move(items)); }
            return std::nullopt;
        }
    }

    std::optional<unsigned> parseHex4() {
        if (pos_ + 4 > text_.size()) return std::nullopt;
        unsigned value = 0;
        for (int i = 0; i < 4; ++i) {
            char c = text_[pos_++];
            value <<= 4;
            if (c >= '0' && c <= '9') value |= static_cast<unsigned>(c - '0');
            else if (c >= 'a' && c <= 'f') value |= static_cast<unsigned>(c - 'a' + 10);
            else if (c >= 'A' && c <= 'F') value |= static_cast<unsigned>(c - 'A' + 10);
            else return std::nullopt;
        }
        return value;
    }

    std::optional<std::string> parseString() {
        ++pos_;
        std::string out;
        size_t runStart = pos_;
        while (true) {
            if (atEnd()) return std::nullopt;
            unsigned char c = static_cast<unsigned char>(text_[pos_]);
            if (c == '"') {
                out.append(text_.substr(runStart, pos_ - runStart));
                ++pos_;
                break;
            }
            if (c < 0x20) return std::nullopt;
            if (c != '\\') { ++pos_; continue; }
            out.append(text_.substr(runStart, pos_ - runStart));
            ++pos_;
            if (atEnd()) return std::nullopt;
            char e = text_[pos_++];
            switch (e) {
            case '"': out += '"'; break;
            case '\\': out += '\\'; break;
            case '/': out += '/'; break;
            case 'b': out += '\b'; break;
            case 'f': out += '\f'; break;
            case 'n': out += '\n'; break;
            case 'r': out += '\r'; break;
            case 't': out += '\t'; break;
            case 'u': {
                auto high = parseHex4();
                if (!high) return std::nullopt;
                char32_t cp = *high;
                if (cp >= 0xdc00 && cp <= 0xdfff) return std::nullopt;
                if (cp >= 0xd800 && cp <= 0xdbff) {
                    if (!consume("\\u")) return std::nullopt;
                    auto low = parseHex4();
                    if (!low || *low < 0xdc00 || *low > 0xdfff) return std::nullopt;
                    cp = 0x10000 + ((cp - 0xd800) << 10) + (*low - 0xdc00);
                }
                appendUtf8(out, cp);
                break;
            }
            default: return std::nullopt;
            }
            runStart = pos_;
        }
        std::vector<char32_t> check;
        if (!decodeUtf8(out, check)) return std::nullopt;
        return out;
    }

    std::optional<Json> parseNumber() {
        size_t start = pos_;
        if (peek() == '-') ++pos_;
        if (peek() == '0') ++pos_;
        else if (peek() >= '1' && peek() <= '9') { while (peek() >= '0' && peek() <= '9') ++pos_; }
        else return std::nullopt;
        if (peek() == '.') {
            ++pos_;
            if (!(peek() >= '0' && peek() <= '9')) return std::nullopt;
            while (peek() >= '0' && peek() <= '9') ++pos_;
        }
        if (peek() == 'e' || peek() == 'E') {
            ++pos_;
            if (peek() == '+' || peek() == '-') ++pos_;
            if (!(peek() >= '0' && peek() <= '9')) return std::nullopt;
            while (peek() >= '0' && peek() <= '9') ++pos_;
        }
        std::string literal(text_.substr(start, pos_ - start));
        double value = std::strtod(literal.c_str(), nullptr);
        if (!std::isfinite(value)) return std::nullopt;
        return Json::number(value);
    }
};

} // namespace

std::optional<Json> parseJson(std::string_view text) { return Parser(text).parseDocument(); }

} // namespace jm
