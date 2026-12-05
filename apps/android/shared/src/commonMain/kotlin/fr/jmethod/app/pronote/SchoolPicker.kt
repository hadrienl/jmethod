package fr.jmethod.app.pronote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Étape de l’écran de connexion : recherche, saisie du code, établissement choisi. */
enum class SchoolStep { SEARCH, MANUAL, SCHOOL }

/** Position approximative lue une fois (« Autour de moi ») ; `null` : refus ou position indisponible. */
data class ApproximatePosition(val lat: Double, val lon: Double) {
    override fun toString(): String = "ApproximatePosition(<masqué>)"
}

data class SchoolPickerState(
    val step: SchoolStep = SchoolStep.SEARCH,
    /** Texte du champ « Ville ou code postal ». */
    val query: String = "",
    val cities: List<City> = emptyList(),
    val searchingCities: Boolean = false,
    /** « Établissements autour de Rennes » ou « … autour de toi » ; `null` avant le choix d’une position. */
    val placeLabel: String? = null,
    val schools: List<School> = emptyList(),
    val searchingSchools: Boolean = false,
    /** Recherche terminée sans établissement. */
    val noSchool: Boolean = false,
    val filter: String = "",
    val locating: Boolean = false,
    val error: String? = null,
    /** Établissement choisi (racine ou saisie), nom affiché et infos de l’instance (`null` tant qu’elles ne sont pas lues). */
    val school: String = "",
    val schoolName: String = "",
    val info: SchoolInfo? = null,
    val infoLoading: Boolean = false,
) {
    /** Établissements après le filtre local « Filtrer par nom ». */
    val visibleSchools: List<School> get() = schools.filter { SchoolDirectory.matches(it.name, filter) }

    override fun toString(): String = "SchoolPickerState(step=$step, cities=${cities.size}, schools=${schools.size})"
}

/**
 * Recherche d’établissement (`native/shared/school-directory.md`) : ville avec délai de frappe, position
 * approximative, liste triée et filtrée, puis lecture de `infoMobileApp.json` de l’établissement choisi.
 * Rien n’est journalisé ni enregistré (ni le texte tapé, ni la position, ni les réponses).
 *
 * @param onChosen reçoit l’établissement retenu (racine ou saisie), son nom et, si un seul espace est
 * ouvert, le type de compte correspondant.
 */
