import SwiftUI

/// Grand tableau du jour et de la semaine, dans l'esprit d'un calendrier de bureau : une colonne par jour, une case par
/// séance de révision, puis les cours Pronote du jour en bas de colonne. Aucune grille horaire : une séance a une date,
/// jamais une heure.
struct PlanningTable: View {
    let days: [PlanningScreen.Day]
    /// Jour montré en premier quand les colonnes ne tiennent pas toutes.
    let focus: String
    /// Change quand on demande à revenir sur `focus`.
    let recenter: Int
    /// Bord montré à l'arrivée par la barre des jours ; nil = `focus`.
    let arrival: PlanningArrival?
    let app: AppModel
    @Binding var zoom: Double
    let onPull: (Int) -> Void
    /// Toucher l'en-tête d'un jour (semaine seulement).
    var onOpenDay: ((String) -> Void)?

    @ScaledMetric(relativeTo: .caption) private var minimumColumnWidth: CGFloat = 104
    @ScaledMetric(relativeTo: .caption) private var rowHeight: CGFloat = 88
    @ScaledMetric(relativeTo: .caption) private var slotHeight: CGFloat = 46
    @State private var headerHeight: CGFloat = 56
    @Environment(\.horizontalSizeClass) private var sizeClass

    /// Au moins quatre lignes : un vrai tableau, même avec peu de séances.
    private static let minimumRows = 4

    var body: some View {
        let rows = max(Self.minimumRows, days.map(\.tiles.count).max() ?? 0)
        let hasSlots = days.contains { !$0.events.isEmpty }
        PlanningScroller(columns: days.map(\.date), focus: focus, recenter: recenter, arrival: arrival, headerHeight: headerHeight,
                         stickyHeader: true, zoom: $zoom, onPull: onPull) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(Array(days.enumerated()), id: \.element.id) { index, day in
                    DayColumn(day: day, rows: rows, rowHeight: max(88, rowHeight) * zoom, slotHeight: max(44, max(46, slotHeight) * zoom),
                              hasSlots: hasSlots, single: days.count == 1, app: app, onOpenDay: onOpenDay) { headerHeight = $0 }
                        .containerRelativeFrame(.horizontal) { width, _ in
                            PlanningZoom.columnWidth(available: width, days: days.count, minimum: max(104, minimumColumnWidth),
                                                     compact: sizeClass != .regular, zoom: zoom)
                        }
                        .overlay(alignment: .leading) {
                            if index > 0 { PlanningTableStyle.verticalLine }
                        }
                        .id(day.date)
                }
            }
            // Toutes les colonnes ont la hauteur de la plus haute.
            .fixedSize(horizontal: false, vertical: true)
            .scrollTargetLayout()
        }
        .scrollTargetBehavior(.viewAligned)
        .accessibilityIdentifier("planning-table")
    }
}

/// Cadres anguleux communs aux tableaux de la semaine et du mois.
enum PlanningTableStyle {
    static let tableRadius: CGFloat = 3
    static let blockRadius: CGFloat = 2

    static var verticalLine: some View {
        Rectangle().fill(Theme.border).frame(width: 1).accessibilityHidden(true)
    }

    static var horizontalLine: some View {
        Rectangle().fill(Theme.border).frame(height: 1).accessibilityHidden(true)
    }

    /// Décalage d'un en-tête sorti par le haut de la page.
    nonisolated static func stickyOffset(_ proxy: GeometryProxy) -> CGFloat {
        max(0, -proxy.frame(in: .scrollView(axis: .vertical)).minY)
    }

    /// Aujourd'hui légèrement teinté, week-end gris très pâle.
    static func background(_ day: PlanningScreen.Day) -> Color {
        if day.isToday { return Theme.violetSoft }
        return (SchoolDay.weekdayIndex(day.date) ?? 0) >= 5 ? Theme.background : Theme.surface
    }

    /// « lundi 30 mars, 2 séances » (VoiceOver).
    static func spokenDay(_ day: PlanningScreen.Day) -> String {
        "\(FrenchDate.format(day.date, "EEEE d MMMM")), \(day.countLabel.replacingOccurrences(of: " · Aujourd’hui", with: ", aujourd’hui"))"
    }
}

