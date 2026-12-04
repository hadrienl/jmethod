package fr.jmethod.app

import fr.jmethod.app.pronote.AccountType
import fr.jmethod.app.pronote.Credentials
import fr.jmethod.app.pronote.EntAttempt
import fr.jmethod.app.pronote.EntBridgeGate
import fr.jmethod.app.pronote.EntEvent
import fr.jmethod.app.pronote.EntHelperProtocol
import fr.jmethod.app.pronote.EntLoginHelper
import fr.jmethod.app.pronote.EntRules
import fr.jmethod.app.pronote.LoginMethod
import fr.jmethod.app.pronote.MemoryVault
import fr.jmethod.app.pronote.SavedLogin
import fr.jmethod.app.pronote.SavedLoginCodec
import fr.jmethod.app.pronote.SecretLoginStore
import fr.jmethod.app.pronote.SecretStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Connexion par l’ENT (`native/shared/ent-login.md`) : adresses, cookies, pont, coffres et auxiliaire de l’ordinateur. */
class EntLoginTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val origin = "https://abcd1234.index-education.net"
    private val root = "$origin/pronote"
    private val page = "$root/mobile.eleve.html?fd=1"
    private val nonce = "0123456789abcdef0123"
    private val attempt = EntBridgeGate.Attempt(nonce, origin)

    private fun message(type: String, extra: JSONObject.() -> Unit = {}) = JSONObject().put("version", 1).put("nonce", nonce).put("type", type)
        .put("origin", origin).put("url", "$root/mobile.eleve.html").apply(extra).toString()

    private fun token(login: String = "eleve.test", value: String = "jeton-mobile-0123456789") = message("token") { put("login", login).put("token", value) }

    @Test
    fun addressesFollowTheContract() {
        assertEquals(root, EntRules.rootOf("$root/eleve.html"))
        assertEquals("$root/mobile.parent.html?fd=1", EntRules.mobilePage(root, AccountType.PARENT))
        assertEquals("$root/mobile.eleve.html?fd=1&bydlg=A6ABB224-12DD-4E31-AD3E-8A39A1C2C335&login=true", EntRules.tokenLoginUrl(root, AccountType.STUDENT))
        assertTrue(EntRules.isMobilePage(page, origin))
        assertTrue(EntRules.isMobilePage("$origin/9990004a/pronoteprimaire/mobile.parent.html", origin))
        assertFalse(EntRules.isMobilePage("$root/eleve.html", origin))
        assertFalse(EntRules.isMobilePage("http://abcd1234.index-education.net/pronote/mobile.eleve.html", origin))
        assertFalse(EntRules.isMobilePage("https://cas.ent-exemple.invalid/mobile.eleve.html", origin))
        assertFalse(EntRules.isMobilePage("https://autre.index-education.net/pronote/mobile.eleve.html", origin))
        assertFalse(EntRules.isMobilePage("https://user@abcd1234.index-education.net/pronote/mobile.eleve.html", origin))
    }

    @Test
    fun cookiesFollowTheContract() {
        val uuid = "0f8fad5b-d9cb-469f-a165-70867728950e"
        assertEquals(
            listOf(
                "validationAppliMobile=SYNTHETIQUE0123456789ABCDEF; Path=/; Secure; Max-Age=300",
                "uuidAppliMobile=$uuid; Path=/; Secure; Max-Age=300",
                "ielang=1036; Path=/; Secure; Max-Age=300",
                "appliMobile=; Path=/; Secure; Max-Age=0",
            ),
            EntRules.cookies("SYNTHETIQUE0123456789ABCDEF", uuid),
        )
        assertEquals(listOf("appliMobile=1; Path=/; Secure; Max-Age=300", "ielang=1036; Path=/; Secure; Max-Age=300"), EntRules.cookies(null, uuid))
        // Un jetonCAS qui pourrait injecter un attribut de cookie est ignoré.
        assertEquals(EntRules.cookies(null, uuid), EntRules.cookies("abc; Domain=evil", uuid))
        assertEquals(
            listOf("sid=; Path=/; Secure; Max-Age=0", "sid=; Path=/pronote; Secure; Max-Age=0", "x=; Path=/; Secure; Max-Age=0", "x=; Path=/pronote; Secure; Max-Age=0"),
            EntRules.expiring("sid=abc; x=1; sid=def", listOf("/", "/pronote", "/")),
        )
        assertEquals(emptyList<String>(), EntRules.expiring(null, listOf("/")))
    }

    @Test
    fun documentStartScriptSetsConfigOnlyOnTheExpectedOrigin() {
        val script = EntAttempt(page, origin, "uuid", "cas", nonce, "/* hook */", persistent = true, visible = true).documentStartScript()
        assertTrue(script.startsWith("if (location.origin === \"$origin\" && window.top === window) { window.__JM_ENT = "))
        val config = JSONObject(script.substringAfter("window.__JM_ENT = ").substringBefore("; }"))
        assertEquals(1, config.getInt("version"))
        assertEquals(nonce, config.getString("nonce"))
        assertEquals(origin, config.getString("allowedOrigin"))
        // Le jetonCAS n’est jamais transmis à la page.
        assertFalse(script.contains("cas\""))
        assertTrue(script.endsWith("/* hook */"))
        assertFalse(EntAttempt(page, origin, "uuid", "cas", nonce, "", true, true).toString().contains(nonce))
    }

    @Test
    fun bridgeAcceptsOnlyValidMessagesOfTheAttempt() {
        assertEquals(EntEvent.Token("eleve.test", "jeton-mobile-0123456789"), EntBridgeGate.accept(token(), attempt, origin, true, page))
        assertEquals(EntEvent.Hooked, EntBridgeGate.accept(message("progress") { put("stage", "hooked") }, attempt, origin, true, page))
        assertEquals(EntEvent.Failure("ENT_LOGIN_FAILED"), EntBridgeGate.accept(message("error") { put("code", "ENT_LOGIN_FAILED") }, attempt, origin, true, page))
        val rejected = listOf(
            // Cadre secondaire, autre origine, page de l’ENT, page web Pronote.
            EntBridgeGate.accept(token(), attempt, origin, false, page),
            EntBridgeGate.accept(token(), attempt, "https://cas.ent-exemple.invalid", true, page),
            EntBridgeGate.accept(token(), attempt, origin, true, "https://cas.ent-exemple.invalid/login"),
            EntBridgeGate.accept(token(), attempt, origin, true, "$root/eleve.html"),
            // Nonce, version, URL ou origine incohérents.
            EntBridgeGate.accept(token().replace(nonce, "fedcba9876543210fedc"), attempt, origin, true, page),
            EntBridgeGate.accept(JSONObject(token()).put("version", 2).toString(), attempt, origin, true, page),
            EntBridgeGate.accept(JSONObject(token()).put("url", "$root/mobile.parent.html").toString(), attempt, origin, true, page),
            EntBridgeGate.accept(JSONObject(token()).put("origin", "https://autre.index-education.net").toString(), attempt, origin, true, page),
            // Champs invalides : jeton trop court, caractère de contrôle, type ou code inconnus, message trop long.
            EntBridgeGate.accept(token(value = "court"), attempt, origin, true, page),
            EntBridgeGate.accept(token(login = "eleve\u0000"), attempt, origin, true, page),
            EntBridgeGate.accept(message("qr"), attempt, origin, true, page),
            EntBridgeGate.accept(message("error") { put("code", "Message de la page") }, attempt, origin, true, page),
            EntBridgeGate.accept(token(value = "x".repeat(5000)), attempt, origin, true, page),
            EntBridgeGate.accept("pas du JSON", attempt, origin, true, page),
            EntBridgeGate.accept(null, attempt, origin, true, page),
        )
        assertTrue(rejected.all { it == null })
        assertFalse(EntEvent.Token("eleve.test", "jeton-mobile-0123456789").toString().contains("jeton"))
    }

    @Test
    fun storesKeepNameAndMethodWithoutEntPassword() {
        // Ancien enregistrement sans `method` : compte Pronote, mot de passe gardé.
        val legacy = SavedLoginCodec.decode("""{"school":"abcd1234","accountType":"PARENT","username":"p","password":"s","autoReconnect":true}""")
        assertEquals(SavedLogin("abcd1234", AccountType.PARENT, "p", "s"), legacy)
        assertEquals(LoginMethod.PRONOTE, legacy.method)
        assertEquals(LoginMethod.PRONOTE, LoginMethod.fromWire("inconnu"))
        // Compte ENT : jamais de mot de passe, ni à l’écriture ni à la lecture.
        val ent = SavedLogin("$root", AccountType.STUDENT, password = "ne-doit-pas-sortir", name = "Collège des Tilleuls", method = LoginMethod.ENT)
        val text = SavedLoginCodec.encode(ent)
        assertFalse(text.contains("ne-doit-pas-sortir"))
        assertEquals("ent", JSONObject(text).getString("method"))
        assertEquals(ent.copy(password = null), SavedLoginCodec.decode(text))
        assertNull(SavedLoginCodec.decode("""{"school":"x","accountType":"STUDENT","password":"s","method":"ent"}""").password)
        // Coffre de l’ordinateur : même encodage.
        val secrets = MapSecrets()
        SecretLoginStore(secrets).save(ent)
        assertEquals(ent.copy(password = null), SecretLoginStore(secrets).load())
    }

    @Test
    fun desktopVaultKeepsOnlyAMobileTokenWithStayConnected() {
        val secrets = MapSecrets()
        val mobile = Credentials(EntRules.tokenLoginUrl(root, AccountType.STUDENT), "eleve.test", "jeton-rotation-1", "uuid")
        val web = Credentials("$root/eleve.html?login=true", "eleve.test", "mot-de-passe", "")
        val vault = MemoryVault(secrets)
        assertNull(vault.load())
        vault.setPersistent(true)
        vault.save(mobile)
        assertEquals(mobile, MemoryVault(secrets).load())
        // Mot de passe de la connexion directe : jamais dans le coffre, le jeton précédent est retiré.
        vault.save(web)
        assertFalse(secrets.values.values.any { it.contains("mot-de-passe") })
        assertNull(MemoryVault(secrets).load())
        vault.save(mobile)
        vault.setPersistent(false)
        assertNull(MemoryVault(secrets).load())
        assertEquals(mobile, vault.load())
        vault.setPersistent(true)
        vault.save(mobile)
        vault.clear()
        assertNull(vault.load())
        assertNull(MemoryVault(secrets).load())
    }

    // region Auxiliaire de l’ordinateur

    @Test
    fun helperLinesAreValidated() {
        assertEquals(EntEvent.Revealed, EntHelperProtocol.parse("""{"type":"progress","stage":"visible"}"""))
        assertEquals(EntEvent.Hooked, EntHelperProtocol.parse("""{"type":"progress","stage":"hooked"}"""))
        assertEquals(EntEvent.Token("eleve.test", "jeton-mobile-0123456789"), EntHelperProtocol.parse("""{"type":"token","login":"eleve.test","token":"jeton-mobile-0123456789"}"""))
        assertEquals(EntEvent.Failure("WEBVIEW_UNAVAILABLE"), EntHelperProtocol.parse("""{"type":"error","code":"WEBVIEW_UNAVAILABLE"}"""))
        assertEquals(EntEvent.Cancelled, EntHelperProtocol.parse("""{"type":"cancelled"}"""))
        listOf(
            """{"type":"token","login":"eleve.test","token":"court"}""", """{"type":"error","code":"Texte libre"}""",
            """{"type":"progress","stage":"autre"}""", "texte", """{"type":"qr"}""",
        ).forEach { assertNull(it, EntHelperProtocol.parse(it)) }
        assertFalse(EntHelperProtocol.isTerminal(EntEvent.Failure("ENT_LOGIN_FAILED")))
        assertTrue(EntHelperProtocol.isTerminal(EntEvent.Failure("LOGIN_TIMEOUT")))
        assertTrue(EntHelperProtocol.isTerminal(EntEvent.Cancelled))
        assertFalse(EntHelperProtocol.isTerminal(EntEvent.Hooked))
    }

    @Test
    fun helperConfigCarriesTheContractFields() {
        val entAttempt = EntAttempt(page, origin, "uuid", "SYNTHETIQUE0123456789ABCDEF", nonce, "/* hook */", persistent = false, visible = false)
        val config = JSONObject(EntHelperProtocol.config(entAttempt, null))
        assertEquals(setOf("version", "nonce", "url", "allowedOrigin", "uuid", "casToken", "dataDirectory", "visible", "title", "script", "timeoutSeconds"), config.keySet())
        assertTrue(config.isNull("dataDirectory"))
        assertFalse(config.getBoolean("visible"))
        assertEquals("Connexion à l’ENT", config.getString("title"))
        assertEquals(600, config.getInt("timeoutSeconds"))
        assertEquals("/tmp/ent", JSONObject(EntHelperProtocol.config(entAttempt, File("/tmp/ent"))).getString("dataDirectory"))
    }

    @Test
    fun helperIsFoundInTheAppResourcesOrTheDevelopmentVariable() {
        val dir = temp.newFolder("resources")
        assertNull(EntLoginHelper.locate(dir.path, null, "Mac OS X"))
        val mac = File(dir, "jmethod-ent-login").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        assertEquals(mac, EntLoginHelper.locate(dir.path, null, "Mac OS X"))
        assertNull(EntLoginHelper.locate(dir.path, null, "Linux"))
        val dev = File(temp.newFolder("dev"), "jmethod-ent-login").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        assertEquals(dev, EntLoginHelper.locate(null, dev.path, "Mac OS X"))
        assertEquals(mac, EntLoginHelper.locate(dir.path, dev.path, "Mac OS X"))
        assertNull(EntLoginHelper.locate(dir.path, null, "Windows 11"))
        assertTrue(EntLoginHelper.script().contains("hookAccesDepuisAppli"))
    }

    @Test
    fun aBundledHelperWithoutExecuteBitIsRunFromAPrivateCopy() {
        val dir = temp.newFolder("packaged")
        val bundled = File(dir, "jmethod-ent-login").apply { writeText("#!/bin/sh\necho v1\n"); setExecutable(false, false) }
        val private = File(temp.root, "data/bin")
        assertNull(EntLoginHelper.locate(dir.path, null, "Mac OS X"))
        val copy = EntLoginHelper.locate(dir.path, null, "Mac OS X", private)
        assertEquals(File(private, "jmethod-ent-login"), copy)
        assertTrue(copy!!.canExecute())
        assertEquals("#!/bin/sh\necho v1\n", copy.readText())
        bundled.writeText("#!/bin/sh\necho v2\n")
        assertEquals("#!/bin/sh\necho v2\n", EntLoginHelper.locate(dir.path, null, "Mac OS X", private)!!.readText())
        assertTrue(private.listFiles()!!.all { it.name == "jmethod-ent-login" })
    }

    /** Lance le faux auxiliaire ([FakeEntHelper]) avec un scénario ; rend les événements reçus. */
    private fun runHelper(scenario: String, persistent: Boolean = true): Triple<List<EntEvent>, JSONObject?, EntLoginHelper> {
        val dir = temp.newFolder()
        val configFile = File(dir, "config.json")
        val java = File(System.getProperty("java.home"), "bin/java").path
        val command = listOf(java, "-cp", System.getProperty("java.class.path"), FakeEntHelper::class.java.name, scenario, configFile.path)
        val helper = EntLoginHelper(command, File(dir, "ent"))
        val events = mutableListOf<EntEvent>()
        val done = CountDownLatch(1)
        val entAttempt = EntAttempt(page, origin, "0f8fad5b-d9cb-469f-a165-70867728950e", "SYNTHETIQUE0123456789ABCDEF", nonce, "/* hook */", persistent, visible = true)
        helper.start(entAttempt) { event ->
            synchronized(events) { events += event }
            if (EntHelperProtocol.isTerminal(event)) done.countDown()
        }
        assertTrue("auxiliaire sans fin", done.await(60, TimeUnit.SECONDS))
        val config = if (configFile.isFile) JSONObject(configFile.readText()) else null
        return Triple(synchronized(events) { events.toList() }, config, helper)
    }

    @Test
    fun helperTokenIsReadFromStdout() {
        val (events, config, helper) = runHelper("token")
        assertEquals(listOf(EntEvent.Revealed, EntEvent.Hooked, EntEvent.Failure("ENT_LOGIN_FAILED"), EntEvent.Token("eleve.test", "jeton-mobile-0123456789")), events)
        // Configuration reçue sur l’entrée standard (rien en argument), session conservée.
        assertNotNull(config)
        assertEquals(nonce, config!!.getString("nonce"))
        assertEquals("/* hook */", config.getString("script"))
        assertTrue(config.getString("dataDirectory").endsWith("ent"))
        assertTrue(helper.available)
        helper.clearSession()
        assertFalse(File(config.getString("dataDirectory")).exists())
    }

    @Test
    fun clearSessionAlsoClearsTheHelperStore() {
        val (_, config, helper) = runHelper("token")
        val configFile = File(File(config!!.getString("dataDirectory")).parentFile, "config.json")
        helper.clearSession()
        // Dossier effacé tout de suite ; l’auxiliaire, relancé hors du fil appelant, reçoit la seule ligne d’effacement.
        assertFalse(File(config.getString("dataDirectory")).exists())
        val clearing = helper.clearing!!
        clearing.join(60_000)
        assertFalse(clearing.isAlive)
        assertEquals("""{"mode":"clear"}""", configFile.readText())
        assertEquals(true, helper.cleared)
    }

    @Test
    fun clearSessionDoesNotWaitForABlockedHelper() {
        val dir = temp.newFolder()
        val java = File(System.getProperty("java.home"), "bin/java").path
        val command = listOf(java, "-cp", System.getProperty("java.class.path"), FakeEntHelper::class.java.name, "clear-hang", File(dir, "config.json").path)
        val helper = EntLoginHelper(command, File(dir, "ent").apply { mkdirs() }, clearTimeoutSeconds = 2)
        val before = System.nanoTime()
        helper.clearSession()
        assertTrue("clearSession bloquant", System.nanoTime() - before < TimeUnit.SECONDS.toNanos(1))
        assertFalse(File(dir, "ent").exists())
        // Arrêt forcé au délai, échec ignoré.
        helper.clearing!!.join(30_000)
        assertFalse(helper.clearing!!.isAlive)
        assertEquals(false, helper.cleared)
        // Sans auxiliaire : rien n’est lancé.
        val none = EntLoginHelper(null, temp.newFolder())
        none.clearSession()
        assertNull(none.clearing)
    }

    @Test
    fun helperFailuresAreTerminal() {
        val (cancelled, config, _) = runHelper("cancelled", persistent = false)
        assertEquals(listOf(EntEvent.Cancelled), cancelled)
        assertTrue(config!!.isNull("dataDirectory"))
        // Sortie sans ligne terminale, ou trop longue : échec ; lignes invalides ignorées.
        assertEquals(listOf(EntEvent.Failure("AUTOMATION_FAILED")), runHelper("silent-exit").first)
        val flood = runHelper("flood").first
        assertEquals(EntEvent.Failure("AUTOMATION_FAILED"), flood.last())
        assertTrue(flood.size < 2000)
        val (unavailable, _, helper) = runHelper("unavailable")
        assertEquals(listOf(EntEvent.Failure("WEBVIEW_UNAVAILABLE")), unavailable)
        assertFalse(helper.available)
        // Auxiliaire introuvable : formulaire natif seul.
        val missing = EntLoginHelper(listOf(File(temp.root, "absent").path), temp.newFolder())
        val events = mutableListOf<EntEvent>()
        missing.start(EntAttempt(page, origin, "u", null, nonce, "", true, true)) { events += it }
        assertEquals(listOf(EntEvent.Failure("WEBVIEW_UNAVAILABLE")), events)
        assertFalse(missing.available)
        assertFalse(EntLoginHelper(null, temp.root).available)
    }

    @Test
    fun attemptWaitsForAClearInProgress() {
        for ((scenario, timeout) in listOf("slow-clear" to 15L, "clear-hang" to 2L)) {
            val dir = temp.newFolder()
            val configFile = File(dir, "config.json")
            val java = File(System.getProperty("java.home"), "bin/java").path
            val command = listOf(java, "-cp", System.getProperty("java.class.path"), FakeEntHelper::class.java.name, scenario, configFile.path)
            val helper = EntLoginHelper(command, File(dir, "ent"), clearTimeoutSeconds = timeout)
            helper.clearSession()
            val clearing = helper.clearing!!
            val stillClearing = mutableListOf<Boolean>()
            val done = CountDownLatch(1)
            val before = System.nanoTime()
            helper.start(EntAttempt(page, origin, "0f8fad5b-d9cb-469f-a165-70867728950e", null, nonce, "/* hook */", true, visible = true)) { event ->
                synchronized(stillClearing) { stillClearing += clearing.isAlive }
                if (EntHelperProtocol.isTerminal(event)) done.countDown()
            }
            // `start` rend la main tout de suite ; la tentative ne part qu’après `cleared` ou l’arrêt forcé.
            assertTrue("start bloquant", System.nanoTime() - before < TimeUnit.SECONDS.toNanos(1))
            assertTrue("tentative sans fin", done.await(60, TimeUnit.SECONDS))
            assertEquals(listOf(false), synchronized(stillClearing) { stillClearing.toList() })
            val log = File(configFile.path + ".log").readLines()
            if (scenario == "slow-clear") {
                assertEquals(listOf("clear", "cleared", "attempt"), log)
                assertEquals(true, helper.cleared)
            } else {
                assertEquals(listOf("clear", "attempt"), log)
                assertEquals(false, helper.cleared)
            }
        }
    }

    // endregion

    private class MapSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override val available = true
        override fun read(name: String) = values[name]
        override fun write(name: String, value: String) { values[name] = value }
        override fun delete(name: String) { values.remove(name) }
    }
}

