import Foundation

/// Commune proposée par le géocodage IGN (`native/shared/school-directory.md`, « Ville »).
struct SchoolCity: Identifiable, Equatable, Sendable {
    var name: String
    var postcode: String
    var department: String
    var latitude: Double
    var longitude: Double

    var id: String { "\(name)|\(postcode)|\(latitude)|\(longitude)" }

    /// `Nom · code postal · département`, parties vides omises.
    var label: String { [name, postcode, department].filter { !$0.isEmpty }.joined(separator: " · ") }
}

/// Établissement de l'annuaire Index Education, prêt à afficher.
struct SchoolListing: Identifiable, Equatable, Sendable {
    var name: String
    var postcode: String
    /// Racine Pronote (`https://<hôte>/<chemin>`), ou nil si l'adresse n'est pas prise en charge.
    var root: String?
    var distanceMeters: Double
    /// Clé de dédoublonnage : racine, ou adresse brute en minuscules pour un établissement non pris en charge.
    var id: String

    var supported: Bool { root != nil }
    var distanceLabel: String { SchoolDirectory.distanceLabel(meters: distanceMeters) }
    /// `75012 · 1,2 km`.
    var detail: String { [postcode, distanceLabel].filter { !$0.isEmpty }.joined(separator: " · ") }
}

/// Infos d'une instance Pronote (`infoMobileApp.json`). Le `jetonCAS` n'est jamais affiché, journalisé ni enregistré.
struct SchoolInstanceInfo: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    var name: String?
    /// ENT actif (vrai), inactif (faux) ou inconnu (nil).
    var ent: Bool?
    var casToken: String?
    var student: Bool
    var parent: Bool

    var description: String { "SchoolInstanceInfo(<masqué>)" }
    var debugDescription: String { description }
    var customMirror: Mirror { Mirror(self, children: [], displayStyle: .struct) }

    /// Espaces proposés, dans l'ordre Élève puis Parent ; les deux si l'instance n'en annonce aucun.
    var accounts: [PronoteAccountType] {
        let list = PronoteAccountType.allCases.filter { $0 == .student ? student : parent }
        return list.isEmpty ? PronoteAccountType.allCases : list
    }
}

/// Parcours de connexion proposé pour un établissement.
enum SchoolSignInRoute: Equatable, Sendable {
    /// « Se connecter avec l'ENT ou ÉduConnect » en principal, « J'ai un identifiant Pronote » en secondaire.
    case entFirst
    /// Formulaire natif seul.
    case pronoteOnly

    /// ENT vrai ou inconnu : ENT en principal ; faux : formulaire natif seul.
    static func forENT(_ ent: Bool?) -> SchoolSignInRoute { ent == false ? .pronoteOnly : .entFirst }
}

/// Erreurs de l'annuaire : un seul message, sans détail (rien n'est journalisé).
enum SchoolDirectoryError: Error, Equatable, Sendable {
    /// Réseau, délai, statut HTTP, taille, redirection ou réponse illisible.
    case unavailable

    static let message = "La recherche n’a pas abouti. Vérifie ta connexion et réessaie."
}

/// Recherche d'établissement : géocodage IGN, annuaire Index Education et `infoMobileApp.json`.
/// Règles de `native/shared/school-directory.md`, vecteurs `school-directory-vectors.json`.
enum SchoolDirectory {
    // MARK: Points d'accès (liste explicite)

    static let geocodeHost = "data.geopf.fr"
    static let directoryURL = URL(string: "https://www.index-education.com/swie/geoloc.php")!
    static let infoIdentifier = "0D264427-EEFC-4810-A9E9-346942A862A4"
    static let maximumCityBytes = 512 * 1024
    static let maximumDirectoryBytes = 2 * 1024 * 1024
    static let maximumInfoBytes = 256 * 1024
    static let maximumEntries = 3000
    static let maximumCities = 10
    static let requestTimeout: TimeInterval = 15
    /// Délai après la dernière frappe avant la recherche de ville.
    static let typingDelay: Duration = .milliseconds(350)
    static let earthRadiusKm = 6371.0

    static func geocodeURL(query: String) -> URL? {
        var components = URLComponents()
        components.scheme = "https"
        components.host = geocodeHost
        components.path = "/geocodage/search"
        components.queryItems = [
            URLQueryItem(name: "q", value: query.trimmingCharacters(in: .whitespacesAndNewlines)),
            URLQueryItem(name: "index", value: "address"),
            URLQueryItem(name: "type", value: "municipality"),
            URLQueryItem(name: "limit", value: String(maximumCities)),
        ]
        return components.url
    }

