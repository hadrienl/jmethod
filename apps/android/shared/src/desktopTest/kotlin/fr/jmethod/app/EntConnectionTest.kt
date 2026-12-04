package fr.jmethod.app

import fr.jmethod.app.ConnectionControllerTest.FakeLoginStore
import fr.jmethod.app.ConnectionControllerTest.FakeVault
import fr.jmethod.app.ConnectionControllerTest.Companion.APP_UUID
import fr.jmethod.app.pronote.AccessPhase
import fr.jmethod.app.pronote.AccountType
import fr.jmethod.app.pronote.Credentials
import fr.jmethod.app.pronote.EntAttempt
import fr.jmethod.app.pronote.EntEvent
import fr.jmethod.app.pronote.EntPage
import fr.jmethod.app.pronote.EntRules
import fr.jmethod.app.pronote.HttpResult
import fr.jmethod.app.pronote.Lesson
import fr.jmethod.app.pronote.LoginFlow
import fr.jmethod.app.pronote.LoginMethod
import fr.jmethod.app.pronote.MemoryThrottle
import fr.jmethod.app.pronote.OfficialPage
import fr.jmethod.app.pronote.PageKind
import fr.jmethod.app.pronote.PronoteConnectionController
import fr.jmethod.app.pronote.PronoteThrottle
import fr.jmethod.app.pronote.SavedLogin
import fr.jmethod.app.pronote.SchoolDirectoryClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate

/** Parcours ENT du contrôleur (`native/shared/ent-login.md`) : réussite, refus, double authentification, mode silencieux. */
@OptIn(ExperimentalCoroutinesApi::class)
class EntConnectionTest {
    /** Page de l’ENT simulée : les événements restent livrables après libération (messages tardifs). */
    private class FakeEntPage(override val available: Boolean = true, override val separateWindow: Boolean = false) : EntPage {
        override var currentUrl: String? = null
        val attempts = mutableListOf<EntAttempt>()
        var events: ((EntEvent) -> Unit)? = null
        var released = 0
        var cleared = 0
        var reloaded = 0
        override fun start(attempt: EntAttempt, events: (EntEvent) -> Unit) {
            attempts += attempt
            this.events = events
            currentUrl = attempt.url
        }
        override fun reload() { reloaded++ }
        override fun release() { released++ }
        override fun clearSession() { cleared++ }
        fun emit(event: EntEvent) = events!!.invoke(event)

        fun raw(type: String, nonce: String = attempts.last().nonce, frame: Boolean = true, extra: JSONObject.() -> Unit = {}) {
            val attempt = attempts.last()
            val message = JSONObject().put("version", 1).put("nonce", nonce).put("type", type).put("origin", attempt.origin)
                .put("url", EntRules.withoutQuery(attempt.url)).apply(extra).toString()
            emit(EntEvent.Raw(message, attempt.origin, frame))
        }

        fun token(login: String = "eleve.test", token: String = TOKEN) = raw("token") { put("login", login).put("token", token) }
    }

    private class FakePage : OfficialPage {
        override var currentUrl: String? = null
        val loaded = mutableListOf<String>()
        val scripts = mutableListOf<String>()
        override fun load(url: String) { loaded += url; currentUrl = url }
        override fun evaluate(script: String) { scripts += script }
        override fun release() {}
        override fun clearBrowsingData() {}
    }

    private val scope = TestScope(UnconfinedTestDispatcher())
    private val dispatcher = UnconfinedTestDispatcher(scope.testScheduler)
    private val origin = "https://abcd1234.index-education.net"
    private val root = "$origin/pronote"
    private val now: Instant = Instant.parse("2026-12-04T19:00:00Z")
    private val infoRequests = mutableListOf<String>()

    @After
    fun tearDown() = scope.cancel()

    /** `infoMobileApp.json` synthétique : ENT actif avec un jetonCAS frais. */
    private val directory = SchoolDirectoryClient { _, url, _, _, _ ->
        infoRequests += url
        HttpResult(200, emptyMap(), """{"nomEtab":"COLLEGE DES TILLEULS","CAS":{"actif":true,"jetonCAS":"SYNTHETIQUE0123456789ABCDEF"}}""")
    }

