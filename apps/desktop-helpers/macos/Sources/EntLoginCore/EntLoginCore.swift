// Contrôles de l'auxiliaire, sans AppKit ni WebKit : configuration lue sur stdin, messages du script,
// lignes écrites sur stdout. Mêmes règles que windows/src/core.cpp, vérifiées par ../vectors.json.
import Foundation

/// Configuration d'une tentative (protocole de native/shared/ent-login.md, « Ordinateur »).
public struct HelperConfig: Sendable, Equatable {
    public let nonce: String
    public let url: String
    public let allowedOrigin: String
    public let uuid: String
    public let casToken: String?
    public let dataDirectory: String?
    public let visible: Bool
    public let title: String
    public let script: String
    public let timeoutSeconds: Int

    /// Hôte Pronote (`demo.index-education.net`), seul hôte dont les cookies sont effacés et posés.
    public var host: String { String(allowedOrigin.dropFirst("https://".count)) }
}

/// Ligne écrite sur stdout.
public enum OutputLine: Equatable, Sendable {
    case progress(String)
    case token(login: String, token: String)
    case error(String)
    case cancelled
    /// Session conservée effacée (mode `clear`).
    case cleared

    public var isTerminal: Bool {
        switch self {
        case .progress: return false
        case .error(let code): return code != ErrorCode.entLoginFailed
        case .token, .cancelled, .cleared: return true
        }
    }

    /// Objet JSON sur une ligne, sans saut de ligne final.
    public var json: String {
        switch self {
        case .progress(let stage): return "{\"type\":\"progress\",\"stage\":\(jsonString(stage))}"
        case .token(let login, let token): return "{\"type\":\"token\",\"login\":\(jsonString(login)),\"token\":\(jsonString(token))}"
        case .error(let code): return "{\"type\":\"error\",\"code\":\(jsonString(code))}"
        case .cancelled: return "{\"type\":\"cancelled\"}"
        case .cleared: return "{\"type\":\"cleared\"}"
        }
    }
}

public enum ErrorCode {
    public static let entLoginFailed = "ENT_LOGIN_FAILED"
    public static let loginTimeout = "LOGIN_TIMEOUT"
    public static let automationFailed = "AUTOMATION_FAILED"
    public static let accountNotFound = "ACCOUNT_NOT_FOUND"
    public static let webviewUnavailable = "WEBVIEW_UNAVAILABLE"
    public static let badConfig = "BAD_CONFIG"
    /// Codes que le script peut envoyer.
    static let fromScript: Set<String> = [entLoginFailed, loginTimeout, automationFailed, accountNotFound]
}

public enum Limits {
    public static let configBytes = 1 << 20
    public static let messageBytes = 4096
    static let scriptBytes = 256 * 1024
    static let urlLength = 2048
    static let titleLength = 200
    static let casTokenLength = 4096
    static let pathLength = 1024
}

// MARK: - Configuration

/// Ligne de stdin : effacement de la session conservée, ou tentative.
public enum HelperRequest: Equatable, Sendable {
    /// `{"mode":"clear"}` (déconnexion) : vider le magasin conservé, sans fenêtre.
    case clear
    case attempt(HelperConfig)
}

/// `{"mode":"clear"}` exactement, ou une configuration de tentative sans champ `mode` ; `nil` = `BAD_CONFIG`.
public func parseRequest(_ line: Data) -> HelperRequest? {
    guard !line.isEmpty, line.count <= Limits.configBytes,
          let json = (try? JSONSerialization.jsonObject(with: line)) as? [String: Any] else { return nil }
    if let mode = json["mode"] {
        guard json.count == 1, mode as? String == "clear" else { return nil }
        return .clear
    }
    return parseConfig(line).map(HelperRequest.attempt)
}

/// Valide la ligne de configuration ; `nil` = `BAD_CONFIG`. Les champs inconnus sont ignorés.
public func parseConfig(_ line: Data) -> HelperConfig? {
    guard !line.isEmpty, line.count <= Limits.configBytes,
          let object = try? JSONSerialization.jsonObject(with: line),
          let json = object as? [String: Any] else { return nil }
    guard isNumber(json["version"], equalTo: 1),
          let nonce = json["nonce"] as? String, isNonce(nonce),
          let allowedOrigin = json["allowedOrigin"] as? String, isPronoteOrigin(allowedOrigin),
          let url = json["url"] as? String, isStartURL(url, origin: allowedOrigin),
          let uuid = json["uuid"] as? String, isUUID(uuid),
          let casToken = nullableString(json, "casToken"), casToken.value.map(isCookieValue) ?? true,
          let dataDirectory = nullableString(json, "dataDirectory"), dataDirectory.value.map(isAbsolutePath) ?? true,
          let visible = json["visible"] as? NSNumber, isBoolean(visible),
          let title = json["title"] as? String, (1...Limits.titleLength).contains(title.count), !hasControl(title),
          let script = json["script"] as? String, !script.isEmpty, script.utf8.count <= Limits.scriptBytes,
          let timeout = integer(json["timeoutSeconds"]), (1...600).contains(timeout)
    else { return nil }
    return HelperConfig(nonce: nonce, url: url, allowedOrigin: allowedOrigin, uuid: uuid,
                        casToken: casToken.value, dataDirectory: dataDirectory.value, visible: visible.boolValue,
                        title: title, script: script, timeoutSeconds: timeout)
}

