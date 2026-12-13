import Foundation

struct SchoolMark: Codable, Equatable, Sendable {
    var id: String; var subject: String; var date: String; var value: Double?; var outOf: Double?; var coefficient: Double?; var description: String; var bonus: Bool; var optional: Bool
}
struct SchoolSubjectAverage: Codable, Equatable, Sendable { var id: String; var subject: String; var value: Double? }
struct SchoolAveragePoint: Codable, Equatable, Sendable { var day: String; var value: Double }
struct SchoolGrades: Codable, Equatable, Sendable {
    var scope: String = ""; var periodId: String; var period: String; var readAt: String; var average: Double?; var marks: [SchoolMark]; var subjects: [SchoolSubjectAverage]; var history: [SchoolAveragePoint] = []
    /// Jour de lecture au fuseau de l’école (Europe/Paris), et non la date UTC de l’horodatage.
    var readDay: String {
        let formatter = ISO8601DateFormatter(); formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.date(from: readAt).map { SchoolDay.today(now: $0) } ?? String(readAt.prefix(10))
    }
    func retainingHistory(_ previous: SchoolGrades?) -> SchoolGrades {
        var result = self
        var points = previous.flatMap { $0.scope == scope && $0.periodId == periodId ? $0.history : nil } ?? []
        if let average { let day = readDay; points.removeAll { $0.day == day }; points.append(.init(day: day, value: average)) }
        result.history = Array(points.sorted { $0.day < $1.day }.suffix(60)); return result
    }
}