class SchoolPicker(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val client: SchoolDirectoryClient,
    private val onChosen: (school: String, name: String, accountType: AccountType?) -> Unit,
    private val debounceMillis: Long = SchoolDirectory.DEBOUNCE_MILLIS,
) {
    private val state = MutableStateFlow(SchoolPickerState())
    val uiState: StateFlow<SchoolPickerState> = state.asStateFlow()

    private var cityJob: Job? = null
    private var schoolsJob: Job? = null
    private var infoJob: Job? = null
    // Numéros de requête : une réponse tardive (connexion bloquante non interrompue) est ignorée.
    private var cityRequest = 0
    private var schoolsRequest = 0
    private var infoRequest = 0

    /**
     * Établissement déjà mémorisé (préremplissage) : l’écran s’ouvre directement sur lui. Ses infos ne
     * sont lues qu’à l’affichage de l’écran de connexion ([loadInfo]).
     */
    fun restore(school: String, name: String) {
        if (school.isBlank()) return
        infoJob?.cancel()
        infoRequest++
        state.update { it.copy(step = SchoolStep.SCHOOL, school = school, schoolName = name.ifBlank { fallbackName(school) }, info = null, infoLoading = false) }
    }

    /** Lit les infos de l’établissement affiché si ce n’est pas déjà fait. */
    fun loadInfo() {
        val current = state.value
        if (current.step != SchoolStep.SCHOOL || current.info != null || current.infoLoading || current.school.isBlank()) return
        open(current.school, current.schoolName, notify = false)
    }

    fun onQueryChange(value: String) {
        cityJob?.cancel()
        val request = ++cityRequest
        state.update { it.copy(query = value, error = null, searchingCities = SchoolDirectory.isSearchable(value)) }
        if (!SchoolDirectory.isSearchable(value)) {
            state.update { it.copy(cities = emptyList(), searchingCities = false) }
            return
        }
        cityJob = scope.launch {
            delay(debounceMillis)
            val result = runCatching { withContext(io) { client.cities(value) } }
            if (request != cityRequest) return@launch
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            state.update {
                it.copy(searchingCities = false, cities = result.getOrDefault(emptyList()),
                    error = if (result.isFailure) SchoolDirectory.SEARCH_FAILED else null)
            }
        }
    }

    fun chooseCity(city: City) {
        cityJob?.cancel()
        cityRequest++
        state.update { it.copy(query = city.name, cities = emptyList(), searchingCities = false) }
        searchAround(city.lat, city.lon, "Établissements autour de ${city.name}")
    }

    fun onLocating() = state.update { it.copy(locating = true, error = null) }

    /** Résultat de « Autour de moi » : la position n’est utilisée que pour cette recherche. */
    fun onPosition(position: ApproximatePosition?) {
        state.update { it.copy(locating = false) }
        if (position == null) {
            state.update { it.copy(error = LOCATION_DENIED) }
            return
        }
        searchAround(position.lat, position.lon, "Établissements autour de toi")
    }

    private fun searchAround(lat: Double, lon: Double, label: String) {
        schoolsJob?.cancel()
        val request = ++schoolsRequest
        state.update { it.copy(placeLabel = label, schools = emptyList(), filter = "", noSchool = false, searchingSchools = true, error = null) }
        schoolsJob = scope.launch {
            val result = runCatching { withContext(io) { client.schoolsAround(lat, lon) } }
            if (request != schoolsRequest) return@launch
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val schools = result.getOrDefault(emptyList())
            state.update {
                it.copy(searchingSchools = false, schools = schools, noSchool = result.isSuccess && schools.isEmpty(),
                    error = if (result.isFailure) SchoolDirectory.SEARCH_FAILED else null)
            }
        }
    }

    fun onFilterChange(value: String) = state.update { it.copy(filter = value) }

    /** Établissement de la liste ; un établissement non pris en charge ne peut pas être choisi. */
    fun chooseSchool(school: School) {
        val root = school.root ?: return
        open(root, school.name, notify = true)
    }

    /** « Je connais le code de l’établissement » : le champ actuel, avec sa valeur. */
    fun openManual() = state.update { it.copy(step = SchoolStep.MANUAL, error = null) }

    /** Code ou adresse saisis : même parcours qu’un établissement de la liste. */
    fun submitManual(input: String, accountType: AccountType): Boolean {
        val address = PronotePolicy.schoolAddress(input, accountType)
        val valid = runCatching { PronotePolicy.validatedUrl(address) }.isSuccess && !address.substringAfterLast('/').startsWith("mobile.")
        if (!valid) {
            state.update { it.copy(error = MANUAL_INVALID) }
            return false
        }
        open(input.trim(), fallbackName(input), notify = true)
        return true
    }

    /** « Changer d’établissement » : retour à la recherche (ville et liste gardées). */
    fun changeSchool() {
        infoJob?.cancel()
        infoRequest++
        state.update { it.copy(step = SchoolStep.SEARCH, info = null, infoLoading = false, error = null) }
    }

    fun backToSearch() = state.update { it.copy(step = SchoolStep.SEARCH, error = null) }

    private fun open(school: String, name: String, notify: Boolean) {
        infoJob?.cancel()
        val request = ++infoRequest
        state.update { it.copy(step = SchoolStep.SCHOOL, school = school, schoolName = name, info = null, infoLoading = true, error = null) }
        if (notify) onChosen(school, name, null)
        val root = rootOf(school)
        if (root == null) {
            state.update { it.copy(info = SchoolInfo.UNKNOWN, infoLoading = false) }
            return
        }
        infoJob = scope.launch {
            // Injoignable ou illisible : infos inconnues, l’établissement reste utilisable.
            val info = runCatching { withContext(io) { client.info(root) } }.let { result ->
                result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                result.getOrDefault(SchoolInfo.UNKNOWN)
            }
            if (request != infoRequest) return@launch
            val shownName = info.name ?: name
            val only = when {
                info.student && !info.parent -> AccountType.STUDENT
                info.parent && !info.student -> AccountType.PARENT
                else -> null
            }
            state.update { it.copy(info = info, infoLoading = false, schoolName = shownName) }
            if (info.name != null || only != null) onChosen(school, shownName, only)
        }
    }

    private fun fallbackName(school: String): String =
        rootOf(school)?.let { java.net.URI(it).host?.substringBefore('.') }?.uppercase() ?: school.trim()

    companion object {
        const val LOCATION_DENIED = "Sans accès à ta position, cherche ta ville."
        const val MANUAL_INVALID = "Établissement introuvable. Saisis le code de ton établissement (par exemple abcd1234) ou l’adresse de ta page Pronote."

        /** Racine d’un code, d’une adresse ou d’une racine de l’annuaire ; `null` si non prise en charge. */
        fun rootOf(school: String): String? {
            val address = PronotePolicy.schoolAddress(school, AccountType.STUDENT)
            if (runCatching { PronotePolicy.validatedUrl(address) }.isFailure) return null
            return SchoolDirectory.schoolRoot(address)
        }
    }
}
