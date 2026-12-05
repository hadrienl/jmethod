import SwiftUI

struct TodayDashboardCards: View {
    let document: AppDocument
    let today: String
    @State private var days = 7
    @State private var notes = false
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var typeSize
    private var summary: TodayDashboard.Summary { TodayDashboard.build(document, today: today, days: days) }
    var body: some View {
        let stats = summary
        VStack(alignment: .leading, spacing: Spacing.m) {
            Text("Ton tableau de bord").font(.title2.bold()).foregroundStyle(Theme.text).accessibilityAddTraits(.isHeader)
            Picker("Période des révisions", selection: $days) {
                Text("7 derniers jours").tag(7)
                Text("30 derniers jours").tag(30)
            }.pickerStyle(.segmented)
            if sizeClass == .regular && !typeSize.isAccessibilitySize {
                HStack(alignment: .top, spacing: Spacing.m) { academic.frame(maxWidth: .infinity); MemoryAverage(stats: stats).frame(maxWidth: .infinity) }
            } else { academic; MemoryAverage(stats: stats) }
            VStack(alignment: .leading, spacing: Spacing.m) {
                Text("Ton programme").font(.headline)
                Text("\(stats.completed) / \(stats.planned) séances").font(.title.bold())
                Text(stats.planned == 0 ? "Aucune séance sur cette période." : "Séances terminées ou encore prévues sur les \(days) derniers jours.")
                    .font(.subheadline).foregroundStyle(Theme.textSecondary)
                ProgressView(value: Double(stats.completed), total: Double(max(1, stats.planned))).tint(Theme.violet)
            }.frame(maxWidth: .infinity, alignment: .leading).surface()
            if !stats.subjects.isEmpty {
                VStack(alignment: .leading, spacing: Spacing.m) {
                    Text("Un regard par matière").font(.headline)
                    Text("Rappel moyen de tes bilans sur cette période").font(.footnote).foregroundStyle(Theme.textSecondary)
                    ForEach(stats.subjects) { row in
                        HStack(spacing: Spacing.m) {
                            SubjectArtwork(subject: row.subject).frame(width: 44, height: 50)
                            VStack(alignment: .leading, spacing: Spacing.xs) {
                                Text(row.subject.name).font(.subheadline.weight(.semibold))
                                Text("\(row.completed) séance\(row.completed > 1 ? "s" : "") terminée\(row.completed > 1 ? "s" : "")").font(.footnote).foregroundStyle(Theme.textSecondary)
                                ProgressView(value: Double(row.average ?? 0), total: 100).tint(Color(hex: row.subject.color))
                            }
                            Spacer(minLength: 0)
                            Text(row.average.map { "\($0) %" } ?? "—").font(.headline)
                        }
                    }
                }.surface()
            }
        }
        .sheet(isPresented: $notes) { SchoolNotesSheet(grades: document.schoolGrades) }
    }
    private var academic: some View {
        let grades = document.schoolGrades
        let points = grades?.history.map { TodayDashboard.Point(day: $0.day, value: $0.value) } ?? []
        return VStack(alignment: .leading, spacing: Spacing.m) {
            Text("Moyenne générale").font(.headline)
            Text(grades?.average.map { Self.decimal($0) + " /20" } ?? "— /20").font(.largeTitle.bold()).foregroundStyle(Theme.violet)
            Text(grades.map { "Pronote · \($0.period)" } ?? "Notes non disponibles").font(.subheadline).foregroundStyle(Theme.textSecondary)
            if !points.isEmpty { DashboardChart(points: points, maximum: 20).frame(height: 78) }
            Text(grades == nil ? "Connecte Pronote puis actualise pour récupérer tes notes." : grades?.average == nil ? "Pronote ne publie pas de moyenne générale pour cette période." : points.count < 2 ? "La courbe se construira au fil des synchronisations." : "Moyennes générales publiées par Pronote.")
                .font(.footnote).foregroundStyle(Theme.textSecondary)
            Button("Voir mes notes") { notes = true }.font(.subheadline.weight(.semibold))
            if let grades { Text("Dernière lecture : \(SchoolDay.longLabel(grades.readDay))").font(.footnote).foregroundStyle(Theme.textSecondary) }
        }.frame(maxWidth: .infinity, alignment: .leading).surface()
    }
    static func decimal(_ value: Double) -> String { String(format: "%.2f", locale: Locale(identifier: "fr_FR"), value) }
}

