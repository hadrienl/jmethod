// Contrôles de l'auxiliaire, sans API Windows : configuration lue sur stdin, messages du script, lignes
// écrites sur stdout. Mêmes règles que macos/Sources/EntLoginCore, vérifiées par ../vectors.json.
#pragma once

#include <optional>
#include <string>
#include <string_view>

#include "json.hpp"

namespace jm {

namespace code {
inline constexpr const char* entLoginFailed = "ENT_LOGIN_FAILED";
inline constexpr const char* loginTimeout = "LOGIN_TIMEOUT";
inline constexpr const char* automationFailed = "AUTOMATION_FAILED";
inline constexpr const char* accountNotFound = "ACCOUNT_NOT_FOUND";
inline constexpr const char* webviewUnavailable = "WEBVIEW_UNAVAILABLE";
inline constexpr const char* badConfig = "BAD_CONFIG";
} // namespace code

inline constexpr size_t maxConfigBytes = 1 << 20;
inline constexpr size_t maxMessageBytes = 4096;

/// Configuration d'une tentative (native/shared/ent-login.md, « Ordinateur : auxiliaire de connexion »).
struct Config {
    std::string nonce;
    std::string url;
    std::string allowedOrigin;
    std::string uuid;
    std::optional<std::string> casToken;
    std::optional<std::string> dataDirectory;
    bool visible = true;
    std::string title;
    std::string script;
    int timeoutSeconds = 600;

    /// Hôte Pronote, seul hôte dont les cookies sont effacés et posés.
    std::string host() const { return allowedOrigin.substr(8); }
};

/// Valide la ligne de configuration ; `std::nullopt` = `BAD_CONFIG`. Champs inconnus ignorés.
std::optional<Config> parseConfig(std::string_view line);

/// Ligne de stdin : `{"mode":"clear"}` exactement (effacement de la session conservée), ou une
/// configuration de tentative sans champ `mode`.
struct Request {
    bool clear = false;
    std::optional<Config> config; // tentative
};

/// `std::nullopt` = `BAD_CONFIG`.
std::optional<Request> parseRequest(std::string_view line);

/// Configuration posée seulement sur l'origine Pronote, puis `PronoteEntHook.js` tel que reçu.
std::string injectedScript(const Config& config);

/// Ligne de stdout.
struct OutputLine {
    enum class Kind { Progress, Token, Error, Cancelled, Cleared };
    Kind kind;
    std::string a; // étape, login ou code
    std::string b; // jeton

    static OutputLine progress(std::string stage) { return {Kind::Progress, std::move(stage), {}}; }
    static OutputLine token(std::string login, std::string token) { return {Kind::Token, std::move(login), std::move(token)}; }
    static OutputLine error(std::string code) { return {Kind::Error, std::move(code), {}}; }
    static OutputLine cancelled() { return {Kind::Cancelled, {}, {}}; }
    static OutputLine cleared() { return {Kind::Cleared, {}, {}}; }

    bool isTerminal() const;
    /// Objet JSON sur une ligne, sans saut de ligne.
    std::string json() const;
};

/// Ce que la vue sait de l'envoi : URL courante de la vue (`get_Source` du CoreWebView2) et document
/// qui a envoyé (`args->get_Source()`). `WebMessageReceived` du CoreWebView2 ne vient que du cadre principal.
struct MessageContext {
    std::string nonce;
    std::string allowedOrigin;
    std::string pageURL;
    std::string frameURL;
    bool mainFrame = true;
};

/// Contrôles natifs d'un message reçu en texte JSON ; `std::nullopt` = rejet silencieux.
std::optional<OutputLine> checkMessage(std::string_view messageJson, const MessageContext& context);

/// URL de page réduite à ce que comparent les contrôles : `https` seulement, sans identifiant ni port.
struct PageURL {
    std::string origin; // https://hôte, hôte en minuscules
    std::string path;   // sans requête ni fragment

    static std::optional<PageURL> parse(std::string_view url);
    std::string key() const { return origin + path; }
    bool isMobilePage() const;
};

/// Caractères de contrôle C0, DEL et C1, ou UTF-8 invalide.
bool hasControl(std::string_view utf8);

} // namespace jm
