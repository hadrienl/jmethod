package fr.jmethod.app.pronote

import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.Properties

/**
 * Coffre de secrets du système (Trousseau macOS, DPAPI Windows), par nom. Les valeurs ne sont
 * jamais journalisées ; une lecture impossible rend `null`.
 */
interface SecretStore {
    /** Faux si le système n’offre pas de coffre utilisable : rien de secret n’est alors enregistré. */
    val available: Boolean
    fun read(name: String): String?
    fun write(name: String, value: String)
    fun delete(name: String)
}

/** Aucun coffre (système non pris en charge) : rien n’est enregistré. */
object NoSecretStore : SecretStore {
    override val available = false
    override fun read(name: String): String? = null
    override fun write(name: String, value: String) {}
    override fun delete(name: String) {}
}

/**
 * « Rester connecté » sur ordinateur : établissement, type de compte, identifiant et mot de passe en
 * un seul secret JSON dans le coffre du système. Le mot de passe n’est jamais affiché.
 */
class SecretLoginStore(private val secrets: SecretStore) : LoginStore {
    @Synchronized
    override fun load(): SavedLogin? = try {
        secrets.read(LOGIN)?.let(SavedLoginCodec::decode)
    } catch (error: Exception) {
        // Secret illisible : il est effacé ; une erreur passagère du coffre le garde.
        if (SealedData.isCorrupted(error)) secrets.delete(LOGIN)
        null
    }

    @Synchronized
    override fun save(login: SavedLogin) {
        val raw = SavedLoginCodec.encode(login)
        // Coffre indisponible (trousseau verrouillé, session distante) : la connexion réussie n’échoue pas,
        // l’app ne reste simplement pas connectée au prochain lancement.
        runCatching { secrets.write(LOGIN, raw) }
    }

    @Synchronized
    override fun forgetPassword() {
        load()?.let { save(it.copy(password = null)) }
    }

    @Synchronized
    override fun forgetCredentials() {
        load()?.let { save(it.copy(username = null, password = null)) }
    }

    private companion object {
        const val LOGIN = "pronote-login"
    }
}

/**
 * Session de l’app ordinateur. Connexion directe : identifiants de la session en cours gardés en mémoire
 * seulement. Connexion par l’ENT : jeton mobile rotatif, enregistré dans le coffre du système avec
 * « Rester connecté » (jamais de mot de passe), en mémoire sinon. L’enfant suivi d’un compte parent est
 * conservé dans le coffre du système d’un lancement à l’autre.
 */
class MemoryVault(private val secrets: SecretStore = NoSecretStore) : SessionVault {
    @Volatile private var credentials: Credentials? = null
    @Volatile private var relogin = false
    private var sessionChildId: String? = null
    /** Jeton enregistré dans le coffre : vrai si un jeton y a été trouvé au lancement. */
    private var persistToken: Boolean? = null

    private fun isMobileToken(value: Credentials) = value.url.substringBefore('?').substringAfterLast('/').startsWith("mobile.")

    private fun storedToken(): Credentials? = if (!secrets.available) null else try {
        secrets.read(TOKEN)?.let { Credentials.fromJson(JSONObject(it)) }
    } catch (error: Exception) {
        if (SealedData.isCorrupted(error)) runCatching { secrets.delete(TOKEN) }
        null
    }

    @Synchronized override fun load(): Credentials? {
        credentials?.let { return it }
        if (persistToken == false) return null
        val stored = storedToken()
        persistToken = stored != null
        credentials = stored
        return stored
    }

    @Synchronized
    override fun save(credentials: Credentials) {
        this.credentials = credentials
        relogin = false
        if (!secrets.available) return
        // Seul un jeton mobile (connexion par l’ENT) peut être enregistré ; jamais un mot de passe.
        if (isMobileToken(credentials) && persistToken == true) {
            runCatching { secrets.write(TOKEN, credentials.json().toString()) }
        } else {
            runCatching { secrets.delete(TOKEN) }
        }
    }

    @Synchronized
    override fun setPersistent(persistent: Boolean) {
        persistToken = persistent
        if (!persistent && secrets.available) runCatching { secrets.delete(TOKEN) }
    }

    @Synchronized override fun selectedChildId(): String? =
        if (secrets.available) runCatching { secrets.read(CHILD) }.getOrNull() else sessionChildId

    @Synchronized
    override fun saveSelectedChildId(childId: String?) {
        if (!secrets.available) {
            sessionChildId = childId
            return
        }
        runCatching { if (childId == null) secrets.delete(CHILD) else secrets.write(CHILD, childId) }
    }

    @Synchronized override fun needsRelogin(): Boolean = relogin

    @Synchronized
    override fun markNeedsRelogin() {
        relogin = true
    }

    @Synchronized
    override fun clear() {
        credentials = null
        relogin = false
        persistToken = false
        if (secrets.available) runCatching { secrets.delete(TOKEN) }
        saveSelectedChildId(null)
    }

    private companion object {
        const val CHILD = "pronote-child"
        const val TOKEN = "pronote-token"
    }
}

/** Erreur 25 et reconnexions silencieuses : horodatages non secrets dans un fichier du dossier de l’app. */
class FileThrottle(private val file: File) : PronoteThrottle {
    private fun read(key: String): Instant? = runCatching {
        if (!file.isFile) return null
        val properties = Properties().apply { file.inputStream().use { load(it) } }
        properties.getProperty(key)?.toLongOrNull()?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    }.getOrNull()

    private fun write(key: String, value: Instant) {
        runCatching {
            val properties = Properties()
            if (file.isFile) file.inputStream().use { properties.load(it) }
            properties.setProperty(key, value.toEpochMilli().toString())
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, file.name + ".tmp")
            temporary.outputStream().use { properties.store(it, null) }
            if (!temporary.renameTo(file)) {
                file.delete()
                temporary.renameTo(file)
            }
        }
    }

    @Synchronized override fun blockedUntil() = read(BLOCKED)
    @Synchronized override fun block(until: Instant) = write(BLOCKED, until)
    @Synchronized override fun lastSilentAttempt() = read(SILENT)
    @Synchronized override fun recordSilentAttempt(at: Instant) = write(SILENT, at)

    private companion object {
        const val BLOCKED = "blockedUntil"
        const val SILENT = "lastSilent"
    }
}

/** Page officielle absente : la connexion directe n’en utilise pas. */
object NoOfficialPage : OfficialPage {
    override val currentUrl: String? = null
    override fun load(url: String) {}
    override fun evaluate(script: String) {}
    override fun release() {}
    override fun clearBrowsingData() {}
}
