import SwiftUI

/// Écran de connexion plein écran, affiché tant qu'aucune connexion Pronote n'est active : recherche de l'établissement
/// (ville, « Autour de moi » ou code), puis écran de l'établissement (ENT ou identifiant Pronote).
/// Textes de référence : `native/shared/sign-in-help.md`.
struct SignInView: View {
    let pronote: PronoteSession
    @State private var search: SchoolSearchModel
    @State private var stage: Stage = .search
    @State private var accountType: PronoteAccountType = .student
    @State private var remember = true
    @State private var showHelp = false
    @State private var prefilled = false

    enum Stage: Equatable {
        case search
        /// « Je connais le code de l'établissement » : champ actuel, puis même parcours.
        case manual
        case school(ChosenSchool)
    }

    init(pronote: PronoteSession) {
        self.pronote = pronote
        _search = State(initialValue: SchoolSearchModel(directory: pronote.directory))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.l) {
                switch stage {
                case .search:
                    SchoolSearchSection(search: search, showHelp: $showHelp, choose: choose, enterCode: { stage = .manual })
                case .manual:
                    ManualSchoolSection(showHelp: $showHelp, accountType: accountType, back: { stage = .search }) { chosen in
                        if let account = chosen.account { accountType = account }
                        stage = .school(chosen)
                    }
                case .school(let chosen):
                    SchoolSignInSection(pronote: pronote, school: chosen, accountType: $accountType, remember: $remember,
                                        showHelp: $showHelp, changeSchool: { stage = .search })
                        .id(chosen.id)
                }

                Button("Continuer sans Pronote") { pronote.useLocally() }
                    .buttonStyle(SecondaryButtonStyle())
                    .disabled(pronote.isWorking)

                if let message = pronote.errorMessage, !pronote.isWorking {
                    Label(message, systemImage: "exclamationmark.circle")
                        .font(.subheadline)
                        .foregroundStyle(Theme.danger)
                        .panel(fill: Theme.dangerSoft)
                        .accessibilityLabel("Erreur : \(message)")
                }
            }
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.l)
            .frame(maxWidth: 520)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Theme.background)
        .sheet(isPresented: $showHelp) { SignInHelpSheet() }
        .onAppear(perform: prefill)
        .onDisappear { search.cancel() }
        .onChange(of: pronote.errorMessage) { _, message in
            if let message { AccessibilityNotification.Announcement(message).post() }
        }
    }

    /// Établissement mémorisé : l'écran s'ouvre directement dessus (« Se reconnecter avec l'ENT » pour un compte ENT).
    private func prefill() {
        guard !prefilled else { return }
        prefilled = true
        guard let school = pronote.school else { return }
        accountType = school.account
        if school.method == .ent, let keep = school.keepSession { remember = keep }
        stage = .school(.remembered(school))
    }

    private func choose(_ listing: SchoolListing) {
        guard let chosen = ChosenSchool.listing(listing) else { return }
        pronote.dismissError()
        stage = .school(chosen)
    }
}