/** Faux auxiliaire lancé par les essais : lit la configuration sur l’entrée standard et répond selon le scénario. */
object FakeEntHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        val line = System.`in`.bufferedReader().readLine().orEmpty()
        File(args[1]).writeText(line)
        val out = System.out
        val log = File(args[1] + ".log")
        if (line == EntHelperProtocol.CLEAR_LINE) {
            // Mode d’effacement : réponse puis sortie (après 1,5 s pour « slow-clear »), ou auxiliaire bloqué (arrêté au délai).
            log.appendText("clear\n")
            when (args[0]) {
                "clear-hang" -> Thread.sleep(120_000)
                "slow-clear" -> Thread.sleep(1_500)
            }
            log.appendText("cleared\n")
            out.println("""{"type":"cleared"}""")
            out.flush()
            return
        }
        log.appendText("attempt\n")
        if (args[0] == "slow-clear") out.println("""{"type":"cancelled"}""")
        when (args[0]) {
            "token" -> {
                out.println("""{"type":"progress","stage":"visible"}""")
                out.println("""{"type":"progress","stage":"hooked"}""")
                out.println("ligne invalide")
                out.println("""{"type":"error","code":"ENT_LOGIN_FAILED"}""")
                out.println("""{"type":"token","login":"eleve.test","token":"jeton-mobile-0123456789"}""")
            }
            "cancelled" -> out.println("""{"type":"cancelled"}""")
            "unavailable" -> out.println("""{"type":"error","code":"WEBVIEW_UNAVAILABLE"}""")
            "flood" -> repeat(2000) { out.println("""{"type":"progress","stage":"hooked","x":"${"y".repeat(40)}"}""") }
            else -> {}
        }
        out.flush()
    }
}
