package fr.jmethod.app.pronote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Page officielle Pronote (WebView masquée ou visible), pilotée par le contrôleur. */
interface OfficialPage {
    /** URL actuelle du cadre principal, lue au moment de la validation d’un message. */
    val currentUrl: String?
    fun load(url: String)
    fun evaluate(script: String)
    /** Libère la WebView (fin de tentative). Une prochaine tentative en recrée une. */
    fun release()
    /** Supprime cookies, stockage web et cache de la page officielle (connexion réussie, déconnexion). */
    fun clearBrowsingData()
}

/**
 * Parcours de connexion. OFFICIAL_PAGE (Android, iOS) : page officielle masquée, QR, protocole mobile
 * et jeton. DIRECT (ordinateur) : identifiant et mot de passe envoyés par le protocole natif à la page
 * `?login=true`, sans page officielle ni jeton ; la session vit en mémoire le temps du lancement.
 */
enum class LoginFlow { OFFICIAL_PAGE, DIRECT }

/** Type d’espace Pronote : page `eleve.html` ou `parent.html`. */
enum class AccountType(val page: String) { STUDENT("eleve.html"), PARENT("parent.html") }

data class LoginForm(
    /** Code de l’établissement (`abcd1234`), host, adresse complète ou racine choisie dans l’annuaire. */
    val school: String = "",
    /** Nom affiché de l’établissement (annuaire, `infoMobileApp.json` ou établissement mémorisé). */
    val schoolName: String = "",
    val accountType: AccountType = AccountType.STUDENT,
    /**
     * Élève ou Parent choisi par l’utilisateur, imposé (un seul espace, adresse `parent.html`) ou mémorisé :
     * sinon rien n’est présélectionné et la connexion attend ce choix quand les deux espaces existent.
     */
    val accountChosen: Boolean = false,
    val username: String = "",
    val password: String = "",
    /** « Rester connecté » : identifiant et mot de passe enregistrés chiffrés après une connexion réussie. */
    val stayConnected: Boolean = true,
    /**
     * Le champ contient le mot de passe enregistré, prérempli et masqué : il ne peut jamais être
     * affiché. Dès la première modification, il est remplacé par la seule saisie de l’utilisateur.
     */
    val passwordFromStore: Boolean = false,
) {
    override fun toString(): String =
        "LoginForm(school=<masqué>, accountType=$accountType, username=<masqué>, password=<masqué>, stayConnected=$stayConnected)"

    /** Nouvelle valeur du champ mot de passe ; un mot de passe enregistré n’est jamais conservé partiellement. */
    fun editPassword(value: String): LoginForm {
        if (!passwordFromStore) return copy(password = value)
        val typed = if (value.length > password.length && value.startsWith(password)) value.substring(password.length) else ""
        return copy(password = typed, passwordFromStore = false)
    }
}

data class PronoteAccount(val name: String, val children: List<Child>, val selectedChildId: String?)

/** Page de la tentative en cours : page officielle (formulaire, QR) ou page mobile de l’ENT. */
enum class PageKind { OFFICIAL, ENT }

/** Accès à l’app : il faut une connexion Pronote active (ou une session enregistrée, hors ligne). */
enum class AccessPhase {
    /** Session enregistrée : reprise en cours au lancement (écran de chargement). */
    CHECKING,
    /** Aucune session, jeton refusé sans identifiants enregistrés ou déconnexion : écran de connexion. */
    SIGNED_OUT,
    /** Session reprise ou nouvelle connexion, emploi du temps lu. */
    CONNECTED,
    /** Session conservée mais Pronote injoignable : l’app s’ouvre sur les données locales. */
    OFFLINE,
}

data class PronoteUiState(
    val access: AccessPhase = AccessPhase.SIGNED_OUT,
    val title: String = "Compte Pronote",
    val message: String = "Connecte ton compte pour importer ton emploi du temps des deux prochaines semaines.",
    val busy: Boolean = false,
    /** Une tentative utilise la page officielle (visible ou masquée). */
    val browserStarted: Boolean = false,
    val showBrowser: Boolean = false,
    val hasSavedSession: Boolean = false,
    /** Reconnexion silencieuse en cours avec les identifiants enregistrés (bandeau discret). */
    val reconnecting: Boolean = false,
    /** Identifiant et mot de passe enregistrés (« Rester connecté »). */
    val hasStoredPassword: Boolean = false,
    val account: PronoteAccount? = null,
    val form: LoginForm = LoginForm(),
    val isError: Boolean = false,
    /** Erreur affichée sous le bouton « Se connecter ». */
    val formError: String? = null,
    /** Page utilisée par la tentative en cours ([browserStarted]). */
    val pageKind: PageKind = PageKind.OFFICIAL,
    /** Parcours ENT possible sur cet appareil (WebView compatible, auxiliaire présent sur ordinateur). */
    val entAvailable: Boolean = false,
    /** Refus non terminal affiché au-dessus de la page de l’ENT. */
    val entError: String? = null,
    /** Méthode de l’établissement mémorisé : « Se reconnecter avec l’ENT » pour un compte ENT. */
    val savedMethod: LoginMethod? = null,
    /** Jeton refusé d’un compte ENT : « Se reconnecter avec l’ENT » sur l’établissement mémorisé. */
    val entReconnect: Boolean = false,
)

/**
 * Flux de connexion Pronote repris du POC validé : formulaire natif, page officielle masquée,
 * QR automatique, client HTTPS natif, reprise par jeton, reconnexion silencieuse avec les
 * identifiants enregistrés. Toute tentative porte un numéro ([generation]) vérifié aux frontières
 * réseau ; une annulation ou une déconnexion invalide les résultats tardifs.
 */
