package fr.jmethod.app.pronote

import android.content.Context

/**
 * Chiffré AES-GCM par une clé Android Keystore dédiée, dans un fichier de préférences privé
 * exclu des sauvegardes (`allowBackup=false`, règles d’extraction vides).
 */
class KeystoreLoginStore(context: Context) : LoginStore {
    private val prefs = context.applicationContext.getSharedPreferences("encrypted_login", Context.MODE_PRIVATE)
    private val sealer = KeystoreSealer("fr.jmethod.app.pronote.login.v1")

    @Synchronized
    override fun load(): SavedLogin? = try {
        prefs.getString(LOGIN, null)?.let { sealed -> SavedLoginCodec.decode(sealer.open(sealed)) }
    } catch (error: Exception) {
        // Seules des données illisibles sont effacées ; une erreur passagère du Keystore les garde.
        if (SealedData.isCorrupted(error)) prefs.edit().clear().commit()
        null
    }

    @Synchronized
    override fun save(login: SavedLogin) {
        prefs.edit().putString(LOGIN, sealer.seal(SavedLoginCodec.encode(login))).commit()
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
        const val LOGIN = "login"
    }
}
