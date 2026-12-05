import SwiftUI

/// Aide du formulaire de connexion (texte de référence : `native/shared/sign-in-help.md`).
struct SignInHelpSheet: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.l) {
                    section("Trouver ton établissement") {
                        paragraph("Tape le nom de ta ville ou son code postal, puis choisis ton collège ou ton lycée dans la liste. Il est classé du plus proche au plus éloigné.")
                    }

                    section("ENT, ÉduConnect ou identifiant Pronote ?") {
                        paragraph("Si tu ouvres d’habitude Pronote depuis l’ENT ou avec ÉduConnect, choisis « Se connecter avec l’ENT ou ÉduConnect » et utilise les mêmes identifiants : la page de connexion de ton ENT s’affiche dans l’app. L’app ne voit pas ce que tu y tapes.")
                        paragraph("Si ton établissement t’a donné un identifiant et un mot de passe Pronote, choisis « J’ai un identifiant Pronote ».")
                    }

                    section("Le code de l’établissement") {
                        paragraph("Si ton établissement n’apparaît pas dans la liste, tu peux saisir son code. Si tu passes d’habitude par l’ENT pour ouvrir Pronote, voici comment le trouver :")
                        step(1, "Connecte-toi à l’ENT comme d’habitude, depuis un navigateur.")
                        step(2, "Ouvre Pronote depuis l’ENT.")
                        step(3, "Regarde l’adresse de la page Pronote. Sur téléphone, touche la barre d’adresse pour l’afficher en entier. Elle ressemble à :")
                        Text(verbatim: "https://abcd1234.index-education.net/pronote/eleve.html")
                            .font(.callout.monospaced())
                            .foregroundStyle(Theme.text)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(Spacing.s)
                            .background(Theme.background, in: RoundedRectangle(cornerRadius: Radius.control))
                        step(4, "Le code est la partie avant « .index-education.net », ici abcd1234. Tu peux aussi coller l’adresse entière.")
                    }

                    section("Élève ou Parent") {
                        paragraph("Choisis Élève pour le compte de l’élève, Parent pour celui d’un responsable. Chaque compte a ses propres identifiants.")
                    }

                    Button("J’ai compris") { dismiss() }
                        .buttonStyle(PrimaryButtonStyle())
                }
                .padding(Spacing.l)
                .frame(maxWidth: Spacing.readable)
                .frame(maxWidth: .infinity)
            }
            .background(Theme.surface)
            .navigationTitle("Se connecter à Pronote")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Fermer") { dismiss() } }
            }
        }
        .presentationDetents([.large])
    }

    private func section(_ title: String, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(title).font(.headline).foregroundStyle(Theme.text).accessibilityAddTraits(.isHeader)
            content()
        }
    }

    private func paragraph(_ text: String) -> some View {
        Text(text).font(.subheadline).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true)
    }

    private func step(_ number: Int, _ text: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
            Text("\(number)")
                .font(.caption.weight(.bold))
                .foregroundStyle(Theme.violet)
                .frame(width: 24, height: 24)
                .background(Theme.violetTrack, in: Circle())
                .accessibilityHidden(true)
            Text(text).font(.subheadline).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Étape \(number) : \(text)")
    }
}