    private fun controller(
        server: FakePronoteServer,
        ent: FakeEntPage,
        vault: fr.jmethod.app.pronote.SessionVault = FakeVault(),
        store: FakeLoginStore = FakeLoginStore(),
        page: FakePage = FakePage(),
        stored: MutableList<List<Lesson>> = mutableListOf(),
        throttle: PronoteThrottle = MemoryThrottle(),
        flow: LoginFlow = LoginFlow.OFFICIAL_PAGE,
    ) = PronoteConnectionController(
        scope = scope,
        io = dispatcher,
        page = page,
        vault = vault,
        transport = server.transport,
        decodeQr = { server.qr("4321") },
        automationScript = { "/* script */" },
        today = { LocalDate.of(2026, 12, 4) },
        storeLessons = { stored += it },
        loginStore = store,
        now = { now },
        random = object : SecureRandom() {
            override fun nextInt(bound: Int) = 4321
        },
        throttle = throttle,
        appUuid = { APP_UUID },
        loginFlow = flow,
        entPage = ent,
        entScript = { "/* PronoteEntHook.js */" },
        directory = directory,
    )

    private fun chooseAndSignIn(controller: PronoteConnectionController, stayConnected: Boolean = true) {
        controller.onSchoolChosen(root, "Collège des Tilleuls")
        controller.onStayConnectedChange(stayConnected)
        controller.signInWithEnt()
    }

    @Test
    fun entSignInLogsInByTokenAndRemembersTheMethod() {
        val server = FakePronoteServer(token = TOKEN).lesson("c1", "07/12/2026 08:30:00", "MATHEMATIQUES", end = "07/12/2026 09:30:00")
        val ent = FakeEntPage()
        val vault = FakeVault()
        val store = FakeLoginStore()
        val stored = mutableListOf<List<Lesson>>()
        val controller = controller(server, ent, vault, store, stored = stored)
        chooseAndSignIn(controller)
        val state = controller.uiState.value
        assertTrue(state.browserStarted)
        assertEquals(PageKind.ENT, state.pageKind)
        assertTrue(state.showBrowser)
        assertEquals("Connexion à l’ENT", state.title)
        // Page mobile, jetonCAS frais lu dans infoMobileApp.json, UUID appli stable, session conservée.
        val attempt = ent.attempts.single()
        assertEquals("$root/mobile.eleve.html?fd=1", attempt.url)
        assertEquals(origin, attempt.origin)
        assertEquals("SYNTHETIQUE0123456789ABCDEF", attempt.casToken)
        assertEquals(APP_UUID, attempt.uuid)
        assertTrue(attempt.visible)
        assertTrue(attempt.persistent)
        assertEquals("/* PronoteEntHook.js */", attempt.script)
        assertEquals(listOf("$root/infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4"), infoRequests)

        // Messages refusés : autre nonce, cadre secondaire, page de l’ENT.
        ent.raw("token", nonce = "fedcba9876543210fedc") { put("login", "eleve.test").put("token", TOKEN) }
        ent.raw("token", frame = false) { put("login", "eleve.test").put("token", TOKEN) }
        ent.currentUrl = "https://cas.ent-exemple.invalid/login"
        ent.token()
        assertTrue(server.calls.isEmpty())
        ent.currentUrl = attempt.url
        ent.raw("progress") { put("stage", "hooked") }

        ent.token()
        ent.token()
        assertEquals(1, server.calls.count { it == "Authentification" })
        val identification = server.identifications.single()
        assertTrue(identification.getBoolean("enConnexionAppliMobile"))
        assertEquals(APP_UUID, identification.getString("uuidAppliMobile"))
        assertEquals(EntRules.tokenLoginUrl(root, AccountType.STUDENT), vault.credentials?.url)
        assertEquals("jeton-rotation-1", vault.credentials?.password)
        assertEquals(APP_UUID, vault.credentials?.uuid)
        assertTrue(ent.released >= 1)
        val after = controller.uiState.value
        assertEquals(AccessPhase.CONNECTED, after.access)
        assertFalse(after.browserStarted)
        assertEquals("MATHEMATIQUES", stored.single().single().subject)
        // Coffre : établissement, nom, espace et méthode, jamais de mot de passe.
        assertEquals(SavedLogin(root, AccountType.STUDENT, null, null, true, "Collège des Tilleuls", LoginMethod.ENT), store.value)
        assertFalse(after.hasStoredPassword)
        assertEquals(LoginMethod.ENT, after.savedMethod)
    }

