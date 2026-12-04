// Vecteurs communs avec l'auxiliaire macOS (../vectors.json) : `ctest`, ou `vectors_test <vectors.json>`.
#include <cstdio>
#include <fstream>
#include <sstream>
#include <string>

#include "../src/core.hpp"

using namespace jm;

namespace {
int failures = 0;

void expect(bool ok, const std::string& what) {
    if (!ok) {
        ++failures;
        std::printf("ÉCHEC : %s\n", what.c_str());
    }
}

std::string text(const Json& json, const char* key) {
    const Json* value = json.find(key);
    return value && value->isString() ? value->asString() : std::string();
}
} // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::printf("usage : vectors_test <vectors.json>\n");
        return 2;
    }
    std::ifstream file(argv[1], std::ios::binary);
    std::stringstream buffer;
    buffer << file.rdbuf();
    auto vectors = parseJson(buffer.str());
    if (!vectors || !vectors->isObject()) {
        std::printf("vecteurs illisibles : %s\n", argv[1]);
        return 2;
    }

    int configCount = 0;
    for (const Json& item : vectors->find("configs")->items()) {
        const Json* valid = item.find("valid");
        bool expected = valid->isBool() ? valid->asBool() : valid->find("windows")->asBool();
        std::string line = item.find("line") ? item.find("line")->asString() : item.find("config")->dump();
        expect(parseConfig(line).has_value() == expected, "configuration « " + text(item, "name") + " »");
        ++configCount;
    }

    const Json& context = *vectors->find("context");
    int messageCount = 0;
    for (const Json& item : vectors->find("messages")->items()) {
        MessageContext ctx;
        ctx.nonce = text(context, "nonce");
        ctx.allowedOrigin = text(context, "allowedOrigin");
        ctx.pageURL = item.find("pageURL") ? text(item, "pageURL") : text(context, "pageURL");
        ctx.frameURL = item.find("frameURL") ? text(item, "frameURL") : text(context, "frameURL");
        ctx.mainFrame = (item.find("mainFrame") ? item.find("mainFrame") : context.find("mainFrame"))->asBool();
        // Le script envoie `JSON.stringify(message)` : WebView2 le rend en texte.
        auto result = checkMessage(item.find("message")->dump(), ctx);
        const Json& expectLine = *item.find("expect");
        std::string name = "message « " + text(item, "name") + " »";
        if (expectLine.isNull()) {
            expect(!result.has_value(), name + " devrait être rejeté");
        } else {
            expect(result.has_value(), name + " devrait être accepté");
            if (result) expect(parseJson(result->json()) == expectLine, name + " : ligne " + result->json());
        }
        ++messageCount;
    }

    int modeCount = 0;
    for (const Json& item : vectors->find("modes")->items()) {
        auto request = parseRequest(item.find("line")->asString());
        std::string expected = text(item, "expect");
        std::string name = "mode « " + text(item, "name") + " »";
        if (expected == "clear") expect(request && request->clear && !request->config, name);
        else if (expected == "attempt") expect(request && !request->clear && request->config, name);
        else expect(!request, name);
        ++modeCount;
    }
    expect(modeCount >= 10, "vecteurs de mode");
    expect(OutputLine::cleared().json() == "{\"type\":\"cleared\"}" && OutputLine::cleared().isTerminal(), "ligne cleared");

    // Lignes de sortie et script injecté.
    expect(OutputLine::token("élève\"x", "a\\b").json() == "{\"type\":\"token\",\"login\":\"élève\\\"x\",\"token\":\"a\\\\b\"}", "ligne token");
    expect(OutputLine::cancelled().json() == "{\"type\":\"cancelled\"}", "ligne cancelled");
    expect(!OutputLine::error(code::entLoginFailed).isTerminal(), "ENT_LOGIN_FAILED non terminal");
    expect(OutputLine::error(code::loginTimeout).isTerminal(), "LOGIN_TIMEOUT terminal");
    expect(!OutputLine::progress("visible").isTerminal(), "progress non terminal");
    auto config = parseConfig(vectors->find("configs")->items()[0].find("config")->dump());
    expect(config.has_value(), "configuration complète");
    if (config) {
        expect(config->host() == "demo.index-education.net", "hôte");
        std::string script = injectedScript(*config);
        expect(script.rfind("if (location.origin === \"https://demo.index-education.net\" && window.top === window) { window.__JM_ENT = {\"version\":1,\"nonce\":\"Q2xhdWRlLWVudC1ub25jZS0wMQ\",", 0) == 0, "script injecté");
    }
    auto page = PageURL::parse("https://DEMO.index-education.net/pronote/mobile.eleve.html?fd=1#x");
    expect(page && page->key() == "https://demo.index-education.net/pronote/mobile.eleve.html", "PageURL");
    expect(!PageURL::parse("https://a@demo.index-education.net/"), "PageURL avec identifiant");
    expect(!PageURL::parse("https://demo.index-education.net:443/"), "PageURL avec port");
    expect(!parseJson("{\"a\":1,\"a\":2}"), "clé en double");
    expect(!parseJson("\"\xc3\x28\""), "UTF-8 invalide");
    expect(!parseJson("\"\\ud800\""), "substitut isolé");
    expect(parseJson("\"\\ud83d\\ude00\"")->asString() == "\xf0\x9f\x98\x80", "paire de substituts");

    std::printf("%d configurations, %d messages, %d modes, %d échec(s)\n", configCount, messageCount, modeCount, failures);
    return failures == 0 ? 0 : 1;
}
