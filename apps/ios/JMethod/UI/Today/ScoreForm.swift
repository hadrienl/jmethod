import SwiftUI

/// Autoévaluation 0–100 (`ScoreModal.tsx`) avec aperçu de la replanification, poussée dans la fiche de séance (§8.1, point 5).
/// La validation est confiée à la fiche, qui enchaîne sur la séance suivante (§8.2).
struct ScoreForm: View {
    let app: AppModel
    let revisionId: String
    /// nil : J0, validé sans note.
    let onValidate: (Int?) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize
    /// nil tant que l’élève n’a pas choisi de note.
    @State private var score: Int?
    @State private var submitted = false

    var body: some View {
        Group {
            if let revision = app.document.revisions.first(where: { $0.id == revisionId }),
               let course = app.course(id: revision.courseId) {
                content(revision: revision, course: course, subject: app.subject(id: course.subjectId))
            } else {
                ContentUnavailableView("Séance introuvable", systemImage: "questionmark.circle", description: Text("Cette séance n’existe plus."))
            }
        }
        .navigationTitle("Faire le point")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func content(revision: Revision, course: Course, subject: Subject?) -> some View {
        let settings = app.document.settings
        let expected = ExpectedLevel.of(revision)
        let preview: ScorePreview? = if let score, let expected {
            ScorePreview(score: score, sensitivity: settings.sensitivity, emergencyThreshold: settings.emergencyThreshold, expected: expected)
        } else { nil }
        let adaptive = app.document.programmes.first { $0.id == revision.programmeId }.map { $0.adaptiveEnabled && !$0.needsReview } ?? true
        let phaseColors = Theme.phase(revision.phase)
        let toneColors = preview.map { Theme.previewColors($0.tone) }

        return ScrollView {
            VStack(alignment: .leading, spacing: Spacing.l) {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    FlowRow {
                        HStack(spacing: Spacing.xxs + 2) {
                            SubjectDot(color: subject?.color ?? "#94A3B8", size: 8)
                            Text(subject?.name ?? "Matière")
                        }
                        .font(.tagLabel)
                        .foregroundStyle(Theme.textSecondary)
                        .padding(.horizontal, Spacing.xs)
                        .padding(.vertical, Spacing.xxs)
                        .background(Theme.background, in: RoundedRectangle(cornerRadius: Radius.tag, style: .continuous))
                        .accessibilityElement(children: .combine)
                        Tag(text: "\(revision.phaseLabel) · \(revision.stepLabel)", foreground: phaseColors.text, background: phaseColors.background)
                    }
                    Text("\(RevisionProgrammes.references(revision, courses: app.document.courses)) : \(course.title)").font(.title2.weight(.bold)).foregroundStyle(Theme.text)
                        .accessibilityAddTraits(.isHeader)
                    Text("Chapitre : \(course.chapter)").font(.subheadline).foregroundStyle(Theme.textSecondary)
                }

                VStack(spacing: Spacing.m) {
                    VStack(spacing: Spacing.xxs) {
                        Text(expected == nil ? "Pas de note à J0" : "De quoi te souviens-tu sans regarder ton cours ?").font(.headline).foregroundStyle(Theme.text)
                        Text(ExpectedLevel.hint(revision, adaptive: adaptive))
                            .font(.footnote).foregroundStyle(Theme.textSecondary)
                    }
                    .multilineTextAlignment(.center)
                    if let expected {
                        HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                            Text(score.map(String.init) ?? "—")
                                .font(.system(size: 56, weight: .bold, design: .rounded))
                                .monospacedDigit()
                                .foregroundStyle(preview.map { Theme.scoreColor($0.band) } ?? Theme.textMuted)
                                .contentTransition(.numericText(value: Double(score ?? 0)))
                            Text("/ 100").font(.title3.weight(.semibold)).foregroundStyle(Theme.textMuted)
                        }
                        .accessibilityHidden(true)
                        VStack(spacing: 0) {
                            Slider(value: Binding(get: { Double(score ?? 0) }, set: { score = Int($0.rounded()) }), in: 0...100)
                                .tint(score == nil ? Theme.textMuted : Theme.violet)
                                // Élément propre : une seule action de réglage, sans celle du curseur natif.
                                .accessibilityElement(children: .ignore)
                                .accessibilityLabel("Ton niveau de mémorisation sur 100")
                                .accessibilityValue("\(score.map { "\($0) sur 100" } ?? "Aucune note choisie"), niveau attendu \(expected) sur 100")
                                .accessibilityAdjustableAction { direction in
                                    switch direction {
                                    case .increment: score = min(100, (score ?? 0) + 1)
                                    case .decrement: score = max(0, (score ?? 0) - 1)
                                    @unknown default: break
                                    }
                                }
                            ExpectedMarker(expected: expected)
                        }
                        let columns = typeSize.isAccessibilitySize ? 2 : Constants.scorePresets.count
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Spacing.xs), count: columns), spacing: Spacing.xs) {
                            ForEach(Constants.scorePresets) { preset in
                                let selected = score == preset.value
                                Button { score = preset.value } label: {
                                    VStack(spacing: 2) {
                                        Text("\(preset.value)").font(.subheadline.weight(.bold)).monospacedDigit()
                                        Text(preset.sub).font(.caption2).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.center)
                                    }
                                    .foregroundStyle(selected ? Theme.violetDeep : Theme.textSecondary)
                                    .frame(maxWidth: .infinity, minHeight: 52)
                                    .padding(.horizontal, 2)
                                    .background(selected ? Theme.violetTrack : Theme.surface, in: RoundedRectangle(cornerRadius: Radius.control, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: Radius.control, style: .continuous)
                                        .strokeBorder(selected ? Theme.violet : Theme.border, lineWidth: selected ? 1.5 : 1))
                                    .contentShape(RoundedRectangle(cornerRadius: Radius.control, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("\(preset.value) sur 100, \(preset.sub)")
                                .accessibilityAddTraits(selected ? .isSelected : [])
                            }
                        }
                    }
                }
                .panel(padding: Spacing.m)

                if expected != nil {
                    HStack(alignment: .top, spacing: Spacing.s) {
                        Image(systemName: preview.map { icon($0.tone) } ?? "hand.draw").font(.body.weight(.semibold)).foregroundStyle(toneColors?.text ?? Theme.textSecondary).accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: Spacing.xxs) {
                            Text(preview.map { adaptive ? $0.title : "Dates conservées" } ?? "Choisis ta note").font(.subheadline.weight(.semibold))
                            Text(preview.map { adaptive ? $0.description : "La séance sera validée avec ce score, sans déplacer les suivantes ni ajouter de rattrapage." } ?? "Place le curseur sur ce dont tu te souvenais avant de relire.").font(.footnote)
                        }
                        .foregroundStyle(toneColors?.text ?? Theme.textSecondary)
                    }
                    .panel(padding: Spacing.m, fill: toneColors?.background ?? Theme.background)
                    .accessibilityElement(children: .combine)
                }

