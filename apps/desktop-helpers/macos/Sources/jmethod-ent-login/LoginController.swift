import AppKit
import EntLoginCore
import WebKit

/// Une tentative : fenêtre « Connexion à l'ENT », vue web, contrôles des messages et règles d'affichage.
@MainActor
final class LoginController: NSObject, NSApplicationDelegate, NSWindowDelegate, WKNavigationDelegate, WKUIDelegate {
    private static let refusedText = "Pronote a refusé la connexion. Vérifie ton compte ou réessaie."
    private static let expiredText = "Ta session ENT a expiré : reconnecte-toi."

    private let config: HelperConfig
    private let output = Output.shared
    private var window: NSWindow!
    private var webView: WKWebView!
    private let banner = NSTextField(wrappingLabelWithString: "")
    private var bannerBox: NSView!
    /// Fenêtre affichée (tout de suite en mode visible, après révélation en mode silencieux).
    private var shown = false
    private var offOriginTimer: DispatchWorkItem?
    private var hookedTimer: DispatchWorkItem?

    init(config: HelperConfig) {
        self.config = config
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        installMenu()
        schedule(after: TimeInterval(config.timeoutSeconds)) { [weak self] in self?.finish(.error(ErrorCode.loginTimeout)) }
        Task { await start() }
    }

    private func start() async {
        let store = await WebSession.dataStore(for: config)
        await WebSession.prepareCookies(in: store.httpCookieStore, config: config)
        guard !output.finished else { return }

        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = store
        let script = WKUserScript(source: injectedScript(config), injectionTime: .atDocumentStart, forMainFrameOnly: true)
        configuration.userContentController.addUserScript(script)
        configuration.userContentController.add(MessageProxy(owner: self), name: "jmethodEnt")
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        // Pronote refuse le User-Agent nu de WKWebView (#36) : il lui faut le jeton Safari.
        configuration.applicationNameForUserAgent =
            safariApplicationName(systemMajorVersion: ProcessInfo.processInfo.operatingSystemVersion.majorVersion)

        // Taille non nulle même masquée : la page se charge et s'exécute normalement.
        webView = WKWebView(frame: NSRect(x: 0, y: 0, width: 520, height: 720), configuration: configuration)
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = false
        buildWindow()

        if config.visible { show() } else { scheduleSilentReveal() }
        guard let url = URL(string: config.url) else { return finish(.error(ErrorCode.automationFailed)) }
        webView.load(URLRequest(url: url))
    }

    // MARK: Fenêtre

