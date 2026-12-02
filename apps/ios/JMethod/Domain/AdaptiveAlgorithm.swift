import Foundation

/// Portage à l'identique de `src/lib/adaptiveAlgorithm.ts`.
enum AdaptiveAlgorithm {
    enum Failure: Error, Equatable, LocalizedError {
        case revisionNotFound(String)
        case invalidDate(String)
        case missingScore

        /// Même texte que l'exception du web.
        var errorDescription: String? {
            switch self {
            case .revisionNotFound(let id): "Revision \(id) non trouvée"
            case .missingScore: "Choisis une note pour valider cette séance."
            case .invalidDate(let value): "Date invalide : \(value)"
            }
        }
    }

    enum ActionType: String, Codable, Sendable {
        case emergency, shortened, exact, expanded
    }

    struct Explanation: Equatable, Sendable {
        /// nil : séance sans note (J0).
        var score: Int?
        var factor: Double
        var message: String
        var actionType: ActionType
        var nextDate: String?
    }

    struct Result: Equatable, Sendable {
        var updatedRevisions: [Revision]
        var explanation: Explanation
    }

    static func phase(forStep stepIndex: Int) -> Phase {
        if stepIndex == 0 { return .encodage }
        if stepIndex <= 3 { return .consolidation }
        return .recuperation
    }

    static func initialRevisions(for course: Course, intervals: [Int]) throws -> [Revision] {
        try intervals.enumerated().map { index, interval in
            guard let scheduled = SchoolDay.adding(interval, to: course.date) else { throw Failure.invalidDate(course.date) }
            return Revision(
                id: "\(course.id)-rev-\(index)",
                courseId: course.id,
                stepIndex: index,
                stepLabel: "J\(interval)",
                scheduledDate: scheduled,
                status: .pending,
                phase: phase(forStep: index),
                adjustedIntervalDays: index == 0 ? 0 : interval - intervals[index - 1]
            )
        }
    }