    /// `<racine>/infoMobileApp.json?id=…`, seulement pour une racine prise en charge.
    static func infoURL(root: String) -> URL? {
        guard Self.root(root) == root else { return nil }
        return URL(string: root + "/infoMobileApp.json?id=" + infoIdentifier)
    }

    /// Adresse de l'espace web (`<racine>/eleve.html`), comme `PronoteURL.normalized`.
    static func webPage(root: String, account: PronoteAccountType) -> String { root + "/" + account.page }

    /// Page mobile (`<racine>/mobile.eleve.html`).
    static func mobilePage(root: String, account: PronoteAccountType) -> String { root + "/mobile." + account.page }

    /// Recherche de ville : au moins trois caractères hors espaces.
    static func isCityQueryReady(_ text: String) -> Bool { text.filter { !$0.isWhitespace }.count >= 3 }

    // MARK: Nom affiché

    private static let smallWords: Set<String> = ["de", "du", "des", "la", "le", "les", "et", "en", "sur", "sous", "aux", "au", "à"]
    private static let romanNumerals: Set<String> = [
        "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X",
        "XI", "XII", "XIII", "XIV", "XV", "XVI", "XVII", "XVIII", "XIX", "XX",
    ]
    private static let accented = ["college": "collège", "lycee": "lycée", "ecole": "école"]
    private static let segmentSeparators: Set<Character> = ["-", ".", "'", "’"]

    /// Minuscules sans accents (décomposition canonique, marques non espacées retirées).
    static func fold(_ text: String) -> String {
        let scalars = text.decomposedStringWithCanonicalMapping.unicodeScalars.filter { $0.properties.generalCategory != .nonspacingMark }
        return String(String.UnicodeScalarView(scalars)).lowercased()
    }

    static func displayName(_ raw: String) -> String {
        let name = raw.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        if name.contains(where: \.isLowercase) { return name }
        let words = name.split(separator: " ", omittingEmptySubsequences: false).map(String.init)
        return words.enumerated().map { index, word in
            if romanNumerals.contains(word) { return word }
            var lower = word.lowercased()
            if let replacement = accented[fold(lower)] { lower = replacement }
            if index > 0 && smallWords.contains(lower) { return lower }
            // Segments séparés par - . ' ’ ; une élision d' ou l' reste en minuscules hors premier mot.
            var parts: [String] = []
            var current = ""
            for character in lower {
                if segmentSeparators.contains(character) {
                    parts.append(current)
                    parts.append(String(character))
                    current = ""
                } else {
                    current.append(character)
                }
            }
            parts.append(current)
            var output = ""
            for (position, part) in parts.enumerated() {
                if part.count == 1, let character = part.first, segmentSeparators.contains(character) {
                    output += part
                    continue
                }
                let elision = position + 1 < parts.count && (parts[position + 1] == "'" || parts[position + 1] == "’") && (part == "d" || part == "l")
                output += elision && index > 0 && position == 0 ? part : capitalizeFirst(part)
            }
            return output
        }.joined(separator: " ")
    }

    private static func capitalizeFirst(_ text: String) -> String {
        guard let first = text.first else { return text }
        return first.uppercased() + text.dropFirst()
    }

    // MARK: Racine Pronote

    private static let supportedPages: Set<String> = ["eleve.html", "parent.html", "mobile.eleve.html", "mobile.parent.html"]

    /// Racine `https://<hôte>/<chemin>` sans barre finale, ou nil si l'adresse n'est pas prise en charge
    /// (hôte hors `*.index-education.net`, autre schéma, page autre qu'Élève/Parent).
    static func root(_ rawURL: String) -> String? {
        let text = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        let lowered = text.lowercased()
        let rest: Substring
        if lowered.hasPrefix("https://") { rest = text.dropFirst("https://".count) }
        else if lowered.hasPrefix("http://") { rest = text.dropFirst("http://".count) }
        else { return nil }
        let hostEnd = rest.firstIndex { $0 == "/" || $0 == "?" || $0 == "#" } ?? rest.endIndex
        let rawHost = rest[..<hostEnd]
        guard !rawHost.isEmpty else { return nil }
        let afterHost = rest[hostEnd...]
        let pathEnd = afterHost.firstIndex { $0 == "?" || $0 == "#" } ?? afterHost.endIndex
        let host = String(rawHost.filter { !$0.isWhitespace }).lowercased()
        guard isSupportedHost(host) else { return nil }
        var path = String(afterHost[..<pathEnd].filter { !$0.isWhitespace })
        let trimmed = trimTrailingSlashes(path)
        let last = trimmed.split(separator: "/", omittingEmptySubsequences: false).last.map { String($0).lowercased() } ?? ""
        if !path.allSatisfy({ $0 == "/" }), last.hasSuffix(".html") {
            guard supportedPages.contains(last) else { return nil }
            path = String(trimmed.dropLast(last.count))
        }
        path = trimTrailingSlashes(path)
        if path.isEmpty { path = "/pronote" }
        return "https://" + host + path
    }

