import SwiftUI

/// Un groupe de la frise. Grand écran : titre et date à gauche, ligne verticale avec un point, cartes à droite.
/// Petit écran : titre et date en en-tête, cartes dessous.
struct HomeworkTimelineGroup<Content: View>: View {
    let group: AgendaDueGroup
    let subtitle: String
    let wide: Bool
    let last: Bool
    @ViewBuilder let content: Content

    private static var headWidth: CGFloat { 180 }
    private static var railWidth: CGFloat { 36 }

    private var titleColor: Color { group == .late ? Color(hex: "#BE123C") : Color(hex: "#334155") }
    private var dotColor: Color {
        switch group {
        case .late: Color(hex: "#BE123C")
        case .today: Theme.violet
        default: Color(hex: "#CBD5E1")
        }
    }

    var body: some View {
        if wide {
            HStack(alignment: .top, spacing: 0) {
                VStack(alignment: .trailing, spacing: 4) {
                    Text(group.title).font(.title3.weight(.heavy)).foregroundStyle(titleColor)
                    Text(subtitle).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textMuted)
                }
                .multilineTextAlignment(.trailing)
                .frame(width: Self.headWidth, alignment: .trailing)
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isHeader)
                Color.clear.frame(width: Self.railWidth)
                VStack(alignment: .leading, spacing: Spacing.m) { content }
                    .padding(.bottom, Spacing.xl)
            }
            .background(alignment: .topLeading) {
                GeometryReader { proxy in
                    let x = Self.headWidth + Self.railWidth / 2
                    Rectangle().fill(Theme.border)
                        .frame(width: 2, height: last ? 15 : proxy.size.height)
                        .offset(x: x - 1)
                    Circle().strokeBorder(dotColor, lineWidth: 3).background(Circle().fill(.white))
                        .frame(width: 15, height: 15)
                        .offset(x: x - 7.5, y: 7.5)
                }
                .accessibilityHidden(true)
            }
        } else {
            VStack(alignment: .leading, spacing: Spacing.m) {
                HStack(alignment: .lastTextBaseline, spacing: Spacing.s) {
                    Text(group.title).font(.title3.weight(.heavy)).foregroundStyle(titleColor)
                    Text(subtitle).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textMuted)
                }
                .padding(.top, Spacing.s)
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isHeader)
                content
            }
        }
    }
}

/// Carte d’un devoir : matière et consigne d’un côté, échéance et suivi de l’autre (dessous sur petit écran).
/// La consigne est coupée à trois lignes ; toucher la carte l’ouvre en entier avec ses liens et pièces jointes.
struct HomeworkTimelineCard<Status: View, Details: View, Extra: View>: View {
    let subject: String
    let color: Color
    let description: String
    let dueLabel: String
    let late: Bool
    let wide: Bool
    let documents: Int
    @ViewBuilder let status: Status
    @ViewBuilder let details: Details
    @ViewBuilder let extra: Extra
    @State private var open = false

    private var main: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Button { withAnimation(.easeInOut(duration: 0.2)) { open.toggle() } } label: {
                VStack(alignment: .leading, spacing: Spacing.s) {
                    HStack(spacing: Spacing.s) {
                        Circle().fill(color).frame(width: 9, height: 9)
                        Text(subject.uppercased()).font(.subheadline.weight(.heavy)).tracking(0.6)
                            .foregroundStyle(Theme.text).lineLimit(1)
                    }
                    Text(description.isEmpty ? "Travail à faire" : description)
                        .font(.body).foregroundStyle(Color(hex: "#334155"))
                        .lineLimit(open ? nil : 3)
                        .multilineTextAlignment(.leading)
                    if !open && documents > 0 {
                        Text("\(documents) document\(documents > 1 ? "s" : "") joint\(documents > 1 ? "s" : "")")
                            .font(.caption.weight(.semibold)).foregroundStyle(Theme.violetDark)
                            .padding(.horizontal, 10).padding(.vertical, 4)
                            .background(Theme.violetSoft, in: Capsule())
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(open ? "Réduit la consigne" : "Affiche toute la consigne")
            if open { details }
            extra
        }
        .padding(.horizontal, Spacing.l)
        .padding(.vertical, Spacing.m)
    }

    private var due: some View {
        VStack(alignment: wide ? .center : .leading, spacing: 2) {
            Text("Pour le").font(.caption).foregroundStyle(Theme.textMuted)
            Text(dueLabel).font(.subheadline.weight(.bold))
                .foregroundStyle(late ? Color(hex: "#BE123C") : Color(hex: "#334155"))
                .multilineTextAlignment(wide ? .center : .leading)
        }
        .accessibilityElement(children: .combine)
    }

    var body: some View {
        Group {
            if wide {
                HStack(spacing: 0) {
                    main
                    Rectangle().fill(Theme.border).frame(width: 1)
                    VStack(spacing: Spacing.s) { due; status }
                        .padding(Spacing.m)
                        .frame(width: 190)
                        .frame(maxHeight: .infinity)
                }
                .fixedSize(horizontal: false, vertical: true)
            } else {
                VStack(spacing: 0) {
                    main
                    Rectangle().fill(Theme.border).frame(height: 1)
                    HStack { due; Spacer(minLength: Spacing.s); status }
                        .padding(.horizontal, Spacing.l)
                        .padding(.vertical, Spacing.s)
                }
            }
        }
        .background(Theme.surface)
        .clipShape(RoundedRectangle(cornerRadius: Radius.card, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: Radius.card, style: .continuous).stroke(Theme.border, lineWidth: 1))
    }
}

/// « Déclarer fait », ou la coche verte qui annule d’un toucher. Suivi gardé sur cet appareil.
struct DeclareDoneButton: View {
    let done: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        if done {
            Button { onChange(false) } label: {
                Label("Fait", systemImage: "checkmark").font(.subheadline.weight(.bold))
                    .foregroundStyle(Color(hex: "#047857"))
                    .padding(.horizontal, 14).frame(minHeight: 40)
                    .background(Theme.successSoft, in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityValue("Fait")
            .accessibilityHint("Remet ce devoir à faire. Ce suivi n’est pas transmis à Pronote.")
        } else {
            Button { onChange(true) } label: {
                Text("Déclarer fait").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.violetDark)
                    .padding(.horizontal, 16).frame(minHeight: 40)
                    .overlay(Capsule().stroke(Theme.violet, lineWidth: 1.5))
            }
            .buttonStyle(.plain)
            .accessibilityHint("Ce suivi n’est pas transmis à Pronote.")
        }
    }
}

/// Devoir non suivi sur cet appareil : on montre seulement ce que Pronote en dit.
struct PronoteDoneStatus: View {
    let remoteDone: Bool?

    var body: some View {
        if remoteDone == true {
            Label("Fait sur Pronote", systemImage: "checkmark").font(.caption.weight(.semibold)).foregroundStyle(Color(hex: "#047857"))
        } else {
            Text(remoteDone == false ? "À faire" : "Statut inconnu").font(.caption).foregroundStyle(Theme.textMuted)
        }
    }
}