/// Script injecté au début de chaque document du cadre principal : configuration posée seulement sur
/// l'origine Pronote, puis `PronoteEntHook.js` tel que reçu.
public func injectedScript(_ config: HelperConfig) -> String {
    let settings = "{\"version\":1,\"nonce\":\(jsonString(config.nonce)),\"uuid\":\(jsonString(config.uuid)),\"allowedOrigin\":\(jsonString(config.allowedOrigin))}"
    return "if (location.origin === \(jsonString(config.allowedOrigin)) && window.top === window) { window.__JM_ENT = \(settings); }\n" + config.script
}

// MARK: - Messages du script

/// Ce que la vue sait de l'envoi : URL courante de la vue, document qui a envoyé, cadre principal.
public struct MessageContext: Sendable {
    public var nonce: String
    public var allowedOrigin: String
    public var pageURL: String?
    public var frameURL: String?
    public var mainFrame: Bool

    public init(nonce: String, allowedOrigin: String, pageURL: String?, frameURL: String?, mainFrame: Bool) {
        self.nonce = nonce
        self.allowedOrigin = allowedOrigin
        self.pageURL = pageURL
        self.frameURL = frameURL
        self.mainFrame = mainFrame
    }
}

/// Contrôles natifs d'un message (« Contrôles natifs d'un message ») ; `nil` = rejet silencieux.
public func checkMessage(_ body: Any, context: MessageContext) -> OutputLine? {
    guard context.mainFrame,
          let page = context.pageURL.flatMap(PageURL.init), page.origin == context.allowedOrigin, page.isMobilePage,
          let frame = context.frameURL.flatMap(PageURL.init), frame.origin == context.allowedOrigin,
          let message = body as? [String: Any],
          JSONSerialization.isValidJSONObject(message),
          let data = try? JSONSerialization.data(withJSONObject: message), data.count <= Limits.messageBytes,
          isNumber(message["version"], equalTo: 1),
          message["nonce"] as? String == context.nonce,
          message["origin"] as? String == context.allowedOrigin,
          message["url"] as? String == page.key,
          let type = message["type"] as? String
    else { return nil }
    let envelope: Set<String> = ["version", "nonce", "type", "origin", "url"]
    func fields(_ extra: Set<String>) -> Bool { Set(message.keys) == envelope.union(extra) }
    switch type {
    case "progress":
        guard fields(["stage"]), message["stage"] as? String == "hooked" else { return nil }
        return .progress("hooked")
    case "token":
        guard fields(["login", "token"]),
              let login = message["login"] as? String, (1...256).contains(login.utf16.count), !hasControl(login),
              let token = message["token"] as? String, (16...512).contains(token.utf16.count), !hasControl(token)
        else { return nil }
        return .token(login: login, token: token)
    case "error":
        guard fields(["code"]), let code = message["code"] as? String, ErrorCode.fromScript.contains(code) else { return nil }
        return .error(code)
    default:
        return nil
    }
}

/// URL de page réduite à ce que comparent les contrôles. `https` seulement, sans identifiant ni port.
public struct PageURL: Equatable, Sendable {
    /// `https://hôte`, hôte en minuscules.
    public let origin: String
    /// Chemin, sans requête ni fragment.
    public let path: String

    public init?(_ url: String) {
        guard url.hasPrefix("https://"), url.count <= Limits.urlLength else { return nil }
        let rest = url.dropFirst("https://".count)
        let authorityEnd = rest.firstIndex(where: { "/?#".contains($0) }) ?? rest.endIndex
        let host = rest[..<authorityEnd].lowercased()
        guard !host.isEmpty, host.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "." || $0 == "-") }) else { return nil }
        let tail = rest[authorityEnd...]
        let pathEnd = tail.firstIndex(where: { $0 == "?" || $0 == "#" }) ?? tail.endIndex
        let path = String(tail[..<pathEnd])
        origin = "https://" + host
        self.path = path.isEmpty ? "/" : path
    }

    /// Valeur attendue dans le champ `url` d'un message.
    public var key: String { origin + path }

    /// Page mobile Élève ou Parent de Pronote.
    public var isMobilePage: Bool {
        let lower = path.lowercased()
        return lower.hasSuffix("/mobile.eleve.html") || lower.hasSuffix("/mobile.parent.html")
    }
}

