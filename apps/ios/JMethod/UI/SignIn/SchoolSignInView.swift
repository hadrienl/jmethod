import SwiftUI

/// Écran de l'établissement choisi : `infoMobileApp.json` lu dès l'ouverture (nom, espaces, ENT), puis
/// « Se connecter avec l'ENT ou ÉduConnect » en principal et « J'ai un identifiant Pronote » en secondaire,
/// ou le formulaire Pronote seul si l'établissement n'a pas d'ENT (`school-directory.md`, choix du parcours).
struct SchoolSignInSection: View {
    let pronote: PronoteSession
    let school: ChosenSchool
    @Binding var accountType: PronoteAccountType
    @Binding var remember: Bool
    @Binding var showHelp: Bool
    let changeSchool: () -> Void
    @State private var info: SchoolInstanceInfo?
    @State private var loadingInfo = true
    @State private var showNativeForm = false
    /// Élève ou Parent choisi par l'utilisateur, imposé par l'adresse ou mémorisé : rien n'est présélectionné sinon.
    @State private var accountChosen = false

    private var name: String { info?.name ?? school.name }
    private var accounts: [PronoteAccountType] {
        guard let info else { return PronoteAccountType.allCases }
        return info.accounts
    }
    /// Deux espaces ouverts et aucun choix : la connexion attend Élève ou Parent.
    private var needsAccount: Bool { accounts.count > 1 && !accountChosen }
    private var accountSelection: Binding<PronoteAccountType?> {
        Binding(get: { accountChosen ? accountType : nil }, set: { value in
            guard let value else { return }
            accountType = value
            accountChosen = true
        })
    }
    private var route: SchoolSignInRoute { school.root == nil ? .pronoteOnly : .forENT(info?.ent) }

    /// Compte ENT mémorisé pour cet établissement (jeton refusé) : « Se reconnecter avec l'ENT ».
    private var reconnecting: Bool {
        guard let saved = pronote.school, saved.method == .ent else { return false }
        return PronoteSession.root(of: saved) == school.root
    }

    /// Le formulaire Pronote se préremplit seulement pour l'établissement mémorisé : un mot de passe enregistré
    /// ne part jamais vers un autre établissement.
    private var isRememberedSchool: Bool {
        guard let saved = pronote.school else { return false }
        return school.root.map { PronoteSession.root(of: saved) == $0 } ?? (saved.input == school.input)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.l) {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                BrandMark(size: 56)
                    .padding(.bottom, Spacing.xs)
                Text(name)
                    .font(.title.weight(.bold))
                    .foregroundStyle(Theme.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                SignInLink(title: "Changer d’établissement", hint: "Revenir à la recherche par ville", action: changeSchool)
                    .disabled(pronote.isWorking)
                SignInLink(title: "En savoir plus", hint: "ENT, ÉduConnect ou identifiant Pronote") { showHelp = true }
            }

            if loadingInfo {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .accessibilityLabel("Chargement")
            } else {
                if accounts.count > 1 {
                    VStack(alignment: .leading, spacing: Spacing.xs) {
                        Text("Type de compte").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.text)
                        Picker("Type de compte", selection: accountSelection) {
                            ForEach(accounts, id: \.self) { Text($0.label).tag(Optional($0)) }
                        }
                        .pickerStyle(.segmented)
                        .frame(minHeight: 44)
                        .disabled(pronote.isWorking)
                        if needsAccount {
                            Text(Self.chooseAccount)
                                .font(.footnote)
                                .foregroundStyle(Theme.textSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }

                switch route {
                case .entFirst: entChoice
                case .pronoteOnly: NativeSignInForm(pronote: pronote, school: school, name: name, accountType: accountType,
                                                    needsAccount: needsAccount, remember: $remember, prefill: isRememberedSchool)
                }
            }
        }
        .task(id: school.id) { await loadInfo() }
        .onAppear {
            // Compte Pronote mémorisé : le formulaire est déplié, comme avant.
            if let saved = pronote.school, saved.method == .pronote, isRememberedSchool { showNativeForm = true }
        }
    }

    @ViewBuilder private var entChoice: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Button {
                guard let root = school.root, !needsAccount else { return }
                pronote.signInWithENT(root: root, account: accountType, name: name, remember: remember)
            } label: {
                HStack(spacing: Spacing.s) {
                    if pronote.isWorking && pronote.attemptMethod == .ent { ProgressView().tint(.white) }
                    Text(reconnecting ? "Se reconnecter avec l’ENT" : "Se connecter avec l’ENT ou ÉduConnect")
                }
            }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(pronote.isWorking || needsAccount)
            Text("Utilise les identifiants que tu tapes d’habitude pour ouvrir l’ENT ou ÉduConnect.")
                .font(.footnote)
                .foregroundStyle(Theme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }

        if !showNativeForm {
            RememberToggle(remember: $remember, ent: true)
        }

        Button {
            withAnimation(.easeOut(duration: 0.2)) { showNativeForm.toggle() }
        } label: {
            HStack(spacing: Spacing.xs) {
                Text("J’ai un identifiant Pronote")
                Image(systemName: showNativeForm ? "chevron.up" : "chevron.down").font(.footnote).accessibilityHidden(true)
            }
        }
        .buttonStyle(SecondaryButtonStyle())
        .accessibilityValue(showNativeForm ? "Formulaire affiché" : "Formulaire masqué")
        .disabled(pronote.isWorking)

        if showNativeForm {
            NativeSignInForm(pronote: pronote, school: school, name: name, accountType: accountType,
                             needsAccount: needsAccount, remember: $remember, prefill: isRememberedSchool)
        }
    }

