import Foundation

/// Niveau attendu avant une séance (courbe de l’oubli, écart D15) : ce dont l’élève devrait se souvenir
/// sans relire. Il monte avec les J ; c’est le score qui garde le rythme. Vecteurs : `expected-level-vectors.json`.
enum ExpectedLevel {
    /// Score neutre d’origine : J1, rattrapages et séances sans J connu.
    static let neutral = 50
    private static let points: [(day: Int, level: Int)] = [(1, neutral), (3, 70), (7, 80), (15, 85), (30, 90)]

    /// nil à J0 (découverte, aucune note). Interpolation linéaire entre les repères, plafond ensuite.
    static func atDay(_ day: Int) -> Int? {
        guard day > 0 else { return nil }
        for (from, to) in zip(points, points.dropFirst()) where day <= to.day {
            return jsRound(Double(from.level) + Double(day - from.day) * Double(to.level - from.level) / Double(to.day - from.day))
        }
        return points[points.count - 1].level
    }

    /// nil : séance validée sans note.
    static func of(_ revision: Revision) -> Int? {
        guard revision.programmeId != nil, revision.isEmergencySession != true, let day = revision.nominalOffsetDays else { return neutral }
        return atDay(day)
    }

    /// Écart au niveau attendu au-delà duquel un rattrapage est programmé (réglage 30 : 20 points).
    static func catchUpGap(_ threshold: Double) -> Double { Double(neutral) - threshold }

    static func needsCatchUp(score: Int, expected: Int, threshold: Double) -> Bool {
        Double(score) < Double(expected) - catchUpGap(threshold)
    }

    /// Ligne sous la question de l’autoévaluation.
    static func hint(_ revision: Revision, adaptive: Bool) -> String {
        guard let expected = of(revision) else { return "À J0, tu apprends ton cours : il n’y a encore rien à te rappeler. Valide quand tu l’as appris." }
        let level: String
        if revision.isEmergencySession == true {
            level = "Pour ce rattrapage, on attend environ \(expected)/100."
        } else if revision.programmeId != nil, let day = revision.nominalOffsetDays {
            level = "À J\(day), on attend environ \(expected)/100."
        } else {
            level = "On attend environ \(expected)/100."
        }
        return level + " " + (adaptive ? "À ce niveau, on garde ton rythme." : "Mode fixe : ton score ne modifie pas les prochaines dates.")
    }
}

extension Revision {
    /// Terminée sans note parce que J0 n’en demande pas.
    var ungraded: Bool { score == nil && ExpectedLevel.of(self) == nil }
}