    /// `<lettres, chiffres, tirets>.index-education.net`.
    static func isSupportedHost(_ host: String) -> Bool {
        let suffix = ".index-education.net"
        guard host.hasSuffix(suffix) else { return false }
        let label = host.dropLast(suffix.count)
        return !label.isEmpty && label.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") && !$0.isUppercase }
    }

    private static func trimTrailingSlashes(_ path: String) -> String {
        var result = Substring(path)
        while result.hasSuffix("/") { result = result.dropLast() }
        return String(result)
    }

    // MARK: Distance

    /// Haversine, rayon terrestre 6 371 km, en mètres.
    static func distanceMeters(fromLatitude lat1: Double, longitude lon1: Double, toLatitude lat2: Double, longitude lon2: Double) -> Double {
        let radians = { (degrees: Double) in degrees * .pi / 180 }
        let a = pow(sin(radians(lat2 - lat1) / 2), 2) + cos(radians(lat1)) * cos(radians(lat2)) * pow(sin(radians(lon2 - lon1) / 2), 2)
        return 2 * earthRadiusKm * 1000 * asin(sqrt(a))
    }

    /// `< 1 km` ; `1,1 km` à une décimale tant que l'arrondi au dixième est sous 10 ; sinon kilomètres entiers.
    static func distanceLabel(meters: Double) -> String {
        let kilometers = meters / 1000
        if kilometers < 1 { return "< 1 km" }
        let tenths = String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), kilometers)
        if let value = Double(tenths), value < 10 { return tenths.replacingOccurrences(of: ".", with: ",") + " km" }
        return "\(Int(kilometers.rounded(.toNearestOrEven))) km"
    }

    // MARK: Requête de l'annuaire

    /// Arrondi au centième (moitié loin de zéro), deux décimales et un point : `-0.004` donne `0.00`.
    static func roundedCoordinate(_ value: Double) -> String {
        let rounded = (abs(value) * 100 + 0.5).rounded(.down) / 100
        let text = String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), rounded)
        return (value < 0 && rounded != 0 ? "-" : "") + text
    }

    private static let componentAllowed: CharacterSet = {
        var set = CharacterSet()
        set.insert(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~")
        return set
    }()

    /// `data=` suivi du JSON `{"nomFonction":"geoLoc","lat":"…","long":"…"}` encodé en composant d'URL.
    /// Seule position qui quitte l'appareil, arrondie au centième (environ 1 km).
    static func directoryRequestBody(latitude: Double, longitude: Double) -> String {
        let payload = "{\"nomFonction\":\"geoLoc\",\"lat\":\"\(roundedCoordinate(latitude))\",\"long\":\"\(roundedCoordinate(longitude))\"}"
        return "data=" + (payload.addingPercentEncoding(withAllowedCharacters: componentAllowed) ?? "")
    }

    // MARK: Lecture des réponses

    /// Réponse de `geoloc.php` : `{}` ou `[]` = aucun établissement ; tout autre objet, texte ou HTML est une erreur.
    /// Entrées invalides ignorées, doublons de racine ramenés au plus proche, tri par distance puis nom replié.
    static func parseDirectory(_ data: Data, latitude: Double, longitude: Double) throws -> [SchoolListing] {
        guard let json = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) else { throw SchoolDirectoryError.unavailable }
        if let object = json as? [String: Any], object.isEmpty { return [] }
        guard let items = json as? [Any] else { throw SchoolDirectoryError.unavailable }
        var best: [String: (listing: SchoolListing, order: Int)] = [:]
        for (order, item) in items.prefix(maximumEntries).enumerated() {
            guard let entry = item as? [String: Any],
                  let url = entry["url"] as? String,
                  let rawName = entry["nomEtab"] as? String, !rawName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  let lat = number(entry["lat"]), let lon = number(entry["long"]) else { continue }
            let root = Self.root(url)
            let meters = distanceMeters(fromLatitude: latitude, longitude: longitude, toLatitude: lat, longitude: lon)
            let key = root ?? ("unsupported:" + url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
            let listing = SchoolListing(name: displayName(rawName), postcode: text(entry["cp"]).trimmingCharacters(in: .whitespacesAndNewlines),
                                        root: root, distanceMeters: meters, id: key)
            if let existing = best[key], existing.listing.distanceMeters <= meters { continue }
            best[key] = (listing, best[key]?.order ?? order)
        }
        return best.values.sorted { lhs, rhs in
            if lhs.listing.distanceMeters != rhs.listing.distanceMeters { return lhs.listing.distanceMeters < rhs.listing.distanceMeters }
            let left = fold(lhs.listing.name), right = fold(rhs.listing.name)
            return left != right ? left < right : lhs.order < rhs.order
        }.map(\.listing)
    }

    /// Réponse du géocodage IGN : 10 communes au plus ; une entrée sans nom ou sans position est ignorée.
    static func parseCities(_ data: Data) throws -> [SchoolCity] {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw SchoolDirectoryError.unavailable }
        let features = json["features"] as? [Any] ?? []
        return features.prefix(maximumCities).compactMap { feature in
            guard let feature = feature as? [String: Any] else { return nil }
            let properties = feature["properties"] as? [String: Any] ?? [:]
            let coordinates = (feature["geometry"] as? [String: Any])?["coordinates"] as? [Any] ?? []
            guard coordinates.count >= 2, let lon = number(coordinates[0]), let lat = number(coordinates[1]),
                  let name = properties["name"] as? String, !name.isEmpty else { return nil }
            let context = text(properties["context"]).split(separator: ",", omittingEmptySubsequences: false)
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            return SchoolCity(name: name, postcode: text(properties["postcode"]), department: context.count > 1 ? context[1] : "",
                              latitude: lat, longitude: lon)
        }
    }

    /// `infoMobileApp.json` ; nil si la réponse est illisible (maintenance…) : l'établissement reste utilisable.
    static func parseInfo(_ data: Data) -> SchoolInstanceInfo? {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        let cas = json["CAS"] as? [String: Any]
        let spaces = json["espaces"] as? [Any]
        func has(_ page: String, _ kind: Int) -> Bool {
            guard let spaces else { return true }
            return spaces.contains { space in
                guard let space = space as? [String: Any] else { return false }
                if (space["URL"] as? String)?.lowercased() == page { return true }
                guard let genre = space["genreEspace"] as? NSNumber, !isBoolean(genre) else { return false }
                return genre.doubleValue == Double(kind)
            }
        }
        var ent: Bool?
        if let actif = cas?["actif"] as? NSNumber, isBoolean(actif) { ent = actif.boolValue }
        let token = cas?["jetonCAS"] as? String
        let rawName = json["nomEtab"] as? String
        return SchoolInstanceInfo(
            name: rawName.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : displayName($0) },
            ent: ent,
            casToken: token?.isEmpty == false ? token : nil,
            student: has("mobile.eleve.html", 6),
            parent: has("mobile.parent.html", 7)
        )
    }

    /// Filtre local « Filtrer par nom » : chaque mot tapé, replié, apparaît dans le nom affiché replié.
    static func matches(filter: String, name: String) -> Bool {
        let folded = fold(name)
        return fold(filter).split(whereSeparator: \.isWhitespace).allSatisfy { folded.contains($0) }
    }

    private static func isBoolean(_ number: NSNumber) -> Bool { CFGetTypeID(number) == CFBooleanGetTypeID() }

    /// Nombre JSON ou texte numérique, fini.
    private static func number(_ value: Any?) -> Double? {
        let parsed: Double?
        if let number = value as? NSNumber { parsed = isBoolean(number) ? nil : number.doubleValue }
        else if let text = value as? String { parsed = Double(text.trimmingCharacters(in: .whitespacesAndNewlines)) }
        else { parsed = nil }
        return parsed.flatMap { $0.isFinite ? $0 : nil }
    }

    private static func text(_ value: Any?) -> String {
        if let text = value as? String { return text }
        if let number = value as? NSNumber, !isBoolean(number), number != 0 { return number.stringValue }
        return ""
    }
}