    static let chooseAccount = "Choisis Élève ou Parent pour te connecter."

    private func loadInfo() async {
        guard let root = school.root else {
            loadingInfo = false
            return
        }
        loadingInfo = true
        // Réseau ou réponse illisible : infos inconnues, l'établissement reste utilisable (ENT proposé).
        let read = try? await pronote.directory.info(root: root)
        guard !Task.isCancelled else { return }
        info = read
        if let read, !read.accounts.contains(accountType), let first = read.accounts.first { accountType = first }
        // Choix déjà fait : établissement mémorisé (son espace), ou espace imposé par l'adresse.
        if let saved = pronote.school, isRememberedSchool, accounts.contains(saved.account) {
            accountType = saved.account
            accountChosen = true
        }
        if let forced = school.account, info?.accounts.contains(forced) ?? true {
            accountType = forced
            accountChosen = true
        }
        loadingInfo = false
    }
}

/// « Rester connecté », commun aux deux parcours.
private struct RememberToggle: View {
    @Binding var remember: Bool
    let ent: Bool

    private var explanation: String? {
        if ent {
            return remember ? "Ta connexion à l’ENT est gardée sur cet appareil pour te reconnecter automatiquement." : nil
        }
        return remember
            ? "Ton identifiant et ton mot de passe sont enregistrés de façon chiffrée, uniquement sur cet iPhone, pour te reconnecter automatiquement."
            : "Ton mot de passe ne sera pas enregistré, et celui déjà enregistré sera effacé : il faudra le saisir de nouveau si Pronote te déconnecte."
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Toggle("Rester connecté", isOn: $remember)
                .font(.body.weight(.semibold))
                .tint(Theme.violet)
                .frame(minHeight: 44)
            if let explanation {
                Text(explanation)
                    .font(.footnote)
                    .foregroundStyle(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// Formulaire Pronote actuel (identifiant et mot de passe Pronote, page officielle masquée).
private struct NativeSignInForm: View {
    let pronote: PronoteSession
    let school: ChosenSchool
    let name: String
    let accountType: PronoteAccountType
    /// Élève ou Parent pas encore choisi : « Se connecter » reste inactif.
    let needsAccount: Bool
    @Binding var remember: Bool
    let prefill: Bool
    @State private var username = ""
    @State private var password = PasswordFieldState()
    @State private var showPassword = false
    @FocusState private var focus: Field?

    private enum Field { case username, password }

    private var canSubmit: Bool {
        !pronote.isWorking && !needsAccount && !username.trimmingCharacters(in: .whitespaces).isEmpty && !password.isEmpty
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            Text("Utilise ton identifiant et ton mot de passe Pronote, pas ceux d’ÉduConnect.")
                .foregroundStyle(Theme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)

            LabeledField(title: "Identifiant") {
                TextField("Identifiant", text: $username)
                    .accessibilityLabel("Identifiant")
                    .textContentType(.username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($focus, equals: .username)
                    .submitLabel(.next)
                    .onSubmit { focus = .password }
            }

            LabeledField(title: "Mot de passe") {
                HStack(spacing: 8) {
                    Group {
                        // Un mot de passe enregistré n'est jamais affiché en clair.
                        if showPassword && password.canReveal {
                            TextField("Mot de passe", text: passwordBinding)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        } else {
                            SecureField("Mot de passe", text: passwordBinding)
                        }
                    }
                    .textContentType(.password)
                    .focused($focus, equals: .password)
                    .submitLabel(.go)
                    .onSubmit(submit)
                    .accessibilityLabel("Mot de passe")
                    if password.canReveal {
                        Button { showPassword.toggle() } label: {
                            Image(systemName: showPassword ? "eye.slash" : "eye")
                                .foregroundStyle(Theme.textSecondary)
                                .frame(width: 44, height: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(showPassword ? "Masquer le mot de passe" : "Afficher le mot de passe")
                    }
                }
            }

            RememberToggle(remember: $remember, ent: false)

            Button(action: submit) {
                HStack(spacing: Spacing.s) {
                    if pronote.isWorking && pronote.attemptMethod == .pronote { ProgressView().tint(.white) }
                    Text(pronote.isWorking && pronote.attemptMethod == .pronote ? pronote.phase.progressLabel : "Se connecter")
                }
            }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(!canSubmit)
        }
        .onAppear(perform: fill)
        .onChange(of: pronote.savedLogin) { _, _ in fill() }
    }

    private var passwordBinding: Binding<String> {
        Binding(get: { password.text }, set: { password.edit($0) })
    }

    private func fill() {
        guard prefill, username.isEmpty, let login = pronote.savedLogin else { return }
        username = login.username
        if password.isEmpty, let saved = login.password {
            password.prefill(stored: saved)
            showPassword = false
        }
    }

    private func submit() {
        guard canSubmit else { return }
        focus = nil
        pronote.signIn(school: school.address(for: accountType), account: accountType, username: username,
                       password: password.text, remember: remember, name: name)
        password.clear()
        showPassword = false
    }
}
