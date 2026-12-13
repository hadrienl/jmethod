import SwiftUI

struct UsageFlame: View {
    let days: Int
    @State private var enlarged = false
    var body: some View {
        Button { enlarged = true } label: { NativeFire(days: days).frame(width: 50, height: 64) }
            .buttonStyle(.plain)
            .accessibilityLabel("\(days) jour\(days > 1 ? "s" : "") d’utilisation")
            .accessibilityHint("Agrandir la flamme")
            .accessibilityIdentifier("today-usage-flame")
            .fullScreenCover(isPresented: $enlarged) {
                ZStack {
                    Color.black.opacity(0.7).ignoresSafeArea()
                    NativeFire(days: days).frame(maxWidth: 280, maxHeight: 350).padding(40)
                    VStack { HStack { Spacer(); Button { enlarged = false } label: { Image(systemName: "xmark").font(.title2).foregroundStyle(.white).frame(width: 48, height: 48) }.accessibilityLabel("Fermer la flamme").accessibilityIdentifier("today-flame-close") }; Spacer() }.padding()
                }
                .presentationBackground(.clear)
            }
    }
}

private struct NativeFire: View {
    let days: Int
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var visible = true
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                TimelineView(.animation(minimumInterval: 1.0 / 60, paused: reduceMotion || scenePhase != .active || !visible)) { timeline in
                    Canvas { context, size in
                        let t = reduceMotion ? 0 : timeline.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 600)
                        let sway = sin(t * 2.15) * 3.2 + sin(t * 3.47) * 0.9
                        let lift = sin(t * 2.15 + 0.7) * 3.5
                        let side = sin(t * 2.8 + 1.6) * 2.8
                        context.scaleBy(x: size.width / 160, y: size.height / 200)
                        var a = Path(); a.move(to: .init(x: 80, y: 184))
                        a.addCurve(to: .init(x: 23, y: 126), control1: .init(x: 38, y: 184), control2: .init(x: 19, y: 157))
                        a.addCurve(to: .init(x: 80+sway, y: 25+lift), control1: .init(x: 28, y: 92), control2: .init(x: 63+sway, y: 70))
                        a.addCurve(to: .init(x: 116, y: 111), control1: .init(x: 113+sway, y: 50), control2: .init(x: 122, y: 73))
                        a.addLine(to: .init(x: 132+side, y: 85-lift*0.5))
                        a.addCurve(to: .init(x: 138, y: 172), control1: .init(x: 157, y: 111), control2: .init(x: 162, y: 150))
                        a.addCurve(to: .init(x: 80, y: 184), control1: .init(x: 123, y: 185), control2: .init(x: 102, y: 188)); a.closeSubpath()
                        var b = Path(); b.move(to: .init(x: 80, y: 185))
                        b.addCurve(to: .init(x: 34, y: 134), control1: .init(x: 46, y: 185), control2: .init(x: 29, y: 159))
                        b.addCurve(to: .init(x: 82+sway*0.8, y: 51+lift*0.8), control1: .init(x: 39, y: 106), control2: .init(x: 66+sway*0.8, y: 86))
                        b.addCurve(to: .init(x: 109, y: 122), control1: .init(x: 106+sway*0.6, y: 73), control2: .init(x: 112, y: 94))
                        b.addLine(to: .init(x: 126+side*0.8, y: 102-lift*0.4))
                        b.addCurve(to: .init(x: 126, y: 173), control1: .init(x: 145, y: 124), control2: .init(x: 146, y: 154))
                        b.addCurve(to: .init(x: 80, y: 185), control1: .init(x: 113, y: 184), control2: .init(x: 97, y: 187)); b.closeSubpath()
                        var c = Path(); c.move(to: .init(x: 80, y: 185))
                        c.addCurve(to: .init(x: 45, y: 144), control1: .init(x: 55, y: 185), control2: .init(x: 41, y: 166))
                        c.addCurve(to: .init(x: 82+sway*0.6, y: 78+lift*0.6), control1: .init(x: 49, y: 121), control2: .init(x: 70+sway*0.6, y: 104))
                        c.addCurve(to: .init(x: 101, y: 136), control1: .init(x: 98+sway*0.5, y: 95), control2: .init(x: 103, y: 113))
                        c.addLine(to: .init(x: 119+side*0.6, y: 121-lift*0.3))
                        c.addCurve(to: .init(x: 115, y: 176), control1: .init(x: 131, y: 142), control2: .init(x: 132, y: 160))
                        c.addCurve(to: .init(x: 80, y: 185), control1: .init(x: 106, y: 184), control2: .init(x: 94, y: 187)); c.closeSubpath()
                        context.fill(a, with: .color(Color(hex: "#FFAD5C"))); context.fill(b, with: .color(Color(hex: "#FFDA87"))); context.fill(c, with: .color(Color(hex: "#FFF2B0")))
                        for i in 0..<2 {
                            let p = (t * 0.24 + Double(i) * 0.55).truncatingRemainder(dividingBy: 1)
                            let radius = i == 0 ? 1.7 : 1.2
                            let x = 40 + Double(i)*78 + sin(t*1.1+Double(i))*3
                            let y = 102-p*92
                            context.fill(Path(ellipseIn: CGRect(x: x-radius, y: y-radius, width: radius*2, height: radius*2)), with: .color(Color(hex: "#FFB663").opacity(sin(p * .pi) * 0.8)))
                        }
                    }
                }
                Text("\(days)").font(.system(size: geometry.size.height * 0.255, weight: .heavy, design: .rounded)).foregroundStyle(Color(hex: "#85512E"))
                    .lineLimit(1).minimumScaleFactor(0.4).frame(width: geometry.size.width * 0.64).position(x: geometry.size.width * 0.52, y: geometry.size.height * 0.735)
            }
        }
        .accessibilityElement(children: .ignore).accessibilityLabel("\(days) jour\(days > 1 ? "s" : "") d’utilisation")
        .modifier(PausedOffscreen(visible: $visible))
    }
}

/// Coupe l’horloge de la flamme quand elle n’est plus visible : sortie de l’écran (dès iOS 18, y compris au
/// défilement de la page) ou vue retirée.
private struct PausedOffscreen: ViewModifier {
    @Binding var visible: Bool
    func body(content: Content) -> some View {
        let base = content.onAppear { visible = true }.onDisappear { visible = false }
        if #available(iOS 18.0, *) {
            base.onScrollVisibilityChange(threshold: 0.01) { visible = $0 }
        } else {
            base
        }
    }
}
