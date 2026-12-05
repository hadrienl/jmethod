import XCTest
@testable import JMethod

/// Connexion par l'ENT (`native/shared/ent-login.md`) : contrôles du pont, cookies, adresses, revendication unique,
/// coffre et parcours de la session. Données synthétiques, hôte `abcd1234.index-education.net`.
@MainActor
final class EntBridgeTests: XCTestCase {
    private let root = "https://abcd1234.index-education.net/pronote"
    private let origin = "https://abcd1234.index-education.net"
    private let nonce = "0123456789abcdef0123456789abcdef"
    private var expectation: PronoteEntFlow.MessageExpectation {
        .init(origin: origin, mobilePath: "/pronote/mobile.eleve.html", nonce: nonce)
    }
    private var page: URL { URL(string: "https://abcd1234.index-education.net/pronote/mobile.eleve.html?fd=1")! }

    private func message(_ type: String, _ extra: [String: Any] = [:]) -> [String: Any] {
        var body: [String: Any] = ["version": 1, "nonce": nonce, "type": type, "origin": origin, "url": origin + "/pronote/mobile.eleve.html"]
        body.merge(extra) { _, new in new }
        return body
    }

    private func validate(_ body: Any, mainFrame: Bool = true, frameOrigin: String? = nil, url: URL? = nil) -> PronoteEntFlow.BridgeEvent? {
        PronoteEntFlow.validate(body, isMainFrame: mainFrame, frameOrigin: frameOrigin ?? origin, currentURL: url ?? page, expectation: expectation)
    }

    func testValidMessagesAreAccepted() {
        let token = String(repeating: "T", count: 96)
        XCTAssertEqual(validate(message("token", ["login": "eleve.test", "token": token])), .token(login: "eleve.test", token: token))
        XCTAssertEqual(validate(message("progress", ["stage": "hooked"])), .hooked)
        for code in ["ENT_LOGIN_FAILED", "LOGIN_TIMEOUT", "AUTOMATION_FAILED", "ACCOUNT_NOT_FOUND"] {
            XCTAssertEqual(validate(message("error", ["code": code])), .error(code))
        }
    }

    func testInvalidMessagesAreRejectedSilently() {
        let token = String(repeating: "T", count: 96)
        let valid = message("token", ["login": "eleve.test", "token": token])
        var accepted: [String] = []
        func reject(_ label: String, _ event: PronoteEntFlow.BridgeEvent?) { if event != nil { accepted.append(label) } }
        reject("sous-cadre", validate(valid, mainFrame: false))
        reject("origine du cadre", validate(valid, frameOrigin: "https://ent.exemple.invalid"))
        reject("page de l'ENT", validate(valid, url: URL(string: "https://ent.exemple.invalid/cas/login")!))
        reject("page web Pronote", validate(valid, url: URL(string: origin + "/pronote/eleve.html")!))
        reject("page Parent", validate(valid, url: URL(string: origin + "/pronote/mobile.parent.html")!))
        reject("http", validate(valid, url: URL(string: "http://abcd1234.index-education.net/pronote/mobile.eleve.html")!))
        reject("identifiants dans l'URL", validate(valid, url: URL(string: "https://u:p@abcd1234.index-education.net/pronote/mobile.eleve.html")!))
        reject("nonce", validate(message("token", ["login": "eleve.test", "token": token, "nonce": String(repeating: "0", count: 32)])))
        reject("version 2", validate(message("token", ["login": "eleve.test", "token": token, "version": 2])))
        reject("version booléenne", validate(message("token", ["login": "eleve.test", "token": token, "version": true])))
        reject("origine déclarée", validate(message("token", ["login": "eleve.test", "token": token, "origin": "https://autre.index-education.net"])))
        reject("url déclarée", validate(message("token", ["login": "eleve.test", "token": token, "url": origin + "/pronote/mobile.parent.html"])))
        reject("plus de 4 Ko", validate(message("token", ["login": "eleve.test", "token": token, "extra": String(repeating: "x", count: 4096)])))
        reject("identifiant vide", validate(message("token", ["login": "", "token": token])))
        reject("identifiant trop long", validate(message("token", ["login": String(repeating: "a", count: 257), "token": token])))
        reject("jeton trop court", validate(message("token", ["login": "eleve.test", "token": String(repeating: "T", count: 15)])))
        reject("jeton trop long", validate(message("token", ["login": "eleve.test", "token": String(repeating: "T", count: 513)])))
        reject("caractère de contrôle", validate(message("token", ["login": "eleve\u{0007}", "token": token])))
        reject("jeton non textuel", validate(message("token", ["login": "eleve.test", "token": 12345678901234567])))
        reject("type inconnu", validate(message("qr", ["image": "x"])))
        reject("étape inconnue", validate(message("progress", ["stage": "other"])))
        reject("code inconnu", validate(message("error", ["code": "MFA_REQUIRED"])))
        reject("corps non objet", validate("token"))
        if !accepted.isEmpty { XCTFail("messages acceptés à tort : " + accepted.joined(separator: ", ")) }
        XCTAssertTrue(PronoteEntFlow.isClean("é", 1...1), "longueur en unités UTF-16, comme JavaScript")
    }

