package fr.jmethod.app.pronote

/**
 * Établissement, type de compte et, si « Rester connecté » est activé, identifiant et mot de passe.
 * Ils ne quittent jamais le téléphone, sauf vers la page officielle Pronote. Un compte [LoginMethod.ENT]
 * n’a jamais de mot de passe enregistré : seul le jeton rotatif du coffre de session le reconnecte.
 */
data class SavedLogin(
    val school: String,
    val accountType: AccountType,
    val username: String? = null,
    val password: String? = null,
    /** Reconnexion silencieuse permise ; désactivée par une déconnexion volontaire. */
    val autoReconnect: Boolean = true,
    /** Nom affiché de l’établissement (`name` du contrat) ; vide pour un ancien enregistrement. */
    val name: String = "",
    /** `pronote` (formulaire natif, valeur par défaut de l’existant) ou `ent`. */
    val method: LoginMethod = LoginMethod.PRONOTE,
) {
    override fun toString(): String = "SavedLogin(<masqué>)"
}

interface LoginStore {
    fun load(): SavedLogin?
    fun save(login: SavedLogin)
    /** Supprime le mot de passe (refusé par Pronote) ; établissement et identifiant restent. */
    fun forgetPassword()
    /** Supprime identifiant et mot de passe (déconnexion) ; établissement et type restent pour préremplir. */
    fun forgetCredentials()
}

/** Encodage JSON commun aux coffres (Keystore, Trousseau, DPAPI) ; `method` absent vaut `pronote`. */
object SavedLoginCodec {
    fun encode(login: SavedLogin): String {
        // Compte ENT : aucun mot de passe, quel que soit l’appelant.
        val password = if (login.method == LoginMethod.ENT) null else login.password
        return org.json.JSONObject().put("school", login.school).put("accountType", login.accountType.name)
            .put("username", login.username ?: org.json.JSONObject.NULL).put("password", password ?: org.json.JSONObject.NULL)
            .put("autoReconnect", login.autoReconnect).put("name", login.name).put("method", login.method.wire)
            .toString()
    }

    fun decode(text: String): SavedLogin {
        val raw = org.json.JSONObject(text)
        val method = LoginMethod.fromWire(raw.optString("method").takeIf { raw.has("method") && !raw.isNull("method") })
        return SavedLogin(
            school = raw.getString("school"),
            accountType = runCatching { AccountType.valueOf(raw.getString("accountType")) }.getOrDefault(AccountType.STUDENT),
            username = raw.optString("username").takeIf { raw.has("username") && !raw.isNull("username") },
            password = raw.optString("password").takeIf { method == LoginMethod.PRONOTE && raw.has("password") && !raw.isNull("password") },
            autoReconnect = raw.optBoolean("autoReconnect", true),
            name = raw.optString("name").takeIf { raw.has("name") && !raw.isNull("name") }.orEmpty(),
            method = method,
        )
    }
}
