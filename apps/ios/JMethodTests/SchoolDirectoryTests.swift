import XCTest
@testable import JMethod

/// Rejoue `native/shared/school-directory-vectors.json` (synthétiques, générés par `school_directory_reference.py`).
/// Les écarts sont réunis dans un seul échec par test (un échec XCTest est très lent à rapporter sur le simulateur).
final class SchoolDirectoryVectorTests: XCTestCase {
    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        vectors = try SharedVectors.object("school-directory-vectors.json")
    }

    private func cases(_ name: String) throws -> [[String: Any]] {
        try XCTUnwrap(vectors[name] as? [[String: Any]], name)
    }

    private func report(_ mismatches: [String], _ label: String) {
        if !mismatches.isEmpty { XCTFail("\(label) : " + mismatches.joined(separator: " | ")) }
    }

    func testDisplayNames() throws {
        let items = try cases("displayNames")
        XCTAssertEqual(items.count, 7)
        report(items.compactMap { item in
            let input = item["input"] as? String ?? "", expected = item["expected"] as? String ?? ""
            let got = SchoolDirectory.displayName(input)
            return got == expected ? nil : "\(input) -> \(got)"
        }, "noms affichés")
    }

    func testRoots() throws {
        let items = try cases("roots")
        XCTAssertEqual(items.count, 14)
        report(items.compactMap { item in
            let input = item["input"] as? String ?? ""
            let got = SchoolDirectory.root(input)
            return got == item["expected"] as? String ? nil : "\(input) -> \(got ?? "nil")"
        }, "racines")
    }

    func testDistanceLabels() throws {
        report(try cases("distanceLabels").compactMap { item in
            let meters = (item["meters"] as? NSNumber)?.doubleValue ?? -1
            let got = SchoolDirectory.distanceLabel(meters: meters)
            return got == item["expected"] as? String ? nil : "\(meters) -> \(got)"
        }, "libellés de distance")
    }

    func testGeolocRequestBodies() throws {
        report(try cases("geolocRequest").compactMap { item in
            let lat = (item["lat"] as? NSNumber)?.doubleValue ?? 0, lon = (item["lon"] as? NSNumber)?.doubleValue ?? 0
            let got = SchoolDirectory.directoryRequestBody(latitude: lat, longitude: lon)
            return got == item["body"] as? String ? nil : "\(lat),\(lon) -> \(got)"
        }, "corps geoloc.php")
    }

    func testGeolocResponses() throws {
        var mismatches: [String] = []
        for (index, item) in try cases("geolocResponses").enumerated() {
            let origin = try XCTUnwrap(item["origin"] as? [String: Any])
            let lat = try XCTUnwrap(origin["lat"] as? NSNumber).doubleValue, lon = try XCTUnwrap(origin["lon"] as? NSNumber).doubleValue
            let raw = try XCTUnwrap(item["raw"] as? String)
            let expected = try XCTUnwrap(item["expected"] as? [[String: Any]])
            let got = try SchoolDirectory.parseDirectory(Data(raw.utf8), latitude: lat, longitude: lon)
            if got.count != expected.count { mismatches.append("cas \(index) : \(got.count) entrées au lieu de \(expected.count)") }
            for (position, (listing, entry)) in zip(got, expected).enumerated() {
                let meters = (entry["distanceMeters"] as? NSNumber)?.doubleValue ?? -1
                let same = listing.name == entry["name"] as? String && listing.postcode == entry["postcode"] as? String
                    && listing.root == entry["root"] as? String && listing.supported == entry["supported"] as? Bool
                    && abs(listing.distanceMeters - meters) <= 1 && listing.distanceLabel == entry["distanceLabel"] as? String
                if !same { mismatches.append("cas \(index) rang \(position) : \(listing.name) \(listing.root ?? "nil") \(Int(listing.distanceMeters))") }
            }
        }
        report(mismatches, "réponses geoloc.php")
    }

    func testGeolocInvalidResponsesAreErrors() throws {
        let raws = try XCTUnwrap(vectors["geolocInvalid"] as? [String])
        report(raws.compactMap { raw in
            (try? SchoolDirectory.parseDirectory(Data(raw.utf8), latitude: 0, longitude: 0)) == nil ? nil : raw
        }, "réponses invalides acceptées")
    }

    func testCities() throws {
        var mismatches: [String] = []
        for item in try cases("cities") {
            let raw = try XCTUnwrap(item["raw"] as? String)
            let expected = try XCTUnwrap(item["expected"] as? [[String: Any]])
            let got = try SchoolDirectory.parseCities(Data(raw.utf8))
            if got.count != expected.count { mismatches.append("\(got.count) villes au lieu de \(expected.count)") }
            for (city, entry) in zip(got, expected) {
                let same = city.name == entry["name"] as? String && city.postcode == entry["postcode"] as? String
                    && city.department == entry["department"] as? String
                    && city.latitude == (entry["lat"] as? NSNumber)?.doubleValue && city.longitude == (entry["lon"] as? NSNumber)?.doubleValue
                if !same { mismatches.append(city.label) }
            }
        }
        report(mismatches, "villes")
        let city = SchoolCity(name: "Rennes", postcode: "35000", department: "Ille-et-Vilaine", latitude: 48.1, longitude: -1.6)
        XCTAssertEqual(city.label, "Rennes · 35000 · Ille-et-Vilaine")
        XCTAssertEqual(SchoolCity(name: "Exempleville", postcode: "", department: "", latitude: 0, longitude: 0).label, "Exempleville")
    }

    func testInstanceInfo() throws {
        var mismatches: [String] = []
        for (index, item) in try cases("instanceInfo").enumerated() {
            let raw = try XCTUnwrap(item["raw"] as? String)
            let got = SchoolDirectory.parseInfo(Data(raw.utf8))
            guard let expected = item["expected"] as? [String: Any] else {
                if got != nil { mismatches.append("cas \(index) : infos lues au lieu de nil") }
                continue
            }
            guard let got else {
                mismatches.append("cas \(index) : nil")
                continue
            }
            let same = got.name == expected["name"] as? String && got.ent == expected["ent"] as? Bool
                && got.casToken == expected["casToken"] as? String
                && got.student == expected["student"] as? Bool && got.parent == expected["parent"] as? Bool
            if !same { mismatches.append("cas \(index)") }
        }
        report(mismatches, "infoMobileApp.json")
        // Le jeton CAS n'apparaît dans aucune description.
        let info = SchoolDirectory.parseInfo(Data(#"{"CAS":{"actif":true,"jetonCAS":"SYNTHETIQUE0123456789"}}"#.utf8))
        XCTAssertEqual(info?.casToken, "SYNTHETIQUE0123456789")
        XCTAssertFalse(String(describing: info as Any).contains("SYNTHETIQUE"))
        XCTAssertFalse(String(reflecting: info as Any).contains("SYNTHETIQUE"))
    }

    func testAccountsAndRoute() {
        let both = SchoolInstanceInfo(name: nil, ent: nil, casToken: nil, student: true, parent: true)
        XCTAssertEqual(both.accounts, [.student, .parent])
        XCTAssertEqual(SchoolInstanceInfo(name: nil, ent: true, casToken: nil, student: false, parent: true).accounts, [.parent])
        XCTAssertEqual(SchoolSignInRoute.forENT(true), .entFirst)
        XCTAssertEqual(SchoolSignInRoute.forENT(nil), .entFirst, "ENT inconnu : ENT proposé en principal")
        XCTAssertEqual(SchoolSignInRoute.forENT(false), .pronoteOnly)
    }

    func testFilterAndQueryRules() {
        XCTAssertTrue(SchoolDirectory.matches(filter: "lycee alemb", name: "Lycée d'Alembert"))
        XCTAssertTrue(SchoolDirectory.matches(filter: "  ", name: "Collège des Tilleuls"))
        XCTAssertFalse(SchoolDirectory.matches(filter: "college", name: "Lycée d'Alembert"))
        XCTAssertFalse(SchoolDirectory.isCityQueryReady(" R e "))
        XCTAssertTrue(SchoolDirectory.isCityQueryReady("Ren"))
        XCTAssertEqual(SchoolDirectory.webPage(root: "https://abcd1234.index-education.net/pronote", account: .parent),
                       "https://abcd1234.index-education.net/pronote/parent.html")
        XCTAssertEqual(SchoolDirectory.infoURL(root: "https://abcd1234.index-education.net/pronote")?.absoluteString,
                       "https://abcd1234.index-education.net/pronote/infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4")
        XCTAssertNil(SchoolDirectory.infoURL(root: "https://school.example.fr/pronote"), "hôte hors index-education.net")
        XCTAssertNil(SchoolDirectory.infoURL(root: "https://abcd1234.index-education.net/pronote/"), "racine non normalisée")
    }
}

// MARK: - Réseau

/// Réponses HTTP simulées pour `LiveSchoolDirectory` (aucune requête réelle).
final class DirectoryStubProtocol: URLProtocol {
    struct Reply: Sendable {
        var status = 200
        var body = Data()
    }

    // Accès protégé par le verrou ; les tests de cette classe ne tournent pas en parallèle.
    private static let lock = NSLock()
    nonisolated(unsafe) private static var reply = Reply()
    nonisolated(unsafe) private static var captured: [URLRequest] = []

    static func prepare(_ reply: Reply) {
        lock.withLock {
            self.reply = reply
            captured = []
        }
    }

    static var requests: [URLRequest] { lock.withLock { captured } }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var copy = request
        // Le corps d'un POST arrive en flux.
        if copy.httpBody == nil, let stream = copy.httpBodyStream {
            stream.open()
            var data = Data()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                data.append(buffer, count: count)
            }
            stream.close()
            copy.httpBody = data
        }
        let reply = Self.lock.withLock {
            Self.captured.append(copy)
            return Self.reply
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: reply.status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: reply.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class SchoolDirectoryNetworkTests: XCTestCase {
    private let directory = LiveSchoolDirectory(protocolClasses: [DirectoryStubProtocol.self])

    func testCityRequestAndParsing() async throws {
        let vectors = try SharedVectors.object("school-directory-vectors.json")
        let raw = try XCTUnwrap((vectors["cities"] as? [[String: Any]])?.first?["raw"] as? String)
        DirectoryStubProtocol.prepare(.init(body: Data(raw.utf8)))
        let cities = try await directory.cities(matching: " Exempleville ")
        XCTAssertEqual(cities.count, 2)
        let url = try XCTUnwrap(DirectoryStubProtocol.requests.first?.url)
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        XCTAssertEqual(components.host, "data.geopf.fr")
        XCTAssertEqual(components.path, "/geocodage/search")
        XCTAssertEqual(components.queryItems?.map(\.name), ["q", "index", "type", "limit"])
        XCTAssertEqual(components.queryItems?.map { $0.value ?? "" }, ["Exempleville", "address", "municipality", "10"])
    }

    func testDirectoryRequestBodyAndHeaders() async throws {
        DirectoryStubProtocol.prepare(.init(body: Data("[]".utf8)))
        let schools = try await directory.schools(latitude: 48.8566, longitude: 2.3522)
        XCTAssertTrue(schools.isEmpty)
        let request = try XCTUnwrap(DirectoryStubProtocol.requests.first)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.absoluteString, "https://www.index-education.com/swie/geoloc.php")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/x-www-form-urlencoded")
        XCTAssertEqual(request.httpBody.map { String(decoding: $0, as: UTF8.self) },
                       "data=%7B%22nomFonction%22%3A%22geoLoc%22%2C%22lat%22%3A%2248.86%22%2C%22long%22%3A%222.35%22%7D")
    }

    func testInfoRequestHasNoCookieAndReadsUnknownInfo() async throws {
        DirectoryStubProtocol.prepare(.init(body: Data("<html>maintenance</html>".utf8)))
        let info = try await directory.info(root: "https://abcd1234.index-education.net/pronote")
        XCTAssertNil(info, "réponse illisible : infos inconnues")
        let request = try XCTUnwrap(DirectoryStubProtocol.requests.first)
        XCTAssertEqual(request.url?.absoluteString, "https://abcd1234.index-education.net/pronote/infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4")
        XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
    }

    /// Établissement en maintenance (statut non 2xx) ou réponse trop grande : infos inconnues, aucune erreur ;
    /// l'ENT reste proposé et la tentative part sans jeton CAS.
    func testInfoHTTPErrorIsUnknownInfo() async throws {
        var failures: [String] = []
        for status in [404, 503, 302] {
            DirectoryStubProtocol.prepare(.init(status: status, body: Data(#"{"CAS":{"actif":true,"jetonCAS":"X"}}"#.utf8)))
            do {
                if try await directory.info(root: "https://abcd1234.index-education.net/pronote") != nil { failures.append("\(status) : infos lues") }
            } catch {
                failures.append("\(status) : erreur levée")
            }
        }
        DirectoryStubProtocol.prepare(.init(body: Data(repeating: 0x20, count: SchoolDirectory.maximumInfoBytes + 1)))
        do {
            if try await directory.info(root: "https://abcd1234.index-education.net/pronote") != nil { failures.append("trop grande : infos lues") }
        } catch {
            failures.append("trop grande : erreur levée")
        }
        if !failures.isEmpty { XCTFail(failures.joined(separator: " | ")) }
    }

    func testOversizedErrorAndRefusedAddresses() async {
        var failures: [String] = []
        DirectoryStubProtocol.prepare(.init(body: Data(repeating: 0x20, count: SchoolDirectory.maximumCityBytes + 1)))
        if (try? await directory.cities(matching: "Exempleville")) != nil { failures.append("réponse trop grande acceptée") }
        DirectoryStubProtocol.prepare(.init(status: 500, body: Data("[]".utf8)))
        if (try? await directory.schools(latitude: 1, longitude: 1)) != nil { failures.append("statut 500 accepté") }
        DirectoryStubProtocol.prepare(.init(body: Data("{}".utf8)))
        do {
            _ = try await directory.info(root: "https://school.example.fr/pronote")
            failures.append("hôte hors index-education.net accepté")
        } catch {
            if !DirectoryStubProtocol.requests.isEmpty { failures.append("requête envoyée vers un hôte refusé") }
        }
        XCTAssertFalse(LiveSchoolDirectory.isAllowed(URL(string: "http://data.geopf.fr/geocodage/search")!))
        XCTAssertFalse(LiveSchoolDirectory.isAllowed(URL(string: "https://www.index-education.com/swie/autre.php")!))
        XCTAssertTrue(LiveSchoolDirectory.isAllowed(URL(string: "https://abcd1234.index-education.net/pronote/infoMobileApp.json?id=x")!))
        if !failures.isEmpty { XCTFail(failures.joined(separator: " | ")) }
    }
}

// MARK: - Écran « Ton établissement »

/// Annuaire simulé : enregistre les recherches, rend des résultats fixés par le test.
actor FakeDirectory: SchoolDirectoryService {
    private(set) var cityQueries: [String] = []
    private(set) var infoRoots: [String] = []
    private var info: SchoolInstanceInfo?
    private var infoFails = false
    private var schoolsResult: [SchoolListing] = []

    init(info: SchoolInstanceInfo? = nil, infoFails: Bool = false, schools: [SchoolListing] = []) {
        self.info = info
        self.infoFails = infoFails
        self.schoolsResult = schools
    }

    func cities(matching query: String) async throws -> [SchoolCity] {
        cityQueries.append(query)
        return [SchoolCity(name: "Exempleville", postcode: "99001", department: "Département d'Exemple", latitude: 48.85, longitude: 2.35)]
    }

    func schools(latitude: Double, longitude: Double) async throws -> [SchoolListing] { schoolsResult }

    func info(root: String) async throws -> SchoolInstanceInfo? {
        infoRoots.append(root)
        if infoFails { throw SchoolDirectoryError.unavailable }
        return info
    }
}

@MainActor
final class FakeLocator: ApproximateLocating {
    var position: (latitude: Double, longitude: Double)?
    init(_ position: (latitude: Double, longitude: Double)?) { self.position = position }
    func currentPosition() async -> (latitude: Double, longitude: Double)? { position }
}

@MainActor
final class SchoolSearchModelTests: XCTestCase {
    private func until(_ condition: () -> Bool, file: StaticString = #filePath, line: UInt = #line) async {
        for _ in 0..<200 {
            if condition() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTFail("condition non atteinte", file: file, line: line)
    }

    func testTypingDebouncesAndCancelsPreviousSearch() async throws {
        let directory = FakeDirectory()
        let model = SchoolSearchModel(directory: directory, locator: { FakeLocator(nil) })
        model.cityTextChanged("Ex")
        model.cityTextChanged("Exe")
        model.cityTextChanged("Exem")
        await until { !model.cities.isEmpty }
        let queries = await directory.cityQueries
        XCTAssertEqual(queries, ["Exem"], "seule la dernière frappe part, après 350 ms")
        let shown = model.choose(try XCTUnwrap(model.cities.first))
        XCTAssertEqual(shown, "Exempleville")
        XCTAssertEqual(model.area?.title, "Établissements autour de Exempleville")
        model.cityTextChanged(shown)
        try await Task.sleep(for: .milliseconds(450))
        let after = await directory.cityQueries
        XCTAssertEqual(after.count, 1, "le nom posé après le choix ne relance pas de recherche")
    }

    func testAroundMeRefusedAndAllowed() async {
        let refused = SchoolSearchModel(directory: FakeDirectory(), locator: { FakeLocator(nil) })
        refused.locate()
        await until { !refused.locating }
        XCTAssertEqual(refused.locationMessage, "Sans accès à ta position, cherche ta ville.")
        XCTAssertNil(refused.area)

        let listing = SchoolListing(name: "Collège des Tilleuls", postcode: "99001", root: "https://abcd1234.index-education.net/pronote",
                                    distanceMeters: 1200, id: "https://abcd1234.index-education.net/pronote")
        let allowed = SchoolSearchModel(directory: FakeDirectory(schools: [listing]), locator: { FakeLocator((48.8566, 2.3522)) })
        allowed.locate()
        await until { !allowed.schools.isEmpty }
        XCTAssertEqual(allowed.area?.title, "Établissements autour de toi")
        XCTAssertEqual(allowed.schools.first?.detail, "99001 · 1,2 km")
        allowed.filter = "lycee"
        XCTAssertTrue(allowed.filteredSchools.isEmpty)
        allowed.filter = "tilleul"
        XCTAssertEqual(allowed.filteredSchools.count, 1)
    }

    func testEmptyResult() async {
        let model = SchoolSearchModel(directory: FakeDirectory(schools: []), locator: { FakeLocator((1, 1)) })
        model.locate()
        await until { model.area != nil && !model.loadingSchools }
        XCTAssertTrue(model.isEmpty)
    }

    func testChosenSchoolFromCodeAndMemory() throws {
        let code = try ChosenSchool.manual(" ABCD1234 ", account: .student)
        XCTAssertEqual(code.root, "https://abcd1234.index-education.net/pronote")
        XCTAssertEqual(code.address(for: .parent), "https://abcd1234.index-education.net/pronote/parent.html")
        XCTAssertNil(code.account)
        let parent = try ChosenSchool.manual("https://abcd1234.index-education.net/pronote/parent.html?x=1", account: .student)
        XCTAssertEqual(parent.account, .parent, "l'adresse impose son espace")
        XCTAssertThrowsError(try ChosenSchool.manual("https://school.example.fr/pronote/eleve.html", account: .student))
        let remembered = ChosenSchool.remembered(.init(input: "https://abcd1234.index-education.net/pronote/eleve.html", account: .student,
                                                       name: "Collège des Tilleuls", method: .ent, keepSession: true))
        XCTAssertEqual(remembered.root, "https://abcd1234.index-education.net/pronote")
        XCTAssertEqual(remembered.name, "Collège des Tilleuls")
    }
}