// MARK: - Réseau

/// Annuaire utilisé par l'écran de connexion et par la connexion ENT (remplaçable dans les tests).
protocol SchoolDirectoryService: Sendable {
    func cities(matching query: String) async throws -> [SchoolCity]
    func schools(latitude: Double, longitude: Double) async throws -> [SchoolListing]
    /// nil : réponse illisible (infos inconnues). Erreur : réseau ou adresse refusée.
    func info(root: String) async throws -> SchoolInstanceInfo?
}

/// Requêtes HTTPS directes, sans cookie ni cache, 15 s, taille bornée, aucune redirection hors de l'hôte demandé.
/// Rien n'est journalisé : ni le texte tapé, ni la position, ni les réponses.
struct LiveSchoolDirectory: SchoolDirectoryService {
    private let session: URLSession

    init(protocolClasses: [AnyClass]? = nil) {
        let configuration = URLSessionConfiguration.ephemeral
        if let protocolClasses { configuration.protocolClasses = protocolClasses }
        configuration.timeoutIntervalForRequest = SchoolDirectory.requestTimeout
        configuration.timeoutIntervalForResource = SchoolDirectory.requestTimeout
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.httpCookieStorage = nil
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        session = URLSession(configuration: configuration, delegate: SameHostRedirectDelegate(), delegateQueue: nil)
    }

