import SwiftUI
import UIKit

/// Zoom du tableau du Planning : 80 % à 200 %, par pas de 20 % ou au pincement.
enum PlanningZoom {
    static let range = 0.8...2.0
    static let step = 0.2

    /// Borné et arrondi au pour cent.
    static func clamp(_ value: Double) -> Double {
        (min(range.upperBound, max(range.lowerBound, value)) * 100).rounded() / 100
    }

    /// Cran suivant ou précédent, même depuis une valeur intermédiaire (pincement), comme Android.
    static func stepped(_ value: Double, by direction: Int) -> Double {
        let notch = (value / step * 100).rounded() / 100
        return clamp((direction > 0 ? notch.rounded(.down) + 1 : notch.rounded(.up) - 1) * step)
    }

    /// Largeur d'une colonne : jamais plus étroite que l'ajustement à l'écran, élargie par le zoom. Un jour seul reste
    /// à l'écran. Sur écran étroit, une colonne reste entamée pour montrer que la semaine continue.
    static func columnWidth(available: CGFloat, days: Int, minimum: CGFloat, compact: Bool, zoom: Double) -> CGFloat {
        let share = available / CGFloat(max(1, days))
        guard days > 1 else { return share }
        let base = compact && share < minimum ? min(available, max(minimum, available / 2.75)) : max(share, minimum)
        return max(share, base * zoom)
    }

    static func label(_ value: Double) -> String { "\(Int((value * 100).rounded())) %" }
}

/// Geste sur la barre des jours : tirer de plus de 96 points au-delà du bord change de période.
enum PlanningPull {
    static let threshold: CGFloat = 96

    /// -1 = période précédente, 1 = suivante, 0 = simple défilement. `translation` négative vers la gauche ;
    /// `startOffset` et `maxOffset` : défilement au début du geste et défilement maximal.
    static func direction(translation: CGFloat, startOffset: CGFloat, maxOffset: CGFloat) -> Int {
        let target = startOffset - translation
        if target < -threshold { return -1 }
        if target > max(0, maxOffset) + threshold { return 1 }
        return 0
    }
}

/// Suivi d'un geste sur la barre des jours : un pincement, même terminé, interdit le changement de période jusqu'au
/// prochain toucher.
struct PlanningPullGesture {
    private var pinched = false
    private var startsInHeader = false
    private var startOffset: CGFloat = 0

    /// Premier doigt posé.
    mutating func touchesBegan() { pinched = false }

    mutating func pinch() { pinched = true }

    mutating func panBegan(inHeader: Bool, offset: CGFloat) {
        startsInHeader = inHeader
        startOffset = offset
    }

    func end(translation: CGFloat, maxOffset: CGFloat) -> Int {
        guard startsInHeader, !pinched else { return 0 }
        return PlanningPull.direction(translation: translation, startOffset: startOffset, maxOffset: maxOffset)
    }
}

private struct PlanningZoomKey: EnvironmentKey {
    static let defaultValue: CGFloat = 1
}

extension EnvironmentValues {
    var planningZoom: CGFloat {
        get { self[PlanningZoomKey.self] }
        set { self[PlanningZoomKey.self] = newValue }
    }
}

/// Police système d'un style Dynamic Type, multipliée par le zoom du tableau.
private struct ZoomFont: ViewModifier {
    @Environment(\.planningZoom) private var zoom
    @ScaledMetric private var size: CGFloat
    let weight: Font.Weight

    init(style: Font.TextStyle, weight: Font.Weight) {
        let base: CGFloat = switch style {
        case .caption2: 11
        case .caption: 12
        case .footnote: 13
        case .subheadline: 15
        default: 17
        }
        _size = ScaledMetric(wrappedValue: base, relativeTo: style)
        self.weight = weight
    }

    func body(content: Content) -> some View {
        content.font(.system(size: size * zoom, weight: weight))
    }
}

extension View {
    /// Styles utilisés par le tableau : caption2, caption, footnote, subheadline et body.
    func zoomFont(_ style: Font.TextStyle, _ weight: Font.Weight = .regular) -> some View {
        modifier(ZoomFont(style: style, weight: weight))
    }
}

/// « − », « 100 % » (revient à 100 %) et « + ».
struct PlanningZoomControl: View {
    @Binding var zoom: Double

