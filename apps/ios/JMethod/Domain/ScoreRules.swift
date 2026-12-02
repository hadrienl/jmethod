import Foundation

/// Aperçu de l'autoévaluation, porté de `ScoreModal.tsx`.
struct ScorePreview: Equatable, Sendable {
    enum Tone: String, Sendable { case emergency, shortened, exact, expanded }
    enum Band: String, Sendable { case rose, amber, sky, emerald, indigo }

    var tone: Tone
    var title: String
    var description: String
    var band: Band
    var confettiOnSubmit: Bool

    /// Couleurs et effets selon l’écart au niveau attendu ; à 50, seuils d’origine du web (30, 50, 75, 85).
    init(score: Int, sensitivity: Double, emergencyThreshold: Double, expected: Int = ExpectedLevel.neutral) {
        let factor = 1 + (Double(score) - Double(expected)) / 50 * sensitivity
        let smallChange = jsRound(abs(factor - 1) * 100) == 0
        if ExpectedLevel.needsCatchUp(score: score, expected: expected, threshold: emergencyThreshold) {
            tone = .emergency
            title = "Rattrapage nécessaire"
            description = "Oubli important : une session de rattrapage immédiate sera programmée pour demain (J+1)."
        } else if score < expected {
            tone = .shortened
            title = "Révision rapprochée"
            description = smallChange ? "Un peu sous le niveau attendu : les prochaines révisions pourront être légèrement rapprochées selon l’arrondi en jours."
                : "Difficultés constatées : les prochaines révisions seront rapprochées de -\(jsRound((1 - factor) * 100))%."
        } else if score > expected {
            tone = .expanded
            title = "Révision espacée"
            description = smallChange ? "Un peu au-dessus du niveau attendu : les prochaines révisions pourront être légèrement espacées selon l’arrondi en jours."
                : "Très bonne maîtrise : les prochaines révisions seront espacées de +\(jsRound((factor - 1) * 100))%."
        } else {
            tone = .exact
            title = "On garde le même rythme"
            description = "Tu retrouves les idées principales. Ta prochaine séance garde le même espacement."
        }
        band = score < expected - 20 ? .rose : score < expected ? .amber : score == expected ? .sky
            : 10 * score < 3 * expected + 700 ? .emerald : .indigo
        confettiOnSubmit = 2 * score >= expected + 100
    }
}

/// Validation d'une séance (`App.handleScoreSubmit`) : replanification depuis le jour préparé,
/// nouvel ordre global (autres cours puis ce cours trié par étape), feu d'artifice et message.
enum ScoreSubmission {
    struct Toast: Equatable, Sendable {
        enum Kind: String, Sendable { case success, warning }
        var title: String
        var message: String
        var kind: Kind
    }

    struct Outcome: Equatable, Sendable {
        var today: String
        var preparationDate: String?
        var ignored: Bool
        var revisions: [Revision]
        var celebrate: Bool
        var toast: Toast?
        var explanation: AdaptiveAlgorithm.Explanation?
    }

    static func submit(revisions: [Revision], courses: [Course], settings: AppSettings, revisionId: String, score: Int?, now: Date, programmes: [RevisionProgramme] = []) throws -> Outcome {
        let today = SchoolDay.today(now: now)
        guard let target = revisions.first(where: { $0.id == revisionId }), target.status != .completed else {
            return Outcome(today: today, preparationDate: nil, ignored: true, revisions: revisions, celebrate: false, toast: nil, explanation: nil)
        }
        // J0 se valide sans note ; les autres séances en exigent une.
        let graded = ExpectedLevel.of(target) != nil
        guard !graded || score != nil else { throw RevisionProgrammes.Failure(message: "Choisis une note pour valider cette séance.") }
        let grade = graded ? score : nil
        guard grade.map({ (0...100).contains($0) }) ?? true else { throw RevisionProgrammes.Failure(message: "Le score doit être compris entre 0 et 100.") }
        let before = EveningProgramme(revisions: revisions, courses: courses, today: today)
        func sameProgramme(_ revision: Revision) -> Bool {
            if let id = target.programmeId { return revision.programmeId == id }
            return revision.courseId == target.courseId && revision.programmeId == nil
        }
        let currentProgramme = programmes.first { $0.id == target.programmeId }
        guard target.programmeId == nil || currentProgramme != nil else { throw RevisionProgrammes.Failure(message: "Le programme de cette séance n’existe plus.") }
        var programmeSettings = settings
        if let currentProgramme { programmeSettings.intervals = currentProgramme.rhythmSnapshot.steps.map(\.offsetDays) }
        let result: AdaptiveAlgorithm.Result
        if let currentProgramme, !currentProgramme.adaptiveEnabled || currentProgramme.needsReview {
            let changed = revisions.filter(sameProgramme).map { revision -> Revision in
                guard revision.id == revisionId else { return revision }
                var value = revision; value.status = .completed; value.completedDate = today; value.score = grade
                return value
            }
            result = AdaptiveAlgorithm.Result(updatedRevisions: changed, explanation: .init(score: grade, factor: 1,
                message: "Séance validée. Les dates des prochaines séances sont conservées.", actionType: .exact,
                nextDate: changed.first { $0.status != .completed }?.scheduledDate))
        } else {
            result = try AdaptiveAlgorithm.applyReview(
                courseRevisions: revisions.filter(sameProgramme), revisionId: revisionId, score: grade,
                settings: programmeSettings, actualCompletionDate: today, schedulingReferenceDate: before.preparationDate, now: now)
        }
        let updated = revisions.filter { !sameProgramme($0) } + result.updatedRevisions
        let after = EveningProgramme(revisions: updated, courses: courses, today: today)
        let emergency = result.explanation.actionType == .emergency
        return Outcome(
            today: today,
            preparationDate: before.preparationDate,
            ignored: false,
            revisions: updated,
            celebrate: !before.due.isEmpty && after.due.isEmpty,
            toast: Toast(title: emergency ? "Rattrapage programmé" : grade.map { "Révision validée (\($0)/100)" } ?? "Séance J0 validée", message: result.explanation.message, kind: emergency ? .warning : .success),
            explanation: result.explanation
        )
    }
}
