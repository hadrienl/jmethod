import Foundation

/// Frise des devoirs : groupes par échéance, dans l’ordre d’affichage (même logique qu’Android).
enum AgendaDueGroup: Int, CaseIterable, Comparable {
    case late, today, tomorrow, later, past

    var title: String {
        switch self {
        case .late: "En retard"
        case .today: "Pour aujourd’hui"
        case .tomorrow: "Pour demain"
        case .later: "Pour plus tard"
        case .past: "Déjà passés"
        }
    }

    static func < (lhs: Self, rhs: Self) -> Bool { lhs.rawValue < rhs.rawValue }
}

enum AgendaTimeline {
    /// Un devoir passé reste « en retard » tant qu’il n’est pas fait ; fait, il rejoint les devoirs passés.
    /// Dates au format `yyyy-MM-dd`, comparables comme chaînes.
    static func group(due: String, done: Bool, today: String) -> AgendaDueGroup {
        if due < today { return done ? .past : .late }
        if due == today { return .today }
        if due == SchoolDay.adding(1, to: today) { return .tomorrow }
        return .later
    }

    /// Ligne sous le titre du groupe : la date pour aujourd’hui et demain, une borne pour les autres.
    static func subtitle(_ group: AgendaDueGroup, dues: [String], today: String) -> String {
        switch group {
        case .late: dues.min().map { "depuis le " + FrenchDate.format($0, "EEEE d MMMM") } ?? ""
        case .today: FrenchDate.format(today, "EEEE d MMMM yyyy")
        case .tomorrow: SchoolDay.adding(1, to: today).map { FrenchDate.format($0, "EEEE d MMMM yyyy") } ?? ""
        case .later: SchoolDay.adding(2, to: today).map { "à partir du " + FrenchDate.format($0, "EEEE d MMMM") } ?? ""
        case .past: "avant aujourd’hui"
        }
    }
}
