import EntLoginCore
import Foundation
import WebKit

/// Session web de la tentative (« Session » et « Déroulé d'une tentative », étape 2).
@MainActor
enum WebSession {
    /// Identifiant fixe du magasin conservé, propre à l'auxiliaire et à ce parcours.
    private static let storeIdentifier = UUID(uuidString: "6A1C5E0B-3D4F-4B8E-9C27-5F0E8D1A2B3C")!
    /// Témoin posé dans `dataDirectory`.
    private static let markerName = "webkit-store"

    /// `dataDirectory` nul : magasin non conservé (`nonPersistent()`). Sinon magasin conservé, propre à
    /// l'auxiliaire : `WKWebsiteDataStore(forIdentifier:)` sur macOS 14 et plus ; avant, le magasin par
    /// défaut du programme (WebKit n'en offre pas d'autre), qui n'est utilisé par rien d'autre.
    /// Dans les deux cas WebKit le range sous ~/Library (WebKit, HTTPStorages), pas dans `dataDirectory` :
    /// ce dossier n'en garde que le témoin. À la déconnexion, l'app lance le mode `clear` et efface ce
    /// dossier ; par sûreté, une tentative qui ne trouve plus le témoin vide aussi le magasin.
    static func dataStore(for config: HelperConfig) async -> WKWebsiteDataStore {
        guard let directory = config.dataDirectory else { return .nonPersistent() }
        let marker = URL(fileURLWithPath: directory).appendingPathComponent(markerName)
        let erase = !FileManager.default.fileExists(atPath: marker.path)
        let store = persistentStore()
        if erase {
            await empty(store)
            try? FileManager.default.createDirectory(atPath: directory, withIntermediateDirectories: true,
                                                     attributes: [.posixPermissions: 0o700])
            let note = "Session web de la connexion par l'ENT (magasin WebKit de jmethod-ent-login). Effacer ce dossier efface la session.\n"
            FileManager.default.createFile(atPath: marker.path, contents: Data(note.utf8), attributes: [.posixPermissions: 0o600])
        }
        return store
    }

    /// Mode `clear` (déconnexion) : vide le magasin conservé de l'auxiliaire.
    static func clearPersistentStore() async {
        await empty(persistentStore())
    }

    private static func persistentStore() -> WKWebsiteDataStore {
        if #available(macOS 14.0, *) { return WKWebsiteDataStore(forIdentifier: storeIdentifier) }
        return .default()
    }

    /// Pas `WKWebsiteDataStore.remove(forIdentifier:)` : appelé avant toute autre API WebKit, il plante
    /// (macOS 27, boucle principale de WebKit pas encore créée). Vider le magasin suffit.
    private static func empty(_ store: WKWebsiteDataStore) async {
        await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
    }

    /// Efface les seuls cookies de l'hôte Pronote, puis pose ceux de la tentative ; ne rend la main
    /// qu'une fois tous les cookies posés.
    static func prepareCookies(in store: WKHTTPCookieStore, config: HelperConfig) async {
        let host = config.host
        for cookie in await store.allCookies() {
            let domain = cookie.domain.lowercased()
            if domain == host || domain == "." + host { await store.deleteCookie(cookie) }
        }
        let expires = Date().addingTimeInterval(5 * 60)
        var cookies: [(String, String, Date)] = [("ielang", "1036", expires)]
        if let casToken = config.casToken {
            cookies += [("validationAppliMobile", casToken, expires),
                        ("uuidAppliMobile", config.uuid, expires),
                        ("appliMobile", "", Date(timeIntervalSince1970: 0))]
        } else {
            cookies.append(("appliMobile", "1", expires))
        }
        for (name, value, date) in cookies {
            let properties: [HTTPCookiePropertyKey: Any] = [
                .domain: host, .path: "/", .name: name, .value: value, .secure: "TRUE", .expires: date,
            ]
            if let cookie = HTTPCookie(properties: properties) { await store.setCookie(cookie) }
        }
    }
}
