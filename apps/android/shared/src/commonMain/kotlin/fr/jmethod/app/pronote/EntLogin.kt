package fr.jmethod.app.pronote

import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8

/** Méthode de connexion mémorisée (`ent-login.md`, « Coffre ») : valeurs du contrat `pronote` et `ent`. */
enum class LoginMethod(val wire: String) {
    PRONOTE("pronote"),
    ENT("ent");

    companion object {
        /** Ancien enregistrement sans `method`, ou valeur inconnue : `pronote`. */
        fun fromWire(value: String?): LoginMethod = entries.firstOrNull { it.wire == value } ?: PRONOTE
    }
}

/**
 * Tentative de connexion par l’ENT (`ent-login.md`) : page mobile officielle, origine Pronote attendue,
 * UUID appli stable, `jetonCAS` frais, nonce. Aucun champ n’est journalisé.
 */
data class EntAttempt(
    /** `<racine>/mobile.<eleve|parent>.html?fd=1` */
    val url: String,
    /** `https://<hôte>.index-education.net` */
    val origin: String,
    val uuid: String,
    val casToken: String?,
    val nonce: String,
    /** Contenu de `PronoteEntHook.js`. */
    val script: String,
    /** « Rester connecté » : session web conservée ; sinon effacée après la tentative. */
    val persistent: Boolean,
    /** Faux : mode silencieux (page masquée tant que les règles ne la révèlent pas). */
    val visible: Boolean,
    val title: String = TITLE,
    val timeoutSeconds: Int = 600,
) {
    override fun toString(): String = "EntAttempt(<masqué>)"

    /** Configuration posée au début du document, seulement sur l’origine attendue et dans le cadre principal. */
    fun documentStartScript(): String {
        val config = JSONObject().put("version", 1).put("nonce", nonce).put("uuid", uuid).put("allowedOrigin", origin)
        return "if (location.origin === ${JSONObject.quote(origin)} && window.top === window) { window.__JM_ENT = $config; }\n$script"
    }

    companion object {
        const val TITLE = "Connexion à l’ENT"
    }
}

/** Événements d’une tentative ENT, de la WebView (Android) ou de l’auxiliaire (ordinateur). */
sealed interface EntEvent {
    /** Message brut du pont `JMethodEnt` (Android), contrôlé par [EntBridgeGate]. */
    data class Raw(val raw: String?, val sourceOrigin: String, val isMainFrame: Boolean) : EntEvent {
        override fun toString(): String = "Raw(<masqué>)"
    }
    /** Navigation du cadre principal (Android) : début ou fin de chargement. */
    data class Navigated(val url: String?, val finished: Boolean) : EntEvent {
        override fun toString(): String = "Navigated(<masqué>)"
    }
    /** La page Pronote a appelé le point d’entrée de l’application. */
    data object Hooked : EntEvent
    /** Auxiliaire : sa fenêtre est devenue visible (mode silencieux révélé). */
    data object Revealed : EntEvent
    data class Token(val login: String, val token: String) : EntEvent {
        override fun toString(): String = "Token(<masqué>)"
    }
    data class Failure(val code: String) : EntEvent
    /** Fenêtre fermée par l’utilisateur (auxiliaire). */
    data object Cancelled : EntEvent
    /** Moteur web arrêté (processus de rendu perdu). */
    data object Gone : EntEvent
}

/**
 * Page de connexion à l’ENT : WebView (Android) ou fenêtre de l’auxiliaire (ordinateur).
 * Les événements d’une tentative ne sont transmis que tant qu’elle n’a pas été libérée.
 */
interface EntPage {
    /** Parcours ENT possible (WebView compatible, auxiliaire présent). */
    val available: Boolean
    /**
     * Fenêtre séparée (auxiliaire de l’ordinateur) : elle s’affiche et applique elle-même les règles du
     * mode silencieux ; l’app n’a pas de page à montrer.
     */
    val separateWindow: Boolean get() = false
    /** URL du cadre principal, lue à la validation d’un message. */
    val currentUrl: String?
    /** Cookies, script au début du document, chargement ; [events] est appelé depuis n’importe quel fil. */
    fun start(attempt: EntAttempt, events: (EntEvent) -> Unit)
    fun reload()
    /** Arrête et détruit la page ; une session non conservée est effacée. */
    fun release()
    /** Déconnexion : toute la session web de l’ENT est effacée. */
    fun clearSession()
}

/** Aucun parcours ENT (essais, plateforme sans moteur web). */
object NoEntPage : EntPage {
    override val available = false
    override val currentUrl: String? = null
    override fun start(attempt: EntAttempt, events: (EntEvent) -> Unit) = events(EntEvent.Failure("WEBVIEW_UNAVAILABLE"))
    override fun reload() {}
    override fun release() {}
    override fun clearSession() {}
}

