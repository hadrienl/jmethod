import SwiftUI

struct SubjectArtwork: View {
    let subject: Subject?
    private var name: String {
        let key = subject.flatMap { SubjectMatcher.match($0.name, subjects: Constants.defaultSubjects)?.id ?? $0.id } ?? "generic"
        let known = ["maths", "francais", "physique-chimie", "histoire-geo", "espagnol", "anglais", "svt", "musique", "techno", "arts-plastiques"]
        return "subject_" + (known.contains(key) ? key : "generic").replacingOccurrences(of: "-", with: "_")
    }
    var body: some View { Image(name).resizable().scaledToFit().accessibilityHidden(true) }
}
