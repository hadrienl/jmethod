package fr.jmethod.desktop

import fr.jmethod.app.AppContainer
import fr.jmethod.app.pronote.DesktopAppIdentity
import fr.jmethod.app.pronote.EntLoginHelper
import fr.jmethod.app.pronote.EntPage
import fr.jmethod.app.pronote.LoginFlow
import fr.jmethod.app.pronote.NoEntPage
import fr.jmethod.app.pronote.SchoolDirectoryClient
import fr.jmethod.app.pronote.NativeTransport
import fr.jmethod.app.pronote.NoOfficialPage
import fr.jmethod.app.pronote.PronoteConnectionController
import fr.jmethod.app.pronote.PronoteException
import fr.jmethod.app.ui.pronote.PronoteConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.time.Instant

/**
 * Contrôleur de connexion de l’app ordinateur : connexion directe par identifiant et mot de passe
 * (protocole natif, lecture seule), sans page officielle ni QR ; connexion par l’ENT dans la fenêtre de
 * l’auxiliaire du système ([EntLoginHelper]) ; aucune synchronisation d’arrière-plan.
 */
fun desktopConnection(
    container: AppContainer,
    scope: CoroutineScope,
    entPage: EntPage = NoEntPage,
    identity: DesktopAppIdentity? = null,
): PronoteConnection {
    val directory = SchoolDirectoryClient()
    val script by lazy { EntLoginHelper.script() }
    val controller = PronoteConnectionController(
        scope = scope,
        io = Dispatchers.IO,
        page = NoOfficialPage,
        vault = container.vault,
        transport = NativeTransport(),
        decodeQr = { throw PronoteException("qr", "QR non utilisé sur ordinateur.") },
        automationScript = { "" },
        today = { container.clock.today() },
        storeLessons = { container.storeLessons(it) },
        clearLessons = { container.clearLessons() },
        loginStore = container.loginStore,
        guard = container.sessionGuard,
        scheduler = null,
        now = { container.clock.now() },
        lastSync = {
            container.repository.document.value?.settings?.lastPronoteSync?.let { runCatching { Instant.parse(it) }.getOrNull() }
        },
        throttle = container.throttle,
        loginFlow = LoginFlow.DIRECT,
        device = "cet ordinateur",
        appUuid = { identity?.uuid() ?: java.util.UUID.randomUUID().toString() },
        entPage = entPage,
        entScript = { script },
        directory = directory,
        fetchSchoolGrades = true,
        storeGrades = container::storeGrades,
    )
    // Les builds de recette sans Trousseau ouvrent directement les cours enregistrés.
    if (java.lang.Boolean.getBoolean("jmethod.noSecretStore")) scope.launch {
        val document = container.repository.current()
        if (document.courses.isNotEmpty() && controller.uiState.value.access == fr.jmethod.app.pronote.AccessPhase.SIGNED_OUT) controller.useLocally()
    }
    return PronoteConnection(controller, entPage = entPage, directory = directory) { entPage.release() }
}
