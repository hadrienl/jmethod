// JSON strict et minimal (RFC 8259) : ligne de configuration, messages du script, vecteurs de test.
// Portable (aucune API Windows) : compilé aussi sur macOS ou Linux pour les tests.
#pragma once

#include <map>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace jm {

class Json {
public:
    enum class Type { Null, Bool, Number, String, Array, Object };

    Json() = default;
    static Json null() { return Json(); }
    static Json boolean(bool value);
    static Json number(double value);
    static Json string(std::string value);
    static Json array(std::vector<Json> items);
    static Json object(std::map<std::string, Json> members);

    Type type() const { return type_; }
    bool isNull() const { return type_ == Type::Null; }
    bool isBool() const { return type_ == Type::Bool; }
    bool isNumber() const { return type_ == Type::Number; }
    bool isString() const { return type_ == Type::String; }
    bool isArray() const { return type_ == Type::Array; }
    bool isObject() const { return type_ == Type::Object; }

    bool asBool() const { return bool_; }
    double asNumber() const { return number_; }
    const std::string& asString() const { return string_; }
    const std::vector<Json>& items() const { return items_; }
    const std::map<std::string, Json>& members() const { return members_; }

    /// Membre d'un objet, ou nullptr (absent, ou pas un objet).
    const Json* find(const std::string& key) const;

    /// Texte JSON compact ; chaînes en UTF-8, caractères de contrôle échappés.
    std::string dump() const;

    bool operator==(const Json& other) const;
    bool operator!=(const Json& other) const { return !(*this == other); }

private:
    Type type_ = Type::Null;
    bool bool_ = false;
    double number_ = 0;
    std::string string_;
    std::vector<Json> items_;
    std::map<std::string, Json> members_;
};

/// Analyse un texte JSON complet (espaces autour permis). UTF-8 valide exigé, clés en double refusées,
/// profondeur limitée. `std::nullopt` si le texte n'est pas du JSON valide.
std::optional<Json> parseJson(std::string_view text);

/// Chaîne JSON entre guillemets.
std::string jsonQuote(std::string_view utf8);

/// Décode un UTF-8 valide en points de code ; `false` si l'UTF-8 est invalide.
bool decodeUtf8(std::string_view text, std::vector<char32_t>& out);

} // namespace jm
