import EntLoginCore
import Foundation

/// Lignes de stdout, écrites aussitôt (sans tampon). Après une ligne terminale, plus rien n'est écrit :
/// le premier `token`, une annulation ou une erreur terminale l'emporte sur tout message arrivé ensuite.
@MainActor
final class Output {
    static let shared = Output()

    private(set) var finished = false

    /// Écrit la ligne ; renvoie `false` si une ligne terminale est déjà partie.
    @discardableResult
    func send(_ line: OutputLine) -> Bool {
        guard !finished else { return false }
        if line.isTerminal { finished = true }
        let bytes = Array((line.json + "\n").utf8)
        var offset = 0
        while offset < bytes.count {
            let written = bytes[offset...].withUnsafeBytes { write(STDOUT_FILENO, $0.baseAddress, $0.count) }
            if written < 0, errno == EINTR { continue }
            // Parent disparu : personne ne lira la suite.
            if written <= 0 { exit(0) }
            offset += written
        }
        return true
    }
}