    private func buildWindow() {
        window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 520, height: 780),
                          styleMask: [.titled, .closable, .miniaturizable, .resizable], backing: .buffered, defer: false)
        window.title = config.title
        window.isReleasedWhenClosed = false
        window.minSize = NSSize(width: 380, height: 480)
        window.delegate = self

        banner.font = .systemFont(ofSize: NSFont.systemFontSize, weight: .medium)
        // Couleurs fixes : le fond d'un calque ne suit pas l'apparence claire ou sombre.
        banner.textColor = NSColor(srgbRed: 0.35, green: 0.18, blue: 0.0, alpha: 1)
        bannerBox = NSView()
        bannerBox.wantsLayer = true
        bannerBox.layer?.backgroundColor = NSColor(srgbRed: 1.0, green: 0.91, blue: 0.80, alpha: 1).cgColor
        banner.translatesAutoresizingMaskIntoConstraints = false
        bannerBox.addSubview(banner)
        NSLayoutConstraint.activate([
            banner.leadingAnchor.constraint(equalTo: bannerBox.leadingAnchor, constant: 16),
            banner.trailingAnchor.constraint(equalTo: bannerBox.trailingAnchor, constant: -16),
            banner.topAnchor.constraint(equalTo: bannerBox.topAnchor, constant: 10),
            banner.bottomAnchor.constraint(equalTo: bannerBox.bottomAnchor, constant: -10),
        ])
        bannerBox.isHidden = true

        let reload = NSButton(title: "Recharger", target: self, action: #selector(reloadPage))
        let cancel = NSButton(title: "Annuler", target: self, action: #selector(cancelAttempt))
        cancel.keyEquivalent = "\u{1b}"
        let bar = NSStackView(views: [reload, NSView(), cancel])
        bar.orientation = .horizontal
        bar.edgeInsets = NSEdgeInsets(top: 10, left: 16, bottom: 10, right: 16)
        bar.distribution = .fill

        let stack = NSStackView(views: [bannerBox, webView, bar])
        stack.orientation = .vertical
        stack.spacing = 0
        stack.alignment = .leading
        for view in [bannerBox!, webView!, bar] {
            view.widthAnchor.constraint(equalTo: stack.widthAnchor).isActive = true
        }
        webView.setContentHuggingPriority(.defaultLow, for: .vertical)
        window.contentView = stack
        window.center()
    }

    /// Affiche la fenêtre et passe l'auxiliaire au premier plan (icône dans le Dock, menus).
    private func show() {
        guard !shown, !output.finished else { return }
        shown = true
        cancelSilentTimers()
        NSApp.setActivationPolicy(.regular)
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    /// Mode silencieux : rend la page visible avec « Ta session ENT a expiré : reconnecte-toi. ».
    private func reveal() {
        guard !shown, !output.finished else { return }
        showBanner(Self.expiredText)
        show()
        output.send(.progress("visible"))
    }

    private func showBanner(_ text: String) {
        banner.stringValue = text
        bannerBox.isHidden = false
    }

    @objc private func reloadPage() {
        bannerBox.isHidden = true
        if webView.url == nil { webView.load(URLRequest(url: URL(string: config.url)!)) } else { webView.reload() }
    }

    @objc private func cancelAttempt() { finish(.cancelled) }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        finish(.cancelled)
        return false
    }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        finish(.cancelled)
        return .terminateCancel
    }

    /// Menus minimaux : copier-coller dans les champs de l'ENT (gestionnaire de mots de passe), quitter = annuler.
    private func installMenu() {
        let main = NSMenu()
        let appItem = NSMenuItem()
        appItem.submenu = NSMenu()
        appItem.submenu?.addItem(withTitle: "Annuler la connexion", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        main.addItem(appItem)
        let editItem = NSMenuItem()
        let edit = NSMenu(title: "Édition")
        edit.addItem(withTitle: "Annuler", action: Selector(("undo:")), keyEquivalent: "z")
        edit.addItem(withTitle: "Rétablir", action: Selector(("redo:")), keyEquivalent: "Z")
        edit.addItem(.separator())
        edit.addItem(withTitle: "Couper", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        edit.addItem(withTitle: "Copier", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        edit.addItem(withTitle: "Coller", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        edit.addItem(withTitle: "Tout sélectionner", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        editItem.submenu = edit
        main.addItem(editItem)
        NSApp.mainMenu = main
    }

    // MARK: Fin

    /// Écrit la ligne terminale (la première seulement), arrête la vue et sort avec le code 0.
    private func finish(_ line: OutputLine) {
        guard output.send(line) else { return }
        webView?.stopLoading()
        webView?.configuration.userContentController.removeAllScriptMessageHandlers()
        webView?.removeFromSuperview()
        webView = nil
        exit(0)
    }

    // MARK: Messages du script

    fileprivate func receive(_ message: WKScriptMessage) {
        guard !output.finished, let webView, message.webView === webView else { return }
        let frame = message.frameInfo
        let origin = frame.securityOrigin
        // Origine réelle du document qui envoie (le `request` d'un cadre peut dater d'avant une redirection).
        let frameOrigin = origin.port == 0 || origin.port == 443 ? "\(origin.protocol)://\(origin.host)" : nil
        let context = MessageContext(nonce: config.nonce, allowedOrigin: config.allowedOrigin,
                                     pageURL: webView.url?.absoluteString,
                                     frameURL: frameOrigin.map { $0 + "/" }, mainFrame: frame.isMainFrame)
        guard let line = checkMessage(message.body, context: context) else { return }
        switch line {
        case .progress:
            output.send(line)
            if !shown { scheduleHookedReveal() }
        case .error(ErrorCode.entLoginFailed):
            output.send(line)
            if !shown { reveal() }
            showBanner(Self.refusedText)
        default:
            finish(line)
        }
    }

    // MARK: Mode silencieux

    private func scheduleSilentReveal() {
        schedule(after: 20) { [weak self] in self?.reveal() }
    }

    /// `hooked` sans `token` dans les 8 s : la page Pronote affiche un formulaire.
    private func scheduleHookedReveal() {
        hookedTimer?.cancel()
        hookedTimer = schedule(after: 8) { [weak self] in self?.reveal() }
    }

    private func cancelSilentTimers() {
        offOriginTimer?.cancel()
        hookedTimer?.cancel()
    }

    @discardableResult
    private func schedule(after seconds: TimeInterval, _ action: @escaping @MainActor () -> Void) -> DispatchWorkItem {
        let item = DispatchWorkItem { MainActor.assumeIsolated { action() } }
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: item)
        return item
    }

    // MARK: Navigation : https seulement, nouvelles fenêtres dans la même vue, aucun téléchargement

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void) {
        guard !output.finished, let url = action.request.url, let scheme = url.scheme?.lowercased() else {
            return decisionHandler(.cancel)
        }
        if #available(macOS 11.3, *), action.shouldPerformDownload { return decisionHandler(.cancel) }
        // Cadres secondaires vides (about:blank, about:srcdoc) : aucun chargement réseau.
        let subframe = action.targetFrame.map { !$0.isMainFrame } ?? false
        guard scheme == "https" || (scheme == "about" && subframe) else { return decisionHandler(.cancel) }
        if action.targetFrame == nil {
            // `target=_blank` : chargé dans la même vue.
            decisionHandler(.cancel)
            webView.load(action.request)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, decidePolicyFor response: WKNavigationResponse,
                 decisionHandler: @escaping @MainActor (WKNavigationResponsePolicy) -> Void) {
        let disposition = (response.response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Disposition") ?? ""
        let attachment = disposition.lowercased().hasPrefix("attachment")
        decisionHandler(response.canShowMIMEType && !attachment ? .allow : .cancel)
    }

    /// `window.open` : chargé dans la même vue, jamais dans une nouvelle fenêtre ni dans le navigateur.
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if action.request.url?.scheme?.lowercased() == "https" { webView.load(action.request) }
        return nil
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        offOriginTimer?.cancel()
    }

    /// Page hors de l'origine Pronote affichée 2 s sans nouvelle navigation : l'ENT attend l'utilisateur.
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard !shown, let url = webView.url?.absoluteString,
              PageURL(url)?.origin != config.allowedOrigin else { return }
        offOriginTimer?.cancel()
        offOriginTimer = schedule(after: 2) { [weak self] in self?.reveal() }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        finish(.error(ErrorCode.automationFailed))
    }

    // Dialogues JavaScript de l'ENT (rares) : affichés dans une alerte de la fenêtre.
    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping @MainActor () -> Void) {
        guard shown else { return completionHandler() }
        let alert = NSAlert()
        alert.messageText = message
        alert.beginSheetModal(for: window) { _ in completionHandler() }
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping @MainActor (Bool) -> Void) {
        guard shown else { return completionHandler(false) }
        let alert = NSAlert()
        alert.messageText = message
        alert.addButton(withTitle: "OK")
        alert.addButton(withTitle: "Annuler")
        alert.beginSheetModal(for: window) { completionHandler($0 == .alertFirstButtonReturn) }
    }
}

/// Le contrôleur de contenu retient son gestionnaire : ce relais évite le cycle.
private final class MessageProxy: NSObject, WKScriptMessageHandler {
    weak var owner: LoginController?

    init(owner: LoginController) {
        self.owner = owner
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        MainActor.assumeIsolated { owner?.receive(message) }
    }
}