                Button {
                    // Une seule validation, même sur un double toucher.
                    guard !submitted else { return }
                    submitted = true
                    onValidate(score)
                } label: {
                    Label(expected == nil ? "Valider la séance" : "Valider la révision", systemImage: "checkmark")
                }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(submitted || (expected != nil && score == nil) || revision.status == .completed)
            }
            .padding(.horizontal, Spacing.screen)
            .padding(.top, Spacing.xs)
            .padding(.bottom, Spacing.l)
        }
        .background(Theme.surface)
        .sensoryFeedback(.selection, trigger: score)
    }

    private func icon(_ tone: ScorePreview.Tone) -> String {
        switch tone {
        case .emergency: "exclamationmark.triangle"
        case .shortened: "chart.line.downtrend.xyaxis"
        case .exact: "scope"
        case .expanded: "chart.line.uptrend.xyaxis"
        }
    }
}

/// Repère du niveau attendu sous le curseur, aligné sur sa position (rail entre les demi-largeurs du bouton).
private struct ExpectedMarker: View {
    let expected: Int
    @State private var labelWidth: CGFloat = 0
    /// Demi-largeur du bouton du curseur : il s’est élargi avec iOS 26.
    private var thumbInset: CGFloat { if #available(iOS 26, *) { 19 } else { 14 } }

    var body: some View {
        GeometryReader { proxy in
            let inset = thumbInset
            let x = inset + (proxy.size.width - 2 * inset) * CGFloat(expected) / 100
            Capsule().fill(Theme.textSecondary).frame(width: 2, height: 8).position(x: x, y: 4)
            Text("Attendu : \(expected)")
                .font(.caption.monospacedDigit())
                .foregroundStyle(Theme.textSecondary)
                .fixedSize()
                .background(GeometryReader { label in Color.clear.onAppear { labelWidth = label.size.width } })
                .position(x: min(max(x, labelWidth / 2), proxy.size.width - labelWidth / 2), y: 20)
        }
        .frame(height: 30)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityHidden(true)
    }
}
