package fr.jmethod.app.pronote

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Protocole de l’auxiliaire de connexion de l’ordinateur (`native/shared/ent-login.md`, « Protocole ») :
 * une ligne JSON de configuration sur l’entrée standard, des lignes JSON de résultat sur la sortie.
 */
object EntHelperProtocol {
    /** Sortie lue au plus (octets), au-delà de quoi l’auxiliaire est arrêté. */
    const val MAX_OUTPUT_BYTES = 64 * 1024
    /** Délai de grâce après `timeoutSeconds` avant l’arrêt forcé de l’auxiliaire. */
    const val GRACE_SECONDS = 30L
    private val errorCodes = setOf("ENT_LOGIN_FAILED", "LOGIN_TIMEOUT", "AUTOMATION_FAILED", "ACCOUNT_NOT_FOUND", "WEBVIEW_UNAVAILABLE", "BAD_CONFIG")

    /** Ligne de configuration (jamais en argument de ligne de commande, jamais journalisée). */
    fun config(attempt: EntAttempt, dataDirectory: File?): String = JSONObject()
        .put("version", 1).put("nonce", attempt.nonce).put("url", attempt.url).put("allowedOrigin", attempt.origin)
        .put("uuid", attempt.uuid).put("casToken", EntRules.safeCasToken(attempt.casToken) ?: JSONObject.NULL)
        .put("dataDirectory", dataDirectory?.absolutePath ?: JSONObject.NULL).put("visible", attempt.visible)
        .put("title", attempt.title).put("script", attempt.script).put("timeoutSeconds", attempt.timeoutSeconds)
        .toString()

    /** Délai du mode d’effacement (`{"mode":"clear"}`) avant l’arrêt forcé de l’auxiliaire. */
    const val CLEAR_TIMEOUT_SECONDS = 15L

    /** Ligne du mode d’effacement : aucun autre champ. */
    const val CLEAR_LINE = "{\"mode\":\"clear\"}"

    /** Réponse au mode d’effacement : vrai pour `{"type":"cleared"}`, faux pour une erreur, `null` sinon. */
    fun parseClear(line: String): Boolean? {
        if (line.length > EntRules.MAX_MESSAGE_BYTES) return null
        val event = runCatching { JSONObject(line) }.getOrNull() ?: return null
        return when (event.opt("type")) {
            "cleared" -> true
            "error" -> false
            else -> null
        }
    }

    /** Ligne de sortie validée, ou `null` (ligne ignorée). */
    fun parse(line: String): EntEvent? {
        if (line.length > EntRules.MAX_MESSAGE_BYTES) return null
        val event = try {
            JSONObject(line)
        } catch (_: Exception) {
            return null
        }
        return when (event.opt("type")) {
            "progress" -> when (event.opt("stage")) {
                "visible" -> EntEvent.Revealed
                "hooked" -> EntEvent.Hooked
                else -> null
            }
            "token" -> {
                val login = EntRules.validText(event.opt("login"), 1, 256) ?: return null
                val token = EntRules.validText(event.opt("token"), 16, 512) ?: return null
                EntEvent.Token(login, token)
            }
            "error" -> (event.opt("code") as? String)?.takeIf { it in errorCodes }?.let { EntEvent.Failure(it) }
            "cancelled" -> EntEvent.Cancelled
            else -> null
        }
    }

    /** Ligne terminale : la tentative s’arrête (`ENT_LOGIN_FAILED` ne l’est pas). */
    fun isTerminal(event: EntEvent): Boolean = when (event) {
        is EntEvent.Token, EntEvent.Cancelled -> true
        is EntEvent.Failure -> event.code != "ENT_LOGIN_FAILED"
        else -> false
    }
}

/**
 * Connexion par l’ENT sur ordinateur : petit programme auxiliaire qui ouvre une fenêtre du moteur web
 * du système (WebKit sur macOS, WebView2 sur Windows). Il est lancé sans argument ; la configuration
 * (adresse, UUID, `jetonCAS`, nonce, script) passe par l’entrée standard et le résultat revient sur la
 * sortie standard. Rien n’est écrit sur disque ni journalisé ici ; la sortie d’erreur est ignorée.
 *
 * @param command ligne de commande de l’auxiliaire (`null` : absent, seul le formulaire natif reste).
 * @param dataDirectory session web conservée (« Rester connecté ») ; effacée à la déconnexion.
 */