private struct DayColumn: View {
    let day: PlanningScreen.Day
    let rows: Int
    let rowHeight: CGFloat
    let slotHeight: CGFloat
    /// Un jour au moins de la période a des cours Pronote.
    let hasSlots: Bool
    let single: Bool
    let app: AppModel
    let onOpenDay: ((String) -> Void)?
    let onHeaderHeight: (CGFloat) -> Void

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 0) {
                DayColumnHeader(day: day, single: single, onOpenDay: onOpenDay)
                PlanningTableStyle.horizontalLine
            }
            .background(PlanningTableStyle.background(day))
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { onHeaderHeight($0) }
            // Collant : l'en-tête suit le haut visible de la page, dans sa colonne, donc toujours aligné avec elle.
            .visualEffect { content, proxy in content.offset(y: PlanningTableStyle.stickyOffset(proxy)) }
            .zIndex(1)
            revisions
            if hasSlots {
                PlanningTableStyle.horizontalLine
                slots
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .background(PlanningTableStyle.background(day))
        // VoiceOver : tout le jour (en-tête, séances, cours) avant le jour suivant.
        .accessibilityElement(children: .contain)
    }

    private var revisions: some View {
        ZStack(alignment: .top) {
            ForEach(1..<rows, id: \.self) { row in
                PlanningTableStyle.horizontalLine.offset(y: CGFloat(row) * rowHeight)
            }
            VStack(spacing: 0) {
                ForEach(day.tiles) { tile in
                    PlanningBlock(tile: tile, large: single) { app.presented = .revision(revisionId: tile.revision.id) }
                        .padding(2)
                        .frame(height: rowHeight)
                }
                if single, let empty = day.empty {
                    Text(empty)
                        .zoomFont(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                        .padding(.horizontal, Spacing.s)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .frame(height: rowHeight)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: CGFloat(rows) * rowHeight, alignment: .top)
    }

    private var slots: some View {
        VStack(alignment: .leading, spacing: 2) {
            if !day.events.isEmpty {
                Text("Cours")
                    .zoomFont(.caption2, .semibold)
                    .foregroundStyle(Theme.textSecondary)
                    .padding(.horizontal, Spacing.xxs)
                    .padding(.top, Spacing.xxs)
                    .accessibilityHidden(true)
                ForEach(day.events) { item in
                    SlotRow(item: item, subject: item.subjectId.flatMap(app.subject(id:)), single: single, height: slotHeight, app: app)
                }
            }
        }
        .padding(.horizontal, 2)
        .padding(.bottom, Spacing.xxs)
        .frame(maxWidth: .infinity, alignment: .topLeading)
    }
}

/// En-tête d'un jour : toucher ouvre le mode Jour ; en mode Jour, simple titre.
private struct DayColumnHeader: View {
    let day: PlanningScreen.Day
    let single: Bool
    let onOpenDay: ((String) -> Void)?

    var body: some View {
        if let onOpenDay {
            Button { onOpenDay(day.date) } label: { label }
                .buttonStyle(.plain)
                .accessibilityLabel(PlanningTableStyle.spokenDay(day))
                .accessibilityHint("Ouvre le jour")
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("planning-day-\(day.date)")
        } else {
            label
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(PlanningTableStyle.spokenDay(day))
                .accessibilityAddTraits(.isHeader)
        }
    }

    @ViewBuilder private var label: some View {
        if single {
            HStack(spacing: Spacing.xs) {
                Text(FrenchDate.format(day.date, "EEEE").capitalizedFirst).zoomFont(.body, .semibold).foregroundStyle(Theme.text)
                DayNumber(date: day.date, isToday: day.isToday)
                Spacer(minLength: Spacing.xs)
                Text(day.countLabel)
                    .zoomFont(.footnote, day.isToday ? .semibold : .regular)
                    .foregroundStyle(day.isToday ? Theme.violetDark : Theme.textSecondary)
            }
            .padding(.horizontal, Spacing.s)
            .frame(maxWidth: .infinity, minHeight: 56)
        } else {
            VStack(spacing: 2) {
                Text(FrenchDate.format(day.date, "EEE").capitalizedFirst)
                    .zoomFont(.caption, .semibold)
                    .foregroundStyle(day.isToday ? Theme.violetDark : Theme.textSecondary)
                DayNumber(date: day.date, isToday: day.isToday)
            }
            .padding(.vertical, Spacing.xxs + 2)
            .frame(maxWidth: .infinity, minHeight: 56)
            .contentShape(Rectangle())
        }
    }
}

/// Numéro du jour ; aujourd'hui est en gras dans une pastille pleine (repère sans la couleur seule).
struct DayNumber: View {
    let date: String
    let isToday: Bool
    var muted = false
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 30
    @Environment(\.planningZoom) private var zoom

    var body: some View {
        Text(String(Int(date.suffix(2)) ?? 0))
            .zoomFont(.body, isToday ? .bold : .semibold)
            .monospacedDigit()
            .foregroundStyle(isToday ? .white : muted ? Theme.textMuted : Theme.text)
            .lineLimit(1)
            .frame(width: size * zoom, height: size * zoom)
            .background(isToday ? Theme.violet : .clear, in: Circle())
    }
}

/// Une séance de révision dans sa case : « J3 · Mathématiques » dans un ton foncé de la matière, titre du cours,
/// étape et référence. Terminée : atténuée et cochée.
struct PlanningBlock: View {
    let tile: PlanningScreen.Tile
    /// Case du mois : une seule ligne.
    var oneLine = false
    /// Colonne unique : texte plus grand.
    var large = false
    let action: () -> Void

    /// Lisible sur le fond du bloc, même pour une couleur très claire ou très sombre.
    private var ink: Color { tile.done ? Theme.textSecondary : Color(hex: ColorWheel.blockInk(tile.subject.color)) }

    var body: some View {
        // Bord gauche droit : le liseré garde la même épaisseur sur toute la hauteur.
        let shape = UnevenRoundedRectangle(bottomTrailingRadius: PlanningTableStyle.blockRadius, topTrailingRadius: PlanningTableStyle.blockRadius, style: .continuous)
        Button(action: action) {
            HStack(spacing: 0) {
                SubjectColorBar(color: tile.subject.color)
                VStack(alignment: .leading, spacing: 1) {
                    HStack(alignment: .firstTextBaseline, spacing: 3) {
                        if tile.done {
                            Image(systemName: "checkmark.circle.fill").zoomFont(.caption2, .bold).foregroundStyle(Theme.success)
                        }
                        Text("\(tile.revision.stepLabel) · \(tile.subject.name)")
                            .zoomFont(large ? .subheadline : .caption2, .bold)
                            .foregroundStyle(ink)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                    }
                    if !oneLine {
                        Text(tile.course.title)
                            .zoomFont(large ? .subheadline : .caption)
                            .foregroundStyle(tile.done ? Theme.textSecondary : Theme.text)
                            .lineLimit(2)
                        Text(tile.phaseLine)
                            .zoomFont(large ? .footnote : .caption2)
                            .foregroundStyle(ink)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                    }
                }
                .multilineTextAlignment(.leading)
                .padding(.horizontal, large ? Spacing.xs : Spacing.xxs)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            }
            .frame(minHeight: 44)
            .background(Color(hex: ColorWheel.blockTint(tile.subject.color, done: tile.done)))
            .clipShape(shape)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(tile.accessibilityLabel)
        .accessibilityHint("Ouvre la séance")
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("planning-revision-\(tile.id)")
    }
}

/// Cours Pronote : toucher montre son détail (bulle sur grand écran, feuille sinon).
private struct SlotRow: View {
    let item: PlanningScreen.Event
    let subject: Subject?
    let single: Bool
    let height: CGFloat
    let app: AppModel
    @State private var presented = false
    @State private var addsCourse = false

    private var cancelled: Bool { item.event.isCancelled }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: PlanningTableStyle.blockRadius, style: .continuous)
        Button { presented = true } label: {
            VStack(alignment: .leading, spacing: 1) {
                Text(item.event.subjectName)
                    .zoomFont(single ? .footnote : .caption2, .semibold)
                    .foregroundStyle(cancelled ? Theme.textSecondary : Theme.text)
                    .strikethrough(cancelled)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                HStack(spacing: Spacing.xxs) {
                    SubjectDot(color: subject?.color ?? "#CBD5E1", size: 7)
                    detail
                }
            }
            .padding(.horizontal, single ? Spacing.xs : Spacing.xxs + 1)
            .frame(maxWidth: .infinity, minHeight: height, alignment: .leading)
            .background(Theme.surface, in: shape)
            .overlay(shape.strokeBorder(Theme.border))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(item.event.spokenSummary)
        .accessibilityHint("Affiche le détail du cours")
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("planning-event-\(item.id)")
        .popover(isPresented: $presented) {
            SlotDetail(item: item, subject: subject) {
                addsCourse = true
                presented = false
            } onClose: {
                presented = false
            }
            .onDisappear {
                // Le formulaire ne s'ouvre qu'une fois la bulle ou la feuille refermée.
                guard addsCourse else { return }
                addsCourse = false
                app.openAddCourse(from: item.event)
            }
        }
    }

    @ViewBuilder private var detail: some View {
        let parts = single ? [item.event.hoursLabel, item.event.room, item.event.teacher] : [item.event.startTime]
        let line = ((cancelled && single ? ["Annulé"] : []) + parts.compactMap { $0 } + (cancelled && !single ? ["Annulé"] : []))
            .filter { !$0.isEmpty }.joined(separator: " · ")
        if !line.isEmpty {
            Text(line)
                .zoomFont(single ? .caption : .caption2)
                .monospacedDigit()
                .foregroundStyle(cancelled ? Theme.danger : Theme.textSecondary)
                .lineLimit(1)
        }
    }
}

/// Détail d'un cours Pronote : matière, horaire, salle, professeur, état et « Ajouter ce cours ».
private struct SlotDetail: View {
    let item: PlanningScreen.Event
    let subject: Subject?
    let onAdd: () -> Void
    let onClose: () -> Void
    @State private var height: CGFloat = 280

    var body: some View {
        let event = item.event
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.s) {
                HStack(spacing: Spacing.xs) {
                    SubjectDot(color: subject?.color ?? "#CBD5E1")
                    Text(event.subjectName)
                        .font(.sectionTitle)
                        .foregroundStyle(Theme.text)
                        .strikethrough(event.isCancelled)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: Spacing.xs)
                    Button(action: onClose) {
                        Image(systemName: "xmark").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textSecondary)
                            .frame(width: 44, height: 44).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Fermer")
                }
                if event.isCancelled {
                    Tag(text: "Annulé", foreground: Theme.danger, background: Theme.dangerSoft, systemImage: "xmark.circle")
                }
                row("calendar", FrenchDate.format(event.date, "EEEE d MMMM").capitalizedFirst)
                row("clock", event.hoursLabel ?? "Horaire inconnu", spoken: event.spokenHours.capitalizedFirst)
                if let room = event.room, !room.isEmpty { row("mappin.and.ellipse", room, spoken: "Salle : \(room)") }
                if let teacher = event.teacher, !teacher.isEmpty { row("person", teacher, spoken: "Professeur : \(teacher)") }
                if item.canAddCourse {
                    AddCourseFromSlotButton(subjectName: event.subjectName, action: onAdd)
                        .padding(.top, Spacing.xxs)
                }
            }
            .padding(Spacing.m)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(idealWidth: 320, idealHeight: height)
        .presentationDetents([.height(height + Spacing.m), .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Theme.surface)
    }

    private func row(_ icon: String, _ text: String, spoken: String? = nil) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
            Image(systemName: icon).font(.subheadline).foregroundStyle(Theme.textMuted).frame(width: 22).accessibilityHidden(true)
            Text(text).font(.subheadline).foregroundStyle(Theme.text).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken ?? text)
    }
}

/// Horaires et libellés d'un cours Pronote. La fin n'est donnée que si elle suit le début (`HH:mm`).
extension PronoteEvent {
    private var coherentEnd: String? { endTime > startTime ? endTime : nil }

    /// « 08:00 – 09:00 », « 08:00 » si la fin est inconnue, nil sans heure.
    var hoursLabel: String? {
        guard !startTime.isEmpty else { return nil }
        return coherentEnd.map { "\(startTime) – \($0)" } ?? startTime
    }

    var spokenHours: String {
        guard !startTime.isEmpty else { return "horaire inconnu" }
        return coherentEnd.map { "de \(startTime) à \($0)" } ?? "à \(startTime)"
    }

    /// « Cours, de 08:00 à 09:00, MATHEMATIQUES, salle B12, M. MARTIN, annulé » (VoiceOver).
    var spokenSummary: String {
        var parts = ["Cours", spokenHours, subjectName]
        if let room, !room.isEmpty { parts.append("salle \(room)") }
        if let teacher, !teacher.isEmpty { parts.append(teacher) }
        if isCancelled { parts.append("annulé") }
        return parts.joined(separator: ", ")
    }
}
