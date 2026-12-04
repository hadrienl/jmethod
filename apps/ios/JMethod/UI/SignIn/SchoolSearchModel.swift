import Foundation
import Observation

/// Établissement choisi : dans la liste, par son code ou son adresse, ou mémorisé.
struct ChosenSchool: Equatable, Identifiable {
    /// Racine Pronote prise en charge (`https://<hôte>/pronote`), ou nil pour une adresse hors des règles de l'annuaire
    /// (formulaire Pronote seul).
    var root: String?
    /// Saisie de l'utilisateur (code, hôte ou adresse) ; vide pour un établissement de la liste.
    var input: String
    /// Nom affiché ; remplacé par `nomEtab` de `infoMobileApp.json` quand il est lisible.
    var name: String
    /// Espace imposé par l'adresse saisie (`parent.html`), ou nil.
    var account: PronoteAccountType?

    var id: String { root ?? input }

    /// Adresse donnée au formulaire Pronote : `<racine>/<page>` si la racine est connue, sinon la saisie.
    func address(for account: PronoteAccountType) -> String {
        root.map { SchoolDirectory.webPage(root: $0, account: account) } ?? input
    }

    static func listing(_ listing: SchoolListing) -> ChosenSchool? {
        guard let root = listing.root else { return nil }
        return ChosenSchool(root: root, input: "", name: listing.name, account: nil)
    }

    /// Code ou adresse tapés : même résolution que le formulaire Pronote ; erreur lisible si l'adresse est refusée.
    static func manual(_ text: String, account: PronoteAccountType) throws -> ChosenSchool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolved = PronoteURL.resolve(trimmed, account: account)
        guard !resolved.address.isEmpty else {
            throw PronoteFailure.invalid("url", "Indique le code ou l’adresse de ton établissement.")
        }
        let url = try PronoteURL.validated(resolved.address)
        guard PronoteURL.trustedPages.contains(url.lastPathComponent.lowercased()) else {
            throw PronoteFailure.invalid("url", "Cette adresse ne correspond pas à un espace Élève ou Parent.")
        }
        let page = url.lastPathComponent.lowercased()
        return ChosenSchool(root: SchoolDirectory.root(resolved.address), input: trimmed, name: url.host?.lowercased() ?? trimmed,
                            account: page == "parent.html" ? .parent : nil)
    }

    static func remembered(_ school: PronoteVault.School) -> ChosenSchool {
        let address = PronoteURL.resolve(school.input, account: school.account).address
        let host = URL(string: address)?.host?.lowercased()
        return ChosenSchool(root: PronoteSession.root(of: school), input: school.input,
                            name: school.name ?? host ?? school.input, account: nil)
    }
}

/// Écran « Ton établissement » : villes (géocodage IGN), « Autour de moi », établissements proches et filtre par nom.
/// Rien n'est journalisé ; seule la position arrondie au centième quitte l'appareil, vers l'annuaire.
@Observable
@MainActor
final class SchoolSearchModel {
    struct Area: Equatable {
        var title: String
        var latitude: Double
        var longitude: Double
    }

    private(set) var cities: [SchoolCity] = []
    private(set) var searchingCities = false
    private(set) var area: Area?
    private(set) var schools: [SchoolListing] = []
    private(set) var loadingSchools = false
    private(set) var locating = false
    /// Recherche impossible (réseau, délai, réponse illisible).
    private(set) var errorMessage: String?
    /// Position refusée ou indisponible.
    private(set) var locationMessage: String?
    var filter = ""

    @ObservationIgnored private let directory: any SchoolDirectoryService
    @ObservationIgnored private let makeLocator: @MainActor () -> any ApproximateLocating
    @ObservationIgnored private var locator: (any ApproximateLocating)?
    @ObservationIgnored private var cityTask: Task<Void, Never>?
    @ObservationIgnored private var schoolTask: Task<Void, Never>?
    @ObservationIgnored private var locationTask: Task<Void, Never>?
    /// Texte posé dans le champ après le choix d'une ville : il ne relance pas de recherche.
    @ObservationIgnored private var chosenCityText: String?

    init(directory: any SchoolDirectoryService, locator: @escaping @MainActor () -> any ApproximateLocating = { ApproximateLocation() }) {
        self.directory = directory
        self.makeLocator = locator
    }

    var filteredSchools: [SchoolListing] {
        filter.trimmingCharacters(in: .whitespaces).isEmpty ? schools : schools.filter { SchoolDirectory.matches(filter: filter, name: $0.name) }
    }

    /// Recherche aboutie sans aucun établissement.
    var isEmpty: Bool { area != nil && !loadingSchools && errorMessage == nil && schools.isEmpty }

    /// Frappe dans « Ville ou code postal » : recherche 350 ms après la dernière frappe, à partir de 3 caractères ;
    /// une nouvelle frappe annule la requête en cours.
    func cityTextChanged(_ text: String) {
        if let chosen = chosenCityText, chosen == text { return }
        chosenCityText = nil
        cityTask?.cancel()
        errorMessage = nil
        guard SchoolDirectory.isCityQueryReady(text) else {
            cities = []
            searchingCities = false
            return
        }
        searchingCities = true
        let directory = self.directory
        cityTask = Task { [weak self] in
            do {
                try await Task.sleep(for: SchoolDirectory.typingDelay)
                let found = try await directory.cities(matching: text)
                guard !Task.isCancelled, let self else { return }
                self.cities = found
                self.searchingCities = false
            } catch {
                guard !Task.isCancelled, let self else { return }
                self.cities = []
                self.searchingCities = false
                self.errorMessage = SchoolDirectoryError.message
            }
        }
    }

    /// Ville choisie : établissements autour de sa position. Renvoie le texte à afficher dans le champ.
    func choose(_ city: SchoolCity) -> String {
        cityTask?.cancel()
        cities = []
        searchingCities = false
        chosenCityText = city.name
        load(Area(title: "Établissements autour de \(city.name)", latitude: city.latitude, longitude: city.longitude))
        return city.name
    }

    /// « Autour de moi » : une seule lecture de la position approximative, à l'usage.
    func locate() {
        guard !locating else { return }
        locating = true
        locationMessage = nil
        errorMessage = nil
        let locator = self.locator ?? makeLocator()
        self.locator = locator
        locationTask = Task { [weak self] in
            let position = await locator.currentPosition()
            guard let self, !Task.isCancelled else { return }
            self.locating = false
            guard let position else {
                self.locationMessage = ApproximateLocation.refusedMessage
                return
            }
            self.cityTask?.cancel()
            self.cities = []
            self.searchingCities = false
            self.load(Area(title: "Établissements autour de toi", latitude: position.latitude, longitude: position.longitude))
        }
    }

    func retry() {
        if let area { load(area) }
    }

    func cancel() {
        cityTask?.cancel()
        schoolTask?.cancel()
        locationTask?.cancel()
        searchingCities = false
        loadingSchools = false
        locating = false
    }

    private func load(_ area: Area) {
        schoolTask?.cancel()
        self.area = area
        schools = []
        filter = ""
        errorMessage = nil
        loadingSchools = true
        let directory = self.directory
        schoolTask = Task { [weak self] in
            do {
                let found = try await directory.schools(latitude: area.latitude, longitude: area.longitude)
                guard !Task.isCancelled, let self else { return }
                self.schools = found
                self.loadingSchools = false
            } catch {
                guard !Task.isCancelled, let self else { return }
                self.loadingSchools = false
                self.errorMessage = SchoolDirectoryError.message
            }
        }
    }
}
