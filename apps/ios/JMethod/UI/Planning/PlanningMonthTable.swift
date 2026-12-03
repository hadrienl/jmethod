import SwiftUI

/// Mois sur grand écran : chaque case montre ses séances de révision ; au-delà de trois, « +n » ouvre le jour.
struct PlanningMonthTable: View {
    let days: [PlanningScreen.Day]
    let focus: String
    let recenter: Int
    let arrival: PlanningArrival?
    let app: AppModel
    @Binding var zoom: Double
    let onPull: (Int) -> Void
    let onOpenDay: (String) -> Void
    @ScaledMetric(relativeTo: .caption) private var minimumColumnWidth: CGFloat = 104
    @State private var headerHeight: CGFloat = 44

    private var weeks: [[PlanningScreen.Day]] {
        stride(from: 0, to: days.count, by: 7).map { Array(days[$0..<min($0 + 7, days.count)]) }
    }

    var body: some View {
        PlanningScroller(columns: FrenchDate.weekdaysLong, focus: FrenchDate.weekdaysLong[SchoolDay.weekdayIndex(focus) ?? 0], recenter: recenter,
                         arrival: arrival, headerHeight: headerHeight, zoom: $zoom, onPull: onPull) {
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    ForEach(FrenchDate.weekdaysLong, id: \.self) { name in
                        Text(name.capitalizedFirst)
                            .zoomFont(.caption, .semibold)
                            .foregroundStyle(Theme.textSecondary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .id(name)
                    }
                }
                .contentShape(Rectangle())
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { headerHeight = $0 }
                .accessibilityHidden(true)
                ForEach(weeks, id: \.first?.id) { week in
                    PlanningTableStyle.horizontalLine
                    HStack(alignment: .top, spacing: 0) {
                        ForEach(Array(week.enumerated()), id: \.element.id) { index, day in
                            PlanningMonthTableCell(day: day, app: app, onOpenDay: onOpenDay)
                                .overlay(alignment: .leading) {
                                    if index > 0 { PlanningTableStyle.verticalLine }
                                }
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
            }
            // Le mois tient toujours à 100 % ; agrandi, il défile dès que ses colonnes ne suffisent plus.
            .containerRelativeFrame(.horizontal) { width, _ in
                max(width, min(max(104, minimumColumnWidth), width / 7) * 7 * zoom)
            }
        }
        .accessibilityIdentifier("planning-month-table")
    }
}

private struct PlanningMonthTableCell: View {
    let day: PlanningScreen.Day
    let app: AppModel
    let onOpenDay: (String) -> Void

    @Environment(\.planningZoom) private var zoom

    private static let capacity = 3

    var body: some View {
        let visible = Array(day.tiles.prefix(Self.capacity))
        let hidden = day.tiles.count - visible.count
        VStack(alignment: .leading, spacing: 2) {
            Button { onOpenDay(day.date) } label: {
                DayNumber(date: day.date, isToday: day.isToday, muted: day.outsideMonth == true)
                    .padding(.horizontal, Spacing.xxs)
                    .frame(maxWidth: .infinity, minHeight: 44 * max(1, zoom), alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(PlanningTableStyle.spokenDay(day))
            .accessibilityHint("Ouvre le jour")
            .accessibilityAddTraits(.isHeader)
            .accessibilityIdentifier("planning-day-\(day.date)")
            ForEach(visible) { tile in
                PlanningBlock(tile: tile, oneLine: true) { app.presented = .revision(revisionId: tile.revision.id) }
                    .frame(minHeight: 44 * max(1, zoom))
                    .fixedSize(horizontal: false, vertical: true)
            }
            if hidden > 0 {
                Button { onOpenDay(day.date) } label: {
                    Text("+\(hidden)")
                        .zoomFont(.subheadline, .semibold)
                        .foregroundStyle(Theme.violetDark)
                        .frame(maxWidth: .infinity, minHeight: 44 * max(1, zoom))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(hidden) autre\(hidden > 1 ? "s" : "") séance\(hidden > 1 ? "s" : "")")
                .accessibilityHint("Ouvre le jour")
            }
        }
        .padding(.horizontal, 2)
        .padding(.bottom, 2)
        .frame(maxWidth: .infinity, minHeight: 104 * max(1, zoom), maxHeight: .infinity, alignment: .topLeading)
        .background(PlanningTableStyle.background(day))
        .accessibilityElement(children: .contain)
    }
}
