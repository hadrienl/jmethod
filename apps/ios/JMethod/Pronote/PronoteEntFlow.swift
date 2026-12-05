import SwiftUI
import WebKit
import Observation

/// Connexion par l'ENT (remplaçable dans les tests).
@MainActor
protocol EntPageDriver: AnyObject {
    var onEvent: ((PronoteEntFlow.Event) -> Void)? { get set }
    func start(_ attempt: PronoteEntFlow.Attempt)
    func reload()
    /// Fin de tentative : script arrêté, nonce invalidé, vue détruite.
    func close()
}

/// Connexion par l'ENT ou ÉduConnect sur la page **mobile** officielle (`native/shared/ent-login.md`).
/// La page reçoit au début du document le script partagé `PronoteEntHook.js`, qui ne fait rien hors des pages mobiles
/// Élève/Parent de l'origine Pronote attendue : rien n'est injecté ni lu dans les pages de l'ENT ou d'ÉduConnect.
/// Le jeton mobile rendu par la page passe par le pont `jmethodEnt`, contrôlé ici, puis sert au login natif par jeton.
@Observable
@MainActor
final class PronoteEntFlow: EntPageDriver {
    struct Attempt: Sendable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
        var root: String
        var account: PronoteAccountType
        /// UUID d'application stable (`PronoteVault.applicationUUID`).
        var uuid: String
        /// `jetonCAS` frais de `infoMobileApp.json` ; jamais enregistré ni journalisé.
        var casToken: String?
        /// « Rester connecté » : session web conservée (magasin fixe), sinon non conservée.
        var persistent: Bool
        /// Faux : mode silencieux (page masquée, révélée selon les règles du contrat).
        var visible: Bool