private struct MemoryAverage: View {
    let stats: TodayDashboard.Summary
    @Environment(\.dynamicTypeSize) private var typeSize
    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            Text("Mémorisation").font(.headline)
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.m)) : AnyLayout(HStackLayout(spacing: Spacing.m))
            layout {
                ZStack {
                    Circle().stroke(Color(hex: "#F0EAF8"), lineWidth: 13)
                    Circle().trim(from: 0, to: Double(stats.average ?? 0) / 100).stroke(Color(hex: "#AB8AE7"), style: StrokeStyle(lineWidth: 13, lineCap: .round)).rotationEffect(.degrees(-90))
                    Text(stats.average.map { "\($0) %" } ?? "—").font(.title2.bold())
                }.padding(9).frame(width: 116, height: 116).accessibilityElement(children: .ignore).accessibilityLabel(stats.average.map { "Rappel moyen : \($0) pour cent" } ?? "Aucun bilan noté")
                Text(stats.average == nil ? "Tes bilans de révision feront apparaître ton rappel moyen." : "La moyenne de tes bilans de révision.").font(.subheadline).foregroundStyle(Theme.textSecondary)
            }
            if stats.points.count > 1 { DashboardChart(points: stats.points, maximum: 100).frame(height: 78) }
            Text("Les séances J0 ne comptent pas dans cette moyenne.").font(.footnote).foregroundStyle(Theme.textSecondary)
        }.frame(maxWidth: .infinity, alignment: .leading).surface()
    }
}

private struct DashboardChart: View {
    let points: [TodayDashboard.Point]
    let maximum: Double
    var body: some View {
        Canvas { context, size in
            let valid = points.filter { SchoolDay.isValid($0.day) && $0.value.isFinite && $0.value >= 0 }.sorted { $0.day < $1.day }
            guard let first = valid.first, let last = valid.last else { return }
            let upper = max(maximum, valid.map(\.value).max() ?? maximum)
            let span = max(1, SchoolDay.daysBetween(first.day, last.day) ?? 1)
            func position(_ p: TodayDashboard.Point) -> CGPoint {
                CGPoint(x: valid.count == 1 ? size.width / 2 : Double(SchoolDay.daysBetween(first.day, p.day) ?? 0) / Double(span) * (size.width - 12) + 6,
                        y: (1 - p.value / upper) * (size.height - 12) + 6)
            }
            var path = Path()
            for (index, point) in valid.enumerated() { if index == 0 { path.move(to: position(point)) } else { path.addLine(to: position(point)) } }
            if valid.count > 1 { context.stroke(path, with: .color(Theme.violet), style: StrokeStyle(lineWidth: 2.5, lineCap: .round)) }
            let end = position(last)
            context.fill(Path(ellipseIn: CGRect(x: end.x - 4, y: end.y - 4, width: 8, height: 8)), with: .color(Theme.violet))
        }.accessibilityLabel("Évolution : " + points.map { "\($0.day) : \(TodayDashboardCards.decimal($0.value))" }.joined(separator: ", "))
    }
}

private struct SchoolNotesSheet: View {
    let grades: SchoolGrades?
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            List {
                if let grades {
                    Text("Les moyennes sont celles publiées par l’établissement. Les notes non chiffrées, bonus et coefficients sont conservés sans recalcul approximatif.").font(.footnote)
                    Section("Moyennes par matière") {
                        ForEach(Array(grades.subjects.enumerated()), id: \.offset) { _, subject in
                            HStack { Text(subject.subject); Spacer(); Text(subject.value.map { TodayDashboardCards.decimal($0) + " /20" } ?? "Non publiée").foregroundStyle(Theme.violet) }
                        }
                    }
                    Section("Notes") {
                        ForEach(grades.marks, id: \.id) { mark in
                            VStack(alignment: .leading, spacing: Spacing.xs) {
                                Text(mark.subject).font(.headline)
                                if !mark.description.isEmpty { Text(mark.description) }
                                Text(mark.value.map { TodayDashboardCards.decimal($0) + " / " + (mark.outOf.map(TodayDashboardCards.decimal) ?? "—") } ?? "Note non chiffrée").foregroundStyle(Theme.violet)
                                Text([mark.date, mark.coefficient.map { "Coefficient " + TodayDashboardCards.decimal($0) } ?? "", mark.bonus ? "Bonus" : "", mark.optional ? "Facultative" : ""].filter { !$0.isEmpty }.joined(separator: " · ")).font(.footnote).foregroundStyle(Theme.textSecondary)
                            }
                        }
                        if grades.marks.isEmpty { Text("Aucune note publiée pour cette période.") }
                    }
                } else { Text("Les notes n’ont pas encore été récupérées. Connecte Pronote et actualise depuis l’application.") }
            }
            .navigationTitle(grades.map { "Notes · \($0.period)" } ?? "Notes Pronote")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Fermer") { dismiss() } } }
        }
    }
}
