import Foundation

enum TodayDashboard {
    struct Point: Equatable { var day: String; var value: Double }
    struct Row: Identifiable { var subject: Subject; var average: Int?; var completed: Int; var id: String { subject.id } }
    struct Summary { var average: Int?; var completed: Int; var planned: Int; var points: [Point]; var subjects: [Row] }
    static func recordUsage(_ days: [String], today: String) -> [String] { Array(Set((days + [today]).filter(SchoolDay.isValid))).sorted() }
    static func usageCount(_ days: [String]) -> Int { Set(days.filter(SchoolDay.isValid)).count }
    static func build(_ document: AppDocument, today: String, days: Int) -> Summary {
        let first = SchoolDay.adding(-(max(1, days) - 1), to: today) ?? today
        func within(_ day: String?) -> Bool { guard let day else { return false }; return SchoolDay.isValid(day) && day >= first && day <= today }
        let ids = Set(document.courses.map(\.id))
        let valid = document.revisions.filter { ids.contains($0.courseId) }
        let completed = valid.filter { $0.status == .completed && within($0.completedDate) }
        let scored = completed.filter { ($0.score.map { (0...100).contains($0) } ?? false) && $0.nominalOffsetDays != 0 && $0.stepLabel.uppercased() != "J0" && ExpectedLevel.of($0) != nil }
        func mean(_ revisions: [Revision]) -> Int? { revisions.isEmpty ? nil : jsRound(Double(revisions.compactMap(\.score).reduce(0, +)) / Double(revisions.count)) }
        let pending = valid.filter { $0.status != .completed && within($0.scheduledDate) }.count
        let rows: [Row] = document.subjects.compactMap { subject in
            let ids = Set(document.courses.filter { $0.subjectId == subject.id }.map(\.id))
            guard !ids.isEmpty else { return nil }
            return Row(subject: subject, average: mean(scored.filter { ids.contains($0.courseId) }), completed: completed.filter { ids.contains($0.courseId) }.count)
        }
        let grouped = Dictionary(grouping: scored, by: { $0.completedDate! })
        let points = grouped.keys.sorted().map { day in Point(day: day, value: Double(grouped[day]!.compactMap(\.score).reduce(0, +)) / Double(grouped[day]!.count)) }
        return Summary(average: mean(scored), completed: completed.count, planned: completed.count + pending, points: points, subjects: rows)
    }
}
