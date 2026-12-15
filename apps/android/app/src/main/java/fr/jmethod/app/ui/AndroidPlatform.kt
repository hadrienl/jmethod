package fr.jmethod.app.ui

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import fr.jmethod.app.R
import fr.jmethod.app.domain.SuccessSound
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.webkit.WebView
import androidx.core.content.ContextCompat
import fr.jmethod.app.ui.pronote.WebViewEntPage
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import fr.jmethod.app.pronote.ApproximatePosition
import fr.jmethod.app.pronote.PageKind
import fr.jmethod.app.pronote.PronoteUiState
import fr.jmethod.app.ui.platform.FileSink
import fr.jmethod.app.ui.platform.FileSource
import fr.jmethod.app.ui.platform.PlatformServices
import fr.jmethod.app.ui.pronote.PronoteViewModel
import fr.jmethod.app.ui.pronote.WebViewOfficialPage
import fr.jmethod.app.ui.theme.JColors
import java.io.File
import java.io.IOException
import java.util.Locale

/** Services Android : FileProvider, Custom Tabs, sélecteurs de documents et WebView officielle. */
class AndroidPlatform(private val context: Context) : PlatformServices {
    override val device = "ce téléphone"
    override val isDesktop = false
    override val supportsAssessmentImageRecognition = true
    override fun recognizeAssessmentImage(file: File): List<String> = AndroidAssessmentOcr.recognize(context, file)
    override val backupNote = "Les sauvegardes Android sont désactivées."
    override val appVersion: String
        get() = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "—"

    private var successAudio: MediaPlayer? = null

