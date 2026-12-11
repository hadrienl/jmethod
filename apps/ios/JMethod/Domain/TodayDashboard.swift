import Foundation

enum TodayDashboard {
    struct Point: Equatable { var day: String; var value: Double }
    /// `grade` : moyenne Pronote (sur 20) des matières Pronote rattachées à `subject`.
    struct Row: Identifiable { var subject: Subject; var average: Int?; var completed: Int; var grade: Double? = nil; var id: String { subject.id } }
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
        let grades = subjectGrades(document.schoolGrades, subjects: document.subjects)
        let rows: [Row] = document.subjects.compactMap { subject in
            let ids = Set(document.courses.filter { $0.subjectId == subject.id }.map(\.id))
            guard !ids.isEmpty else { return nil }
            return Row(subject: subject, average: mean(scored.filter { ids.contains($0.courseId) }), completed: completed.filter { ids.contains($0.courseId) }.count, grade: grades[subject.id])
        }
        let grouped = Dictionary(grouping: scored, by: { $0.completedDate! })
        let points = grouped.keys.sorted().map { day in Point(day: day, value: Double(grouped[day]!.compactMap(\.score).reduce(0, +)) / Double(grouped[day]!.count)) }
        return Summary(average: mean(scored), completed: completed.count, planned: completed.count + pending, points: points, subjects: rows)
    }

    /// Moyenne Pronote sur 20 par matière de l’app. Plusieurs matières Pronote peuvent se rattacher
    /// à la même (Histoire-géographie et EMC, par exemple) : on fait alors la moyenne de leurs moyennes.
    static func subjectGrades(_ grades: SchoolGrades?, subjects: [Subject]) -> [String: Double] {
        guard let grades else { return [:] }
        var matched: [String: [Double]] = [:]
        for row in grades.subjects {
            guard let value = row.value, value.isFinite, (0...20).contains(value),
                  let subject = SubjectMatcher.match(row.subject, subjects: subjects) else { continue }
            matched[subject.id, default: []].append(value)
        }
        return matched.mapValues { $0.reduce(0, +) / Double($0.count) }
    }
}