    func testTokenIsClaimedOnceAndCancellationWins() {
        let flow = PronoteEntFlow()
        var events: [PronoteEntFlow.Event] = []
        flow.onEvent = { events.append($0) }
        flow.armForTesting(expectation, visible: true)
        flow.accept(.error("ENT_LOGIN_FAILED"))
        XCTAssertEqual(events, [.reveal(PronoteEntFlow.refusedMessage)], "refus non terminal : la page reste ouverte")
        XCTAssertTrue(flow.isActive)
        flow.accept(.token(login: "eleve.test", token: String(repeating: "T", count: 20)))
        flow.accept(.token(login: "autre", token: String(repeating: "U", count: 20)))
        XCTAssertEqual(events.count, 2)
        XCTAssertEqual(events.last, .token(login: "eleve.test", token: String(repeating: "T", count: 20)))
        XCTAssertFalse(flow.isActive, "tentative close après le jeton")
        XCTAssertFalse(String(describing: events.last!).contains("eleve.test"), "aucune description n'expose l'identifiant")

        // Annulation avant le jeton : un message arrivé ensuite n'est plus traité.
        flow.armForTesting(expectation, visible: false)
        flow.close()
        flow.accept(.token(login: "eleve.test", token: String(repeating: "T", count: 20)))
        XCTAssertEqual(events.count, 2)

        flow.armForTesting(expectation, visible: false)
        flow.accept(.error("LOGIN_TIMEOUT"))
        XCTAssertEqual(events.last, .failed(PronoteEntFlow.timeoutMessage))
        XCTAssertFalse(flow.isActive)
    }

    /// #36 : sans jeton Safari, le serveur Pronote affiche « Votre navigateur est incompatible ».
    func testUserAgentCarriesSafari() {
        XCTAssertEqual(PronoteEntFlow.applicationNameForUserAgent(phone: true, systemMajorVersion: 26),
                       "Version/26.0 Mobile/15E148 Safari/604.1")
        XCTAssertEqual(PronoteEntFlow.applicationNameForUserAgent(phone: false, systemMajorVersion: 26),
                       "Version/26.0 Safari/605.1.15")
    }

    func testCookies() throws {
        let now = Date(timeIntervalSince1970: 1_796_000_000)
        let uuid = "6F1C2A4B-0D3E-4F5A-8B9C-0123456789AB"
        let host = "abcd1234.index-education.net"
        let withCAS = PronoteEntFlow.cookies(host: host, casToken: "SYNTHETIQUE-0123456789", uuid: uuid, now: now)
        XCTAssertEqual(withCAS.map(\.name), ["validationAppliMobile", "uuidAppliMobile", "ielang", "appliMobile"])
        XCTAssertEqual(withCAS.map(\.value), ["SYNTHETIQUE-0123456789", uuid, "1036", ""])
        for cookie in withCAS {
            XCTAssertEqual(cookie.domain, host)
            XCTAssertEqual(cookie.path, "/")
            XCTAssertTrue(cookie.isSecure)
        }
        XCTAssertEqual(withCAS[0].expiresDate, now.addingTimeInterval(300))
        XCTAssertLessThan(try XCTUnwrap(withCAS[3].expiresDate), now, "appliMobile expiré")

        let without = PronoteEntFlow.cookies(host: host, casToken: nil, uuid: uuid, now: now)
        XCTAssertEqual(without.map(\.name), ["appliMobile", "ielang"])
        XCTAssertEqual(without.map(\.value), ["1", "1036"])
        XCTAssertEqual(PronoteEntFlow.cookies(host: host, casToken: "a;b=c", uuid: uuid, now: now).map(\.name), ["appliMobile", "ielang"],
                       "jeton CAS hors caractères sûrs : ignoré")

        XCTAssertTrue(PronoteEntFlow.cookieApplies(domain: host, toHost: host))
        XCTAssertTrue(PronoteEntFlow.cookieApplies(domain: ".index-education.net", toHost: host))
        XCTAssertFalse(PronoteEntFlow.cookieApplies(domain: "autre.index-education.net", toHost: host))
        XCTAssertFalse(PronoteEntFlow.cookieApplies(domain: ".ent-exemple.invalid", toHost: host), "cookies de l'ENT conservés")
    }

