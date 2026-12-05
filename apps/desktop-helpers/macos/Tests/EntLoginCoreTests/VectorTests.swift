import Foundation
import XCTest
@testable import EntLoginCore

/// Vecteurs communs avec l'auxiliaire Windows (`../vectors.json`).
final class VectorTests: XCTestCase {
    nonisolated(unsafe) private static let vectors: [String: Any] = {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().appendingPathComponent("vectors.json")
        let data = try! Data(contentsOf: url)
        return try! JSONSerialization.jsonObject(with: data) as! [String: Any]
    }()

    func testConfigs() throws {
        let cases = try XCTUnwrap(Self.vectors["configs"] as? [[String: Any]])
        XCTAssertGreaterThan(cases.count, 40)
        for item in cases {
            let name = item["name"] as! String
            let expected: Bool
            if let flags = item["valid"] as? [String: Bool] { expected = flags["macos"]! } else { expected = item["valid"] as! Bool }
            let line: Data
            if let raw = item["line"] as? String {
                line = Data(raw.utf8)
            } else {
                line = try JSONSerialization.data(withJSONObject: item["config"]!)
            }
            XCTAssertEqual(parseConfig(line) != nil, expected, name)
        }
    }

    func testModes() throws {
        let cases = try XCTUnwrap(Self.vectors["modes"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for item in cases {
            let name = item["name"] as! String
            let result = parseRequest(Data((item["line"] as! String).utf8))
            switch item["expect"] as! String {
            case "clear": XCTAssertEqual(result, .clear, name)
            case "attempt":
                guard case .attempt = result else { XCTFail(name); continue }
            default: XCTAssertNil(result, name)
            }
        }
        XCTAssertEqual(OutputLine.cleared.json, #"{"type":"cleared"}"#)
        XCTAssertTrue(OutputLine.cleared.isTerminal)
    }

    func testMessages() throws {
        let context = try XCTUnwrap(Self.vectors["context"] as? [String: Any])
        let cases = try XCTUnwrap(Self.vectors["messages"] as? [[String: Any]])
        XCTAssertGreaterThan(cases.count, 30)
        for item in cases {
            let name = item["name"] as! String
            let ctx = MessageContext(
                nonce: context["nonce"] as! String,
                allowedOrigin: context["allowedOrigin"] as! String,
                pageURL: (item["pageURL"] ?? context["pageURL"]) as? String,
                frameURL: (item["frameURL"] ?? context["frameURL"]) as? String,
                mainFrame: (item["mainFrame"] ?? context["mainFrame"]) as! Bool)
            let result = checkMessage(item["message"]!, context: ctx)
            if item["expect"] is NSNull {
                XCTAssertNil(result, name)
            } else {
                let line = try XCTUnwrap(result, name).json
                let parsed = try JSONSerialization.jsonObject(with: Data(line.utf8)) as! NSDictionary
                XCTAssertEqual(parsed, item["expect"] as! NSDictionary, name)
            }
        }
    }

    func testFullConfigIsKept() throws {
        let line = #"{"version":1,"nonce":"Q2xhdWRlLWVudC1ub25jZS0wMQ","url":"https://demo.index-education.net/pronote/mobile.eleve.html?fd=1","allowedOrigin":"https://demo.index-education.net","uuid":"3f2a6c1e-8b4d-4e2f-9a7b-1c2d3e4f5a6b","casToken":null,"dataDirectory":"/tmp/ent","visible":false,"title":"Connexion à l'ENT","script":"x();","timeoutSeconds":600}"#
        let config = try XCTUnwrap(parseConfig(Data(line.utf8)))
        XCTAssertEqual(config.host, "demo.index-education.net")
        XCTAssertNil(config.casToken)
        XCTAssertEqual(config.dataDirectory, "/tmp/ent")
        XCTAssertFalse(config.visible)
        XCTAssertEqual(config.timeoutSeconds, 600)
        let script = injectedScript(config)
        XCTAssertTrue(script.hasPrefix(#"if (location.origin === "https://demo.index-education.net" && window.top === window) { window.__JM_ENT = {"version":1,"nonce":"Q2xhdWRlLWVudC1ub25jZS0wMQ","uuid":"3f2a6c1e-8b4d-4e2f-9a7b-1c2d3e4f5a6b","allowedOrigin":"https://demo.index-education.net"}; }"#))
        XCTAssertTrue(script.hasSuffix("\nx();"))
    }

    func testOutputLines() {
        XCTAssertEqual(OutputLine.progress("hooked").json, #"{"type":"progress","stage":"hooked"}"#)
        XCTAssertEqual(OutputLine.token(login: "élève\"x", token: "a\\b").json, #"{"type":"token","login":"élève\"x","token":"a\\b"}"#)
        XCTAssertEqual(OutputLine.error("BAD_CONFIG").json, #"{"type":"error","code":"BAD_CONFIG"}"#)
        XCTAssertEqual(OutputLine.cancelled.json, #"{"type":"cancelled"}"#)
        XCTAssertFalse(OutputLine.error(ErrorCode.entLoginFailed).isTerminal)
        XCTAssertFalse(OutputLine.progress("visible").isTerminal)
        XCTAssertTrue(OutputLine.error(ErrorCode.loginTimeout).isTerminal)
        XCTAssertTrue(OutputLine.cancelled.isTerminal)
    }

    func testPageURL() {
        XCTAssertEqual(PageURL("https://DEMO.index-education.net/pronote/mobile.eleve.html?fd=1#x")?.key,
                       "https://demo.index-education.net/pronote/mobile.eleve.html")
        XCTAssertNil(PageURL("https://a@demo.index-education.net/"))
        XCTAssertNil(PageURL("https://demo.index-education.net:443/"))
        XCTAssertNil(PageURL("http://demo.index-education.net/"))
        XCTAssertEqual(PageURL("https://demo.index-education.net")?.path, "/")
    }

    /// #36 : le User-Agent doit porter le jeton Safari que le serveur Pronote exige.
    func testSafariApplicationName() {
        XCTAssertEqual(safariApplicationName(systemMajorVersion: 27), "Version/27.0 Safari/605.1.15")
        XCTAssertEqual(safariApplicationName(systemMajorVersion: 10), "Version/11.0 Safari/605.1.15")
    }
}