// MARK: - Règles élémentaires

func isPronoteOrigin(_ origin: String) -> Bool {
    guard origin.hasPrefix("https://"), origin.count <= 255 else { return false }
    let labels = origin.dropFirst("https://".count).split(separator: ".", omittingEmptySubsequences: false)
    guard labels.count >= 3, labels.suffix(2).joined(separator: ".") == "index-education.net" else { return false }
    return labels.allSatisfy { label in
        (1...63).contains(label.count) && label.first != "-" && label.last != "-" &&
            label.unicodeScalars.allSatisfy { ("a"..."z").contains($0) || ("0"..."9").contains($0) || $0 == "-" }
    }
}

func isStartURL(_ url: String, origin: String) -> Bool {
    guard url.hasPrefix(origin + "/"), url.count <= Limits.urlLength,
          url.unicodeScalars.allSatisfy({ $0.value > 0x20 && $0.value < 0x7f && !"\"<>\\^`{|}#".unicodeScalars.contains($0) }),
          let page = PageURL(url) else { return false }
    return page.origin == origin && page.isMobilePage
}

func isNonce(_ value: String) -> Bool {
    (16...128).contains(value.count) &&
        value.unicodeScalars.allSatisfy { $0.isASCII && (CharacterSet.alphanumerics.contains($0) || $0 == "-" || $0 == "_") }
}

func isUUID(_ value: String) -> Bool {
    let scalars = Array(value.unicodeScalars)
    guard scalars.count == 36 else { return false }
    for (index, scalar) in scalars.enumerated() {
        if [8, 13, 18, 23].contains(index) {
            if scalar != "-" { return false }
        } else if !(("0"..."9").contains(scalar) || ("a"..."f").contains(scalar) || ("A"..."F").contains(scalar)) {
            return false
        }
    }
    return true
}

/// Valeur de cookie sans guillemet, virgule, point-virgule, barre oblique inverse ni espace.
func isCookieValue(_ value: String) -> Bool {
    (1...Limits.casTokenLength).contains(value.count) &&
        value.unicodeScalars.allSatisfy { $0.value > 0x20 && $0.value < 0x7f && !"\",;\\".unicodeScalars.contains($0) }
}

func isAbsolutePath(_ value: String) -> Bool {
    value.hasPrefix("/") && value.utf8.count <= Limits.pathLength && !hasControl(value)
}

/// Caractères de contrôle C0, DEL et C1.
public func hasControl(_ value: String) -> Bool {
    value.unicodeScalars.contains { $0.value < 0x20 || (0x7f...0x9f).contains($0.value) }
}

func isBoolean(_ number: NSNumber) -> Bool { CFGetTypeID(number) == CFBooleanGetTypeID() }

func isNumber(_ value: Any?, equalTo expected: Double) -> Bool {
    guard let number = value as? NSNumber, !isBoolean(number) else { return false }
    return number.doubleValue == expected
}

func integer(_ value: Any?) -> Int? {
    guard let number = value as? NSNumber, !isBoolean(number) else { return nil }
    let double = number.doubleValue
    guard double.rounded() == double, abs(double) < 1e9 else { return nil }
    return Int(double)
}

/// Champ obligatoire valant `null` ou une chaîne : `nil` si absent ou d'un autre type.
func nullableString(_ json: [String: Any], _ key: String) -> Nullable? {
    switch json[key] {
    case is NSNull: return Nullable(value: nil)
    case let string as String: return Nullable(value: string)
    default: return nil
    }
}

struct Nullable { let value: String? }

/// Chaîne JSON : guillemets, barre oblique inverse et caractères de contrôle échappés, le reste en UTF-8.
public func jsonString(_ value: String) -> String {
    var out = "\""
    for scalar in value.unicodeScalars {
        switch scalar {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\r": out += "\\r"
        case "\t": out += "\\t"
        case "\u{2028}", "\u{2029}": out += String(format: "\\u%04x", scalar.value)
        default:
            if scalar.value < 0x20 || (0x7f...0x9f).contains(scalar.value) { out += String(format: "\\u%04x", scalar.value) }
            else { out.unicodeScalars.append(scalar) }
        }
    }
    return out + "\""
}

/// Complément du User-Agent de WebKit (#36). Sans `Version/… Safari/…`, le User-Agent par défaut de
/// WKWebView sur Mac (`… AppleWebKit/605.1.15 (KHTML, like Gecko)`) est refusé par le serveur Pronote,
/// qui affiche « Votre navigateur est incompatible avec ce site ». Version de Safari = version du système.
public func safariApplicationName(systemMajorVersion: Int) -> String {
    "Version/\(max(systemMajorVersion, 11)).0 Safari/605.1.15"
}
