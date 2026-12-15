// jmethod-ent-login : fenêtre de connexion ENT de l'app ordinateur (macOS).
// Lit une ligne de configuration sur stdin, ouvre la page mobile de Pronote dans un WKWebView, écrit
// des lignes JSON sur stdout (native/shared/ent-login.md, « Ordinateur : auxiliaire de connexion »).
import AppKit
import EntLoginCore
import Foundation
import Vision

let arguments = CommandLine.arguments
if arguments.count >= 2 && arguments[1] == "--assessment-ocr" {
    guard arguments.count == 4 else { exit(1) }
    if let tesseract = ["/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract"]
        .first(where: FileManager.default.isExecutableFile(atPath:)) {
        // Secours local sur les machines où Vision ne peut pas charger son modèle.
        // On le lance en cas d’échec ou d’expiration de Vision, depuis l’app.
        if ProcessInfo.processInfo.environment["JMETHOD_OCR_FALLBACK"] == "1" {
            let process = Process()
            process.executableURL = URL(fileURLWithPath: tesseract)
            let prefix = URL(fileURLWithPath: tesseract).deletingLastPathComponent().deletingLastPathComponent()
            let french = prefix.appendingPathComponent("share/tessdata/fra.traineddata").path
            process.arguments = [arguments[2], "stdout", "-l", FileManager.default.fileExists(atPath: french) ? "fra" : "eng"]
            guard let output = FileHandle(forWritingAtPath: arguments[3]) else { exit(2) }
            process.standardOutput = output
            process.standardError = FileHandle.nullDevice
            do {
                try output.truncate(atOffset: 0)
                try process.run()
                process.waitUntilExit()
                try output.close()
                exit(process.terminationStatus)
            } catch { exit(2) }
        }
    }
    do {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.recognitionLanguages = ["fr-FR", "en-US"]
        let handler = VNImageRequestHandler(url: URL(fileURLWithPath: arguments[2]))
        try handler.perform([request])
        let lines = request.results?.compactMap { $0.topCandidates(1).first?.string } ?? []
        try lines.joined(separator: "\n").write(toFile: arguments[3], atomically: true, encoding: .utf8)
        exit(0)
    } catch { exit(2) }
}


// Rien sur la sortie d'erreur, même pas les journaux de WebKit ou d'AppKit.
if let null = fopen("/dev/null", "w") { dup2(fileno(null), STDERR_FILENO) }
// Un parent disparu ferme le tube : l'écriture échoue et l'auxiliaire sort, sans signal.
signal(SIGPIPE, SIG_IGN)

let app = NSApplication.shared
app.setActivationPolicy(.accessory)
switch parseRequest(readConfigLine()) {
case nil:
    Output.shared.send(.error(ErrorCode.badConfig))
    exit(0)
case .clear:
    // Déconnexion : magasin conservé vidé, sans fenêtre.
    Task { @MainActor in
        await WebSession.clearPersistentStore()
        Output.shared.send(.cleared)
        exit(0)
    }
    app.run()
case .attempt(let config):
    let controller = LoginController(config: config)
    app.delegate = controller
    app.run()
}

/// Première ligne de stdin (jusqu'au saut de ligne ou à la fin), au plus `Limits.configBytes` octets.
func readConfigLine() -> Data {
    var line = Data()
    var buffer = [UInt8](repeating: 0, count: 64 * 1024)
    while line.count <= Limits.configBytes {
        let count = read(STDIN_FILENO, &buffer, buffer.count)
        if count < 0, errno == EINTR { continue }
        if count <= 0 { break }
        let chunk = buffer[0..<count]
        if let newline = chunk.firstIndex(of: UInt8(ascii: "\n")) {
            line.append(contentsOf: chunk[..<newline])
            return line
        }
        line.append(contentsOf: chunk)
    }
    return line.count <= Limits.configBytes ? line : Data()
}