    func testAddressesAndInjectedConfiguration() throws {
        XCTAssertEqual(PronoteEntFlow.loadPage(root: root, account: .student), root + "/mobile.eleve.html?fd=1")
        XCTAssertEqual(try PronoteEntFlow.tokenLoginURL(root: root, account: .parent),
                       root + "/mobile.parent.html?fd=1&bydlg=A6ABB224-12DD-4E31-AD3E-8A39A1C2C335&login=true")
        XCTAssertThrowsError(try PronoteEntFlow.tokenLoginURL(root: "https://school.example.fr/pronote", account: .student))
        XCTAssertEqual(PronoteEntFlow.mobilePath(root: "https://abcd1234.index-education.net/9990004a/pronoteprimaire", account: .student),
                       "/9990004a/pronoteprimaire/mobile.eleve.html")

        let source = try XCTUnwrap(PronoteEntFlow.injectedSource(script: "/* script */", origin: origin, nonce: nonce, uuid: "6F1C2A4B-0D3E-4F5A-8B9C-0123456789AB"))
        XCTAssertTrue(source.hasPrefix("if (location.origin === \"https://abcd1234.index-education.net\" && window.top === window) { window.__JM_ENT = {"))
        XCTAssertTrue(source.contains("\"nonce\":\"\(nonce)\""))
        XCTAssertTrue(source.contains("\"version\":1"))
        XCTAssertTrue(source.hasSuffix("}; }\n/* script */"))

        XCTAssertTrue(PronoteEntFlow.allowsNavigation(to: URL(string: "https://ent.exemple.invalid/cas"), mainFrame: true))
        XCTAssertFalse(PronoteEntFlow.allowsNavigation(to: URL(string: "http://ent.exemple.invalid/cas"), mainFrame: true))
        XCTAssertFalse(PronoteEntFlow.allowsNavigation(to: URL(string: "jmethod://x"), mainFrame: true))
        XCTAssertFalse(PronoteEntFlow.allowsNavigation(to: URL(string: "about:blank"), mainFrame: true))
        XCTAssertTrue(PronoteEntFlow.allowsNavigation(to: URL(string: "about:blank"), mainFrame: false))
    }

    func testHookScriptIsBundled() throws {
        let url = try XCTUnwrap(Bundle(for: PronoteEntFlow.self).url(forResource: "PronoteEntHook", withExtension: "js"))
        let script = try String(contentsOf: url, encoding: .utf8)
        XCTAssertTrue(script.contains("hookAccesDepuisAppli"))
        XCTAssertTrue(script.contains("jmethodEnt"))
    }
}

// MARK: - Coffre et client