class EntLoginHelper(
    private val command: List<String>?,
    private val dataDirectory: File,
    private val clearTimeoutSeconds: Long = EntHelperProtocol.CLEAR_TIMEOUT_SECONDS,
) : EntPage {
    @Volatile private var unavailable = false
    @Volatile private var process: Process? = null
    @Volatile private var ticket = Any()

    override val available: Boolean get() = command != null && !unavailable
    override val separateWindow = true
    override val currentUrl: String? = null

    override fun start(attempt: EntAttempt, events: (EntEvent) -> Unit) {
        release()
        val line = command ?: run {
            events(EntEvent.Failure("WEBVIEW_UNAVAILABLE"))
            return
        }
        val owner = Any()
        ticket = owner
        val deliver: (EntEvent) -> Unit = { event ->
            if (event is EntEvent.Failure && event.code == "WEBVIEW_UNAVAILABLE") unavailable = true
            if (owner === ticket) events(event)
        }
        val pending = clearing
        if (pending == null || !pending.isAlive) {
            launch(line, attempt, owner, deliver)
            return
        }
        // Effacement en cours (déconnexion) : la tentative attend sa fin, au plus son délai, hors du fil
        // appelant ; sinon l’effacement viderait la session web de cette nouvelle connexion.
        Thread({
            runCatching { pending.join(TimeUnit.SECONDS.toMillis(clearTimeoutSeconds + 1)) }
            if (owner === ticket) launch(line, attempt, owner, deliver)
        }, "J-Method ENT attente").apply { isDaemon = true }.start()
    }

    private fun launch(line: List<String>, attempt: EntAttempt, owner: Any, deliver: (EntEvent) -> Unit) {
        val directory = if (attempt.persistent) dataDirectory.also { it.mkdirs() } else null
        val started = try {
            ProcessBuilder(line).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: Exception) {
            // Auxiliaire absent ou non exécutable.
            unavailable = true
            deliver(EntEvent.Failure("WEBVIEW_UNAVAILABLE"))
            return
        }
        process = started
        // Tentative libérée entre-temps (attente d’un effacement) : l’auxiliaire est arrêté.
        if (owner !== ticket) {
            if (process === started) process = null
            started.destroyForcibly()
            return
        }
        Thread({ run(started, attempt, directory, owner, deliver) }, "J-Method ENT").apply { isDaemon = true }.start()
    }

    private fun run(started: Process, attempt: EntAttempt, directory: File?, owner: Any, deliver: (EntEvent) -> Unit) {
        val timeout = attempt.timeoutSeconds + EntHelperProtocol.GRACE_SECONDS
        // Délai dépassé : l’auxiliaire est tué, sa sortie se ferme et la tentative échoue.
        val watchdog = Thread({
            if (!started.waitFor(timeout, TimeUnit.SECONDS)) started.destroyForcibly()
        }, "J-Method ENT délai").apply { isDaemon = true }
        watchdog.start()
        var terminal = false
        try {
            started.outputStream.use { it.write((EntHelperProtocol.config(attempt, directory) + "\n").toByteArray(UTF_8)) }
            readLines(started.inputStream) { text ->
                val event = EntHelperProtocol.parse(text) ?: return@readLines true
                deliver(event)
                terminal = EntHelperProtocol.isTerminal(event)
                !terminal
            }
        } catch (_: Exception) {
            // Sortie trop longue ou flux interrompu : traité comme un échec ci-dessous.
        } finally {
            if (!terminal) started.destroyForcibly()
            if (process === started) process = null
            watchdog.interrupt()
        }
        if (!terminal && owner === ticket) deliver(EntEvent.Failure("AUTOMATION_FAILED"))
    }

    /** Lit des lignes UTF-8 (64 Ko au plus au total) ; [onLine] rend faux pour s’arrêter. */
    private fun readLines(input: InputStream, onLine: (String) -> Boolean) {
        val buffer = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val byte = input.read()
            if (byte < 0) return
            total++
            if (total > EntHelperProtocol.MAX_OUTPUT_BYTES) throw IllegalStateException("sortie")
            if (byte == '\n'.code) {
                val text = buffer.toString(UTF_8).trimEnd('\r')
                buffer.reset()
                if (text.isNotBlank() && !onLine(text)) return
            } else {
                buffer.write(byte)
            }
        }
    }

    override fun reload() {
        // Fenêtre de l’auxiliaire : elle a ses propres boutons « Annuler » et « Recharger ».
    }

    override fun release() {
        ticket = Any()
        process?.let { running ->
            process = null
            running.destroyForcibly()
        }
    }

    /** Effacement en cours (essais) ; son résultat : vrai si l’auxiliaire a répondu `cleared`. */
    @Volatile internal var clearing: Thread? = null
    @Volatile internal var cleared: Boolean? = null

    /**
     * Déconnexion : la session web conservée (cookies de l’ENT et d’ÉduConnect) est supprimée. Le dossier
     * de données ne suffit pas (WebKit garde son magasin dans la bibliothèque de l’utilisateur sur macOS) :
     * l’auxiliaire est relancé en mode d’effacement, hors du fil principal ; un échec est ignoré.
     */
    override fun clearSession() {
        release()
        dataDirectory.deleteRecursively()
        val line = command ?: return
        cleared = null
        clearing = Thread({ cleared = clearStore(line) }, "J-Method ENT effacement").apply { isDaemon = true; start() }
    }

    private fun clearStore(line: List<String>): Boolean {
        val started = try {
            ProcessBuilder(line).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: Exception) {
            return false
        }
        val watchdog = Thread({
            if (!started.waitFor(clearTimeoutSeconds, TimeUnit.SECONDS)) started.destroyForcibly()
        }, "J-Method ENT effacement délai").apply { isDaemon = true }
        watchdog.start()
        var result = false
        try {
            started.outputStream.use { it.write((EntHelperProtocol.CLEAR_LINE + "\n").toByteArray(UTF_8)) }
            readLines(started.inputStream) { text ->
                val answer = EntHelperProtocol.parseClear(text) ?: return@readLines true
                result = answer
                false
            }
            // L’auxiliaire sort de lui-même après sa réponse ; le délai reste la limite.
            if (!started.waitFor(clearTimeoutSeconds, TimeUnit.SECONDS)) started.destroyForcibly()
        } catch (_: Exception) {
            started.destroyForcibly()
        } finally {
            watchdog.interrupt()
        }
        return result
    }

    companion object {
        /** Script `PronoteEntHook.js` embarqué dans l’app. */
        fun script(): String = EntLoginHelper::class.java.getResourceAsStream("/PronoteEntHook.js")?.use { String(it.readBytes(), UTF_8) }.orEmpty()

        /**
         * Auxiliaire de l’app : dans les ressources de l’app (`compose.application.resources.dir`), sinon,
         * en développement (`:desktopApp:run`), le chemin donné par `JMETHOD_ENT_HELPER`.
         *
         * `jpackage` ne garde pas le droit d’exécution des ressources : sur macOS, l’auxiliaire embarqué
         * arrive en `644`. Dans ce cas, il est copié dans [privateDir] (dossier de l’utilisateur, hors du
         * paquet signé, que l’on ne modifie pas), rendu exécutable pour son seul propriétaire, puis lancé
         * depuis là. La copie est refaite quand son contenu diffère de celui de l’app (mise à jour).
         */
        fun locate(
            resourcesDir: String? = System.getProperty("compose.application.resources.dir"),
            override: String? = System.getenv("JMETHOD_ENT_HELPER"),
            os: String = System.getProperty("os.name").orEmpty(),
            privateDir: File? = null,
        ): File? {
            val lower = os.lowercase()
            val name = when {
                lower.contains("win") -> "jmethod-ent-login.exe"
                lower.contains("mac") -> "jmethod-ent-login"
                else -> return null
            }
            val bundled = resourcesDir?.takeIf { it.isNotBlank() }?.let { File(it, name) }
            if (bundled != null && bundled.isFile) {
                if (bundled.canExecute()) return bundled
                privateDir?.let { executableCopy(bundled, it) }?.let { return it }
            }
            return override?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.canExecute() }
        }

        /** Copie exécutable de [source] dans [dir], ou null si elle ne peut pas être faite. */
        private fun executableCopy(source: File, dir: File): File? = runCatching {
            dir.mkdirs()
            val target = File(dir, source.name)
            val bytes = source.readBytes()
            if (!target.isFile || !target.readBytes().contentEquals(bytes)) {
                val temporary = File.createTempFile(".${source.name}", ".tmp", dir)
                try {
                    temporary.writeBytes(bytes)
                    java.nio.file.Files.move(
                        temporary.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } finally {
                    if (temporary.exists() && !temporary.delete()) temporary.deleteOnExit()
                }
            }
            target.takeIf { ownerOnlyExecutable(it) && it.canExecute() }
        }.getOrNull()

        /** Droits `rwx------` sur [file] (POSIX) ; ailleurs, au moins exécutable par son propriétaire. */
        private fun ownerOnlyExecutable(file: File): Boolean {
            val path = file.toPath()
            if ("posix" !in path.fileSystem.supportedFileAttributeViews()) return file.setExecutable(true, true)
            java.nio.file.Files.setPosixFilePermissions(
                path, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"),
            )
            return true
        }
    }
}

/**
 * UUID d’application mobile stable de l’ordinateur (connexion par l’ENT) : généré une fois et gardé dans
 * le coffre du système ; sans coffre, il vaut pour le lancement en cours (le jeton n’est alors pas gardé).
 */
class DesktopAppIdentity(private val secrets: SecretStore) {
    private var session: String? = null

    @Synchronized
    fun uuid(): String {
        session?.let { return it }
        val stored = if (secrets.available) runCatching { secrets.read(UUID_KEY) }.getOrNull() else null
        val valid = stored?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
        val value = valid ?: UUID.randomUUID().toString().also { created ->
            if (secrets.available) runCatching { secrets.write(UUID_KEY, created) }
        }
        session = value
        return value
    }

    private companion object {
        const val UUID_KEY = "pronote-app-uuid"
    }
}
