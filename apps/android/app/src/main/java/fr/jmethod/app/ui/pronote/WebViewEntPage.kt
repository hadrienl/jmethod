package fr.jmethod.app.ui.pronote

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import fr.jmethod.app.pronote.EntAttempt
import fr.jmethod.app.pronote.EntEvent
import fr.jmethod.app.pronote.EntPage
import fr.jmethod.app.pronote.EntRules
import java.net.URI

/**
 * WebView de la connexion par l’ENT (`native/shared/ent-login.md`), distincte de la page officielle
 * ([WebViewOfficialPage]) : page mobile Pronote, User-Agent par défaut, script `PronoteEntHook.js` au
 * début du document sur la seule origine Pronote, pont `JMethodEnt` limité à cette origine.
 *
 * Session web : profil WebView dédié « jmethod-ent » quand le moteur le permet (cookies de l’ENT et
 * d’ÉduConnect séparés de la page officielle, que chaque connexion par QR efface) ; sinon le
 * gestionnaire de cookies commun. Sans « Rester connecté », cette session est effacée après la tentative.
 *
 * Repli documenté : sans `DOCUMENT_START_SCRIPT` (WebView ancienne), la configuration et le script
 * sont évalués au début (`onPageStarted`) puis à la fin du chargement de chaque page Pronote ; le
 * script ignore une seconde installation. La page peut alors appeler son point d’entrée avant
 * l’injection : la tentative échoue au délai, sans risque.
 */
class WebViewEntPage(private val application: Application) : EntPage {
    private var webView: WebView? = null
    private var wrapper: MutableContextWrapper? = null
    /** Tentative en cours, observée par la couche Compose (la WebView est créée à son affichage). */
    var attempt: EntAttempt? by mutableStateOf(null)
        private set
    private var sink: ((EntEvent) -> Unit)? = null
    /** Marque de la tentative : un rappel d’une tentative libérée est ignoré. */
    private var ticket = Any()
    private var cookiesReady = false
    private var loaded = false
    private var scriptHandler: ScriptHandler? = null
    private val main = Handler(Looper.getMainLooper())

    override val available: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    override val currentUrl: String? get() = webView?.url

    private val documentStart get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private val profiles get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private fun cookies(): CookieManager =
        if (profiles) ProfileStore.getInstance().getOrCreateProfile(PROFILE).cookieManager else CookieManager.getInstance()

    private fun storage(): WebStorage =
        if (profiles) ProfileStore.getInstance().getOrCreateProfile(PROFILE).webStorage else WebStorage.getInstance()

    private fun emit(owner: Any, event: EntEvent) {
        val deliver = { if (owner === ticket) sink?.invoke(event) }
        if (Looper.myLooper() == Looper.getMainLooper()) deliver() else main.post(deliver)
    }

    override fun start(attempt: EntAttempt, events: (EntEvent) -> Unit) {
        release()
        if (!available) {
            events(EntEvent.Failure("WEBVIEW_UNAVAILABLE"))
            return
        }
        val owner = Any()
        ticket = owner
        this.attempt = attempt
        sink = events
        cookiesReady = false
        loaded = false
        prepareCookies(attempt) {
            if (owner !== ticket) return@prepareCookies
            cookiesReady = true
            loadIfReady()
        }
    }

    /**
     * Efface les seuls cookies de l’hôte Pronote (toute la session sans « Rester connecté »), puis pose
     * ceux du contrat : avec `jetonCAS`, la page renvoie vers le CAS de l’ENT.
     */
    private fun prepareCookies(attempt: EntAttempt, done: () -> Unit) {
        val manager = cookies()
        val set = {
            val rootPath = runCatching { URI(attempt.url).path.substringBeforeLast('/') }.getOrDefault("")
            val paths = listOf("/", rootPath.ifEmpty { "/" }, "$rootPath/")
            val values = EntRules.expiring(manager.getCookie(attempt.url), paths) + EntRules.cookies(attempt.casToken, attempt.uuid)
            var remaining = values.size
            values.forEach { value ->
                manager.setCookie(attempt.origin + "/", value) {
                    main.post {
                        remaining--
                        if (remaining == 0) {
                            manager.flush()
                            done()
                        }
                    }
                }
            }
        }
        if (attempt.persistent) set() else manager.removeAllCookies { main.post(set) }
    }