        var description: String { "EntAttempt(<masqué>)" }
        var debugDescription: String { description }
        var customMirror: Mirror { Mirror(self, children: [], displayStyle: .struct) }
    }

    enum Event: Equatable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
        /// La page doit être affichée (mode silencieux révélé, refus non terminal) ; la tentative continue.
        case reveal(String?)
        /// Jeton mobile reçu une seule fois : la vue est déjà détruite.
        case token(login: String, token: String)
        /// Tentative terminée sans succès.
        case failed(String)

        // Aucune description (journal, débogueur, `dump`) n'expose l'identifiant ni le jeton.
        var description: String {
            switch self {
            case .reveal: "EntEvent.reveal"
            case .token: "EntEvent.token(<masqué>)"
            case .failed: "EntEvent.failed"
            }
        }
        var debugDescription: String { description }
        var customMirror: Mirror { Mirror(self, children: [], displayStyle: .enum) }
    }

    static let handlerName = "jmethodEnt"

    /// Complément du User-Agent (#36). Le serveur Pronote refuse un User-Agent WebKit sans
    /// `Version/… Safari/…` (« Votre navigateur est incompatible ») ; c'est celui de WKWebView par défaut,
    /// et sur iPad il se présente en plus comme un Mac. On reprend la fin du User-Agent de Safari.
    static func applicationNameForUserAgent(phone: Bool, systemMajorVersion: Int) -> String {
        let version = "Version/\(max(systemMajorVersion, 11)).0"
        return phone ? "\(version) Mobile/15E148 Safari/604.1" : "\(version) Safari/605.1.15"
    }
    /// Magasin WebKit fixe, propre à ce parcours (« Rester connecté »).
    nonisolated static let storeIdentifier = UUID(uuidString: "5E0B6C2D-3A4F-4B8E-9C71-2D6F8A1B4E30")!
    nonisolated static let maximumMessageBytes = 4096
    nonisolated static let attemptTimeout: Duration = .seconds(600)
    nonisolated static let silentTimeout: Duration = .seconds(20)
    nonisolated static let silentFormDelay: Duration = .seconds(8)
    nonisolated static let silentForeignDelay: Duration = .seconds(2)
    nonisolated static let cookieLifetime: TimeInterval = 5 * 60

    nonisolated static let refusedMessage = "Pronote a refusé la connexion. Vérifie ton compte ou réessaie."
    nonisolated static let timeoutMessage = "La connexion a pris trop de temps. Réessaie."
    nonisolated static let expiredMessage = "Ta session ENT a expiré : reconnecte-toi."
    /// Page « Identification impossible » de Pronote : compte ENT reconnu, mais absent de l'espace choisi.
    nonisolated static func accountNotFoundMessage(_ account: PronoteAccountType) -> String {
        let other: PronoteAccountType = account == .student ? .parent : .student
        return "Ton compte n’a pas été trouvé dans l’espace \(account.label). Si tu es \(other == .parent ? "parent" : "élève"), choisis \(other.label) et réessaie."
    }
    nonisolated static let failedMessage = "La connexion n’a pas abouti. Réessaie."
    nonisolated static let unreachableMessage = "La page n’a pas pu se charger. Vérifie ta connexion, puis touche Recharger."

    /// Vue de la tentative en cours ; nil hors tentative (détruite après le jeton, l'annulation ou l'échec).
    private(set) var webView: WKWebView?
    @ObservationIgnored var onEvent: ((Event) -> Void)?
    @ObservationIgnored private var attempt: Attempt?
    @ObservationIgnored private var expectation: MessageExpectation?
    @ObservationIgnored private var claimed = true
    @ObservationIgnored private var visible = false
    @ObservationIgnored private var hooked = false
    @ObservationIgnored private var startURL: URL?
    @ObservationIgnored private var coordinator: Coordinator?
    @ObservationIgnored private var preparation: Task<Void, Never>?
    @ObservationIgnored private var deadline: Task<Void, Never>?
    @ObservationIgnored private var silentTimer: Task<Void, Never>?
    @ObservationIgnored private var foreignTimer: Task<Void, Never>?
    @ObservationIgnored private var formTimer: Task<Void, Never>?

    init() {}

    var isActive: Bool { attempt != nil }

    // MARK: Tentative

    func start(_ attempt: Attempt) {
        close()
        // Le script partagé ignore une configuration dont l'UUID n'a pas la forme attendue : refus dès maintenant.
        guard UUID(uuidString: attempt.uuid) != nil,
              SchoolDirectory.root(attempt.root) == attempt.root, let host = URL(string: attempt.root)?.host?.lowercased(),
              let url = URL(string: Self.loadPage(root: attempt.root, account: attempt.account)),
              let script = Self.hookScript() else {
            onEvent?(.failed(Self.failedMessage))
            return
        }
        let nonce = Self.randomNonce()
        let origin = "https://" + host
        guard let source = Self.injectedSource(script: script, origin: origin, nonce: nonce, uuid: attempt.uuid) else {
            onEvent?(.failed(Self.failedMessage))
            return
        }
        self.attempt = attempt
        expectation = MessageExpectation(origin: origin, mobilePath: Self.mobilePath(root: attempt.root, account: attempt.account), nonce: nonce)
        claimed = false
        hooked = false
        visible = attempt.visible
        startURL = url

        let configuration = WKWebViewConfiguration()
        let store: WKWebsiteDataStore = attempt.persistent ? WKWebsiteDataStore(forIdentifier: Self.storeIdentifier) : .nonPersistent()
        configuration.websiteDataStore = store
        configuration.applicationNameForUserAgent = Self.applicationNameForUserAgent(
            phone: UIDevice.current.userInterfaceIdiom == .phone,
            systemMajorVersion: ProcessInfo.processInfo.operatingSystemVersion.majorVersion)
        let coordinator = Coordinator(self)
        self.coordinator = coordinator
        let content = WKUserContentController()
        // Monde de la page : la page officielle appelle elle-même `window.hookAccesDepuisAppli`.
        content.addUserScript(WKUserScript(source: source, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        content.add(coordinator, name: Self.handlerName)
        configuration.userContentController = content
        // Taille non nulle même masquée, pour que la page s'exécute normalement.
        let view = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: configuration)
        view.navigationDelegate = coordinator
        view.uiDelegate = coordinator
        view.allowsLinkPreview = false
        webView = view

        let cookies = Self.cookies(host: host, casToken: attempt.casToken, uuid: attempt.uuid, now: Date())
        let expected = nonce
        preparation = Task { [weak self] in
            // Seuls les cookies de l'hôte Pronote sont effacés, puis ceux de la tentative posés ; le chargement attend la fin.
            let cookieStore = store.httpCookieStore
            for cookie in await cookieStore.allCookies() where Self.cookieApplies(domain: cookie.domain, toHost: host) {
                await cookieStore.deleteCookie(cookie)
            }
            for cookie in cookies { await cookieStore.setCookie(cookie) }
            guard let self, !Task.isCancelled, self.expectation?.nonce == expected, let view = self.webView else { return }
            view.load(URLRequest(url: url))
        }
        deadline = schedule(Self.attemptTimeout) { $0.fail(Self.timeoutMessage) }
        if !attempt.visible {
            silentTimer = schedule(Self.silentTimeout) { $0.reveal(Self.expiredMessage) }
        }
    }

    func reload() {
        guard let webView, isActive else { return }
        if webView.url == nil, let startURL { webView.load(URLRequest(url: startURL)) } else { webView.reload() }
    }

    func close() {
        cancelTimers()
        preparation?.cancel()
        preparation = nil
        claimed = true
        expectation = nil
        attempt = nil
        hooked = false
        startURL = nil
        if let webView {
            webView.evaluateJavaScript("window.__JM_ENT_HOOK && window.__JM_ENT_HOOK.stop && window.__JM_ENT_HOOK.stop()", completionHandler: nil)
            webView.stopLoading()
            webView.navigationDelegate = nil
            webView.uiDelegate = nil
            webView.configuration.userContentController.removeAllScriptMessageHandlers()
            webView.configuration.userContentController.removeAllUserScripts()
        }
        webView = nil
        coordinator = nil
    }

    /// Déconnexion ou « Rester connecté » désactivé : toute la session web ENT conservée est effacée.
    static func clearPersistentData() async {
        do {
            let store = WKWebsiteDataStore(forIdentifier: storeIdentifier)
            await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
        }
        // Le magasin lui-même ; échoue sans conséquence s'il est encore utilisé par une vue.
        try? await WKWebsiteDataStore.remove(forIdentifier: storeIdentifier)
    }

    // MARK: Délais et affichage

    private func schedule(_ delay: Duration, _ action: @escaping @MainActor @Sendable (PronoteEntFlow) -> Void) -> Task<Void, Never> {
        let nonce = expectation?.nonce
        return Task { [weak self] in
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled, let self, !self.claimed, self.expectation?.nonce == nonce else { return }
            action(self)
        }
    }

    private func cancelTimers() {
        for timer in [deadline, silentTimer, foreignTimer, formTimer] { timer?.cancel() }
        deadline = nil
        silentTimer = nil
        foreignTimer = nil
        formTimer = nil
    }

    /// La page devient visible ; seul le délai global de la tentative reste.
    private func reveal(_ message: String?) {
        guard !claimed else { return }
        silentTimer?.cancel()
        foreignTimer?.cancel()
        formTimer?.cancel()
        visible = true
        onEvent?(.reveal(message))
    }

    private func fail(_ message: String) {
        close()
        onEvent?(.failed(message))
    }

    // MARK: Navigation

    fileprivate func navigationStarted() {
        foreignTimer?.cancel()
        foreignTimer = nil
    }

    fileprivate func navigationFinished() {
        guard !claimed, !visible, let url = webView?.url, let expectation else { return }
        // Mode silencieux : une page hors de l'origine Pronote affichée 2 s sans nouvelle navigation (connexion de l'ENT).
        if PronoteURL.origin(url) != expectation.origin || url.scheme != "https" {
            foreignTimer?.cancel()
            foreignTimer = schedule(Self.silentForeignDelay) { $0.reveal(Self.expiredMessage) }
        }
    }

    fileprivate func navigationFailed(_ error: Error) {
        let error = error as NSError
        // Navigation remplacée par une autre ou refusée par la politique : pas une erreur.
        if error.domain == NSURLErrorDomain && error.code == NSURLErrorCancelled { return }
        if error.domain == "WebKitErrorDomain" && error.code == 102 { return }
        guard !claimed else { return }
        if visible { onEvent?(.reveal(Self.unreachableMessage)) } else { fail(Self.unreachableMessage) }
    }

    /// `https` seulement ; une sous-trame peut aussi être `about:` (cadres vides des pages de l'ENT).
    nonisolated static func allowsNavigation(to url: URL?, mainFrame: Bool) -> Bool {
        guard let scheme = url?.scheme?.lowercased() else { return false }
        if scheme == "https" { return true }
        return !mainFrame && scheme == "about"
    }

    // MARK: Pont

    fileprivate func receive(_ message: WKScriptMessage) {
        guard !claimed, let expectation, let webView, message.webView === webView else { return }
        let security = message.frameInfo.securityOrigin
        let frameOrigin = security.protocol + "://" + security.host.lowercased() + (security.port == 0 || security.port == 443 ? "" : ":\(security.port)")
        guard let event = Self.validate(message.body, isMainFrame: message.frameInfo.isMainFrame, frameOrigin: frameOrigin,
                                        currentURL: webView.url, expectation: expectation) else { return }
        accept(event)
    }

    /// Message validé du pont. Le premier jeton est revendiqué une seule fois ; après une annulation ou la fin de la
    /// tentative, plus rien n'est traité.
    func accept(_ event: BridgeEvent) {
        guard !claimed, expectation != nil else { return }
        switch event {
        case .hooked:
            guard !hooked else { return }
            hooked = true
            // Mode silencieux : la page Pronote affiche un formulaire si aucun jeton n'arrive dans les 8 s.
            if !visible { formTimer = schedule(Self.silentFormDelay) { $0.reveal(Self.expiredMessage) } }
        case .token(let login, let token):
            // Revendication unique avant tout traitement ; la vue est détruite avant le login natif.
            claimed = true
            close()
            onEvent?(.token(login: login, token: token))
        case .error(let code):
            switch code {
            case "ENT_LOGIN_FAILED": reveal(Self.refusedMessage)
            case "LOGIN_TIMEOUT": fail(Self.timeoutMessage)
            case "ACCOUNT_NOT_FOUND": fail(Self.accountNotFoundMessage(attempt?.account ?? .student))
            default: fail(Self.failedMessage)
            }
        }
    }

    #if DEBUG
    /// Tests : tentative armée sans vue ni réseau (contrôle de la revendication unique).
    func armForTesting(_ expectation: MessageExpectation, visible: Bool) {
        close()
        attempt = Attempt(root: "", account: .student, uuid: "", casToken: nil, persistent: false, visible: visible)
        self.expectation = expectation
        self.visible = visible
        claimed = false
    }
    #endif

    /// Contrôles d'un message du pont (`ent-login.md`, « Contrôles natifs ») : attente de la tentative.
    struct MessageExpectation: Equatable, Sendable {
        var origin: String
        /// Chemin exact de la page mobile attendue (`/pronote/mobile.eleve.html`).
        var mobilePath: String
        var nonce: String
    }

    enum BridgeEvent: Equatable, Sendable {
        case hooked
        case token(login: String, token: String)
        case error(String)
    }

    private static let errorCodes: Set<String> = ["ENT_LOGIN_FAILED", "LOGIN_TIMEOUT", "AUTOMATION_FAILED", "ACCOUNT_NOT_FOUND"]

    /// Rejet silencieux (nil) sauf si : cadre principal, origine du cadre et URL courante = page mobile attendue,
    /// `version == 1`, nonce de la tentative, `origin` et `url` cohérents, message de 4 Ko au plus, champs du type attendu
    /// sans caractère de contrôle.
    nonisolated static func validate(_ body: Any, isMainFrame: Bool, frameOrigin: String, currentURL: URL?, expectation: MessageExpectation) -> BridgeEvent? {
        guard isMainFrame, frameOrigin == expectation.origin,
              let currentURL, currentURL.scheme == "https", PronoteURL.origin(currentURL) == expectation.origin,
              let components = URLComponents(url: currentURL, resolvingAgainstBaseURL: false),
              components.user == nil, components.password == nil,
              components.percentEncodedPath.lowercased() == expectation.mobilePath.lowercased() else { return nil }
        guard let event = body as? [String: Any], JSONSerialization.isValidJSONObject(event),
              let encoded = try? JSONSerialization.data(withJSONObject: event), encoded.count <= maximumMessageBytes else { return nil }
        guard let version = event["version"] as? NSNumber, CFGetTypeID(version) != CFBooleanGetTypeID(), version.doubleValue == 1,
              event["nonce"] as? String == expectation.nonce,
              event["origin"] as? String == expectation.origin,
              event["url"] as? String == expectation.origin + components.percentEncodedPath else { return nil }
        switch event["type"] as? String {
        case "progress":
            return event["stage"] as? String == "hooked" ? .hooked : nil
        case "token":
            guard let login = event["login"] as? String, isClean(login, 1...256),
                  let token = event["token"] as? String, isClean(token, 16...512) else { return nil }
            return .token(login: login, token: token)
        case "error":
            guard let code = event["code"] as? String, errorCodes.contains(code) else { return nil }
            return .error(code)
        default:
            return nil
        }
    }

    /// Longueur en unités UTF-16 (comme `String.length` en JavaScript), aucun caractère de contrôle.
    nonisolated static func isClean(_ value: String, _ length: ClosedRange<Int>) -> Bool {
        length.contains(value.utf16.count) && !value.unicodeScalars.contains { $0.value < 0x20 || $0.value == 0x7F }
    }

    // MARK: Construction

    /// Page chargée : `<racine>/mobile.<page>?fd=1`.
    nonisolated static func loadPage(root: String, account: PronoteAccountType) -> String {
        SchoolDirectory.mobilePage(root: root, account: account) + "?fd=1"
    }

    /// Adresse du login natif par jeton : `<racine>/mobile.<page>?fd=1&bydlg=…&login=true`.
    nonisolated static func tokenLoginURL(root: String, account: PronoteAccountType) throws -> String {
        guard SchoolDirectory.root(root) == root, let page = URL(string: SchoolDirectory.mobilePage(root: root, account: account)) else {
            throw PronoteFailure.invalid("url", "Adresse de connexion invalide.")
        }
        return try PronoteURL.mobile(page).absoluteString
    }

    nonisolated static func mobilePath(root: String, account: PronoteAccountType) -> String {
        (URLComponents(string: root)?.percentEncodedPath ?? "") + "/mobile." + account.page
    }

    /// Cookies posés sur l'hôte Pronote (chemin `/`, `Secure`, 5 minutes) : avec `jetonCAS`, `validationAppliMobile`,
    /// `uuidAppliMobile`, `ielang` et `appliMobile` expiré ; sans, `appliMobile=1` et `ielang`.
    nonisolated static func cookies(host: String, casToken: String?, uuid: String, now: Date) -> [HTTPCookie] {
        let expires = now.addingTimeInterval(cookieLifetime)
        var values: [(String, String, Date)]
        if let casToken = safeCasToken(casToken) {
            values = [("validationAppliMobile", casToken, expires), ("uuidAppliMobile", uuid, expires), ("ielang", "1036", expires),
                      ("appliMobile", "", Date(timeIntervalSince1970: 0))]
        } else {
            values = [("appliMobile", "1", expires), ("ielang", "1036", expires)]
        }
        return values.compactMap { name, value, date in
            HTTPCookie(properties: [.name: name, .value: value, .domain: host, .path: "/", .secure: "TRUE", .expires: date])
        }
    }

    /// `jetonCAS` posé tel quel dans un cookie : caractères sûrs seulement (comme Android), sinon il est ignoré
    /// et la page affiche le formulaire Pronote.
    nonisolated static func safeCasToken(_ token: String?) -> String? {
        guard let token, (1...4096).contains(token.utf8.count) else { return nil }
        let allowed = Set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._~+/=:-".unicodeScalars)
        return token.unicodeScalars.allSatisfy(allowed.contains) ? token : nil
    }

    /// Cookie qui s'applique à l'hôte Pronote (domaine identique ou parent dans `index-education.net`).
    nonisolated static func cookieApplies(domain: String, toHost host: String) -> Bool {
        let bare = (domain.hasPrefix(".") ? String(domain.dropFirst()) : domain).lowercased()
        guard !bare.isEmpty, bare == "index-education.net" || bare.hasSuffix(".index-education.net") else { return false }
        return host == bare || host.hasSuffix("." + bare)
    }

    /// Configuration posée seulement sur l'origine attendue et dans le cadre principal, puis le script partagé.
    nonisolated static func injectedSource(script: String, origin: String, nonce: String, uuid: String) -> String? {
        let settings: [String: Any] = ["version": 1, "nonce": nonce, "uuid": uuid, "allowedOrigin": origin]
        guard let config = try? JSONSerialization.data(withJSONObject: settings, options: [.sortedKeys]),
              let json = String(data: config, encoding: .utf8),
              let quoted = try? JSONSerialization.data(withJSONObject: origin, options: [.fragmentsAllowed, .withoutEscapingSlashes]),
              let expected = String(data: quoted, encoding: .utf8) else { return nil }
        return "if (location.origin === \(expected) && window.top === window) { window.__JM_ENT = \(json); }\n" + script
    }

    private static func hookScript() -> String? {
        guard let url = Bundle.main.url(forResource: "PronoteEntHook", withExtension: "js") else { return nil }
        return try? String(contentsOf: url, encoding: .utf8)
    }

    private static func randomNonce() -> String {
        ((try? ProtocolCrypto.randomBytes(16)).map(ProtocolCrypto.hex)) ?? UUID().uuidString.replacingOccurrences(of: "-", with: "")
    }

    // MARK: Délégués WebKit

    /// Délégués WebKit séparés : le contrôleur de contenu retient fortement son gestionnaire, le flux reste libérable.
    @MainActor
    private final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
        weak var flow: PronoteEntFlow?
        init(_ flow: PronoteEntFlow) { self.flow = flow }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            flow?.receive(message)
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void) {
            let mainFrame = navigationAction.targetFrame?.isMainFrame ?? true
            guard PronoteEntFlow.allowsNavigation(to: navigationAction.request.url, mainFrame: mainFrame), !navigationAction.shouldPerformDownload else {
                return decisionHandler(.cancel)
            }
            if navigationAction.targetFrame == nil {
                // `target=_blank` : chargé dans la même vue, jamais dans le navigateur externe.
                webView.load(navigationAction.request)
                return decisionHandler(.cancel)
            }
            decisionHandler(.allow)
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                     decisionHandler: @escaping @MainActor (WKNavigationResponsePolicy) -> Void) {
            // Aucun téléchargement : un contenu que la vue ne sait pas afficher est refusé.
            decisionHandler(navigationResponse.canShowMIMEType ? .allow : .cancel)
        }

        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                     for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            // `window.open` : même vue.
            if PronoteEntFlow.allowsNavigation(to: navigationAction.request.url, mainFrame: true) { webView.load(navigationAction.request) }
            return nil
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            flow?.navigationStarted()
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            flow?.navigationFinished()
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            flow?.navigationFailed(error)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            flow?.navigationFailed(error)
        }
    }
}

/// Page de l'ENT ; l'identité suit la vue de la tentative (une vue neuve par tentative).
struct EntWebView: UIViewRepresentable {
    let webView: WKWebView
    func makeUIView(context: Context) -> WKWebView { webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