    /// - Parameters:
    ///   - actualCompletionDate: date réelle de la séance, conservée dans l'historique (par défaut : jour de `now` à Paris).
    ///   - schedulingReferenceDate: jour préparé (le lendemain le soir) qui sert d'ancre aux dates suivantes (par défaut : `actualCompletionDate`).
    ///   - now: horloge injectée ; ses millisecondes forment l'identifiant d'un rattrapage, comme `Date.now()`.
    static func applyReview(
        courseRevisions: [Revision],
        revisionId: String,
        score: Int?,
        settings: AppSettings,
        actualCompletionDate: String? = nil,
        schedulingReferenceDate: String? = nil,
        now: Date = Date()
    ) throws -> Result {
        let completionDate = actualCompletionDate ?? SchoolDay.today(now: now)
        let emergencyTimestamp = epochMilliseconds(now)
        // Tri stable par étape, comme Array.prototype.sort.
        var revisions = courseRevisions.enumerated()
            .sorted { lhs, rhs in
                if lhs.element.programmeId != nil {
                    let a = lhs.element.nominalOffsetDays ?? 0, b = rhs.element.nominalOffsetDays ?? 0
                    if a != b { return a < b }
                    let emergencyA = lhs.element.isEmergencySession == true, emergencyB = rhs.element.isEmergencySession == true
                    if emergencyA != emergencyB { return !emergencyA }
                    return lhs.offset < rhs.offset
                }
                return lhs.element.stepIndex != rhs.element.stepIndex ? lhs.element.stepIndex < rhs.element.stepIndex : lhs.offset < rhs.offset
            }
            .map(\.element)
        guard let targetIndex = revisions.firstIndex(where: { $0.id == revisionId }) else { throw Failure.revisionNotFound(revisionId) }

        var current = revisions[targetIndex]
        let expected = ExpectedLevel.of(current)
        guard expected == nil || score != nil else { throw Failure.missingScore }
        let grade = expected == nil ? nil : score
        current.completedDate = completionDate
        current.score = grade
        current.status = .completed
        revisions[targetIndex] = current

        let reference = schedulingReferenceDate ?? completionDate
        // J0 : aucune note, aucune date déplacée, même validé en retard.
        guard let grade, let expected else {
            let next = revisions[(targetIndex + 1)...].first { $0.status != .completed }?.scheduledDate
            let message = switch next {
            case nil: "Bravo ! Tu as validé le cycle complet de révisions de ce cours !"
            case let date? where date <= reference: "Séance J0 validée. La prochaine révision est déjà au programme."
            case let date?: "Séance J0 validée. Prochaine révision \(nextReviewPhrase(date, today: completionDate))."
            }
            return Result(updatedRevisions: revisions, explanation: .init(score: nil, factor: 1, message: message, actionType: .exact, nextDate: next))
        }

        let factor = 1 + (Double(grade) - Double(expected)) / 50 * settings.sensitivity
        let nextPendingIndex = revisions.indices.first { index in
            index > targetIndex && revisions[index].status == .pending && revisions[index].isEmergencySession != true
        }
        let interval: (Int) -> Int? = { settings.intervals.indices.contains($0) ? settings.intervals[$0] : nil }

        var actionType = ActionType.exact
        var message = ""
        var nextDate: String?

        if ExpectedLevel.needsCatchUp(score: grade, expected: expected, threshold: settings.emergencyThreshold) {
            actionType = .emergency
            guard let emergencyDate = SchoolDay.adding(1, to: reference) else { throw Failure.invalidDate(reference) }
            nextDate = emergencyDate
            let emergency = Revision(
                id: current.programmeId == nil ? "\(current.courseId)-emerg-\(emergencyTimestamp)" : "\(current.id)-emerg-\(emergencyTimestamp)",
                courseId: current.courseId,
                stepIndex: current.stepIndex,
                stepLabel: "\(current.stepLabel)* (Rattrapage)",
                scheduledDate: emergencyDate,
                status: .pending,
                phase: current.programmeId == nil ? .consolidation : current.phase,
                adjustedIntervalDays: 1,
                isEmergencySession: true, programmeId: current.programmeId, courseIds: current.courseIds,
                rhythmStepId: current.rhythmStepId, nominalOffsetDays: current.nominalOffsetDays, originRevisionId: current.programmeId == nil ? nil : current.id
            )
            revisions.insert(emergency, at: targetIndex + 1)
            message = "Score difficile (\(grade)/100) : Une session de rattrapage immédiate est programmée pour demain afin de consolider l'ancrage."
        } else if let nextPendingIndex {
            var next = revisions[nextPendingIndex]
            let currentInterval = current.nominalOffsetDays ?? interval(current.stepIndex) ?? 0
            let nextInterval = next.nominalOffsetDays ?? interval(next.stepIndex) ?? currentInterval + 1
            let defaultStepGap = max(1, nextInterval - currentInterval)
            let adaptedGap = max(1, jsRound(Double(defaultStepGap) * factor))
            guard let scheduled = SchoolDay.adding(adaptedGap, to: reference) else { throw Failure.invalidDate(reference) }
            nextDate = scheduled
            next.scheduledDate = scheduled
            next.adjustedIntervalDays = adaptedGap
            revisions[nextPendingIndex] = next

            var lastDate = scheduled
            var previousNominal = nextInterval
            var index = nextPendingIndex + 1
            while index < revisions.count {
                if current.programmeId != nil && (revisions[index].status == .completed || revisions[index].isEmergencySession == true) { index += 1; continue }
                let nominal = revisions[index].nominalOffsetDays ?? interval(revisions[index].stepIndex) ?? 0
                let preceding = current.programmeId == nil ? (interval(revisions[index - 1].stepIndex) ?? 0) : previousNominal
                let stepGap = max(1, nominal - preceding)
                previousNominal = nominal
                let scaled = max(1, jsRound(Double(stepGap) * factor))
                guard let date = SchoolDay.adding(scaled, to: lastDate) else { throw Failure.invalidDate(lastDate) }
                lastDate = date
                revisions[index].scheduledDate = date
                revisions[index].adjustedIntervalDays = scaled
                index += 1
            }

            if grade == expected {
                actionType = .exact
                message = "Niveau idéal (\(grade)/100) : Intervalle d'origine parfaitement conservé (\(dayCount(adaptedGap))). Prochaine révision \(nextReviewPhrase(scheduled, today: completionDate))."
            } else if current.programmeId != nil, adaptedGap == defaultStepGap {
                // L’arrondi ne change pas l’intervalle : inutile d’annoncer « 4 jours au lieu de 4j ».
                actionType = grade > expected ? .expanded : .shortened
                message = "\(grade > expected ? "Au-dessus" : "Au-dessous") du niveau attendu (\(grade)/100) : intervalle conservé (\(dayCount(adaptedGap))). Prochaine révision \(nextReviewPhrase(scheduled, today: completionDate))."
            } else if grade > expected {
                actionType = .expanded
                let percent = jsRound((factor - 1) * 100)
                message = "Excellente maîtrise (\(grade)/100) : Intervalle espacé de +\(percent)% (\(dayCount(adaptedGap)) au lieu de \(defaultStepGap)j). Prochaine révision \(nextReviewPhrase(scheduled, today: completionDate))."
            } else {
                actionType = .shortened
                let percent = jsRound((1 - factor) * 100)
                message = "Difficultés constatées (\(grade)/100) : Intervalle rapproché de -\(percent)% (\(dayCount(adaptedGap)) au lieu de \(defaultStepGap)j). Prochaine révision \(nextReviewPhrase(scheduled, today: completionDate))."
            }
        } else {
            message = "Bravo ! Tu as validé le cycle complet de révisions de ce cours avec la note de \(grade)/100 !"
        }

        return Result(
            updatedRevisions: revisions,
            explanation: .init(score: grade, factor: factor, message: message, actionType: actionType, nextDate: nextDate)
        )
    }

    /// Écart D14 (`DEVIATIONS.md`) : date de la prochaine révision en français, par rapport au jour réel de la validation.
    /// « demain », « après-demain », sinon « le vendredi 27 novembre » (année ajoutée si elle diffère), au lieu de la date ISO du web.
    static func nextReviewPhrase(_ day: String, today: String) -> String {
        switch SchoolDay.daysBetween(today, day) {
        case 1: return "demain"
        case 2: return "après-demain"
        default:
            let sameYear = SchoolDay.components(day)?.year == SchoolDay.components(today)?.year
            return "le \(FrenchDate.format(day, sameYear ? "EEEE d MMMM" : "EEEE d MMMM yyyy"))"
        }
    }

    /// Écart D7 (`DEVIATIONS.md`) : accord du pluriel, « 1 jour » au lieu de « 1 jours » du web.
    static func dayCount(_ days: Int) -> String { "\(days) jour\(abs(days) > 1 ? "s" : "")" }

    static func epochMilliseconds(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded())
    }
}