final class EntVaultAndClientTests: XCTestCase {
    func testOldSchoolRecordMigratesToPronote() throws {
        let store = MemoryStore()
        let vault = PronoteVault(store: store)
        try store.write(Data(#"{"input":"abcd1234","account":"parent"}"#.utf8), account: "school")
        XCTAssertEqual(vault.loadSchool(), .init(input: "abcd1234", account: .parent, name: nil, method: .pronote))
        try store.write(Data(#"{"input":"abcd1234","account":"student","method":"autre"}"#.utf8), account: "school")
        XCTAssertEqual(vault.loadSchool()?.method, .pronote, "valeur inconnue : pronote")

        let ent = PronoteVault.School(input: "https://abcd1234.index-education.net/pronote/eleve.html", account: .student,
                                      name: "Collège des Tilleuls", method: .ent, keepSession: true)
        vault.saveSchool(ent)
        XCTAssertEqual(vault.loadSchool(), ent)
        let raw = try XCTUnwrap(try store.read("school").flatMap { try JSONSerialization.jsonObject(with: $0) as? [String: Any] })
        XCTAssertEqual(raw["method"] as? String, "ent")
        XCTAssertEqual(raw["name"] as? String, "Collège des Tilleuls")
    }

    func testSilentReloginPermission() {
        let vault = PronoteVault(store: MemoryStore())
        vault.saveSchool(.init(input: "abcd1234", account: .student))
        vault.saveLogin(.init(username: "eleve.test", password: "secret"))
        XCTAssertTrue(vault.canSilentlyRelogin)
        vault.saveSchool(.init(input: "abcd1234", account: .student, method: .ent, keepSession: false))
        XCTAssertFalse(vault.canSilentlyRelogin, "compte ENT sans session conservée")
        vault.saveSchool(.init(input: "abcd1234", account: .student, method: .ent, keepSession: true))
        XCTAssertTrue(vault.canSilentlyRelogin)
        vault.setAutoReloginEnabled(false)
        XCTAssertFalse(vault.canSilentlyRelogin)
    }

    func testCaseFoldingFlags() {
        var wrong: [String] = []
        let truthy: [Any] = [true, 1, 2, 1.0, 0.5, "1", "true", ["_T": 1, "V": 1]]
        let falsy: [Any] = [false, 0, 0.0, "0", "false", "", NSNull()]
        for value in truthy where !PronoteClient.foldsCase(value) { wrong.append("\(value) devrait valoir vrai") }
        for value in falsy where PronoteClient.foldsCase(value) { wrong.append("\(value) devrait valoir faux") }
        if PronoteClient.foldsCase(nil) { wrong.append("absent devrait valoir faux") }
        if !wrong.isEmpty { XCTFail(wrong.joined(separator: " | ")) }
    }

    /// `modeCompLog` / `modeCompMdp` numériques à 1 : identifiant et jeton passent en minuscules en connexion par jeton,
    /// comme la page officielle (le serveur scripté calcule la clé avec « u » et « old-token »).
    func testNumericCaseFoldingAppliesToTokenLogin() async throws {
        let server = ScriptedPronoteServer(caseFolding: 1)
        let credentials = PronoteCredentials(url: "https://school.index-education.net/pronote/mobile.eleve.html",
                                             username: "U", password: "OLD-TOKEN", uuid: "uuid-stable", clientIdentifier: nil)
        let client = try PronoteClient(credentials: credentials, transport: server)
        let saved = SavedToken()
        _ = try await client.login(mode: .token, persist: { saved.set($0) })
        XCTAssertEqual(saved.value?.password, "rotated-token")
    }
}

// MARK: - Session

/// Page de l'ENT simulée : enregistre les tentatives, les événements sont émis par le test.
@MainActor
final class FakeEntPage: EntPageDriver {
    var onEvent: ((PronoteEntFlow.Event) -> Void)?
    private(set) var starts: [PronoteEntFlow.Attempt] = []
    private(set) var closes = 0
    func start(_ attempt: PronoteEntFlow.Attempt) { starts.append(attempt) }
    func reload() {}
    func close() { closes += 1 }
    func emit(_ event: PronoteEntFlow.Event) { onEvent?(event) }
}

@MainActor
final class EntSessionTests: XCTestCase {
    private let root = "https://abcd1234.index-education.net/pronote"
    private let pageToken = String(repeating: "J", count: 96)

    final class Calls: @unchecked Sendable {
        // Utilisé uniquement depuis le MainActor du test.
        var clearEnt = 0
    }

    struct Setup {
        let session: PronoteSession
        let vault: PronoteVault
        let page: FakePage
        let ent: FakeEntPage
        let directory: FakeDirectory
        let counter: FakeClient.Counter
        let calls: Calls
    }

    private func makeSetup(token: FakeClient.Outcome, info: SchoolInstanceInfo? = nil, infoFails: Bool = false,
                           prepare: (PronoteVault) -> Void = { _ in }) async -> Setup {
        let vault = PronoteVault(store: MemoryStore())
        prepare(vault)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("jmethod-ent-\(UUID().uuidString).json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file) }
        let suite = "jmethod-ent-\(UUID().uuidString)"
        addTeardownBlock { UserDefaults().removePersistentDomain(forName: suite) }
        let app = AppModel(store: DocumentStore(url: file), preferences: UserDefaults(suiteName: suite)!)
        await app.load()
        let throttleSuite = "jmethod-ent-throttle-\(UUID().uuidString)"
        addTeardownBlock { UserDefaults().removePersistentDomain(forName: throttleSuite) }
        let page = FakePage()
        let ent = FakeEntPage()
        let directory = FakeDirectory(info: info, infoFails: infoFails)
        let counter = FakeClient.Counter()
        let calls = Calls()
        let session = PronoteSession(app: app, vault: vault, page: page, ent: ent, directory: directory,
                                     clearEntData: { calls.clearEnt += 1 }, clearWebData: {},
                                     throttle: PronoteThrottle(suiteName: throttleSuite), now: { Date(timeIntervalSince1970: 1_796_000_000) }) { credentials in
            FakeClient(credentials: credentials, token: token, qr: .success(rotatedToken: nil), counter: counter)
        }
        return Setup(session: session, vault: vault, page: page, ent: ent, directory: directory, counter: counter, calls: calls)
    }

    private func until(_ condition: () -> Bool, file: StaticString = #filePath, line: UInt = #line) async {
        for _ in 0..<200 {
            if condition() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTFail("condition non atteinte", file: file, line: line)
    }

    private let casInfo = SchoolInstanceInfo(name: "Collège des Tilleuls", ent: true, casToken: "SYNTHETIQUE0123456789", student: true, parent: true)

    func testENTSignInUsesTokenLoginAndStoresNoPassword() async throws {
        let setup = await makeSetup(token: .success(rotatedToken: "rotated-ent")) { vault in
            vault.saveLogin(.init(username: "ancien", password: "ancien-mot-de-passe"))
        }
        setup.session.signInWithENT(root: root, account: .student, name: "Collège des Tilleuls", remember: true)
        XCTAssertTrue(setup.session.entActive)
        XCTAssertTrue(setup.session.entVisible, "mode visible : feuille affichée aussitôt")
        await until { setup.ent.starts.count == 1 }
        let attempt = try XCTUnwrap(setup.ent.starts.first)
        let appUUID = setup.vault.applicationUUID()
        XCTAssertEqual(attempt.root, root)
        XCTAssertNil(attempt.casToken, "infos inconnues : aucun jeton CAS")
        XCTAssertEqual(attempt.uuid, appUUID)
        XCTAssertTrue(attempt.persistent)
        XCTAssertTrue(attempt.visible)
        XCTAssertEqual(setup.calls.clearEnt, 0, "« Rester connecté » : session ENT conservée")
        let directoryRoots = await setup.directory.infoRoots
        XCTAssertEqual(directoryRoots, [root], "infoMobileApp.json relu au début de la tentative")

        setup.ent.emit(.token(login: "eleve.ent", token: pageToken))
        setup.ent.emit(.token(login: "autre", token: pageToken))
        await until { setup.session.access == .connected }
        XCTAssertEqual(setup.counter.logins, 1, "jeton revendiqué une seule fois")
        XCTAssertEqual(setup.counter.uuids, [appUUID])
        let saved = try XCTUnwrap(try setup.vault.loadCredentials())
        XCTAssertEqual(saved.url, root + "/mobile.eleve.html?fd=1&bydlg=A6ABB224-12DD-4E31-AD3E-8A39A1C2C335&login=true")
        XCTAssertEqual(saved.username, "eleve.ent")
        XCTAssertEqual(saved.password, "rotated-ent")
        XCTAssertEqual(setup.vault.loadSchool(), .init(input: root + "/eleve.html", account: .student, name: "Collège des Tilleuls",
                                                       method: .ent, keepSession: true))
        XCTAssertNil(setup.vault.loadLogin()?.password, "aucun mot de passe pour un compte ENT")
        XCTAssertFalse(setup.session.entActive)
    }

    func testCasTokenAndRememberOff() async throws {
        let setup = await makeSetup(token: .success(rotatedToken: nil), info: casInfo)
        setup.session.signInWithENT(root: root, account: .parent, name: nil, remember: false)
        await until { setup.ent.starts.count == 1 }
        let attempt = try XCTUnwrap(setup.ent.starts.first)
        XCTAssertEqual(attempt.casToken, "SYNTHETIQUE0123456789")
        XCTAssertFalse(attempt.persistent)
        XCTAssertEqual(attempt.account, .parent)
        XCTAssertEqual(setup.calls.clearEnt, 1, "session ENT gardée effacée quand « Rester connecté » est décoché")
    }

    func testInfoNetworkErrorEndsAttempt() async {
        let setup = await makeSetup(token: .success(rotatedToken: nil), infoFails: true)
        setup.session.signInWithENT(root: root, account: .student, name: nil, remember: true)
        await until { !setup.session.entActive }
        XCTAssertTrue(setup.ent.starts.isEmpty)
        XCTAssertEqual(setup.session.errorMessage, PronoteSession.unreachableMessage)
        XCTAssertEqual(setup.session.phase, .failed)
    }

    func testCancelClosesPageAndIgnoresLateToken() async {
        let setup = await makeSetup(token: .success(rotatedToken: nil))
        setup.session.signInWithENT(root: root, account: .student, name: nil, remember: true)
        await until { setup.ent.starts.count == 1 }
        setup.session.cancel()
        XCTAssertFalse(setup.session.entActive)
        XCTAssertGreaterThanOrEqual(setup.ent.closes, 1)
        setup.ent.emit(.token(login: "eleve.ent", token: pageToken))
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(setup.counter.logins, 0, "l'annulation prime sur un jeton arrivé ensuite")
    }

    func testRefusedENTTokenLoginShowsRefusal() async {
        let setup = await makeSetup(token: .refused)
        setup.session.signInWithENT(root: root, account: .student, name: nil, remember: true)
        await until { setup.ent.starts.count == 1 }
        setup.ent.emit(.token(login: "eleve.ent", token: pageToken))
        await until { setup.session.phase == .failed }
        XCTAssertEqual(setup.session.errorMessage, PronoteEntFlow.refusedMessage)
        XCTAssertEqual(setup.session.access, .signedOut)
        XCTAssertEqual(setup.ent.starts.count, 1, "aucune nouvelle tentative automatique")
    }

    func testDoubleAuthenticationFallsBackToVisibleOfficialPage() async throws {
        let setup = await makeSetup(token: .mfaAfterToken("rotated-ent"))
        setup.session.signInWithENT(root: root, account: .student, name: "Collège des Tilleuls", remember: true)
        await until { setup.ent.starts.count == 1 }
        setup.ent.emit(.token(login: "eleve.ent", token: pageToken))
        await until { !setup.page.visibleStarts.isEmpty }
        let fallback = try XCTUnwrap(setup.page.visibleStarts.first)
        XCTAssertEqual(fallback.url.absoluteString, root + "/eleve.html", "adresse nue, sans ?login=true")
        XCTAssertEqual(fallback.message, "Pronote demande une vérification de sécurité : termine-la dans la page.")
        XCTAssertTrue(setup.page.starts.isEmpty, "aucun identifiant transmis")
        XCTAssertTrue(setup.session.webActive && setup.session.webVisible)
        XCTAssertNil(try setup.vault.loadCredentials(), "le jeton exigeant une vérification est effacé")
        XCTAssertEqual(setup.vault.loadSchool()?.method, .ent)
    }

    func testRefusedTokenStartsOneSilentENTRelogin() async throws {
        let setup = await makeSetup(token: .refused) { vault in
            try? vault.saveCredentials(PronoteCredentials(url: self.root + "/mobile.eleve.html", username: "eleve.ent", password: "old",
                                                          uuid: "6F1C2A4B-0D3E-4F5A-8B9C-0123456789AB", clientIdentifier: nil))
            vault.saveSchool(.init(input: self.root + "/eleve.html", account: .student, name: "Collège des Tilleuls", method: .ent, keepSession: true))
        }
        XCTAssertEqual(setup.session.access, .resuming)
        setup.session.resumeAtLaunch()
        await until { setup.ent.starts.count == 1 }
        let attempt = try XCTUnwrap(setup.ent.starts.first)
        XCTAssertFalse(attempt.visible, "mode silencieux")
        XCTAssertTrue(attempt.persistent)
        XCTAssertTrue(setup.session.silentRelogin)
        XCTAssertFalse(setup.session.entVisible)
        XCTAssertEqual(setup.session.access, .resuming)
        XCTAssertTrue(setup.page.starts.isEmpty, "aucun formulaire Pronote pour un compte ENT")

        setup.ent.emit(.reveal(PronoteEntFlow.expiredMessage))
        XCTAssertTrue(setup.session.entVisible)
        XCTAssertEqual(setup.session.entMessage, "Ta session ENT a expiré : reconnecte-toi.")
        setup.ent.emit(.failed(PronoteEntFlow.timeoutMessage))
        XCTAssertEqual(setup.session.access, .offline)
        XCTAssertFalse(setup.session.silentRelogin)
        setup.session.foregroundActivated()
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(setup.ent.starts.count, 1, "une seule tentative silencieuse par jeton refusé")
    }

    func testRefusedTokenWithoutKeptSessionShowsSignIn() async {
        let setup = await makeSetup(token: .refused) { vault in
            try? vault.saveCredentials(PronoteCredentials(url: self.root + "/mobile.eleve.html", username: "eleve.ent", password: "old",
                                                          uuid: "6F1C2A4B-0D3E-4F5A-8B9C-0123456789AB", clientIdentifier: nil))
            vault.saveSchool(.init(input: self.root + "/eleve.html", account: .student, method: .ent, keepSession: false))
        }
        setup.session.resumeAtLaunch()
        await until { setup.session.access == .signedOut }
        XCTAssertTrue(setup.ent.starts.isEmpty)
        XCTAssertEqual(setup.session.school?.method, .ent, "l'écran de connexion s'ouvre sur l'établissement mémorisé")
        XCTAssertEqual(setup.session.errorMessage, "Ta session Pronote a expiré. Reconnecte-toi.")
    }

    /// Un essai par le formulaire Pronote raté, refusé ou annulé ne remplace pas l'établissement ENT mémorisé ;
    /// seule une connexion réussie l'enregistre.
    func testPasswordAttemptKeepsENTSchoolUntilSuccess() async throws {
        let entSchool = PronoteVault.School(input: root + "/eleve.html", account: .student, name: "Collège des Tilleuls", method: .ent, keepSession: true)
        let setup = await makeSetup(token: .success(rotatedToken: nil)) { vault in vault.saveSchool(entSchool) }
        var changed: [String] = []
        setup.session.signIn(school: "abcd1234", account: .student, username: "eleve.test", password: "secret", remember: true)
        setup.page.emit(.failed("La connexion n’a pas abouti. Réessaie."))
        if setup.vault.loadSchool() != entSchool { changed.append("échec") }
        setup.session.signIn(school: "abcd1234", account: .student, username: "eleve.test", password: "faux", remember: true)
        setup.page.emit(.rejected(PronoteWebFlow.rejectedMessage))
        if setup.vault.loadSchool() != entSchool { changed.append("refus") }
        setup.session.signIn(school: "abcd1234", account: .student, username: "eleve.test", password: "secret", remember: false)
        setup.session.cancel()
        if setup.vault.loadSchool() != entSchool { changed.append("annulation") }
        if setup.session.school != entSchool { changed.append("établissement affiché") }
        if !changed.isEmpty { XCTFail("établissement ENT remplacé après : " + changed.joined(separator: ", ")) }

        // Réussite (QR des vecteurs, origine demo.index-education.net) : l'établissement Pronote est enregistré.
        let qr = try XCTUnwrap(try SharedVectors.object("protocol-vectors.json")["qr"] as? [String: Any])
        let data = try decodeJSON(PronoteQRData.self, qr["qrData"])
        let pin = try XCTUnwrap(qr["pin"] as? String)
        setup.session.signIn(school: "demo", account: .student, username: "eleve.test", password: "secret", remember: false, name: "Démo")
        setup.page.emit(.qr(data, pin: pin))
        await until { setup.session.access == .connected }
        XCTAssertEqual(setup.vault.loadSchool(), .init(input: "demo", account: .student, name: "Démo", method: .pronote))
    }

    func testDisconnectClearsENTSession() async {
        let setup = await makeSetup(token: .success(rotatedToken: nil))
        await setup.session.disconnect(forgetLogin: false)
        XCTAssertEqual(setup.calls.clearEnt, 1)
    }
}