    private fun loadIfReady() {
        val view = webView ?: return
        val current = attempt ?: return
        if (!cookiesReady || loaded) return
        loaded = true
        view.loadUrl(current.url)
    }

    override fun reload() {
        webView?.reload()
    }

    override fun release() {
        ticket = Any()
        sink = null
        val previous = attempt
        attempt = null
        cookiesReady = false
        loaded = false
        val view = webView
        webView = null
        if (view != null) {
            WebViewCompat.removeWebMessageListener(view, BRIDGE)
            scriptHandler?.remove()
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        scriptHandler = null
        wrapper = null
        // Sans « Rester connecté » : la session web de la tentative n’est pas conservée.
        if (previous != null && !previous.persistent) clearData()
    }

    override fun clearSession() {
        release()
        clearData()
    }

    private fun clearData() {
        cookies().removeAllCookies(null)
        cookies().flush()
        storage().deleteAllData()
    }

    /** Rattache la WebView (créée au besoin) à [activity] ; le chargement part dès que les cookies sont posés. */
    fun attach(activity: Context): WebView? {
        val current = attempt ?: return null
        val view = webView ?: create(activity, current)
        wrapper?.baseContext = activity
        (view.parent as? ViewGroup)?.removeView(view)
        loadIfReady()
        return view
    }

    fun detach(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        if (view === webView) wrapper?.baseContext = application
    }

    private fun onOrigin(url: String?, origin: String) = url != null && (url == origin || url.startsWith("$origin/"))

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun create(activity: Context, current: EntAttempt): WebView {
        val owner = ticket
        val context = MutableContextWrapper(activity)
        wrapper = context
        val view = WebView(context)
        // Profil dédié : à choisir avant tout autre appel sur la WebView.
        if (profiles) WebViewCompat.setProfile(view, PROFILE)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // `window.open` et `target=_blank` : chargés dans cette même vue (aucune nouvelle fenêtre,
            // aucun navigateur externe), comme les redirections d’ÉduConnect vers l’ENT l’exigent.
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = true
            setGeolocationEnabled(false)
        }
        WebViewCompat.addWebMessageListener(view, BRIDGE, setOf(current.origin)) { _, message, sourceOrigin, isMainFrame, _ ->
            emit(owner, EntEvent.Raw(message.data, sourceOrigin.toString(), isMainFrame))
        }
        if (documentStart) {
            scriptHandler = WebViewCompat.addDocumentStartJavaScript(view, current.documentStartScript(), setOf(current.origin))
        }
        view.setDownloadListener { _, _, _, _, _ -> /* Aucun téléchargement. */ }
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                callback?.invoke(origin, false, false)
            }
        }
        view.webViewClient = object : WebViewClient() {
            // HTTPS seulement : ni `http`, ni schéma personnalisé (`intent:`…), ni ouverture d’une autre app.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.scheme != "https"

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!documentStart && onOrigin(url, current.origin)) view.evaluateJavascript(current.documentStartScript(), null)
                emit(owner, EntEvent.Navigated(url, finished = false))
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (!documentStart && onOrigin(url, current.origin)) view.evaluateJavascript(current.documentStartScript(), null)
                emit(owner, EntEvent.Navigated(url, finished = true))
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === webView) {
                    webView = null
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                    emit(owner, EntEvent.Gone)
                }
                return true
            }
        }
        webView = view
        return view
    }

    private companion object {
        const val BRIDGE = "JMethodEnt"
        const val PROFILE = "jmethod-ent"
    }
}