/** Règles d’adresse, de cookies et de messages du parcours ENT (`ent-login.md`). */
object EntRules {
    const val MAX_MESSAGE_BYTES = 4096
    const val BYDLG = "A6ABB224-12DD-4E31-AD3E-8A39A1C2C335"
    val errorCodes = setOf("ENT_LOGIN_FAILED", "LOGIN_TIMEOUT", "AUTOMATION_FAILED", "ACCOUNT_NOT_FOUND")
    private val mobilePage = Regex("^/(?:.*/)?mobile\\.(?:eleve|parent)\\.html$", RegexOption.IGNORE_CASE)
    private val control = Regex("[\\u0000-\\u001f\\u007f]")
    /** `jetonCAS` posé tel quel dans un cookie : caractères sûrs seulement, sinon il est ignoré. */
    private val cookieSafe = Regex("^[A-Za-z0-9._~+/=:-]{1,4096}$")

    /** Racine de l’espace web `<racine>/<eleve|parent>.html`. */
    fun rootOf(webUrl: String): String = webUrl.substringBefore('?').substringBefore('#').substringBeforeLast('/')

    fun mobilePage(root: String, type: AccountType) = "$root/mobile.${type.page}?fd=1"

    /** Adresse du login natif par jeton (`ent-login.md`, étape 5). */
    fun tokenLoginUrl(root: String, type: AccountType) = "$root/mobile.${type.page}?fd=1&bydlg=$BYDLG&login=true"

    /** Page mobile Élève/Parent HTTPS de l’origine exacte [origin] (`*.index-education.net`). */
    fun isMobilePage(url: String?, origin: String): Boolean {
        val uri = try {
            URI(url ?: return false)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        if (uri.scheme != "https" || !host.endsWith(".index-education.net") || uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        return uri.scheme + "://" + uri.authority == origin && mobilePage.matches(uri.path.orEmpty())
    }

    fun withoutQuery(url: String) = url.substringBefore('#').substringBefore('?')

    fun safeCasToken(token: String?): String? = token?.takeIf { cookieSafe.matches(it) }

    /**
     * Cookies posés sur l’hôte Pronote avant le chargement (chemin `/`, `Secure`, 5 minutes) : avec
     * `jetonCAS`, la page renvoie vers le CAS de l’ENT ; sans, elle affiche le formulaire Pronote.
     */
    fun cookies(casToken: String?, uuid: String): List<String> {
        val token = safeCasToken(casToken)
        fun cookie(name: String, value: String, maxAge: Int = 300) = "$name=$value; Path=/; Secure; Max-Age=$maxAge"
        return if (token != null) {
            listOf(cookie("validationAppliMobile", token), cookie("uuidAppliMobile", uuid), cookie("ielang", "1036"), cookie("appliMobile", "", 0))
        } else {
            listOf(cookie("appliMobile", "1"), cookie("ielang", "1036"))
        }
    }

    /** Cookies à expirer sur l’hôte Pronote (noms lus dans l’en-tête `Cookie` de la WebView), pour chaque chemin. */
    fun expiring(cookieHeader: String?, paths: List<String>): List<String> {
        val names = cookieHeader.orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() && !control.containsMatchIn(it) }.distinct()
        return names.flatMap { name -> paths.distinct().map { path -> "$name=; Path=$path; Secure; Max-Age=0" } }
    }

    fun validText(value: Any?, min: Int, max: Int): String? =
        (value as? String)?.takeIf { it.length in min..max && !control.containsMatchIn(it) }
}

/**
 * Contrôle des messages du pont `JMethodEnt` (`ent-login.md`, « Contrôles natifs ») : cadre principal,
 * page mobile de l’origine attendue, version, nonce, origine et URL cohérentes, 4 Ko au plus, champs
 * typés sans caractère de contrôle. Rejet silencieux, aucun contenu journalisé.
 */
object EntBridgeGate {
    data class Attempt(val nonce: String, val origin: String)

    fun accept(raw: String?, attempt: Attempt, sourceOrigin: String, isMainFrame: Boolean, currentPageUrl: String?): EntEvent? {
        if (raw == null || !isMainFrame || sourceOrigin != attempt.origin) return null
        if (raw.length > EntRules.MAX_MESSAGE_BYTES || raw.toByteArray(UTF_8).size > EntRules.MAX_MESSAGE_BYTES) return null
        if (!EntRules.isMobilePage(currentPageUrl, attempt.origin)) return null
        val event = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return null
        }
        val version = event.opt("version")
        if (version !is Number || version.toDouble() != 1.0) return null
        if (EntRules.validText(event.opt("nonce"), 16, 256) != attempt.nonce) return null
        if (EntRules.validText(event.opt("origin"), 1, 512) != attempt.origin) return null
        val url = EntRules.validText(event.opt("url"), 1, 2048) ?: return null
        if (url != EntRules.withoutQuery(currentPageUrl!!) || !EntRules.isMobilePage(url, attempt.origin)) return null
        return when (EntRules.validText(event.opt("type"), 1, 32)) {
            "progress" -> if (event.opt("stage") == "hooked") EntEvent.Hooked else null
            "token" -> {
                val login = EntRules.validText(event.opt("login"), 1, 256) ?: return null
                val token = EntRules.validText(event.opt("token"), 16, 512) ?: return null
                EntEvent.Token(login, token)
            }
            "error" -> (event.opt("code") as? String)?.takeIf { it in EntRules.errorCodes }?.let { EntEvent.Failure(it) }
            else -> null
        }
    }
}