class PronoteConnectionController(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val page: OfficialPage,
    private val vault: SessionVault,
    private val transport: PronoteTransport,
    private val decodeQr: (String) -> JSONObject,
    private val automationScript: () -> String,
    private val today: () -> LocalDate,
    /** Convertit et enregistre les créneaux lus ; appelé uniquement pour la tentative courante. */
    private val storeLessons: suspend (List<Lesson>) -> Unit,
    /** Supprime les créneaux Pronote importés (déconnexion). */
    private val clearLessons: suspend () -> Unit = {},
    private val loginStore: LoginStore? = null,
    /** Verrou partagé avec la synchronisation d’arrière-plan. */
    private val guard: PronoteSessionGuard = PronoteSessionGuard(),
    private val scheduler: BackgroundScheduler? = null,
    private val now: () -> Instant = { Instant.now() },
    /** Date de la dernière synchronisation enregistrée dans le document. */
    private val lastSync: () -> Instant? = { null },
    private val webMessagesSupported: Boolean = true,
    private val random: SecureRandom = SecureRandom(),
    /** Téléchargement des pièces jointes du cahier de textes (même hôte, cookies de la session). */
    private val files: FileTransport = NativeFileTransport(),
    /** Erreur 25 et plafond des reconnexions silencieuses, partagés avec l’arrière-plan. */
    private val throttle: PronoteThrottle = MemoryThrottle(),
    /** UUID d’application stable, utilisé pour toutes les connexions par QR. */
    private val appUuid: () -> String = { UUID.randomUUID().toString() },
    private val loginFlow: LoginFlow = LoginFlow.OFFICIAL_PAGE,
    /** Appareil dans les messages : « ce téléphone » ou « cet ordinateur ». */
    private val device: String = "ce téléphone",
    /** Page de connexion à l’ENT (WebView sur Android, auxiliaire sur ordinateur). */
    private val entPage: EntPage = NoEntPage,
    /** Contenu de `PronoteEntHook.js`. */
    private val entScript: () -> String = { "" },
    /** `infoMobileApp.json` relu au début de chaque connexion par l’ENT (`jetonCAS` frais). */
    private val directory: SchoolDirectoryClient? = null,
    private val fetchSchoolGrades: Boolean = false,
    private val storeGrades: suspend (String, fr.jmethod.app.model.SchoolGrades?, () -> Boolean) -> Unit = { _, _, _ -> },
) {
    private val direct = loginFlow == LoginFlow.DIRECT
    private val state = MutableStateFlow(PronoteUiState(entAvailable = entPage.available))
    val uiState: StateFlow<PronoteUiState> = state.asStateFlow()

    private val generation = AtomicInteger(0)
    private var session: Session? = null
    private var activeJob: Job? = null
    private var watchdog: Job? = null
    private var nonce = ""
    private var pin = ""
    private var origin = ""
    private var claimed = false
    private var injected = false
    /** Identifiants du formulaire : transmis une seule fois à la page officielle. */
    private var pendingCredentials: Pair<String, String>? = null
    /** Identifiants de la tentative en cours, enregistrés seulement après une connexion réussie. */
    private var attemptLogin: SavedLogin? = null
    private var attemptStayConnected = false
    /** Tentative en cours : reconnexion silencieuse avec les identifiants enregistrés. */
    private var silent = false
    /** Une seule reconnexion silencieuse automatique par jeton refusé. */
    private var silentUsed = false

    // Tentative par l’ENT : nonce, racine, espace, UUID appli et minuteries du mode silencieux.
    private var entActive = false
    /** Premier jeton valide revendiqué : tout message ultérieur de la page est ignoré. */
    private var entClaimed = false
    private var entNonce = ""
    private var entOrigin = ""
    private var entRoot = ""
    private var entType = AccountType.STUDENT
    private var entUuid = ""
    private var entPersistent = false
    /** Page silencieuse devenue visible (ou tentative visible dès le départ). */
    private var entRevealed = false
    private val entTimers = mutableListOf<Job>()
    /** Page hors de l’origine Pronote en mode silencieux : révélée si elle reste affichée 2 s. */
    private var entOffOrigin: Job? = null

    init {
        val stored = loginStore?.load()
        val hasPassword = stored?.method != LoginMethod.ENT && stored?.username != null && stored.password != null
        // Après une déconnexion volontaire, les identifiants servent seulement à préremplir. Un compte ENT
        // avec « Rester connecté » se reconnecte par la session web de l’ENT conservée.
        val autoReconnect = stored?.autoReconnect == true && (hasPassword || (stored.method == LoginMethod.ENT && entPage.available))
        var token = vault.load() != null
        if (token && vault.needsRelogin()) {
            // Jeton refusé en arrière-plan : il est abandonné au profit d’une reconnexion au premier plan.
            synchronized(guard.vaultLock) { vault.clear() }
            token = false
        }
        state.update {
            val form = if (stored == null) it.form else prefilled(it.form, stored)
            if (token || autoReconnect) {
                it.copy(hasSavedSession = token, hasStoredPassword = hasPassword, access = AccessPhase.CHECKING, busy = true,
                    title = "Reconnexion à Pronote", message = "Connexion en cours…", form = form, savedMethod = stored?.method)
            } else {
                it.copy(hasSavedSession = false, hasStoredPassword = false, access = AccessPhase.SIGNED_OUT, form = form, savedMethod = stored?.method,
                    title = "Connecte ton compte Pronote", message = "J-Method importe ton emploi du temps des deux prochaines semaines.")
            }
        }
    }
    /** Formulaire prérempli avec tout ce qui est enregistré, mot de passe compris (champ masqué). */
    private fun prefilled(form: LoginForm, stored: SavedLogin) = form.copy(
        school = stored.school, schoolName = stored.name, accountType = stored.accountType, accountChosen = true,
        username = stored.username.orEmpty(), password = stored.password.orEmpty(),
        passwordFromStore = stored.password != null,
    )

    /** Lancement : reprise par jeton, ou reconnexion silencieuse si seuls les identifiants sont enregistrés. */
    fun start() {
        if (state.value.access != AccessPhase.CHECKING) return
        if (throttle.isBlocked(now())) {
            showBlocked()
            return
        }
        if (vault.load() != null) restoreSaved() else startSilent(automatic = true)
    }

    /** Erreur 25 mémorisée : aucun essai, l’app s’ouvre sur les données locales avec un message clair. */
    private fun showBlocked() {
        val hasSession = vault.load() != null || state.value.hasStoredPassword || storedSilentMethod() == LoginMethod.ENT
        state.update {
            if (it.access == AccessPhase.SIGNED_OUT && !hasSession) {
                it.copy(busy = false, reconnecting = false, isError = true, formError = PronoteThrottle.BLOCKED_MESSAGE, message = PronoteThrottle.BLOCKED_MESSAGE)
            } else {
                it.copy(busy = false, reconnecting = false, isError = true,
                    access = if (it.access == AccessPhase.CONNECTED) AccessPhase.CONNECTED else AccessPhase.OFFLINE,
                    title = "Pronote indisponible", message = PronoteThrottle.BLOCKED_MESSAGE)
            }
        }
    }

    /** Erreur 25 : plus aucun essai automatique pendant au moins une heure. */
    private fun noteThrottle(error: Throwable?) {
        if (PronoteThrottle.isBlockedError(error)) throttle.block(now().plus(PronoteThrottle.BLOCK_DURATION))
    }

    // region Formulaire

    fun onSchoolChange(value: String) = state.update { it.copy(form = it.form.copy(school = value), formError = null) }

    /**
     * Établissement choisi dans l’annuaire (racine) ou saisi puis vérifié : nom affiché et, si un seul
     * espace est ouvert, le type de compte correspondant.
     */
    fun onSchoolChosen(school: String, name: String, accountType: AccountType? = null) {
        val stored = loginStore?.load()
        state.update {
            val same = it.form.school.trim() == school.trim()
            val forced = accountType ?: AccountType.entries.firstOrNull {
                school.substringBefore('?').substringBefore('#').endsWith("/${it.page}", ignoreCase = true)
            }
            var form = when {
                forced != null -> it.form.copy(accountType = forced, accountChosen = true)
                same -> it.form
                stored != null && sameSchool(stored.school, school) -> it.form.copy(accountType = stored.accountType, accountChosen = true)
                else -> it.form.copy(accountChosen = false)
            }.copy(school = school, schoolName = name)
            // Un identifiant ou un mot de passe enregistré ne part jamais vers un autre établissement.
            if (stored != null && !sameSchool(stored.school, school)) form = form.copy(username = "", password = "", passwordFromStore = false)
            it.copy(form = form, formError = if (same) it.formError else null, entError = null, entReconnect = it.entReconnect && same)
        }
    }

    /** Même établissement : même racine Pronote, sinon même saisie (adresse hors annuaire). */
    private fun sameSchool(saved: String, chosen: String): Boolean {
        val root = SchoolPicker.rootOf(chosen)
        return if (root != null) SchoolPicker.rootOf(saved) == root else saved.trim().equals(chosen.trim(), ignoreCase = true)
    }
    fun onAccountTypeChange(value: AccountType) =
        state.update { it.copy(form = it.form.copy(accountType = value, accountChosen = true), formError = null) }
    fun onUsernameChange(value: String) = state.update { it.copy(form = it.form.copy(username = value), formError = null) }
    fun onPasswordChange(value: String) = state.update { it.copy(form = it.form.editPassword(value), formError = null) }
    fun onStayConnectedChange(value: Boolean) = state.update { it.copy(form = it.form.copy(stayConnected = value)) }

    fun submitCredentials() {
        val form = state.value.form
        val login = form.username.trim()
        val secret = form.password
        if (state.value.busy || state.value.browserStarted || login.isEmpty() || secret.isEmpty() || form.school.isBlank()) return
        val target = resolve(form.school, form.accountType) ?: run {
            state.update { it.copy(formError = SCHOOL_NOT_FOUND) }
            return
        }
        val (url, uri, type) = target
        state.update { it.copy(form = it.form.copy(password = "", passwordFromStore = false, accountType = type), formError = null) }
        val saved = SavedLogin(form.school.trim(), type, login, secret, name = form.schoolName.trim())
        if (direct) {
            openDirect(url, uri, login to secret, silentAttempt = false, login = saved, stayConnected = form.stayConnected)
        } else {
            open(url, uri, login to secret, silentAttempt = false, login = saved, stayConnected = form.stayConnected)
        }
    }

    /** Adresse validée ; la page d’une adresse complète prime sur le choix Élève/Parent. */
    private fun resolve(school: String, type: AccountType): Triple<String, URI, AccountType>? {
        val url = PronotePolicy.schoolAddress(school, type)
        val uri = try {
            PronotePolicy.validatedUrl(url).also { require(!it.path.substringAfterLast('/').startsWith("mobile.")) }
        } catch (_: Exception) {
            return null
        }
        return Triple(url, uri, if (uri.path.endsWith(AccountType.PARENT.page)) AccountType.PARENT else AccountType.STUDENT)
    }

    // endregion

    // region Page officielle

    private fun newPin() = random.nextInt(10_000).toString().padStart(4, '0')

    private fun open(
        url: String,
        uri: URI,
        credentials: Pair<String, String>?,
        silentAttempt: Boolean,
        login: SavedLogin? = null,
        stayConnected: Boolean = false,
        /** Faux : page nue (`<racine>/<page>`), qui passe par l’ENT ; vrai : formulaire Pronote `?login=true`. */
        loginPage: Boolean = true,
    ) {
        invalidate()
        silent = silentAttempt
        attemptLogin = login
        attemptStayConnected = stayConnected
        generation.incrementAndGet()
        nonce = UUID.randomUUID().toString()
        pin = newPin()
        origin = uri.scheme + "://" + uri.authority
        claimed = false
        injected = false
        pendingCredentials = credentials
        state.update {
            it.copy(browserStarted = true, showBrowser = false, busy = true, isError = false, formError = null, pageKind = PageKind.OFFICIAL, entError = null,
                title = if (silent) "Reconnexion à Pronote" else "Connexion à Pronote", message = "Connexion en cours…")
        }
        page.load(if (loginPage) PronotePolicy.directLoginPage(url) else url)
        startWatchdog(90_000, "Pronote n’a pas répondu à temps. Vérifie l’établissement et ta connexion internet, puis réessaie.", offline = true)
        if (!webMessagesSupported) failure("Mets à jour Android System WebView depuis le Play Store, puis réessaie.")
    }

    /**
     * Reconnexion silencieuse : même parcours que le formulaire (page masquée, identifiants, QR) avec
     * les identifiants enregistrés, sans écran de connexion. ENT et vérifications affichent la page.
     */
    private fun startSilent(automatic: Boolean = false) {
        if (throttle.isBlocked(now())) {
            showBlocked()
            return
        }
        // Ordinateur : la connexion au lancement est voulue par l’utilisateur (il ouvre l’app), elle
        // n’est pas soumise au plafond horaire des reconnexions silencieuses ; l’erreur 25 reste bloquante.
        if (automatic && !(direct && state.value.access == AccessPhase.CHECKING) && !throttle.silentAllowed(now())) {
            if (canReconnectSilently()) silentDeferred() else signedOut("Ta connexion à Pronote a expiré. Reconnecte-toi pour continuer.")
            return
        }
        val stored = loginStore?.load()
        if (stored?.method == LoginMethod.ENT) {
            // Compte ENT : page mobile masquée avec la session web de l’ENT conservée (une tentative).
            val target = resolve(stored.school, stored.accountType)
            if (target == null || !stored.autoReconnect || !entPage.available) {
                signedOut("Ta connexion à Pronote a expiré. Reconnecte-toi pour continuer.")
                return
            }
            silentUsed = true
            throttle.recordSilentAttempt(now())
            state.update { it.copy(reconnecting = true) }
            startEnt(target.first, target.third, login = null, visible = false, persistent = true)
            return
        }
        val username = stored?.username
        val password = stored?.password
        val target = stored?.let { resolve(it.school, it.accountType) }
        if (username == null || password == null || target == null) {
            signedOut("Ta connexion à Pronote a expiré. Reconnecte-toi pour continuer.")
            return
        }
        silentUsed = true
        throttle.recordSilentAttempt(now())
        state.update { it.copy(reconnecting = true) }
        if (direct) {
            openDirect(target.first, target.second, username to password, silentAttempt = true)
        } else {
            open(target.first, target.second, username to password, silentAttempt = true)
        }
    }

    /**
     * Connexion directe (ordinateur) : FonctionParametres, Identification et Authentification par le
     * protocole natif sur `<page>?login=true`, puis les mêmes lectures que le mobile. Le mot de passe
     * n’est gardé qu’en mémoire pour les reconnexions de la session (et dans le coffre du système si
     * « Rester connecté » est activé).
     */
    private fun openDirect(
        url: String,
        uri: URI,
        credentials: Pair<String, String>,
        silentAttempt: Boolean,
        login: SavedLogin? = null,
        stayConnected: Boolean = false,
    ) {
        invalidate()
        silent = silentAttempt
        attemptLogin = login
        attemptStayConnected = stayConnected
        val attempt = generation.incrementAndGet()
        origin = uri.scheme + "://" + uri.authority
        state.update {
            it.copy(browserStarted = false, showBrowser = false, busy = true, isError = false, formError = null,
                title = if (silent) "Reconnexion à Pronote" else "Connexion à Pronote", message = "Connexion en cours…")
        }
        val keepChild = silentAttempt
        activeJob = scope.launch {
            try {
                val binding = Binding(attempt)
                val connection = guard.mutex.withLock {
                    withContext(io) {
                        val start = Credentials(PronotePolicy.directLoginPage(url), credentials.first, credentials.second, uuid = "")
                        PronoteClient(binding.transport, start, binding.save, now).also { it.login(PronoteClient.Mode.PASSWORD) }
                    }
                }
                if (attempt != generation.get()) return@launch
                // Nouveau compte saisi : l’enfant suivi est oublié ; reconnexion du même compte : il est gardé.
                if (!keepChild) synchronized(guard.vaultLock) { if (attempt == generation.get()) vault.saveSelectedChildId(null) }
                rememberLogin()
                binding.adopted = true
                val adopted = Session(connection, binding)
                session = adopted
                silent = false
                state.update { it.copy(hasSavedSession = true, form = it.form.copy(password = "", passwordFromStore = false)) }
                sync(attempt, adopted)
            } catch (_: CancellationException) {
            } catch (error: Exception) {
                noteThrottle(error)
                if (attempt != generation.get()) return@launch
                when {
                    error is PronoteException && error.code == "login" -> rejected()
                    error is PronoteException && error.code == "mfa" -> failure(DIRECT_MFA)
                    else -> failure(messageFor(error, "La connexion à Pronote n’a pas abouti. Réessaie dans quelques instants."), offline = error is IOException)
                }
            }
        }
        // Délai maximal de la tentative : au-delà, elle est abandonnée comme sur mobile.
        scope.launch {
            delay(90_000)
            if (attempt == generation.get() && session?.binding?.attempt != attempt && activeJob?.isActive == true) {
                failure("Pronote n’a pas répondu à temps. Vérifie l’établissement et ta connexion internet, puis réessaie.", offline = true)
            }
        }
    }

    fun onPageStarted() {
        injected = false
    }

    fun onPageFinished(url: String?) {
        if (!state.value.browserStarted || claimed || url == null || injected) return
        if (!PronotePolicy.isTrustedPage(url, origin)) {
            // ENT/CAS hors de l’origine Pronote : la page est affichée, les identifiants n’y sont jamais saisis.
            if (url.startsWith("https://") && !state.value.showBrowser) {
                pendingCredentials = null
                reveal("Connexion par l’ENT", "Ton établissement passe par son ENT : termine la connexion dans cette page.")
            }
            return
        }
        inject()
    }

    private fun inject() {
        injected = true
        val config = JSONObject().put("nonce", nonce).put("pin", pin).put("allowedOrigin", origin).put("demo", false)
        pendingCredentials?.let { (login, secret) -> config.put("credentials", JSONObject().put("username", login).put("password", secret)) }
        pendingCredentials = null
        // Configuration (identifiants compris) posée seulement sur l’origine attendue et dans le cadre principal.
        val expected = JSONObject.quote(origin)
        page.evaluate("if (location.origin === $expected && window.top === window) { window.__JM_CONFIG=$config;\n}\n${automationScript()}")
    }

    /**
     * Le formulaire officiel n’a pas pu être rempli : la page est affichée pour que l’utilisateur se
     * connecte lui-même, et l’automatisation est réarmée (nouveau nonce, nouveau code) pour la suite.
     */
    private fun rearmOnVisiblePage(title: String, text: String) {
        stopScript()
        generation.incrementAndGet()
        nonce = UUID.randomUUID().toString()
        pin = newPin()
        pendingCredentials = null
        reveal(title, text)
        if (PronotePolicy.isTrustedPage(page.currentUrl, origin)) inject()
    }

    fun onBridgeMessage(raw: String?, sourceOrigin: String, isMainFrame: Boolean) {
        if (!state.value.browserStarted || claimed) return
        val event = BridgeGate.accept(raw, BridgeGate.Attempt(nonce, pin, origin), sourceOrigin, isMainFrame, page.currentUrl) ?: return
        when (event) {
            BridgeGate.Event.Authenticated -> {
                hidePage()
                startWatchdog(45_000, "La connexion a pris trop de temps. Réessaie dans quelques instants.", offline = true)
            }
            is BridgeGate.Event.Progress -> if (event.stage == "mfa-done") {
                // Vérification terminée par l’utilisateur : le script reprend seul, la page est masquée.
                hidePage()
                startWatchdog(45_000, "La connexion a pris trop de temps. Réessaie dans quelques instants.", offline = true)
            } else if (!state.value.showBrowser) {
                state.update { it.copy(message = progressMessage(event.stage)) }
            }
            is BridgeGate.Event.Failure -> when (event.code) {
                "LOGIN_REJECTED" -> rejected()
                // Non terminal : la tentative (nonce, code) reste valide, le script attend la fin de la vérification.
                "MFA_REQUIRED" -> reveal("Vérification de sécurité", "Pronote demande une vérification : termine-la dans cette page, la connexion continuera ensuite.")
                "LOGIN_FORM_NOT_FOUND", "LOGIN_STALLED" ->
                    rearmOnVisiblePage("Termine la connexion", "Connecte-toi dans cette page Pronote : J-Method continuera ensuite automatiquement.")
                else -> failure("La connexion à Pronote n’a pas abouti. Réessaie dans quelques instants.", offline = true)
            }
            is BridgeGate.Event.Qr -> {
                // Réclamation atomique du premier QR : tout message ultérieur est ignoré.
                claimed = true
                watchdog?.cancel()
                stopScript()
                connectQr(event.image, pin)
            }
        }
    }

    private fun hidePage() = state.update {
        it.copy(showBrowser = false, busy = true, isError = false, title = if (silent) "Reconnexion à Pronote" else "Connexion à Pronote", message = "Connexion en cours…")
    }

    private fun progressMessage(stage: String) = when (stage) {
        "filling-login", "submitting-login" -> "Connexion en cours…"
        else -> "Préparation de ton emploi du temps…"
    }

    private fun stopScript() = page.evaluate("window.__JM_PRONOTE_POC?.stop()")

    private fun startWatchdog(millis: Long, text: String, offline: Boolean = false) {
        watchdog?.cancel()
        val attempt = generation.get()
        watchdog = scope.launch {
            delay(millis)
            if (attempt == generation.get() && !claimed) failure(text, offline)
        }
    }

    /** Page officielle affichée en plein écran (ENT, vérification) ; la tentative continue, délai étendu. */
    private fun reveal(title: String, text: String) {
        state.update { it.copy(busy = false, showBrowser = true, title = title, message = text, isError = false) }
        startWatchdog(600_000, "La connexion a expiré. Réessaie quand tu veux.")
    }

    /**
     * Échec : la tentative est abandonnée. Formulaire : message sous le bouton. Reconnexion silencieuse :
     * bandeau hors ligne si Pronote ne répond pas ([offline]), écran de connexion sinon.
     */
    private fun failure(text: String, offline: Boolean = false) {
        val wasSilent = silent
        invalidate()
        page.release()
        if (wasSilent) {
            if (offline) {
                state.update {
                    it.copy(browserStarted = false, showBrowser = false, busy = false, reconnecting = false, isError = true,
                        access = AccessPhase.OFFLINE, title = "Reconnexion impossible", message = text)
                }
            } else {
                signedOut(text)
            }
            return
        }
        state.update {
            it.copy(browserStarted = false, showBrowser = false, busy = false, isError = true, title = "Connexion impossible",
                message = text, formError = text,
                // Le mot de passe enregistré (s’il existe encore) reste prérempli.
                form = loginStore?.load()?.takeIf { stored -> sameSchool(stored.school, it.form.school) }?.password
                    .let { stored -> it.form.copy(password = stored.orEmpty(), passwordFromStore = stored != null) })
        }
    }

    /** Identifiants refusés : la page reste masquée ; un mot de passe enregistré refusé est supprimé. */
    private fun rejected() {
        // Mot de passe refusé : celui qui est enregistré est supprimé, établissement et identifiant restent.
        loginStore?.forgetPassword()
        state.update { it.copy(hasStoredPassword = false, form = it.form.copy(password = "", passwordFromStore = false)) }
        if (silent) {
            failure("Pronote a refusé le mot de passe enregistré. Saisis-le à nouveau pour te reconnecter.")
        } else {
            failure(REJECTED)
        }
    }

    private fun signedOut(text: String) {
        session = null
        scheduler?.cancel()
        val stored = loginStore?.load()
        state.update {
            it.copy(browserStarted = false, showBrowser = false, busy = false, reconnecting = false, hasSavedSession = false,
                account = null, isError = true, access = AccessPhase.SIGNED_OUT, title = "Reconnecte-toi", message = text, formError = text,
                savedMethod = stored?.method, entReconnect = stored?.method == LoginMethod.ENT,
                form = if (stored != null && it.form.school.isBlank()) prefilled(it.form, stored) else it.form)
        }
    }

    // endregion

    // region Connexion par l’ENT

    /**
     * « Se connecter avec l’ENT ou ÉduConnect » (ou « Se reconnecter avec l’ENT ») : page mobile officielle
     * visible, l’utilisateur se connecte dans les pages de son ENT ; le jeton mobile publié par la page
     * sert ensuite au login natif par jeton (`ent-login.md`).
     */
    fun signInWithEnt() {
        val current = state.value
        val form = current.form
        if (current.busy || current.browserStarted || form.school.isBlank() || !entPage.available || !current.entAvailable) return
        if (throttle.isBlocked(now())) {
            showBlocked()
            return
        }
        // ENT : seulement pour une adresse Pronote reconnue (`*.index-education.net`, page d’un espace connu).
        val target = resolve(form.school, form.accountType)?.takeIf { SchoolDirectory.schoolRoot(it.first) != null } ?: run {
            state.update { it.copy(formError = SCHOOL_NOT_FOUND) }
            return
        }
        val login = SavedLogin(form.school.trim(), target.third, name = form.schoolName.trim(), method = LoginMethod.ENT, autoReconnect = form.stayConnected)
        state.update { it.copy(form = it.form.copy(accountType = target.third, password = "", passwordFromStore = false)) }
        startEnt(target.first, target.third, login, visible = true, persistent = form.stayConnected)
    }

    /** Recharge la page de l’ENT (bouton « Recharger »). */
    fun reloadEnt() {
        if (entActive && !entClaimed) {
            state.update { it.copy(entError = null) }
            entPage.reload()
        }
    }

    private fun startEnt(webUrl: String, type: AccountType, login: SavedLogin?, visible: Boolean, persistent: Boolean) {
        invalidate()
        silent = !visible
        attemptLogin = login
        attemptStayConnected = persistent
        val attempt = generation.incrementAndGet()
        val uri = URI(webUrl)
        entActive = true
        entClaimed = false
        entRevealed = visible
        entOrigin = uri.scheme + "://" + uri.authority
        entRoot = EntRules.rootOf(webUrl)
        entType = type
        entPersistent = persistent
        entNonce = UUID.randomUUID().toString()
        val window = entPage.separateWindow
        state.update {
            if (visible) {
                it.copy(browserStarted = true, pageKind = PageKind.ENT, showBrowser = !window, busy = window, isError = false,
                    formError = null, entError = null, title = EntAttempt.TITLE,
                    message = if (window) ENT_WINDOW else "Utilise les identifiants que tu tapes d’habitude pour ouvrir l’ENT ou ÉduConnect.")
            } else {
                it.copy(browserStarted = true, pageKind = PageKind.ENT, showBrowser = false, busy = true, isError = false,
                    formError = null, entError = null, title = "Reconnexion à Pronote", message = "Connexion en cours…")
            }
        }
        activeJob = scope.launch {
            // `infoMobileApp.json` relu à chaque tentative : le `jetonCAS` est à usage court.
            val prepared = try {
                withContext(io) {
                    val info = try {
                        directory?.info(entRoot)
                    } catch (error: IOException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    info?.casToken to appUuid()
                }
            } catch (_: CancellationException) {
                return@launch
            } catch (error: Exception) {
                if (attempt == generation.get()) failure(messageFor(error, CONNECTION_FAILED), offline = error is IOException)
                return@launch
            }
            if (attempt != generation.get()) return@launch
            entUuid = prepared.second
            val entAttempt = EntAttempt(
                url = EntRules.mobilePage(entRoot, type), origin = entOrigin, uuid = entUuid, casToken = prepared.first,
                nonce = entNonce, script = entScript(), persistent = persistent, visible = visible,
            )
            // Délai maximal de la tentative (le script envoie LOGIN_TIMEOUT à 10 minutes).
            entTimer(attempt, ENT_ATTEMPT_MILLIS + 15_000) { failure(ENT_TIMEOUT) }
            // Mode silencieux : au bout de 20 s sans jeton, la page devient visible (sur ordinateur,
            // l’auxiliaire applique lui-même cette règle).
            if (!visible && !window) entTimer(attempt, 20_000) { revealEnt() }
            entPage.start(entAttempt) { event -> scope.launch { onEntEvent(attempt, event) } }
        }
    }

    /** Événement de la page de l’ENT ; ignoré s’il n’appartient pas à la tentative courante. */
    private fun onEntEvent(attempt: Int, event: EntEvent) {
        if (attempt != generation.get() || !entActive || entClaimed) return
        when (event) {
            is EntEvent.Raw -> EntBridgeGate.accept(event.raw, EntBridgeGate.Attempt(entNonce, entOrigin), event.sourceOrigin, event.isMainFrame, entPage.currentUrl)
                ?.takeIf { it !is EntEvent.Raw }?.let { onEntEvent(attempt, it) }
            is EntEvent.Navigated -> onEntNavigation(attempt, event)
            EntEvent.Hooked -> {
                // Mode silencieux : la page Pronote affiche un formulaire si aucun jeton n’arrive dans les 8 s.
                if (!entRevealed && !entPage.separateWindow) entTimer(attempt, 8_000) { revealEnt() }
            }
            EntEvent.Revealed -> if (!entRevealed) {
                entRevealed = true
                cancelEntTimers()
                state.update { it.copy(busy = true, reconnecting = false, title = EntAttempt.TITLE, message = ENT_EXPIRED, isError = false) }
            }
            is EntEvent.Token -> {
                // Réclamation unique du premier jeton : la page est arrêtée et détruite avant le login natif.
                entClaimed = true
                cancelEntTimers()
                entPage.release()
                connectEnt(attempt, event.login, event.token)
            }
            is EntEvent.Failure -> when (event.code) {
                // Non terminal : la page reste ouverte pour corriger et réessayer.
                "ENT_LOGIN_FAILED" -> {
                    state.update { it.copy(entError = ENT_REFUSED) }
                    revealEnt()
                }
                "LOGIN_TIMEOUT" -> failure(ENT_TIMEOUT)
                "ACCOUNT_NOT_FOUND" -> failure(accountNotFound(entType))
                "WEBVIEW_UNAVAILABLE", "BAD_CONFIG" -> {
                    // Moteur web absent : seul le formulaire « J’ai un identifiant Pronote » reste proposé.
                    state.update { it.copy(entAvailable = false) }
                    failure(ENT_UNAVAILABLE)
                }
                else -> failure(CONNECTION_FAILED)
            }
            EntEvent.Cancelled, EntEvent.Gone -> cancel()
        }
    }

    /**
     * Mode silencieux : une page hors de l’origine Pronote (ENT, ÉduConnect) qui reste affichée 2 s sans
     * nouvelle navigation demande une action de l’utilisateur ; la page devient visible.
     */
    private fun onEntNavigation(attempt: Int, event: EntEvent.Navigated) {
        entOffOrigin?.cancel()
        entOffOrigin = null
        if (entRevealed || entPage.separateWindow || !event.finished) return
        val url = event.url ?: return
        if (url == entOrigin || url.startsWith("$entOrigin/")) return
        entOffOrigin = entTimer(attempt, 2_000) { revealEnt() }
    }

    private fun entTimer(attempt: Int, millis: Long, action: () -> Unit): Job = scope.launch {
        delay(millis)
        if (attempt == generation.get() && entActive && !entClaimed) action()
    }.also { entTimers += it }

    private fun cancelEntTimers() {
        entTimers.forEach { it.cancel() }
        entTimers.clear()
        entOffOrigin = null
    }

    /** Page silencieuse rendue visible : la session de l’ENT a expiré, l’utilisateur se reconnecte. */
    private fun revealEnt() {
        if (entRevealed) return
        entRevealed = true
        entOffOrigin?.cancel()
        entOffOrigin = null
        state.update {
            it.copy(showBrowser = !entPage.separateWindow, busy = entPage.separateWindow, reconnecting = false, isError = false,
                title = EntAttempt.TITLE, message = ENT_EXPIRED)
        }
    }

    /** Login natif par jeton avec le jeton publié par la page mobile, puis la synchronisation habituelle. */
    private fun connectEnt(attempt: Int, login: String, token: String) {
        val credentials = Credentials(EntRules.tokenLoginUrl(entRoot, entType), login, token, entUuid)
        val persistent = entPersistent
        val keepChild = silent
        state.update {
            it.copy(showBrowser = false, busy = true, isError = false, entError = null,
                title = if (silent) "Reconnexion à Pronote" else "Connexion à Pronote", message = "Récupération de ton emploi du temps…")
        }
        activeJob = scope.launch {
            try {
                val binding = Binding(attempt)
                val connection = guard.mutex.withLock {
                    withContext(io) {
                        if (attempt != generation.get()) throw CancellationException()
                        // Ordinateur : le jeton n’est enregistré dans le coffre qu’avec « Rester connecté ».
                        synchronized(guard.vaultLock) { vault.setPersistent(persistent) }
                        PronoteClient(binding.transport, credentials, binding.save, now).also { it.login(PronoteClient.Mode.TOKEN) }
                    }
                }
                if (attempt != generation.get()) return@launch
                // Nouveau compte : l’enfant suivi est oublié ; reconnexion silencieuse du même compte : il est gardé.
                if (!keepChild) synchronized(guard.vaultLock) { if (attempt == generation.get()) vault.saveSelectedChildId(null) }
                rememberLogin()
                binding.adopted = true
                val adopted = Session(connection, binding)
                session = adopted
                silent = false
                entActive = false
                state.update {
                    it.copy(browserStarted = false, showBrowser = false, hasSavedSession = true, savedMethod = LoginMethod.ENT,
                        form = it.form.copy(password = "", passwordFromStore = false))
                }
                sync(attempt, adopted)
            } catch (_: CancellationException) {
            } catch (error: Exception) {
                noteThrottle(error)
                if (attempt != generation.get()) return@launch
                if (error is PronoteException && error.code == "mfa") {
                    // `login` enregistre le jeton renouvelé avant de lever `mfa` : il est abandonné.
                    synchronized(guard.vaultLock) { vault.clear() }
                    if (!direct) {
                        entMfaFallback()
                        return@launch
                    }
                }
                failure(messageFor(error, CONNECTION_FAILED), offline = error is IOException)
            }
        }
    }

    /**
     * Double authentification après le login par jeton : rien n’est contourné. Le jeton est abandonné et
     * le flux existant reprend, page officielle visible dès le départ et sans identifiants, sur
     * `<racine>/<page>` (qui passe par l’ENT) ; la vérification se fait dans la page, puis le QR.
     */
    private fun entMfaFallback() {
        synchronized(guard.vaultLock) { vault.clear() }
        val login = attemptLogin
        val stay = attemptStayConnected
        val webUrl = "$entRoot/${entType.page}"
        val uri = try {
            PronotePolicy.validatedUrl(webUrl)
        } catch (_: Exception) {
            failure(CONNECTION_FAILED)
            return
        }
        open(webUrl, uri, credentials = null, silentAttempt = false, login = login, stayConnected = stay, loginPage = false)
        reveal("Vérification de sécurité", ENT_MFA)
    }

    // endregion

    // region Session native

    /**
     * Liaison d’un client à une tentative. Les requêtes ne partent que pour la tentative courante ;
     * le jeton renouvelé est enregistré aussitôt, sauf après une déconnexion ou, tant que le client
     * n’est pas adopté, après l’annulation de sa tentative.
     */
    private inner class Binding(@Volatile var attempt: Int) {
        private val epoch = guard.epoch.get()
        @Volatile var adopted = false
        /**
         * Connexion par jeton en cours : elle va jusqu’à l’enregistrement du jeton renouvelé, même si la
         * tentative est annulée entre-temps (seule une déconnexion l’arrête). La génération est contrôlée
         * avant l’envoi et à l’adoption du résultat.
         */
        @Volatile var tokenLogin = false

        fun disconnected() = epoch != guard.epoch.get()

        private fun current() = !disconnected() && (tokenLogin || attempt == generation.get())

        val transport = PronoteTransport { method, url, body, headers ->
            if (!current()) throw CancellationException()
            this@PronoteConnectionController.transport.request(method, url, body, headers).also { if (!current()) throw CancellationException() }
        }

        val save: (Credentials) -> Unit = { credentials ->
            synchronized(guard.vaultLock) {
                if (epoch == guard.epoch.get() && (tokenLogin || adopted || attempt == generation.get())) vault.save(credentials)
            }
        }
    }

    private inner class Session(val client: PronoteClient, val binding: Binding)

    /**
     * Reconnexion d’une session établie : par jeton pour une session mobile (QR, ENT), par mot de passe
     * pour la connexion directe de l’ordinateur (page web `?login=true`).
     */
    private fun reloginMode(credentials: Credentials) =
        if (credentials.url.substringBefore('?').substringAfterLast('/').startsWith("mobile.")) PronoteClient.Mode.TOKEN else PronoteClient.Mode.PASSWORD

    /** Connexion par jeton non interruptible jusqu’à l’enregistrement du jeton renouvelé. */
    private fun loginByToken(binding: Binding, client: PronoteClient) {
        binding.tokenLogin = true
        try {
            client.login(reloginMode(client.credentials))
        } finally {
            binding.tokenLogin = false
        }
    }

    private fun connectQr(image: String, code: String) {
        val attempt = generation.get()
        state.update { it.copy(busy = true, isError = false, message = "Récupération de ton emploi du temps…") }
        activeJob = scope.launch {
            try {
                val binding = Binding(attempt)
                val connection = guard.mutex.withLock {
                    withContext(io) {
                        val credentials = PronotePolicy.credentialsFromQr(decodeQr(image), code, appUuid(), origin)
                        PronoteClient(binding.transport, credentials, binding.save, now).also { it.login(PronoteClient.Mode.QR) }
                    }
                }
                if (attempt != generation.get()) return@launch
                synchronized(guard.vaultLock) { if (attempt == generation.get()) vault.saveSelectedChildId(null) }
                rememberLogin()
                binding.adopted = true
                val adopted = Session(connection, binding)
                session = adopted
                silent = false
                state.update { it.copy(browserStarted = false, showBrowser = false, hasSavedSession = true, form = it.form.copy(password = "", passwordFromStore = false)) }
                // Le jeton suffit désormais : cookies, stockage et cache de la page officielle sont effacés.
                page.clearBrowsingData()
                page.release()
                sync(attempt, adopted)
            } catch (_: CancellationException) {
            } catch (error: Exception) {
                noteThrottle(error)
                if (attempt != generation.get()) return@launch
                if (error is PronoteException && error.code == "mfa") {
                    // Vérification exigée par l’API après l’enregistrement du jeton : ce jeton ne servira pas,
                    // il est effacé (sinon chaque lancement recommencerait) et la page officielle est affichée.
                    synchronized(guard.vaultLock) { vault.clear() }
                    claimed = false
                    rearmOnVisiblePage(
                        "Vérification de sécurité",
                        "Pronote demande une vérification : termine-la dans cette page, la connexion continuera ensuite.",
                    )
                    return@launch
                }
                failure(messageFor(error, "La connexion à Pronote n’a pas abouti. Réessaie dans quelques instants."), offline = error is IOException)
            }
        }
    }

    /** Après une connexion réussie par le formulaire : identifiants enregistrés selon « Rester connecté ». */
    private fun rememberLogin() {
        val login = attemptLogin ?: return
        attemptLogin = null
        val store = loginStore ?: return
        if (login.method == LoginMethod.ENT) {
            // Compte ENT : aucun mot de passe ; « Rester connecté » permet la reconnexion par la session web de l’ENT.
            store.save(login.copy(username = null, password = null, autoReconnect = attemptStayConnected))
            state.update { it.copy(hasStoredPassword = false, savedMethod = LoginMethod.ENT) }
            return
        }
        // « Rester connecté » désactivé : le mot de passe enregistré est toujours effacé.
        if (attemptStayConnected) {
            store.save(login.copy(autoReconnect = true))
        } else {
            store.save(SavedLogin(login.school, login.accountType, name = login.name))
        }
        state.update { it.copy(hasStoredPassword = attemptStayConnected, savedMethod = LoginMethod.PRONOTE) }
    }

    /** Reprise par jeton enregistré (au lancement ou à la demande). */
    fun restoreSaved() {
        if (state.value.browserStarted || activeJob?.isActive == true) return
        if (throttle.isBlocked(now())) {
            showBlocked()
            return
        }
        if (vault.load() == null) {
            handleRefusedToken(null)
            return
        }
        val attempt = generation.incrementAndGet()
        state.update { it.copy(busy = true, isError = false, title = "Reconnexion à Pronote", message = "Connexion en cours…") }
        activeJob = scope.launch {
            try {
                val binding = Binding(attempt)
                val connection = guard.mutex.withLock {
                    // Lu sous le verrou : la synchronisation d’arrière-plan a pu renouveler le jeton.
                    // Génération contrôlée avant l’envoi : une reprise annulée ne part pas.
                    if (attempt != generation.get()) throw CancellationException()
                    val credentials = vault.load() ?: throw PronoteException("login", "")
                    if (vault.needsRelogin()) throw PronoteException("login", "")
                    // Une fois partie, la connexion par jeton va jusqu’à l’enregistrement du jeton renouvelé
                    // (« Ouvrir sans attendre », retour ou fin du ViewModel ne la coupent pas).
                    withContext(io + NonCancellable) {
                        PronoteClient(binding.transport, credentials, binding.save, now).also { loginByToken(binding, it) }
                    }
                }
                if (attempt != generation.get()) return@launch
                binding.adopted = true
                val adopted = Session(connection, binding)
                session = adopted
                sync(attempt, adopted)
            } catch (_: CancellationException) {
            } catch (error: Exception) {
                noteThrottle(error)
                if (attempt != generation.get()) return@launch
                if (!handleRefusedToken(error)) {
                    // Problème réseau ou serveur : le jeton est conservé et l’app s’ouvre hors ligne.
                    state.update {
                        it.copy(busy = false, isError = true, access = AccessPhase.OFFLINE, title = offlineTitle(error),
                            message = messageFor(error, "La reconnexion à Pronote a échoué. Réessaie plus tard."))
                    }
                }
            }
        }
    }

    /**
     * Jeton refusé (ou vérification de sécurité exigée) : il est effacé. Avec des identifiants
     * enregistrés, une seule reconnexion silencieuse est tentée ; sinon l’écran de connexion revient.
     * @param error `null` si aucun jeton n’est enregistré.
     */
    private fun handleRefusedToken(error: Exception?): Boolean {
        if (error != null && (error !is PronoteException || error.code !in BackgroundSync.REFUSED)) return false
        session = null
        synchronized(guard.vaultLock) { vault.clear() }
        state.update { it.copy(hasSavedSession = false, account = null) }
        if (canReconnectSilently()) {
            when {
                throttle.isBlocked(now()) -> showBlocked()
                // Reconnexion silencieuse déjà faite ou plafond horaire : hors ligne, « Réessayer » reste possible.
                silentUsed || !throttle.silentAllowed(now()) -> silentDeferred()
                // Lancé hors du traitement en cours, qui est invalidé par la nouvelle tentative.
                else -> scope.launch { startSilent(automatic = true) }
            }
        } else {
            val mfa = error is PronoteException && error.code == "mfa"
            signedOut(if (mfa) messageFor(error, "") else "Ta connexion à Pronote a expiré. Reconnecte-toi pour continuer.")
        }
        return true
    }

    /** Identifiants enregistrés et reconnexion automatique permise (pas de déconnexion volontaire). */
    private fun canReconnectSilently() = storedSilentMethod() != null

    /**
     * Reconnexion silencieuse permise par l’établissement mémorisé : mot de passe Pronote enregistré, ou
     * compte ENT avec « Rester connecté » sur un appareil qui peut afficher la page de l’ENT.
     */
    private fun storedSilentMethod(): LoginMethod? {
        val stored = loginStore?.load() ?: return null
        if (!stored.autoReconnect) return null
        return when {
            stored.method == LoginMethod.ENT -> LoginMethod.ENT.takeIf { entPage.available && state.value.entAvailable }
            state.value.hasStoredPassword && stored.username != null && stored.password != null -> LoginMethod.PRONOTE
            else -> null
        }
    }

    /**
     * Reconnexion silencieuse automatique non autorisée pour l’instant : l’app s’ouvre hors ligne sur les
     * données locales, avec le bandeau et « Réessayer » (comme iOS). L’écran de connexion est réservé à
     * l’absence de connexion enregistrée, à la déconnexion volontaire et au mot de passe refusé.
     */
    private fun silentDeferred() {
        session = null
        state.update {
            it.copy(browserStarted = false, showBrowser = false, busy = false, reconnecting = false, isError = true,
                access = AccessPhase.OFFLINE, title = "Reconnexion en attente",
                message = "Ta connexion à Pronote a expiré. Touche Réessayer pour te reconnecter.")
        }
    }

    private fun offlineTitle(error: Exception) = if (error is IOException) "Hors ligne" else "Pronote indisponible"

    /** Bandeau hors ligne ou bouton Actualiser : nouvel essai, sans déconnecter (action de l’utilisateur). */
    fun retry() {
        if (throttle.isBlocked(now())) {
            showBlocked()
            return
        }
        when {
            session != null -> refresh()
            vault.load() != null -> restoreSaved()
            (state.value.hasStoredPassword || storedSilentMethod() == LoginMethod.ENT) && !state.value.browserStarted -> startSilent()
            else -> signedOut("Ta connexion à Pronote a expiré. Reconnecte-toi pour continuer.")
        }
    }

    /**
     * Retour au premier plan : reconnexion si l’arrière-plan a trouvé le jeton refusé, sinon
     * synchronisation si la dernière date de plus de six heures.
     */
    fun onForeground() {
        val current = state.value
        if (current.access !in setOf(AccessPhase.CONNECTED, AccessPhase.OFFLINE) || current.busy || current.browserStarted) return
        if (activeJob?.isActive == true) return
        // Erreur 25 récente : aucun essai automatique.
        if (throttle.isBlocked(now())) return
        // Sans session ni jeton (reconnexion silencieuse déjà tentée) : seul l’utilisateur relance.
        if (session == null && vault.load() == null) return
        if (vault.load() != null && vault.needsRelogin()) {
            handleRefusedToken(PronoteException("login", ""))
            return
        }
        val last = lastSync()
        if (last == null || Duration.between(last, now()) > FOREGROUND_SYNC_AFTER) retry()
    }

    /** Les feuilles personnelles et leurs programmes ne nécessitent pas de compte Pronote. */
    fun useLocally() {
        if (state.value.access != AccessPhase.SIGNED_OUT || state.value.busy || state.value.browserStarted) return
        state.update { it.copy(access = AccessPhase.OFFLINE, isError = false, title = "Cours personnels", message = "Utilisation locale sans Pronote. Tes feuilles et révisions sont enregistrées sur $device.") }
    }

    /** Ouvre l’app sur les données locales sans attendre la fin de la reprise. */
    fun skipResume() {
        if (state.value.access != AccessPhase.CHECKING) return
        cancel(reset = false)
        page.release()
        state.update {
            it.copy(access = AccessPhase.OFFLINE, browserStarted = false, showBrowser = false, isError = true, title = "Synchronisation interrompue",
                message = "Les données enregistrées sur $device sont affichées. Réessaie quand tu veux.")
        }
    }

    /** Relit les 14 prochains jours (session existante, reconnectée par jeton si elle a expiré). */
    fun refresh(childId: String? = null) {
        val current = session
        if (current == null) {
            retry()
            return
        }
        if (state.value.busy) return
        val attempt = generation.get()
        if (childId != null) synchronized(guard.vaultLock) { vault.saveSelectedChildId(childId) }
        activeJob = scope.launch { sync(attempt, current, childId) }
    }

    fun selectChild(childId: String) = refresh(childId)

    private suspend fun sync(attempt: Int, current: Session, childId: String? = null) {
        val connection = current.client
        current.binding.attempt = attempt
        state.update { it.copy(busy = true, isError = false, title = "Synchronisation", message = "Lecture de l’emploi du temps des 14 prochains jours…") }
        try {
            if (fetchSchoolGrades) {
                val wanted = childId ?: synchronized(guard.vaultLock) { vault.selectedChildId() } ?: connection.selectedChildId
                storeGrades(connection.gradeScopeFor(wanted).orEmpty(), null) { attempt == generation.get() && session === current && !current.binding.disconnected() }
            }
            val lessons = guard.mutex.withLock {
                withContext(io) {
                    val wanted = childId ?: synchronized(guard.vaultLock) { vault.selectedChildId() }
                    withSession(current) { read(connection, wanted) }
                }
            }
            if (attempt != generation.get()) return
            storeLessons(lessons)
            if (attempt != generation.get()) return
            // Synchronisation réussie : une nouvelle reconnexion silencieuse redevient possible.
            silentUsed = false
            scheduler?.schedule()
            state.update {
                it.copy(busy = false, isError = false, reconnecting = false, hasSavedSession = true, access = AccessPhase.CONNECTED,
                    title = "Pronote connecté", message = "Emploi du temps à jour.",
                    account = PronoteAccount(connection.accountName, connection.children, connection.selectedChildId))
            }
            if (fetchSchoolGrades) {
                val child = connection.selectedChildId
                val key = connection.gradeScope.orEmpty()
                val valid = { attempt == generation.get() && session === current && !current.binding.disconnected() && connection.selectedChildId == child && synchronized(guard.vaultLock) { vault.selectedChildId() } in listOf(null, child) }
                storeGrades(key, null, valid)
                if (key.isNotEmpty()) try {
                    val grades = guard.mutex.withLock { withContext(io) { withSession(current) { connection.grades(today()) } } }
                    if (valid()) storeGrades(key, grades, valid)
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    // Notes absentes pour ce compte (onglet masqué, aucune période) : état durable, aucune alerte.
                    if ((error as? PronoteException)?.code != "grades-unavailable") {
                        noteThrottle(error)
                        if (valid()) state.update { it.copy(message = "Emploi du temps à jour. Notes non actualisées : réessaie plus tard.") }
                    }
                }
            }
        } catch (_: CancellationException) {
        } catch (error: Exception) {
            noteThrottle(error)
            if (attempt == generation.get() && !handleRefusedToken(error)) {
                state.update {
                    it.copy(busy = false, isError = true, reconnecting = false,
                        title = if (it.access == AccessPhase.CONNECTED) "Synchronisation impossible" else offlineTitle(error),
                        access = if (it.access == AccessPhase.CONNECTED) AccessPhase.CONNECTED else AccessPhase.OFFLINE,
                        message = messageFor(error, "Lecture de l’emploi du temps impossible. Réessaie plus tard."),
                        account = PronoteAccount(connection.accountName, connection.children, connection.selectedChildId))
                }
            }
        }
    }

    private fun read(connection: PronoteClient, childId: String?): List<Lesson> {
        if (childId != null && connection.children.any { it.id == childId }) connection.selectChild(childId)
        return connection.timetable(today(), 14)
    }

    /** Lecture du cahier de textes : instantané et marque de la session qui l’a lu. */
    class NotebookRead(val snapshot: NotebookSnapshot, val stamp: Any, val agendaScope: String? = null)

    /**
     * Cahier de textes en lecture seule (28 jours) avec la session courante, sous le verrou partagé.
     * Une session expirée est reconnectée une fois par jeton, comme la synchronisation.
     */
    suspend fun readNotebook(anchor: LocalDate? = null): NotebookRead {
        val current = session ?: throw PronoteException("offline", NOTEBOOK_OFFLINE)
        if (throttle.isBlocked(now())) throw PronoteException(PronoteThrottle.BLOCKED_CODE, PronoteThrottle.BLOCKED_MESSAGE)
        return try {
            readNotebookLocked(current, anchor)
        } catch (error: PronoteException) {
            noteThrottle(error)
            throw error
        }
    }

    private suspend fun readNotebookLocked(current: Session, anchor: LocalDate?): NotebookRead {
        return guard.mutex.withLock {
            if (session !== current || current.binding.disconnected()) throw PronoteException("offline", NOTEBOOK_OFFLINE)
            withContext(io) {
                val connection = current.client
                val wanted = synchronized(guard.vaultLock) { vault.selectedChildId() }
                fun read(): NotebookSnapshot {
                    if (wanted != null) {
                        if (connection.children.none { it.id == wanted }) {
                            throw PronoteException("notebook-unavailable", "L’élève sélectionné n’est plus disponible.")
                        }
                        connection.selectChild(wanted)
                    }
                    return connection.notebook(anchor ?: today())
                }
                val snapshot = withSession(current) { read() }
                if (current.binding.disconnected() || session !== current) throw PronoteException("offline", NOTEBOOK_OFFLINE)
                NotebookRead(snapshot, connection.sessionStamp, agendaScopeForChild(connection.selectedChildId))

            }
        }
    }

    /**
     * Règle d’expiration de session (`PronoteSessionRules`) : reconnexion préventive après 10 minutes
     * d’inactivité, puis une reconnexion par jeton et un rejeu si la session s’avère perdue.
     */
    private fun <T> withSession(current: Session, read: () -> T): T =
        PronoteSessionRules.run(current.client, now(), relogin = { reloginByToken(current) }, read = read)

    /** Reconnexion par jeton depuis un état propre, avec le jeton le plus récent du coffre. */
    private fun reloginByToken(current: Session) {
        vault.load()?.let { current.client.useCredentials(it) }
        loginByToken(current.binding, current.client)
    }

    /**
     * Télécharge une pièce jointe lue avec la session [stamp] vers [target] (cache privé). Si la session
     * a changé (inactivité, reconnexion), le cahier de textes est relu avant le GET : les identifiants
     * de pièces jointes sont liés à la session. Un échec est retenté une fois après reconnexion.
     * @return la nouvelle lecture du cahier de textes si elle a eu lieu, sinon `null`.
     */
    suspend fun downloadAttachment(stamp: Any, id: String, name: String, target: java.io.File, expectedScope: String? = agendaScope()): NotebookRead? {
        val current = session ?: throw PronoteException("offline", NOTEBOOK_OFFLINE)
        if (throttle.isBlocked(now())) throw PronoteException(PronoteThrottle.BLOCKED_CODE, PronoteThrottle.BLOCKED_MESSAGE)
        return try {
            guard.mutex.withLock {
                // Contrôlé sous le verrou, juste avant le GET : rien ne part après une déconnexion.
                if (session !== current || current.binding.disconnected()) throw PronoteException("offline", NOTEBOOK_OFFLINE)
                withContext(io) {
                    val connection = current.client
                    var reread: NotebookRead? = null
                    fun requireScope() {
                        if (current.binding.disconnected() || agendaScope() != expectedScope ||
                            agendaScopeForChild(connection.selectedChildId) != expectedScope
                        ) throw PronoteException("offline", NOTEBOOK_OFFLINE)
                    }
                    fun refreshIds() {
                        val wanted = synchronized(guard.vaultLock) { vault.selectedChildId() }
                        if (wanted != null && connection.children.any { it.id == wanted }) connection.selectChild(wanted)
                        requireScope()
                        val snapshot = connection.notebook(today())
                        val present = snapshot.sessions.any { s -> s.contents.any { c -> c.attachments.any { it.id == id } } } ||
                            snapshot.homework.any { h -> h.attachments.any { it.id == id } }
                        reread = NotebookRead(snapshot, connection.sessionStamp, expectedScope)
                        if (!present) throw PronoteException("download", PronoteClient.DOWNLOAD_UNAVAILABLE)
                    }
                    if (connection.isIdle(now())) {
                        reloginByToken(current)
                        refreshIds()
                    } else if (connection.sessionStamp !== stamp) {
                        refreshIds()
                    }
                    try {
                        requireScope()
                        connection.download(id, name, files, target)
                    } catch (error: PronoteException) {
                        // Statut inattendu : la session a pu expirer. Une reconnexion, une relecture, un essai.
                        if (error.code != "download") throw error
                        reloginByToken(current)
                        refreshIds()
                        requireScope()
                        connection.download(id, name, files, target)
                    }
                    requireScope()
                    reread
                }
            }
        } catch (error: Exception) {
            try {
                Files.deleteIfExists(target.toPath())
            } catch (cleanupError: IOException) {
                error.addSuppressed(cleanupError)
            }
            if (error is PronoteException) noteThrottle(error)
            throw error
        }
    }

    /** Messages sans détail technique ; les codes internes ne sont jamais affichés. */
    private fun messageFor(error: Exception, fallback: String): String = when {
        error is PronoteException && error.code == "mfa" && direct -> DIRECT_MFA
        error is PronoteException && error.code == "mfa" ->
            "Pronote demande une vérification de sécurité. Reconnecte-toi pour la terminer."
        error is PronoteException && error.code == PronoteThrottle.BLOCKED_CODE -> PronoteThrottle.BLOCKED_MESSAGE
        error is PronoteException && error.code == "url" -> error.message
        error is IOException -> "Pronote est injoignable. Vérifie ta connexion internet, puis réessaie."
        else -> fallback
    }

    /** Portée locale opaque : ni mot de passe, ni identifiant de devoir. */
    fun agendaScope(): String? {
        val wanted = synchronized(guard.vaultLock) { vault.selectedChildId() }
        return agendaScopeForChild(wanted ?: state.value.account?.selectedChildId)
    }

    private fun agendaScopeForChild(child: String?): String? {
        val current = state.value
        if (current.access != AccessPhase.CONNECTED && current.access != AccessPhase.OFFLINE) return null
        val token = synchronized(guard.vaultLock) { vault.load() }
        val local = loginStore?.load()
        val username = token?.username?.takeIf { it.isNotBlank() } ?: local?.username?.takeIf { it.isNotBlank() } ?: return null
        val address = token?.url ?: local?.let { runCatching { PronotePolicy.schoolAddress(it.school, it.accountType) }.getOrNull() } ?: return null
        val uri = runCatching { java.net.URI(address) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.path.endsWith("parent.html", true) && child.isNullOrBlank()) return null
        return fr.jmethod.app.model.agendaFingerprint(listOf(host, uri.port.toString(), uri.path.replace("/mobile.", "/"), username, child.orEmpty()))
    }

    // endregion

    /** Invalide la tentative en cours et tous ses résultats tardifs, sans changer l’écran. */
    private fun invalidate() {
        generation.incrementAndGet()
        watchdog?.cancel()
        activeJob?.cancel()
        activeJob = null
        pendingCredentials = null
        attemptLogin = null
        silent = false
        claimed = true
        if (state.value.browserStarted && state.value.pageKind == PageKind.OFFICIAL) stopScript()
        if (entActive) {
            // Page de l’ENT arrêtée et détruite ; ses messages tardifs sont ignorés (génération).
            entActive = false
            entClaimed = true
            cancelEntTimers()
            entPage.release()
        }
    }

    /** Annulation par l’utilisateur. */
    fun cancel(reset: Boolean = true) {
        val wasSilent = silent
        invalidate()
        state.update {
            // Reprise interrompue au lancement : la session reste, l’app s’ouvre hors ligne.
            val access = if (it.access == AccessPhase.CHECKING) AccessPhase.OFFLINE else it.access
            it.copy(busy = false, reconnecting = false, access = access)
        }
        if (reset) {
            page.release()
            if (wasSilent && vault.load() == null) {
                signedOut("Reconnecte-toi pour continuer.")
            } else {
                state.update {
                    it.copy(browserStarted = false, showBrowser = false, isError = false, title = "Connexion annulée",
                        message = "Tu peux relancer la connexion quand tu veux.", formError = null)
                }
            }
        }
    }

    /**
     * Déconnexion : jeton, enfant suivi, cookies, stockage web, créneaux importés et synchronisation
     * d’arrière-plan supprimés ; cours et révisions restent. Les identifiants enregistrés sont gardés
     * pour préremplir le formulaire (sans reconnexion automatique), sauf si [forgetCredentials].
     */
    fun disconnect(forgetCredentials: Boolean = false) {
        cancel(reset = false)
        session = null
        synchronized(guard.vaultLock) {
            guard.epoch.incrementAndGet()
            vault.clear()
        }
        val store = loginStore
        if (store != null) {
            if (forgetCredentials) store.forgetCredentials() else store.load()?.let { store.save(it.copy(autoReconnect = false)) }
        }
        val kept = if (forgetCredentials) null else store?.load()
        scheduler?.cancel()
        page.clearBrowsingData()
        page.release()
        // Session web de l’ENT (cookies de l’ENT et d’ÉduConnect) effacée avec le reste.
        entPage.clearSession()
        state.update {
            it.copy(browserStarted = false, showBrowser = false, account = null, hasSavedSession = false, entError = null,
                hasStoredPassword = kept?.password != null, savedMethod = kept?.method, reconnecting = false, isError = false, access = AccessPhase.SIGNED_OUT,
                title = "Tu es déconnecté", formError = null,
                form = if (kept != null) prefilled(it.form, kept) else it.form.copy(username = "", password = "", passwordFromStore = false),
                message = "Ton emploi du temps importé a été retiré de $device. Tes cours et tes révisions restent enregistrés.")
        }
        scope.launch { clearLessons() }
    }

    fun dispose() {
        generation.incrementAndGet()
        watchdog?.cancel()
        activeJob?.cancel()
    }

    private companion object {
        const val NOTEBOOK_OFFLINE = "Le cahier de textes se lit avec ta connexion Pronote. Actualise depuis les Réglages ou réessaie quand tu es en ligne."
        const val DIRECT_MFA = "Ton compte Pronote demande une double authentification (code personnel ou appareil de confiance). " +
            "J-Method sur ordinateur ne la prend pas encore en charge : utilise l’app sur ton téléphone en attendant."
        const val REJECTED = "Pronote a refusé l’identifiant ou le mot de passe. Utilise ceux de Pronote, pas ceux d’ÉduConnect, puis réessaie."
        const val SCHOOL_NOT_FOUND = "Établissement introuvable. Saisis le code de ton établissement (par exemple abcd1234) ou l’adresse de ta page Pronote."
        const val CONNECTION_FAILED = "La connexion à Pronote n’a pas abouti. Réessaie dans quelques instants."
        // Textes de `native/shared/sign-in-help.md` (« Page de l’ENT »).
        const val ENT_REFUSED = "Pronote a refusé la connexion. Vérifie ton compte ou réessaie."
        const val ENT_TIMEOUT = "La connexion a pris trop de temps. Réessaie."

        /** Page « Identification impossible » : compte ENT reconnu, mais absent de l’espace choisi. */
        fun accountNotFound(type: AccountType): String = when (type) {
            AccountType.STUDENT -> "Ton compte n’a pas été trouvé dans l’espace Élève. Si tu es parent, choisis Parent et réessaie."
            AccountType.PARENT -> "Ton compte n’a pas été trouvé dans l’espace Parent. Si tu es élève, choisis Élève et réessaie."
        }
        const val ENT_EXPIRED = "Ta session ENT a expiré : reconnecte-toi."
        const val ENT_MFA = "Pronote demande une vérification de sécurité : termine-la dans la page."
        const val ENT_WINDOW = "Termine la connexion dans la fenêtre « Connexion à l’ENT »."
        const val ENT_UNAVAILABLE = "La connexion par l’ENT n’est pas disponible sur cet appareil. Utilise ton identifiant Pronote."
        const val ENT_ATTEMPT_MILLIS = 600_000L
        val FOREGROUND_SYNC_AFTER: Duration = Duration.ofHours(6)
    }
}