    var body: some View {
        HStack(spacing: 0) {
            button("minus", label: "Zoom arrière", direction: -1, enabled: zoom > PlanningZoom.range.lowerBound)
            Button { zoom = 1 } label: {
                Text(PlanningZoom.label(zoom))
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(Theme.text)
                    .frame(minWidth: 60, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Zoom, \(PlanningZoom.label(zoom)), revenir à 100 %")
            .accessibilityIdentifier("planning-zoom-reset")
            button("plus", label: "Zoom avant", direction: 1, enabled: zoom < PlanningZoom.range.upperBound)
        }
        .background(Theme.surface, in: Capsule())
        .overlay(Capsule().strokeBorder(Theme.border))
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }

    private func button(_ icon: String, label: String, direction: Int, enabled: Bool) -> some View {
        Button { zoom = PlanningZoom.stepped(zoom, by: direction) } label: {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(enabled ? Theme.violetDark : Theme.textMuted.opacity(0.5))
                .frame(width: 48, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

/// Bord montré en arrivant sur une période par la barre des jours.
enum PlanningArrival { case start, end }

/// Défilement horizontal d'un tableau : position initiale, recentrage, pincement et barre des jours.
struct PlanningScroller<Content: View>: View {
    /// Identifiants des colonnes, dans l'ordre.
    let columns: [String]
    let focus: String
    let recenter: Int
    let arrival: PlanningArrival?
    let headerHeight: CGFloat
    /// L'en-tête reste visible pendant le défilement vertical de la page.
    let stickyHeader: Bool
    @Binding var zoom: Double
    /// -1 = période précédente, 1 = suivante.
    let onPull: (Int) -> Void
    @ViewBuilder let content: Content
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: PlanningTableStyle.tableRadius, style: .continuous)
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                content
                    .background(PlanningScrollHook(zoom: $zoom, headerHeight: headerHeight, stickyHeader: stickyHeader, onPull: onPull))
            }
            // Toujours élastique : la barre des jours suit le doigt même si toutes les colonnes tiennent.
            .scrollBounceBehavior(.always, axes: .horizontal)
            .onAppear { position(proxy) }
            .onChange(of: focus) { _, day in proxy.scrollTo(day, anchor: .leading) }
            .onChange(of: recenter) {
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.25)) { proxy.scrollTo(focus, anchor: .leading) }
            }
        }
        .environment(\.planningZoom, CGFloat(zoom))
        .background(Theme.surface)
        .clipShape(shape)
        .overlay(shape.strokeBorder(Theme.border))
        .accessibilityElement(children: .contain)
    }

    private func position(_ proxy: ScrollViewProxy) {
        switch arrival {
        case .start: if let first = columns.first { proxy.scrollTo(first, anchor: .leading) }
        case .end: if let last = columns.last { proxy.scrollTo(last, anchor: .trailing) }
        case nil: proxy.scrollTo(focus, anchor: .leading)
        }
    }
}

/// Accès à la vue défilante UIKit, pour ce que SwiftUI n'offre pas à partir d'iOS 17 : pincement qui annule le toucher
/// des cases, position exacte (centre conservé au zoom) et fin de geste sur la barre des jours.
/// Sans vue défilante trouvée, seuls ces gestes manquent ; boutons et flèches restent disponibles.
private struct PlanningScrollHook: UIViewRepresentable {
    @Binding var zoom: Double
    let headerHeight: CGFloat
    let stickyHeader: Bool
    let onPull: (Int) -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> HookView {
        let view = HookView()
        view.isUserInteractionEnabled = false
        view.isAccessibilityElement = false
        let coordinator = context.coordinator
        coordinator.parent = self
        view.onScrollView = { coordinator.attach($0) }
        return view
    }

    func updateUIView(_ view: HookView, context: Context) {
        context.coordinator.parent = self
    }

    static func dismantleUIView(_ view: HookView, coordinator: Coordinator) {
        view.onScrollView = nil
        coordinator.detach()
    }

