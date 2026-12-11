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
            if !stats.subjects.isEmpty { SubjectsCard(rows: stats.subjects, days: days, period: document.schoolGrades?.period) }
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

/// « Un regard par matière » : un onglet pour les moyennes Pronote, un pour les bilans de révision.
private struct SubjectsCard: View {
    enum Tab: String, CaseIterable, Identifiable { case notes = "Notes", revisions = "Révisions"; var id: String { rawValue } }
    let rows: [TodayDashboard.Row]
    let days: Int
    let period: String?
    @State private var tab: Tab = .notes

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top) { header; Spacer(minLength: Spacing.s); GlassTabs(selection: $tab) }
                VStack(alignment: .leading, spacing: Spacing.s) { header; GlassTabs(selection: $tab) }
            }
            ForEach(rows) { row in line(row) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .topTrailing) {
            RadialGradient(colors: [Color(hex: "#EFE6FC"), .clear], center: .topTrailing, startRadius: 0, endRadius: 260).allowsHitTesting(false)
        }
        .surface()
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Text("Un regard par matière").font(.headline).accessibilityAddTraits(.isHeader)
            Text(tab == .notes ? "Ta moyenne Pronote par matière" + (period.map { ", \($0)" } ?? "") : "Ce que tu retiens de tes J, sur les \(days) derniers jours")
                .font(.footnote).foregroundStyle(Theme.textSecondary)
        }
    }

    private func line(_ row: TodayDashboard.Row) -> some View {
        let notes = tab == .notes
        let fraction = notes ? (row.grade ?? 0) / 20 : Double(row.average ?? 0) / 100
        let value = notes ? row.grade.map { String(format: "%.1f", locale: Locale(identifier: "fr_FR"), $0) } : row.average.map { "\($0) %" }
        let unit = notes ? (row.grade == nil ? "pas de note" : "/20") : (row.average != nil ? "retenu" : row.completed > 0 ? "J0 seulement" : "pas de bilan")
        let plural = row.completed > 1 ? "s" : ""
        let color = Color(hex: row.subject.color)
        return HStack(spacing: Spacing.m) {
            SubjectArtwork(subject: row.subject).frame(width: 44, height: 50)
            VStack(alignment: .leading, spacing: 3) {
                Text(row.subject.name).font(.subheadline.weight(.semibold))
                Text(notes ? "Pronote" : "\(row.completed) séance\(plural) terminée\(plural)").font(.footnote).foregroundStyle(Theme.textSecondary)
                GeometryReader { proxy in
                    ZStack(alignment: .leading) {
                        Capsule().fill(color.opacity(0.14))
                        Capsule().fill(color).frame(width: proxy.size.width * min(max(fraction, 0), 1))
                    }
                }
                .frame(height: 9).padding(.top, 5)
                .animation(.easeOut(duration: 0.45), value: fraction)
            }
            VStack(alignment: .trailing, spacing: 2) {
                Text(value ?? "—").font(.headline).foregroundStyle(value == nil ? Theme.textSecondary : Theme.text)
                Text(unit).font(.caption2).foregroundStyle(Theme.textSecondary)
            }.frame(minWidth: 64, alignment: .trailing)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(row.subject.name)
        .accessibilityValue(value.map { notes ? "\($0) sur 20" : "\($0) retenu" } ?? unit)
    }
}

/// Onglets en pilule : vrai verre « Liquid Glass » sur iOS 26, imitation translucide avant.
private struct GlassTabs: View {
    @Binding var selection: SubjectsCard.Tab
    @Namespace private var bubble

    var body: some View {
        HStack(spacing: 2) {
            ForEach(SubjectsCard.Tab.allCases) { tab in
                let on = tab == selection
                Button { withAnimation(.spring(response: 0.35, dampingFraction: 0.72)) { selection = tab } } label: {
                    Text(tab.rawValue).font(.subheadline.weight(.semibold))
                        .foregroundStyle(on ? Color(hex: "#3F2A5C") : Color(hex: "#7D7090"))
                        .padding(.horizontal, 18).frame(minHeight: 36)
                        .background { if on { thumb.matchedGeometryEffect(id: "bubble", in: bubble) } }
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? [.isSelected] : [])
            }
        }
        .padding(4)
        .background { track }
    }

    @ViewBuilder private var thumb: some View {
        if #available(iOS 26, *) {
            Capsule().fill(.white.opacity(0.55)).glassEffect(.regular.interactive(), in: Capsule())
        } else {
            Capsule()
                .fill(LinearGradient(colors: [.white, .white.opacity(0.82)], startPoint: .top, endPoint: .bottom))
                .overlay(Capsule().strokeBorder(.white))
                .overlay(alignment: .top) {
                    Capsule().fill(LinearGradient(colors: [.white, .white.opacity(0)], startPoint: .top, endPoint: .bottom))
                        .frame(height: 14).padding(.horizontal, 10).padding(.top, 1)
                }
                .shadow(color: Color(hex: "#7542CF").opacity(0.18), radius: 6, y: 3)
        }
    }

    @ViewBuilder private var track: some View {
        if #available(iOS 26, *) {
            Capsule().fill(Color(hex: "#F0EAFA").opacity(0.5)).glassEffect(.regular, in: Capsule())
        } else {
            Capsule().fill(.ultraThinMaterial)
                .overlay(Capsule().fill(LinearGradient(colors: [.white.opacity(0.55), Color(hex: "#F0EAFA").opacity(0.45)], startPoint: .top, endPoint: .bottom)))
                .overlay(Capsule().strokeBorder(.white.opacity(0.7)))
                .shadow(color: Color(hex: "#34234A").opacity(0.10), radius: 9, y: 6)
        }
    }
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