    override fun playSuccessSound(sound: SuccessSound) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0) return
        stopSuccessSound()
        val asset = when (sound) {
            SuccessSound.REVISION -> R.raw.success_revision
            SuccessSound.HOMEWORK -> R.raw.success_homework
            SuccessSound.EVENING -> R.raw.success_evening
            SuccessSound.RESUME -> R.raw.success_resume
            SuccessSound.FLAME -> R.raw.success_flame
            SuccessSound.RECORD -> R.raw.success_record
            SuccessSound.PROGRAMME -> R.raw.success_programme
        }
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        runCatching {
            val player = MediaPlayer.create(context, asset, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)
                ?: return@runCatching
            successAudio = player
            player.setOnCompletionListener { if (successAudio == it) stopSuccessSound() }
            player.setOnErrorListener { failed, _, _ ->
                if (successAudio == failed) stopSuccessSound()
                true
            }
            player.start()
        }.onFailure { stopSuccessSound() }
    }

    override fun stopSuccessSound() {
        successAudio?.release()
        successAudio = null
    }

    /**
     * Ouvre une pièce jointe téléchargée par une URI `content://` en lecture seule. Un document actif
     * (HTML, SVG) est présenté comme texte : jamais exécuté.
     */
    override fun openFile(file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, AUTHORITY, file)
        val type = mimeType(file.name)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(view)
            true
        } catch (_: ActivityNotFoundException) {
            // Aucune app de lecture : proposer de transmettre le fichier (jamais son adresse Pronote).
            val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(Intent.createChooser(send, "Aucune app ne lit ce document. L’envoyer vers…"))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }

    /**
     * « Ouvrir avec… » : le fichier local en lecture seule par `FileProvider` (aucune adresse Pronote).
     * Un document actif (HTML, SVG) est présenté comme texte.
     */
    override fun openWith(file: File, name: String): Boolean {
        val uri = FileProvider.getUriForFile(context, AUTHORITY, file)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(Intent.createChooser(view, "Ouvrir $name avec…"))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** Ouvre un lien `http(s)` déjà validé dans le navigateur externe, jamais dans la WebView Pronote. */
    override fun openLink(url: String) {
        try {
            // Navigateur intégré (Custom Tabs), sans cookies ni WebView de l’app.
            androidx.browser.customtabs.CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
            }
        }
    }

    @Composable
    override fun rememberExportLauncher(onChosen: (FileSink?) -> Unit): (String) -> Unit {
        val resolver = LocalContext.current.contentResolver
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            onChosen(uri?.let { FileSink { resolver.openOutputStream(it, "wt")!! } })
        }
        return { name -> launcher.launch(name) }
    }

    @Composable
    override fun rememberImportLauncher(onChosen: (FileSource?) -> Unit): () -> Unit {
        val resolver = LocalContext.current.contentResolver
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            onChosen(uri?.let { FileSource { resolver.openInputStream(it)!! } })
        }
        return { launcher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
    }

    @Composable
    override fun rememberAssessmentFile(onChosen: (String, FileSource) -> Unit): () -> Unit {
        val resolver = LocalContext.current.contentResolver
        val current = rememberUpdatedState(onChosen)
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let {
                val type = resolver.getType(it)
                val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
                val name = resolver.query(it, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    ?: (extension?.let { suffix -> "Document.$suffix" } ?: "Document")
                current.value(name, FileSource { requireNotNull(resolver.openInputStream(it)) })
            }
        }
        return { launcher.launch(arrayOf("application/pdf", "image/*")) }
    }

    @Composable
    override fun rememberAssessmentCamera(onChosen: (String, FileSource) -> Unit): (() -> Unit)? {
        val context = LocalContext.current
        val current = rememberUpdatedState(onChosen)
        val pending = rememberSaveable { mutableStateOf<String?>(null) }
        val retained = rememberSaveable { mutableStateOf<String?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                if ((context as? android.app.Activity)?.isChangingConfigurations != true) {
                    pending.value?.let { File(it).delete() }
                    retained.value?.let { File(it).delete() }
                }
            }
        }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val file = pending.value?.let(::File)
            pending.value = null
            if (success && file != null && file.length() > 0) {
                retained.value?.let { File(it).delete() }
                retained.value = file.absolutePath
                current.value("Photo.jpg", FileSource { file.inputStream() })
            } else {
                file?.delete()
            }
        }
        return {
            if (pending.value == null) {
                try {
                    val directory = File(context.cacheDir, "notebook").apply { mkdirs() }
                    val file = File.createTempFile("assessment-", ".jpg", directory)
                    pending.value = file.absolutePath
                    launcher.launch(FileProvider.getUriForFile(context, AUTHORITY, file))
                } catch (_: ActivityNotFoundException) {
                    pending.value?.let { File(it).delete() }
                    pending.value = null
                    android.widget.Toast.makeText(context, "Aucun appareil photo disponible.", android.widget.Toast.LENGTH_SHORT).show()
                } catch (_: IOException) {
                    android.widget.Toast.makeText(context, "Impossible de préparer la photo.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /**
     * « Autour de moi » : permission de position approximative (`ACCESS_COARSE_LOCATION` seulement)
     * demandée à l’usage, puis une seule lecture par `LocationManager`. Aucune position n’est gardée.
     */
    @Composable
    override fun rememberApproximateLocation(onResult: (ApproximatePosition?) -> Unit): (() -> Unit)? {
        val activity = LocalContext.current
        val current by rememberUpdatedState(onResult)
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) ApproximateLocation.readOnce(activity) { current(it) } else current(null)
        }
        return {
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                ApproximateLocation.readOnce(activity) { current(it) }
            } else {
                launcher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }
    }

    /**
     * Couche de la page de connexion, placée à la racine pour ne jamais être détachée (rotation, écran de
     * connexion ou onglets) : page officielle (formulaire, QR) ou page de l’ENT selon la tentative.
     * Masquée, elle garde une taille non nulle sous le contenu, ignore les touchers et reste hors de
     * l’arbre d’accessibilité ; visible, elle couvre l’écran avec un titre et ses boutons.
     */
    @Composable
    override fun OfficialPageLayer(viewModel: PronoteViewModel, state: PronoteUiState, modifier: Modifier) {
        val controller = viewModel.controller
        val visible = state.showBrowser
        val activity = LocalContext.current
        BackHandler(enabled = visible) { controller.cancel() }
        key(state.pageKind) {
            Column(
                modifier.fillMaxSize().background(if (visible) Color.White else Color.Transparent)
                    .then(if (visible) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier),
            ) {
                if (visible) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(state.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                            Text(state.message, style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
                        }
                        if (state.pageKind == PageKind.ENT) {
                            TextButton(onClick = controller::reloadEnt, modifier = Modifier.heightIn(min = 48.dp)) { Text("Recharger") }
                        }
                        TextButton(onClick = { controller.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler") }
                    }
                    val error = state.entError
                    if (state.pageKind == PageKind.ENT && error != null) {
                        Text(
                            error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = JColors.Rose800,
                            modifier = Modifier.fillMaxWidth().background(JColors.Rose50).padding(horizontal = 16.dp, vertical = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                val hide: (WebView) -> Unit = { view ->
                    view.alpha = if (visible) 1f else 0f
                    view.isEnabled = visible
                    view.isFocusable = visible
                    view.isFocusableInTouchMode = visible
                    view.importantForAccessibility =
                        if (visible) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    // Masquée, la page n’est pas proposée aux gestionnaires de mots de passe.
                    view.importantForAutofill =
                        if (visible) View.IMPORTANT_FOR_AUTOFILL_AUTO else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    view.setOnTouchListener { _, _: MotionEvent -> !visible }
                }
                if (state.pageKind == PageKind.ENT) {
                    val page = viewModel.entPage as? WebViewEntPage
                    // La WebView n’existe qu’une fois la tentative démarrée (après `infoMobileApp.json`).
                    val ticket = page?.attempt
                    if (page != null && ticket != null) {
                        key(ticket) {
                            AndroidView(
                                factory = { page.attach(activity) ?: WebView(activity) },
                                onRelease = { page.detach(it) },
                                update = hide,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                        }
                    } else {
                        Spacer(Modifier.fillMaxWidth().weight(1f))
                    }
                } else {
                    val page = viewModel.page as? WebViewOfficialPage
                    if (page != null) {
                        AndroidView(
                            factory = { page.attach(activity) },
                            onRelease = { page.detach(it) },
                            update = hide,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val AUTHORITY = "fr.jmethod.app.files"

        /** Type MIME d’ouverture ; un document actif (HTML, SVG…) est présenté comme texte. */
        fun mimeType(name: String): String {
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val active = extension in setOf("html", "htm", "xhtml", "svg", "xml", "js", "mht", "mhtml")
            return if (active) "text/plain" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        }
    }
}