    func cities(matching query: String) async throws -> [SchoolCity] {
        guard let url = SchoolDirectory.geocodeURL(query: query) else { throw SchoolDirectoryError.unavailable }
        return try SchoolDirectory.parseCities(try await fetch(URLRequest(url: url), maxBytes: SchoolDirectory.maximumCityBytes))
    }

    func schools(latitude: Double, longitude: Double) async throws -> [SchoolListing] {
        var request = URLRequest(url: SchoolDirectory.directoryURL)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(SchoolDirectory.directoryRequestBody(latitude: latitude, longitude: longitude).utf8)
        let data = try await fetch(request, maxBytes: SchoolDirectory.maximumDirectoryBytes)
        return try SchoolDirectory.parseDirectory(data, latitude: latitude, longitude: longitude)
    }

    func info(root: String) async throws -> SchoolInstanceInfo? {
        guard let url = SchoolDirectory.infoURL(root: root) else { throw SchoolDirectoryError.unavailable }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        // Statut non 2xx (maintenance, 404, 503), redirection refusée, réponse trop grande ou illisible : infos inconnues,
        // l'établissement reste utilisable. Seule une vraie erreur réseau est levée.
        guard let data = try await response(request, maxBytes: SchoolDirectory.maximumInfoBytes) else { return nil }
        return SchoolDirectory.parseInfo(data)
    }

    /// Seuls les trois points d'accès de l'annuaire, en HTTPS ; lecture en flux bornée.
    static func isAllowed(_ url: URL) -> Bool {
        guard url.scheme == "https", url.user == nil, url.password == nil, url.port == nil || url.port == 443,
              let host = url.host?.lowercased() else { return false }
        if host == SchoolDirectory.geocodeHost { return url.path == "/geocodage/search" }
        if url.absoluteString == SchoolDirectory.directoryURL.absoluteString { return true }
        return SchoolDirectory.isSupportedHost(host) && url.lastPathComponent == "infoMobileApp.json"
    }

    private func fetch(_ request: URLRequest, maxBytes: Int) async throws -> Data {
        guard let data = try await response(request, maxBytes: maxBytes) else { throw SchoolDirectoryError.unavailable }
        return data
    }

    /// Corps d'une réponse 2xx d'au plus `maxBytes`, ou nil si le serveur a répondu sans contenu utilisable
    /// (statut non 2xx, redirection refusée, taille dépassée). Erreur : réseau, délai ou adresse refusée.
    private func response(_ request: URLRequest, maxBytes: Int) async throws -> Data? {
        guard let url = request.url, Self.isAllowed(url) else { throw SchoolDirectoryError.unavailable }
        do {
            let (bytes, response) = try await session.bytes(for: request)
            guard let http = response as? HTTPURLResponse else { throw SchoolDirectoryError.unavailable }
            guard (200..<300).contains(http.statusCode), http.expectedContentLength <= Int64(maxBytes) else { return nil }
            var data = Data()
            for try await byte in bytes {
                data.append(byte)
                if data.count > maxBytes { return nil }
            }
            return data
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError where error.code == .cancelled {
            throw CancellationError()
        } catch {
            // Aucun détail : la description d'une erreur réseau peut contenir l'adresse ou la position.
            throw SchoolDirectoryError.unavailable
        }
    }
}

/// Refuse toute redirection vers un autre hôte ou hors HTTPS.
/// `@unchecked Sendable` : aucune propriété.
final class SameHostRedirectDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        let original = task.originalRequest?.url
        let permitted = request.url.map { $0.scheme == "https" && $0.host?.lowercased() == original?.host?.lowercased() } ?? false
        completionHandler(permitted ? request : nil)
    }
}
