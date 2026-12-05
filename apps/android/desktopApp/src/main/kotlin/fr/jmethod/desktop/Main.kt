package fr.jmethod.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import fr.jmethod.app.AppContainer
import fr.jmethod.app.pronote.DesktopAppIdentity
import fr.jmethod.app.pronote.EntLoginHelper
import fr.jmethod.app.pronote.FileThrottle
import fr.jmethod.app.pronote.MemoryVault
import fr.jmethod.app.pronote.NoSecretStore
import fr.jmethod.app.pronote.SecretLoginStore
import fr.jmethod.app.ui.JMethodApp
import fr.jmethod.app.ui.platform.DesktopBack
import fr.jmethod.app.ui.platform.LocalPlatform
import fr.jmethod.app.ui.theme.JMethodTheme
import java.awt.Dimension
import java.io.File
import javax.imageio.ImageIO

fun main() {
    val dirs = DesktopDirs.resolve()
    // Nom du service dans le coffre du système ; remplaçable pour les essais (`-Djmethod.secretService`).
    val service = System.getProperty("jmethod.secretService") ?: DesktopDirs.APP
    val secrets = if (java.lang.Boolean.getBoolean("jmethod.noSecretStore")) {
        NoSecretStore
    } else {
        systemSecretStore(dirs.data, service)
    }
    val container = AppContainer(
        filesDir = dirs.data,
        cacheDir = dirs.cache,
        vault = MemoryVault(secrets),
        loginStore = SecretLoginStore(secrets),
        throttle = FileThrottle(File(dirs.data, "pronote-throttle.properties")),
        scheduler = null,
    )
    // Connexion par l’ENT : auxiliaire du système rangé dans les ressources de l’app (absent : formulaire natif seul).
    val entPage = EntLoginHelper(EntLoginHelper.locate(privateDir = File(dirs.data, "bin"))?.let { listOf(it.absolutePath) }, dirs.ent)
    val identity = DesktopAppIdentity(secrets)
    val icon = DesktopPlatform::class.java.getResourceAsStream("/j-method.png")?.use { ImageIO.read(it) }?.let { BitmapPainter(it.toComposeImageBitmap()) }

    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 800.dp), position = WindowPosition(Alignment.Center))
        Window(
            onCloseRequest = ::exitApplication,
            title = "Méthodolo J",
            icon = icon,
            state = state,
            // Échap non consommée (les dialogues la gèrent eux-mêmes) : ferme la fiche, la visionneuse ou
            // l’écran plein écran du dessus, puis revient à Aujourd’hui.
            onKeyEvent = { event -> event.key == Key.Escape && event.type == KeyEventType.KeyDown && DesktopBack.dispatch() },
        ) {
            remember { window.minimumSize = Dimension(360, 360) }
            val platform = remember { DesktopPlatform({ window }, dirs.cache) }
            CompositionLocalProvider(LocalPlatform provides platform) {
                JMethodTheme { JMethodApp(container) { scope -> desktopConnection(container, scope, entPage, identity) } }
            }
        }
    }
}