    final class HookView: UIView {
        var onScrollView: ((UIScrollView) -> Void)?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard window != nil else { return }
            var ancestor = superview
            while let view = ancestor {
                if let scrollView = view as? UIScrollView {
                    onScrollView?(scrollView)
                    return
                }
                ancestor = view.superview
            }
        }
    }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: PlanningScrollHook?
        private weak var scrollView: UIScrollView?
        private var pinch: UIPinchGestureRecognizer?
        private var observations: [NSKeyValueObservation] = []
        private var startZoom = 1.0
        private var gesture = PlanningPullGesture()
        private var contentWidth: CGFloat = 0
        /// Zoom de la dernière mise en page.
        private var layoutZoom: Double?
        /// Centre visible, en fraction de la largeur du contenu.
        private var center: CGFloat = 0.5

        func attach(_ target: UIScrollView) {
            guard scrollView !== target else { return }
            detach()
            scrollView = target
            let pan = target.panGestureRecognizer
            pan.addTarget(self, action: #selector(panned(_:)))
            // Souris ou pavé tactile : glisser en maintenant le bouton fait aussi défiler.
            let pointer = NSNumber(value: UITouch.TouchType.indirectPointer.rawValue)
            if !pan.allowedTouchTypes.contains(pointer) { pan.allowedTouchTypes.append(pointer) }
            let recognizer = UIPinchGestureRecognizer(target: self, action: #selector(pinched(_:)))
            recognizer.delegate = self
            target.addGestureRecognizer(recognizer)
            pinch = recognizer
            contentWidth = target.contentSize.width
            layoutZoom = parent?.zoom
            observations = [
                target.observe(\.contentOffset) { [weak self] _, _ in
                    MainActor.assumeIsolated { self?.offsetChanged() }
                },
                target.observe(\.contentSize) { [weak self] _, _ in
                    MainActor.assumeIsolated { self?.sizeChanged() }
                },
            ]
        }

        func detach() {
            observations.forEach { $0.invalidate() }
            observations = []
            if let pinch { scrollView?.removeGestureRecognizer(pinch) }
            scrollView?.panGestureRecognizer.removeTarget(self, action: nil)
            pinch = nil
            scrollView = nil
        }

        private func offsetChanged() {
            guard let scrollView, contentWidth > 0, scrollView.contentSize.width == contentWidth else { return }
            center = (scrollView.contentOffset.x + scrollView.bounds.width / 2) / contentWidth
        }

        /// Colonnes élargies ou resserrées par le zoom : le centre visible reste en place. Les autres changements de
        /// largeur (première mise en page, rotation) gardent la position choisie par SwiftUI.
        private func sizeChanged() {
            guard let scrollView else { return }
            let width = scrollView.contentSize.width
            guard width != contentWidth else { return }
            let previous = contentWidth
            contentWidth = width
            guard previous > 0, width > 0, let zoom = parent?.zoom, zoom != layoutZoom else { return }
            layoutZoom = zoom
            let fraction = center
            restore(fraction)
            // SwiftUI peut replacer le contenu après sa mise en page.
            DispatchQueue.main.async { [weak self] in
                guard let self, self.contentWidth == width else { return }
                self.restore(fraction)
            }
        }

        private func restore(_ fraction: CGFloat) {
            guard let scrollView else { return }
            let visible = scrollView.bounds.width
            let offset = min(max(0, contentWidth - visible), max(0, fraction * contentWidth - visible / 2))
            if abs(scrollView.contentOffset.x - offset) > 0.5 { scrollView.contentOffset.x = offset }
            center = fraction
        }

        @objc private func pinched(_ recognizer: UIPinchGestureRecognizer) {
            guard let parent else { return }
            gesture.pinch()
            switch recognizer.state {
            case .began: startZoom = parent.zoom
            case .changed, .ended: parent.zoom = PlanningZoom.clamp(startZoom * Double(recognizer.scale))
            case .cancelled, .failed: break
            default: break
            }
        }

        @objc private func panned(_ recognizer: UIPanGestureRecognizer) {
            guard let parent, let scrollView else { return }
            let translation = recognizer.translation(in: scrollView.window)
            switch recognizer.state {
            case .began:
                let y = recognizer.location(in: scrollView).y - translation.y - headerTop
                gesture.panBegan(inHeader: (0...parent.headerHeight).contains(y), offset: min(max(0, scrollView.contentOffset.x), maxOffset))
            case .ended:
                let direction = gesture.end(translation: translation.x, maxOffset: maxOffset)
                if direction != 0 { parent.onPull(direction) }
            default: break
            }
        }

        /// Position de l'en-tête collant dans le tableau : haut visible de la page (`PlanningTableStyle.stickyOffset`).
        private var headerTop: CGFloat {
            guard let parent, parent.stickyHeader, let scrollView else { return 0 }
            var ancestor = scrollView.superview
            while let view = ancestor {
                if let page = view as? UIScrollView {
                    let top = CGPoint(x: 0, y: page.bounds.minY + page.adjustedContentInset.top)
                    return max(0, page.convert(top, to: scrollView).y)
                }
                ancestor = view.superview
            }
            return 0
        }

        private var maxOffset: CGFloat {
            guard let scrollView else { return 0 }
            return max(0, scrollView.contentSize.width - scrollView.bounds.width)
        }

        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive event: UIEvent) -> Bool {
            // Aucun doigt n'était encore posé : nouveau geste.
            if (event.allTouches ?? []).allSatisfy({ $0.phase == .began }) { gesture.touchesBegan() }
            return true
        }

        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            // Le pincement n'attend pas le défilement, mais annule le toucher des cases.
            other is UIPanGestureRecognizer && other.view is UIScrollView
        }
    }
}