    @Test
    fun refusalIsNotTerminalAndTimeoutEndsTheAttempt() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val controller = controller(server, ent)
        chooseAndSignIn(controller)
        ent.raw("error") { put("code", "ENT_LOGIN_FAILED") }
        var state = controller.uiState.value
        assertTrue(state.browserStarted)
        assertEquals("Pronote a refusé la connexion. Vérifie ton compte ou réessaie.", state.entError)
        controller.reloadEnt()
        assertEquals(1, ent.reloaded)
        assertNull(controller.uiState.value.entError)
        ent.raw("error") { put("code", "LOGIN_TIMEOUT") }
        state = controller.uiState.value
        assertFalse(state.browserStarted)
        assertEquals("La connexion a pris trop de temps. Réessaie.", state.formError)
        // Un message tardif de la tentative terminée est ignoré.
        ent.token()
        assertTrue(server.calls.isEmpty())
    }

    @Test
    fun accountNotFoundEndsTheAttemptAndSuggestsTheOtherSpace() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val controller = controller(server, ent)
        chooseAndSignIn(controller)
        ent.raw("error") { put("code", "ACCOUNT_NOT_FOUND") }
        val state = controller.uiState.value
        assertFalse(state.browserStarted)
        assertTrue(ent.released >= 1)
        assertEquals("Ton compte n’a pas été trouvé dans l’espace Élève. Si tu es parent, choisis Parent et réessaie.", state.formError)
        ent.token()
        assertTrue(server.calls.isEmpty())
    }

    @Test
    fun accountTypeIsAnExplicitChoice() {
        val store = FakeLoginStore(SavedLogin("abcd1234", AccountType.PARENT, autoReconnect = false))
        val controller = controller(FakePronoteServer(token = TOKEN), FakeEntPage(), store = store)
        // Autre établissement : rien n’est présélectionné.
        controller.onSchoolChosen("https://efgh5678.index-education.net/pronote", "Lycée des Ormes")
        assertFalse(controller.uiState.value.form.accountChosen)
        controller.onAccountTypeChange(AccountType.STUDENT)
        assertTrue(controller.uiState.value.form.accountChosen)
        // Établissement mémorisé : son espace est repris.
        controller.onSchoolChosen(root, "Collège des Tilleuls")
        assertTrue(controller.uiState.value.form.accountChosen)
        assertEquals(AccountType.PARENT, controller.uiState.value.form.accountType)
        // Un seul espace ouvert, ou adresse d’un espace : imposé.
        controller.onSchoolChosen("https://efgh5678.index-education.net/pronote", "Lycée des Ormes")
        assertFalse(controller.uiState.value.form.accountChosen)
        controller.onSchoolChosen("https://efgh5678.index-education.net/pronote", "Lycée des Ormes", AccountType.STUDENT)
        assertTrue(controller.uiState.value.form.accountChosen)
        controller.onSchoolChosen("https://ijkl9012.index-education.net/pronote/parent.html", "Lycée des Saules")
        assertEquals(AccountType.PARENT, controller.uiState.value.form.accountType)
        assertTrue(controller.uiState.value.form.accountChosen)
    }

    @Test
    fun cancelInvalidatesLateTokens() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val controller = controller(server, ent)
        chooseAndSignIn(controller)
        controller.cancel()
        assertTrue(ent.released >= 1)
        ent.token()
        assertTrue(server.calls.isEmpty())
        assertEquals(AccessPhase.SIGNED_OUT, controller.uiState.value.access)
    }

    @Test
    fun doubleAuthenticationFallsBackToTheVisibleOfficialPage() {
        val server = FakePronoteServer(token = TOKEN).apply { doubleAuth = 3 }
        val ent = FakeEntPage()
        val vault = FakeVault()
        val store = FakeLoginStore()
        val page = FakePage()
        val controller = controller(server, ent, vault, store, page)
        chooseAndSignIn(controller)
        ent.token()
        // Rien n’est contourné : jeton abandonné, page officielle visible sans identifiants, sans ?login=true.
        assertNull(vault.credentials)
        assertFalse(server.calls.contains("SecurisationCompteDoubleAuth"))
        assertEquals("$root/eleve.html", page.loaded.single())
        var state = controller.uiState.value
        assertEquals(PageKind.OFFICIAL, state.pageKind)
        assertTrue(state.showBrowser)
        assertEquals("Pronote demande une vérification de sécurité : termine-la dans la page.", state.message)
        page.currentUrl = "$root/eleve.html"
        controller.onPageStarted()
        controller.onPageFinished("$root/eleve.html")
        val config = JSONObject(page.scripts.last().substringAfter("window.__JM_CONFIG=").substringBefore(";\n"))
        assertFalse(config.has("credentials"))
        // Vérification terminée dans la page, puis QR : connexion, méthode ENT mémorisée.
        server.doubleAuth = null
        val qr = JSONObject().put("version", 1).put("nonce", config.getString("nonce")).put("type", "qr").put("origin", origin)
            .put("url", "$root/eleve.html").put("pin", "4321").put("image", "data:image/png;base64,AAAA").toString()
        controller.onBridgeMessage(qr, origin, true)
        state = controller.uiState.value
        assertEquals(AccessPhase.CONNECTED, state.access)
        assertEquals(LoginMethod.ENT, store.value?.method)
        assertNull(store.value?.password)
    }

    @Test
    fun refusedTokenReconnectsSilentlyThroughTheEntSession() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val vault = FakeVault().apply { credentials = Credentials(EntRules.tokenLoginUrl(root, AccountType.STUDENT), "eleve.test", "jeton-perime-0123456789", APP_UUID) }
        val store = FakeLoginStore(SavedLogin(root, AccountType.STUDENT, name = "Collège des Tilleuls", method = LoginMethod.ENT))
        val controller = controller(server, ent, vault, store)
        assertEquals(AccessPhase.CHECKING, controller.uiState.value.access)
        controller.start()
        // Jeton refusé : une tentative silencieuse, page masquée avec la session conservée.
        val attempt = ent.attempts.single()
        assertFalse(attempt.visible)
        assertTrue(attempt.persistent)
        assertFalse(controller.uiState.value.showBrowser)
        assertTrue(controller.uiState.value.reconnecting)
        ent.token()
        assertEquals(AccessPhase.CONNECTED, controller.uiState.value.access)
        assertEquals("jeton-rotation-1", vault.credentials?.password)
    }

    @Test
    fun silentPageIsRevealedByTheContractRules() {
        val server = FakePronoteServer(token = TOKEN)
        val store = FakeLoginStore(SavedLogin(root, AccountType.STUDENT, name = "Collège des Tilleuls", method = LoginMethod.ENT))
        val expired = "Ta session ENT a expiré : reconnecte-toi."

        // Page de l’ENT affichée 2 s sans nouvelle navigation.
        val ent = FakeEntPage()
        val controller = controller(server, ent, store = store)
        controller.start()
        ent.emit(EntEvent.Navigated("https://cas.ent-exemple.invalid/login", finished = true))
        scope.advanceTimeBy(1_500)
        ent.emit(EntEvent.Navigated("https://cas.ent-exemple.invalid/login?etape=2", finished = true))
        scope.advanceTimeBy(1_500)
        scope.runCurrent()
        assertFalse(controller.uiState.value.showBrowser)
        scope.advanceTimeBy(600)
        scope.runCurrent()
        assertTrue(controller.uiState.value.showBrowser)
        assertEquals(expired, controller.uiState.value.message)

        // Formulaire Pronote : point d’entrée appelé sans jeton dans les 8 s.
        val ent2 = FakeEntPage()
        val second = controller(server, ent2, store = store)
        second.start()
        ent2.raw("progress") { put("stage", "hooked") }
        scope.advanceTimeBy(7_900)
        scope.runCurrent()
        assertFalse(second.uiState.value.showBrowser)
        scope.advanceTimeBy(200)
        scope.runCurrent()
        assertTrue(second.uiState.value.showBrowser)

        // Au plus tard 20 s.
        val ent3 = FakeEntPage()
        val third = controller(server, ent3, store = store)
        third.start()
        scope.advanceTimeBy(19_900)
        scope.runCurrent()
        assertFalse(third.uiState.value.showBrowser)
        scope.advanceTimeBy(200)
        scope.runCurrent()
        assertTrue(third.uiState.value.showBrowser)
        assertEquals(expired, third.uiState.value.message)
    }

    @Test
    fun withoutStayConnectedARefusedTokenShowsReconnectWithEnt() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val vault = FakeVault().apply { credentials = Credentials(EntRules.tokenLoginUrl(root, AccountType.STUDENT), "eleve.test", "jeton-perime-0123456789", APP_UUID) }
        val store = FakeLoginStore(SavedLogin(root, AccountType.STUDENT, autoReconnect = false, name = "Collège des Tilleuls", method = LoginMethod.ENT))
        val controller = controller(server, ent, vault, store)
        controller.start()
        val state = controller.uiState.value
        assertTrue(ent.attempts.isEmpty())
        assertEquals(AccessPhase.SIGNED_OUT, state.access)
        assertTrue(state.entReconnect)
        assertEquals(root, state.form.school)
        assertEquals("Collège des Tilleuls", state.form.schoolName)
    }

    @Test
    fun disconnectClearsTheEntWebSession() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val store = FakeLoginStore()
        val controller = controller(server, ent, store = store)
        chooseAndSignIn(controller)
        ent.token()
        controller.disconnect()
        assertEquals(1, ent.cleared)
        assertEquals(false, store.value?.autoReconnect)
        assertEquals(LoginMethod.ENT, controller.uiState.value.savedMethod)
    }

    @Test
    fun missingWebEngineLeavesOnlyTheNativeForm() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val controller = controller(server, ent)
        chooseAndSignIn(controller)
        ent.emit(EntEvent.Failure("WEBVIEW_UNAVAILABLE"))
        val state = controller.uiState.value
        assertFalse(state.entAvailable)
        assertFalse(state.browserStarted)
        // Plus de tentative ENT possible.
        controller.signInWithEnt()
        assertEquals(1, ent.attempts.size)
        assertFalse(controller(server, FakeEntPage(available = false)).uiState.value.entAvailable)
    }

    @Test
    fun desktopWindowKeepsTheTokenOnlyWithStayConnected() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage(separateWindow = true)
        val vault = PersistenceVault()
        val controller = controller(server, ent, vault, flow = LoginFlow.DIRECT)
        chooseAndSignIn(controller, stayConnected = false)
        val state = controller.uiState.value
        // Fenêtre séparée : aucune page affichée dans l’app.
        assertFalse(state.showBrowser)
        assertEquals("Termine la connexion dans la fenêtre « Connexion à l’ENT ».", state.message)
        assertFalse(ent.attempts.single().persistent)
        ent.emit(EntEvent.Revealed)
        ent.emit(EntEvent.Token("eleve.test", TOKEN))
        assertEquals(AccessPhase.CONNECTED, controller.uiState.value.access)
        assertEquals(listOf(false), vault.persistent)
        // Session par jeton : une reconnexion se fait par jeton, même sur ordinateur.
        assertEquals(EntRules.tokenLoginUrl(root, AccountType.STUDENT), vault.credentials?.url)
    }

    @Test
    fun desktopDoubleAuthenticationDropsTheRenewedToken() {
        val server = FakePronoteServer(token = TOKEN).apply { doubleAuth = 3 }
        val ent = FakeEntPage(separateWindow = true)
        val vault = PersistenceVault()
        val controller = controller(server, ent, vault, flow = LoginFlow.DIRECT)
        chooseAndSignIn(controller, stayConnected = true)
        ent.emit(EntEvent.Token("eleve.test", TOKEN))
        // Le client a enregistré le jeton renouvelé avant de lever `mfa` : il ne reste pas dans le coffre.
        assertTrue(vault.saves.isNotEmpty())
        assertNull(vault.credentials)
        val state = controller.uiState.value
        assertTrue(state.isError)
        assertFalse(state.access == AccessPhase.CONNECTED)
    }

    @Test
    fun entIsRefusedOutsidePronoteAddresses() {
        val server = FakePronoteServer(token = TOKEN)
        val ent = FakeEntPage()
        val controller = controller(server, ent)
        controller.onSchoolChosen("https://pronote.example.fr/pronote/eleve.html", "Lycée hors annuaire")
        controller.signInWithEnt()
        assertTrue(ent.attempts.isEmpty())
        assertTrue(controller.uiState.value.formError.orEmpty().startsWith("Établissement introuvable"))
    }

    @Test
    fun rememberedCredentialsStayWithTheirSchool() {
        val store = FakeLoginStore(SavedLogin("abcd1234", AccountType.STUDENT, "eleve.test", "secret", autoReconnect = false))
        val controller = controller(FakePronoteServer(token = TOKEN), FakeEntPage(), store = store)
        // Même établissement sous une autre forme (racine de l’annuaire) : identifiants gardés.
        controller.onSchoolChosen(root, "Collège des Tilleuls")
        var form = controller.uiState.value.form
        assertEquals("eleve.test", form.username)
        assertEquals("secret", form.password)
        assertTrue(form.passwordFromStore)
        // Autre établissement : rien de ce qui est enregistré n’y part.
        controller.onSchoolChosen("https://efgh5678.index-education.net/pronote", "Lycée des Ormes")
        form = controller.uiState.value.form
        assertEquals("", form.username)
        assertEquals("", form.password)
        assertFalse(form.passwordFromStore)
    }

    @Test
    fun numericCaseInsensitiveFlagsApplyToTokenLogins() {
        val server = FakePronoteServer(token = TOKEN).apply { modeCompLog = 1 }
        val client = fr.jmethod.app.pronote.PronoteClient(server.transport, Credentials(EntRules.tokenLoginUrl(root, AccountType.STUDENT), "Eleve.Test", TOKEN, APP_UUID))
        client.login(fr.jmethod.app.pronote.PronoteClient.Mode.TOKEN)
        assertTrue(server.calls.contains("ParametresUtilisateur"))
        val refused = FakePronoteServer(token = TOKEN).apply { modeCompLog = 0 }
        val other = fr.jmethod.app.pronote.PronoteClient(refused.transport, Credentials(EntRules.tokenLoginUrl(root, AccountType.STUDENT), "Eleve.Test", TOKEN, APP_UUID))
        assertTrue(runCatching { other.login(fr.jmethod.app.pronote.PronoteClient.Mode.TOKEN) }.isFailure)
    }

    private class PersistenceVault : fr.jmethod.app.pronote.SessionVault {
        var credentials: Credentials? = null
        val persistent = mutableListOf<Boolean>()
        override fun load() = credentials
        val saves = mutableListOf<String>()
        override fun save(credentials: Credentials) { saves += credentials.password; this.credentials = credentials }
        override fun selectedChildId(): String? = null
        override fun saveSelectedChildId(childId: String?) {}
        override fun needsRelogin() = false
        override fun markNeedsRelogin() {}
        override fun clear() { credentials = null }
        override fun setPersistent(persistent: Boolean) { this.persistent += persistent }
    }

    private companion object {
        const val TOKEN = "jeton-ent-0123456789abcdef"
    }
}