/// En-tête commun : marque, titre et sous-titre.
private struct SignInHeader: View {
    let title: String
    let subtitle: String?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            BrandMark(size: 56)
                .padding(.bottom, Spacing.xs)
            Text(title)
                .font(.largeTitle.weight(.bold))
                .foregroundStyle(Theme.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            if let subtitle {
                Text(subtitle).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// Lien textuel violet, cible tactile de 44 points.
struct SignInLink: View {
    let title: String
    var hint: String = ""
    let action: () -> Void

    var body: some View {
        Button(title, action: action)
            .font(.body.weight(.semibold))
            .foregroundStyle(Theme.violet)
            .frame(minHeight: 44)
            .multilineTextAlignment(.leading)
            .accessibilityHint(hint)
    }
}

// MARK: - Ton établissement

private struct SchoolSearchSection: View {
    @Bindable var search: SchoolSearchModel
    @Binding var showHelp: Bool
    let choose: (SchoolListing) -> Void
    let enterCode: () -> Void
    @State private var cityText = ""
    @FocusState private var focus: Field?

    private enum Field { case city, filter }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.l) {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                SignInHeader(title: "Connexion", subtitle: "Cherche ta ville pour trouver ton collège ou ton lycée.")
                SignInLink(title: "En savoir plus", hint: "Trouver ton établissement, et quels identifiants utiliser") { showHelp = true }
            }

            VStack(alignment: .leading, spacing: Spacing.s) {
                LabeledField(title: "Ville ou code postal") {
                    HStack(spacing: Spacing.xs) {
                        TextField("Exemple : Rennes", text: $cityText)
                            .accessibilityLabel("Ville ou code postal")
                            .accessibilityIdentifier("school-city")
                            .textContentType(.addressCity)
                            .autocorrectionDisabled()
                            .focused($focus, equals: .city)
                            .submitLabel(.search)
                        if search.searchingCities {
                            ProgressView().accessibilityLabel("Recherche en cours")
                        }
                    }
                }
                .onChange(of: cityText) { _, text in search.cityTextChanged(text) }

                Button(action: search.locate) {
                    HStack(spacing: Spacing.xs) {
                        if search.locating { ProgressView() } else { Image(systemName: "location").accessibilityHidden(true) }
                        Text("Autour de moi")
                    }
                }
                .buttonStyle(TintedButtonStyle())
                .disabled(search.locating)
                .accessibilityHint("Cherche les établissements proches de ta position approximative")

                if let message = search.locationMessage {
                    Text(message).font(.footnote).foregroundStyle(Theme.textSecondary)
                }

                if !search.cities.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(search.cities) { city in
                            Button {
                                focus = nil
                                cityText = search.choose(city)
                            } label: {
                                HStack {
                                    Text(city.label).foregroundStyle(Theme.text).multilineTextAlignment(.leading)
                                    Spacer(minLength: Spacing.xs)
                                    Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Theme.textMuted).accessibilityHidden(true)
                                }
                                .padding(.horizontal, Spacing.s)
                                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            if city.id != search.cities.last?.id { Divider() }
                        }
                    }
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: Radius.control))
                    .overlay(RoundedRectangle(cornerRadius: Radius.control).strokeBorder(Theme.border))
                }
            }

            if let error = search.errorMessage {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    Label(error, systemImage: "wifi.exclamationmark")
                        .font(.subheadline)
                        .foregroundStyle(Theme.danger)
                    if search.area != nil {
                        SignInLink(title: "Réessayer", action: search.retry)
                    }
                }
                .panel(fill: Theme.dangerSoft)
            }

            if let area = search.area {
                schoolList(area)
            }

            SignInLink(title: "Je connais le code de l’établissement", hint: "Saisir le code ou l’adresse de l’établissement", action: enterCode)
        }
    }

    @ViewBuilder private func schoolList(_ area: SchoolSearchModel.Area) -> some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(area.title)
                .font(.sectionTitle)
                .foregroundStyle(Theme.text)
                .accessibilityAddTraits(.isHeader)
            if search.loadingSchools {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .accessibilityLabel("Recherche des établissements")
            } else if search.isEmpty {
                Text("Aucun établissement trouvé autour de cette ville.").foregroundStyle(Theme.textSecondary)
            } else if !search.schools.isEmpty {
                LabeledField(title: "Filtrer par nom") {
                    TextField("Filtrer par nom", text: $search.filter)
                        .accessibilityLabel("Filtrer par nom")
                        .accessibilityIdentifier("school-filter")
                        .autocorrectionDisabled()
                        .focused($focus, equals: .filter)
                        .submitLabel(.done)
                }
                LazyVStack(spacing: Spacing.xs) {
                    ForEach(search.filteredSchools) { listing in
                        SchoolRow(listing: listing) {
                            focus = nil
                            choose(listing)
                        }
                    }
                }
            }
        }
    }
}

private struct SchoolRow: View {
    let listing: SchoolListing
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Spacing.s) {
                VStack(alignment: .leading, spacing: Spacing.xxs) {
                    Text(listing.name)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(listing.supported ? Theme.text : Theme.textMuted)
                        .multilineTextAlignment(.leading)
                    Text(listing.detail).font(.footnote).foregroundStyle(Theme.textSecondary)
                    if !listing.supported {
                        Text("Non pris en charge par Méthodolo J").font(.footnote.weight(.semibold)).foregroundStyle(Theme.textSecondary)
                    }
                }
                Spacer(minLength: Spacing.xs)
                if listing.supported {
                    Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Theme.textMuted).accessibilityHidden(true)
                }
            }
            .padding(Spacing.s)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .background(listing.supported ? Theme.surface : Theme.background, in: RoundedRectangle(cornerRadius: Radius.control))
            .overlay(RoundedRectangle(cornerRadius: Radius.control).strokeBorder(Theme.border))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!listing.supported)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(([listing.name, listing.detail] + (listing.supported ? [] : ["Non pris en charge par Méthodolo J"])).joined(separator: ", "))
    }
}

// MARK: - Code de l'établissement

private struct ManualSchoolSection: View {
    @Binding var showHelp: Bool
    let accountType: PronoteAccountType
    let back: () -> Void
    let proceed: (ChosenSchool) -> Void
    @State private var input = ""
    @State private var error: String?
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.l) {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                SignInHeader(title: "Connexion", subtitle: nil)
                SignInLink(title: "Changer d’établissement", hint: "Revenir à la recherche par ville", action: back)
                SignInLink(title: "En savoir plus", hint: "Où trouver le code de l’établissement") { showHelp = true }
            }
            VStack(alignment: .leading, spacing: Spacing.m) {
                LabeledField(title: "Code ou adresse de l’établissement") {
                    TextField("Exemple : abcd1234", text: $input)
                        .accessibilityLabel("Code ou adresse de l’établissement")
                        .accessibilityIdentifier("school-code")
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($focused)
                        .submitLabel(.next)
                        .onSubmit(submit)
                }
                if let error {
                    Label(error, systemImage: "exclamationmark.circle")
                        .font(.subheadline)
                        .foregroundStyle(Theme.danger)
                        .panel(fill: Theme.dangerSoft)
                        .accessibilityLabel("Erreur : \(error)")
                }
                Button("Continuer", action: submit)
                    .buttonStyle(PrimaryButtonStyle())
                    .disabled(input.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
    }

    private func submit() {
        do {
            let chosen = try ChosenSchool.manual(input, account: accountType)
            error = nil
            focused = false
            proceed(chosen)
        } catch {
            let message = (error as? PronoteFailure)?.message ?? "Indique le code ou l’adresse de ton établissement."
            self.error = message
            AccessibilityNotification.Announcement(message).post()
        }
    }
}

struct LabeledField<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.text)
            content.inputField(fill: Theme.surface)
        }
    }
}
