#include "core.hpp"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <set>
#include <vector>

namespace jm {
namespace {

constexpr size_t maxUrlLength = 2048;
constexpr size_t maxTitleLength = 200;
constexpr size_t maxCasTokenLength = 4096;
constexpr size_t maxPathBytes = 1024;
constexpr size_t maxScriptBytes = 256 * 1024;

bool startsWith(std::string_view text, std::string_view prefix) {
    return text.size() >= prefix.size() && text.substr(0, prefix.size()) == prefix;
}

bool endsWithNoCase(std::string_view text, std::string_view suffix) {
    if (text.size() < suffix.size()) return false;
    auto tail = text.substr(text.size() - suffix.size());
    return std::equal(tail.begin(), tail.end(), suffix.begin(), [](char a, char b) {
        return std::tolower(static_cast<unsigned char>(a)) == std::tolower(static_cast<unsigned char>(b));
    });
}

bool isAsciiAlnum(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
}

bool isHex(char c) { return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'); }

/// Nombre (pas un booléen) égal à `expected`.
bool isNumber(const Json* value, double expected) { return value && value->isNumber() && value->asNumber() == expected; }

std::optional<int> integer(const Json* value) {
    if (!value || !value->isNumber()) return std::nullopt;
    double number = value->asNumber();
    if (std::floor(number) != number || std::fabs(number) >= 1e9) return std::nullopt;
    return static_cast<int>(number);
}

const std::string* string(const Json* value) { return value && value->isString() ? &value->asString() : nullptr; }

/// Longueur en unités UTF-16, comme `String.length` en JavaScript ; -1 si l'UTF-8 est invalide.
long utf16Length(std::string_view utf8) {
    std::vector<char32_t> cps;
    if (!decodeUtf8(utf8, cps)) return -1;
    long n = 0;
    for (char32_t cp : cps) n += cp >= 0x10000 ? 2 : 1;
    return n;
}

bool isPronoteOrigin(std::string_view origin) {
    if (!startsWith(origin, "https://") || origin.size() > 255) return false;
    std::string_view host = origin.substr(8);
    std::vector<std::string_view> labels;
    size_t start = 0;
    while (true) {
        size_t dot = host.find('.', start);
        labels.push_back(host.substr(start, dot == std::string_view::npos ? std::string_view::npos : dot - start));
        if (dot == std::string_view::npos) break;
        start = dot + 1;
    }
    if (labels.size() < 3 || labels[labels.size() - 2] != "index-education" || labels.back() != "net") return false;
    for (auto label : labels) {
        if (label.empty() || label.size() > 63 || label.front() == '-' || label.back() == '-') return false;
        for (char c : label) {
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-')) return false;
        }
    }
    return true;
}

bool isStartURL(std::string_view url, const std::string& origin) {
    if (!startsWith(url, origin + "/") || url.size() > maxUrlLength) return false;
    for (char ch : url) {
        unsigned char c = static_cast<unsigned char>(ch);
        if (c <= 0x20 || c >= 0x7f) return false;
        if (std::string_view("\"<>\\^`{|}#").find(ch) != std::string_view::npos) return false;
    }
    auto page = PageURL::parse(url);
    return page && page->origin == origin && page->isMobilePage();
}

bool isNonce(std::string_view value) {
    if (value.size() < 16 || value.size() > 128) return false;
    return std::all_of(value.begin(), value.end(), [](char c) { return isAsciiAlnum(c) || c == '-' || c == '_'; });
}

bool isUUID(std::string_view value) {
    if (value.size() != 36) return false;
    for (size_t i = 0; i < value.size(); ++i) {
        if (i == 8 || i == 13 || i == 18 || i == 23) {
            if (value[i] != '-') return false;
        } else if (!isHex(value[i])) {
            return false;
        }
    }
    return true;
}

/// Valeur de cookie sans guillemet, virgule, point-virgule, barre oblique inverse ni espace.
bool isCookieValue(std::string_view value) {
    if (value.empty() || value.size() > maxCasTokenLength) return false;
    for (char ch : value) {
        unsigned char c = static_cast<unsigned char>(ch);
        if (c <= 0x20 || c >= 0x7f || ch == '"' || ch == ',' || ch == ';' || ch == '\\') return false;
    }
    return true;
}

/// Chemin Windows absolu : `X:\…` ou `\\serveur\partage…`.
bool isAbsoluteWindowsPath(std::string_view value) {
    if (value.size() > maxPathBytes || hasControl(value)) return false;
    bool drive = value.size() >= 3 && std::isalpha(static_cast<unsigned char>(value[0])) && value[1] == ':' && value[2] == '\\';
    if (drive) return true;
    if (!startsWith(value, "\\\\")) return false;
    auto rest = value.substr(2);
    size_t slash = rest.find('\\');
    return slash != std::string_view::npos && slash > 0 && slash + 1 < rest.size() && rest[slash + 1] != '\\';
}

/// Champ obligatoire `null` ou chaîne : `false` si absent ou d'un autre type.
bool nullableString(const Json& json, const char* key, std::optional<std::string>& out) {
    const Json* value = json.find(key);
    if (!value) return false;
    if (value->isNull()) { out.reset(); return true; }
    if (!value->isString()) return false;
    out = value->asString();
    return true;
}

} // namespace

bool hasControl(std::string_view utf8) {
    std::vector<char32_t> cps;
    if (!decodeUtf8(utf8, cps)) return true;
    return std::any_of(cps.begin(), cps.end(), [](char32_t cp) { return cp < 0x20 || (cp >= 0x7f && cp <= 0x9f); });
}

std::optional<PageURL> PageURL::parse(std::string_view url) {
    if (!startsWith(url, "https://") || url.size() > maxUrlLength) return std::nullopt;
    auto rest = url.substr(8);
    size_t authorityEnd = rest.find_first_of("/?#");
    if (authorityEnd == std::string_view::npos) authorityEnd = rest.size();
    std::string host(rest.substr(0, authorityEnd));
    if (host.empty()) return std::nullopt;
    for (char& c : host) {
        if (!(isAsciiAlnum(c) || c == '.' || c == '-')) return std::nullopt;
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    auto tail = rest.substr(authorityEnd);
    size_t pathEnd = tail.find_first_of("?#");
    std::string path(tail.substr(0, pathEnd));
    return PageURL{"https://" + host, path.empty() ? "/" : path};
}

bool PageURL::isMobilePage() const {
    return endsWithNoCase(path, "/mobile.eleve.html") || endsWithNoCase(path, "/mobile.parent.html");
}

std::optional<Config> parseConfig(std::string_view line) {
    if (line.empty() || line.size() > maxConfigBytes) return std::nullopt;
    auto parsed = parseJson(line);
    if (!parsed || !parsed->isObject()) return std::nullopt;
    const Json& json = *parsed;
    Config config;

    if (!isNumber(json.find("version"), 1)) return std::nullopt;
    auto nonce = string(json.find("nonce"));
    if (!nonce || !isNonce(*nonce)) return std::nullopt;
    auto origin = string(json.find("allowedOrigin"));
    if (!origin || !isPronoteOrigin(*origin)) return std::nullopt;
    auto url = string(json.find("url"));
    if (!url || !isStartURL(*url, *origin)) return std::nullopt;
    auto uuid = string(json.find("uuid"));
    if (!uuid || !isUUID(*uuid)) return std::nullopt;
    if (!nullableString(json, "casToken", config.casToken)) return std::nullopt;
    if (config.casToken && !isCookieValue(*config.casToken)) return std::nullopt;
    if (!nullableString(json, "dataDirectory", config.dataDirectory)) return std::nullopt;
    if (config.dataDirectory && !isAbsoluteWindowsPath(*config.dataDirectory)) return std::nullopt;
    const Json* visible = json.find("visible");
    if (!visible || !visible->isBool()) return std::nullopt;
    auto title = string(json.find("title"));
    if (!title || title->empty() || hasControl(*title)) return std::nullopt;
    {
        std::vector<char32_t> cps;
        decodeUtf8(*title, cps);
        if (cps.size() > maxTitleLength) return std::nullopt;
    }
    auto script = string(json.find("script"));
    if (!script || script->empty() || script->size() > maxScriptBytes) return std::nullopt;
    auto timeout = integer(json.find("timeoutSeconds"));
    if (!timeout || *timeout < 1 || *timeout > 600) return std::nullopt;

    config.nonce = *nonce;
    config.url = *url;
    config.allowedOrigin = *origin;
    config.uuid = *uuid;
    config.visible = visible->asBool();
    config.title = *title;
    config.script = *script;
    config.timeoutSeconds = *timeout;
    return config;
}

std::optional<Request> parseRequest(std::string_view line) {
    if (line.empty() || line.size() > maxConfigBytes) return std::nullopt;
    auto parsed = parseJson(line);
    if (!parsed || !parsed->isObject()) return std::nullopt;
    if (const Json* mode = parsed->find("mode")) {
        if (parsed->members().size() != 1 || !mode->isString() || mode->asString() != "clear") return std::nullopt;
        return Request{true, std::nullopt};
    }
    auto config = parseConfig(line);
    if (!config) return std::nullopt;
    return Request{false, std::move(config)};
}

std::string injectedScript(const Config& config) {
    std::string settings = "{\"version\":1,\"nonce\":" + jsonQuote(config.nonce) + ",\"uuid\":" + jsonQuote(config.uuid) +
                           ",\"allowedOrigin\":" + jsonQuote(config.allowedOrigin) + "}";
    return "if (location.origin === " + jsonQuote(config.allowedOrigin) +
           " && window.top === window) { window.__JM_ENT = " + settings + "; }\n" + config.script;
}

bool OutputLine::isTerminal() const {
    switch (kind) {
    case Kind::Progress: return false;
    case Kind::Error: return a != code::entLoginFailed;
    case Kind::Token:
    case Kind::Cancelled:
    case Kind::Cleared: return true;
    }
    return true;
}

std::string OutputLine::json() const {
    switch (kind) {
    case Kind::Progress: return "{\"type\":\"progress\",\"stage\":" + jsonQuote(a) + "}";
    case Kind::Token: return "{\"type\":\"token\",\"login\":" + jsonQuote(a) + ",\"token\":" + jsonQuote(b) + "}";
    case Kind::Error: return "{\"type\":\"error\",\"code\":" + jsonQuote(a) + "}";
    case Kind::Cancelled: return "{\"type\":\"cancelled\"}";
    case Kind::Cleared: return "{\"type\":\"cleared\"}";
    }
    return "{\"type\":\"cancelled\"}";
}

std::optional<OutputLine> checkMessage(std::string_view messageJson, const MessageContext& context) {
    if (!context.mainFrame || messageJson.size() > maxMessageBytes) return std::nullopt;
    auto page = PageURL::parse(context.pageURL);
    if (!page || page->origin != context.allowedOrigin || !page->isMobilePage()) return std::nullopt;
    auto frame = PageURL::parse(context.frameURL);
    if (!frame || frame->origin != context.allowedOrigin) return std::nullopt;

    auto parsed = parseJson(messageJson);
    if (!parsed || !parsed->isObject()) return std::nullopt;
    const Json& message = *parsed;
    if (!isNumber(message.find("version"), 1)) return std::nullopt;
    auto nonce = string(message.find("nonce"));
    auto origin = string(message.find("origin"));
    auto url = string(message.find("url"));
    auto type = string(message.find("type"));
    if (!nonce || *nonce != context.nonce || !origin || *origin != context.allowedOrigin || !url ||
        *url != page->key() || !type) return std::nullopt;

    auto hasFields = [&](std::set<std::string> extra) {
        extra.insert({"version", "nonce", "type", "origin", "url"});
        if (message.members().size() != extra.size()) return false;
        return std::all_of(message.members().begin(), message.members().end(),
                           [&](const auto& member) { return extra.count(member.first) == 1; });
    };

    if (*type == "progress") {
        auto stage = string(message.find("stage"));
        if (!hasFields({"stage"}) || !stage || *stage != "hooked") return std::nullopt;
        return OutputLine::progress("hooked");
    }
    if (*type == "token") {
        auto login = string(message.find("login"));
        auto token = string(message.find("token"));
        if (!hasFields({"login", "token"}) || !login || !token) return std::nullopt;
        long loginLength = utf16Length(*login);
        long tokenLength = utf16Length(*token);
        if (loginLength < 1 || loginLength > 256 || hasControl(*login)) return std::nullopt;
        if (tokenLength < 16 || tokenLength > 512 || hasControl(*token)) return std::nullopt;
        return OutputLine::token(*login, *token);
    }
    if (*type == "error") {
        auto errorCode = string(message.find("code"));
        if (!hasFields({"code"}) || !errorCode) return std::nullopt;
        if (*errorCode != code::entLoginFailed && *errorCode != code::loginTimeout && *errorCode != code::automationFailed &&
            *errorCode != code::accountNotFound)
            return std::nullopt;
        return OutputLine::error(*errorCode);
    }
    return std::nullopt;
}

} // namespace jm
