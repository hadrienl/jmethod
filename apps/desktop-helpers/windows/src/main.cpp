// jmethod-ent-login.exe : fenêtre de connexion ENT de l'app ordinateur (Windows, WebView2).
// Lit une ligne de configuration sur stdin, ouvre la page mobile de Pronote dans WebView2, écrit des
// lignes JSON sur stdout (native/shared/ent-login.md, « Ordinateur : auxiliaire de connexion »).
// Sous-système Windows (aucune console) : stdin et stdout sont les tubes hérités de l'app.
#ifndef UNICODE
#define UNICODE
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <objbase.h>
#include <shellapi.h>
#include <cwchar>
#include <wrl.h>

#include <WebView2.h>
#include <WebView2EnvironmentOptions.h>

#include <algorithm>
#include <ctime>
#include <filesystem>
#include <string>

#include "core.hpp"

using Microsoft::WRL::Callback;
using Microsoft::WRL::ComPtr;

namespace {

constexpr UINT_PTR timerTimeout = 1;     // timeoutSeconds : LOGIN_TIMEOUT
constexpr UINT_PTR timerSilent = 2;      // mode silencieux : révélé au bout de 20 s
constexpr UINT_PTR timerHooked = 3;      // `hooked` sans `token` dans les 8 s
constexpr UINT_PTR timerOffOrigin = 4;   // page hors de l'origine Pronote affichée 2 s
constexpr UINT_PTR timerCleanup = 5;     // sortie forcée si le moteur tarde à se fermer
constexpr int idReload = 101;
constexpr int idCancel = 102;
constexpr COLORREF bannerBackground = RGB(255, 232, 204);
constexpr COLORREF bannerText = RGB(89, 46, 0);

const wchar_t* const refusedText = L"Pronote a refusé la connexion. Vérifie ton compte ou réessaie.";
const wchar_t* const expiredText = L"Ta session ENT a expiré : reconnecte-toi.";

struct App {
    jm::Config config;
    HANDLE out = INVALID_HANDLE_VALUE;
    HWND window = nullptr;
    HWND banner = nullptr;
    HWND reload = nullptr;
    HWND cancel = nullptr;
    HFONT font = nullptr;
    HBRUSH bannerBrush = nullptr;
    bool bannerVisible = false;
    bool shown = false;
    bool finished = false;
    bool quitting = false;
    std::wstring userDataFolder;
    bool temporaryFolder = false;
    ComPtr<ICoreWebView2Environment> environment;
    ComPtr<ICoreWebView2Controller> controller;
    ComPtr<ICoreWebView2> webview;
};

App app;

// MARK: Chaînes

std::wstring wide(const std::string& utf8) {
    if (utf8.empty()) return {};
    int length = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
    std::wstring out(static_cast<size_t>(length), L'\0');
    MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, utf8.data(), static_cast<int>(utf8.size()), out.data(), length);
    return out;
}

std::string utf8(const wchar_t* text) {
    if (!text || !*text) return {};
    int length = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    std::string out(static_cast<size_t>(length > 0 ? length - 1 : 0), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text, -1, out.data(), length, nullptr, nullptr);
    return out;
}

/// Chaîne rendue par WebView2 (allouée par CoTaskMemAlloc), convertie puis libérée.
std::string take(LPWSTR text) {
    std::string out = utf8(text);
    CoTaskMemFree(text);
    return out;
}

std::string lower(std::string text) {
    for (char& c : text) {
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    }
    return text;
}

bool isHttps(const std::string& uri) { return lower(uri.substr(0, 8)) == "https://"; }

// MARK: Entrée et sortie

/// Première ligne de stdin (jusqu'au saut de ligne ou à la fin), au plus `jm::maxConfigBytes` octets.
std::string readConfigLine() {
    HANDLE in = GetStdHandle(STD_INPUT_HANDLE);
    std::string line;
    if (in == nullptr || in == INVALID_HANDLE_VALUE) return line;
    char buffer[64 * 1024];
    while (line.size() <= jm::maxConfigBytes) {
        DWORD read = 0;
        if (!ReadFile(in, buffer, sizeof buffer, &read, nullptr) || read == 0) break;
        std::string_view chunk(buffer, read);
        size_t newline = chunk.find('\n');
        if (newline != std::string_view::npos) {
            line.append(chunk.substr(0, newline));
            break;
        }
        line.append(chunk);
    }
    if (!line.empty() && line.back() == '\r') line.pop_back();
    return line.size() <= jm::maxConfigBytes ? line : std::string();
}

/// Écrit une ligne aussitôt ; renvoie `false` si une ligne terminale est déjà partie.
bool send(const jm::OutputLine& line) {
    if (app.finished) return false;
    if (line.isTerminal()) app.finished = true;
    std::string bytes = line.json() + "\n";
    if (app.out == nullptr || app.out == INVALID_HANDLE_VALUE) return true;
    size_t offset = 0;
    while (offset < bytes.size()) {
        DWORD written = 0;
        if (!WriteFile(app.out, bytes.data() + offset, static_cast<DWORD>(bytes.size() - offset), &written, nullptr) || written == 0) {
            // Parent disparu : personne ne lira la suite.
            ExitProcess(0);
        }
        offset += written;
    }
    return true;
}

void removeTemporaryFolder() {
    if (!app.temporaryFolder || app.userDataFolder.empty()) return;
    std::error_code error;
    // Les processus du moteur relâchent leurs fichiers peu après leur sortie.
    for (int attempt = 0; attempt < 20; ++attempt) {
        std::filesystem::remove_all(app.userDataFolder, error);
        if (!std::filesystem::exists(app.userDataFolder, error)) return;
        Sleep(100);
    }
}

void quit() {
    if (app.quitting) return;
    app.quitting = true;
    PostQuitMessage(0);
}

/// Écrit la ligne terminale (la première seulement), ferme la vue puis quitte la boucle de messages.
void finish(const jm::OutputLine& line) {
    if (!send(line)) return;
    for (UINT_PTR timer : {timerTimeout, timerSilent, timerHooked, timerOffOrigin}) KillTimer(app.window, timer);
    if (app.window) ShowWindow(app.window, SW_HIDE);
    if (app.webview) app.webview->Stop();
    // Attendre la sortie du processus du navigateur (5 s au plus) : session conservée écrite sur disque,
    // dossier temporaire libéré avant d'être effacé.
    ComPtr<ICoreWebView2Environment5> environment5;
    bool waitForExit = app.environment && app.controller && SUCCEEDED(app.environment.As(&environment5));
    if (waitForExit) {
        EventRegistrationToken token;
        environment5->add_BrowserProcessExited(
            Callback<ICoreWebView2BrowserProcessExitedEventHandler>(
                [](ICoreWebView2Environment*, ICoreWebView2BrowserProcessExitedEventArgs*) -> HRESULT {
                    quit();
                    return S_OK;
                }).Get(),
            &token);
        SetTimer(app.window, timerCleanup, 5000, nullptr);
    }
    if (app.controller) app.controller->Close();
    app.webview.Reset();
    app.controller.Reset();
    if (!waitForExit) quit();
}

// MARK: Fenêtre

int scaled(int value) { return MulDiv(value, static_cast<int>(GetDpiForWindow(app.window)), 96); }

void updateFont() {
    NONCLIENTMETRICSW metrics{};
    metrics.cbSize = sizeof metrics;
    SystemParametersInfoForDpi(SPI_GETNONCLIENTMETRICS, sizeof metrics, &metrics, 0, GetDpiForWindow(app.window));
    HFONT font = CreateFontIndirectW(&metrics.lfMessageFont);
    for (HWND child : {app.banner, app.reload, app.cancel}) SendMessageW(child, WM_SETFONT, reinterpret_cast<WPARAM>(font), TRUE);
    if (app.font) DeleteObject(app.font);
    app.font = font;
}

void layout() {
    RECT client;
    GetClientRect(app.window, &client);
    int width = client.right - client.left;
    int height = client.bottom - client.top;
    int bar = scaled(48);
    int bannerHeight = app.bannerVisible ? scaled(40) : 0;
    // Bandeau : fond peint par la fenêtre (WM_PAINT), texte en retrait.
    MoveWindow(app.banner, scaled(16), 0, std::max(0, width - scaled(32)), bannerHeight, TRUE);
    ShowWindow(app.banner, app.bannerVisible ? SW_SHOW : SW_HIDE);
    int buttonWidth = scaled(110);
    int buttonHeight = scaled(30);
    int margin = scaled(12);
    int buttonTop = height - bar + (bar - buttonHeight) / 2;
    MoveWindow(app.reload, margin, buttonTop, buttonWidth, buttonHeight, TRUE);
    MoveWindow(app.cancel, width - margin - buttonWidth, buttonTop, buttonWidth, buttonHeight, TRUE);
    if (app.controller) {
        RECT bounds{0, bannerHeight, width, std::max(bannerHeight + 1, height - bar)};
        app.controller->put_Bounds(bounds);
    }
}

void showBanner(const wchar_t* text) {
    SetWindowTextW(app.banner, text);
    app.bannerVisible = true;
    layout();
    InvalidateRect(app.window, nullptr, TRUE);
}

/// Affiche la fenêtre au premier plan.
void show() {
    if (app.shown || app.finished) return;
    app.shown = true;
    KillTimer(app.window, timerSilent);
    KillTimer(app.window, timerHooked);
    KillTimer(app.window, timerOffOrigin);
    ShowWindow(app.window, SW_SHOWNORMAL);
    SetForegroundWindow(app.window);
    if (app.controller) app.controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
}

/// Mode silencieux : rend la page visible avec « Ta session ENT a expiré : reconnecte-toi. ».
void reveal() {
    if (app.shown || app.finished) return;
    showBanner(expiredText);
    show();
    send(jm::OutputLine::progress("visible"));
}

void reloadPage() {
    app.bannerVisible = false;
    layout();
    InvalidateRect(app.window, nullptr, TRUE);
    if (!app.webview) return;
    LPWSTR source = nullptr;
    std::string current = SUCCEEDED(app.webview->get_Source(&source)) ? take(source) : std::string();
    if (isHttps(current)) app.webview->Reload();
    else app.webview->Navigate(wide(app.config.url).c_str());
}

LRESULT CALLBACK windowProc(HWND hwnd, UINT message, WPARAM wParam, LPARAM lParam) {
    switch (message) {
    case WM_SIZE:
        if (app.banner) layout();
        if (app.controller) app.controller->put_IsVisible(wParam != SIZE_MINIMIZED);
        return 0;
    case WM_DPICHANGED: {
        auto* suggested = reinterpret_cast<RECT*>(lParam);
        SetWindowPos(hwnd, nullptr, suggested->left, suggested->top, suggested->right - suggested->left,
                     suggested->bottom - suggested->top, SWP_NOZORDER | SWP_NOACTIVATE);
        updateFont();
        layout();
        return 0;
    }
    case WM_ACTIVATE:
        if (LOWORD(wParam) != WA_INACTIVE && app.controller) app.controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
        return 0;
    case WM_PAINT: {
        PAINTSTRUCT paint;
        HDC dc = BeginPaint(hwnd, &paint);
        if (app.bannerVisible) {
            RECT client;
            GetClientRect(hwnd, &client);
            client.bottom = scaled(40);
            FillRect(dc, &client, app.bannerBrush);
        }
        EndPaint(hwnd, &paint);
        return 0;
    }
    case WM_CTLCOLORSTATIC:
        if (reinterpret_cast<HWND>(lParam) == app.banner) {
            HDC dc = reinterpret_cast<HDC>(wParam);
            SetBkColor(dc, bannerBackground);
            SetTextColor(dc, bannerText);
            return reinterpret_cast<LRESULT>(app.bannerBrush);
        }
        break;
    case WM_COMMAND:
        if (LOWORD(wParam) == idReload) { reloadPage(); return 0; }
        if (LOWORD(wParam) == idCancel) { finish(jm::OutputLine::cancelled()); return 0; }
        break;
    case WM_TIMER:
        switch (wParam) {
        case timerTimeout: finish(jm::OutputLine::error(jm::code::loginTimeout)); break;
        case timerSilent:
        case timerHooked:
        case timerOffOrigin:
            KillTimer(hwnd, wParam);
            reveal();
            break;
        case timerCleanup: KillTimer(hwnd, wParam); quit(); break;
        }
        return 0;
    case WM_CLOSE:
        // Fermer la fenêtre vaut une annulation.
        finish(jm::OutputLine::cancelled());
        return 0;
    case WM_ENDSESSION:
        if (wParam) finish(jm::OutputLine::cancelled());
        return 0;
    }
    return DefWindowProcW(hwnd, message, wParam, lParam);
}

bool createWindow(HINSTANCE instance) {
    WNDCLASSEXW windowClass{};
    windowClass.cbSize = sizeof windowClass;
    windowClass.lpfnWndProc = windowProc;
    windowClass.hInstance = instance;
    windowClass.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    windowClass.hbrBackground = reinterpret_cast<HBRUSH>(COLOR_WINDOW + 1);
    windowClass.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    windowClass.lpszClassName = L"JMethodEntLogin";
    if (!RegisterClassExW(&windowClass)) return false;

    app.window = CreateWindowExW(0, windowClass.lpszClassName, wide(app.config.title).c_str(), WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
                                 CW_USEDEFAULT, CW_USEDEFAULT, 520, 780, nullptr, nullptr, instance, nullptr);
    if (!app.window) return false;
    // Taille à l'échelle de l'écran (DPI par écran, voir app.manifest), centrée.
    int width = scaled(520), height = scaled(780);
    RECT work;
    SystemParametersInfoW(SPI_GETWORKAREA, 0, &work, 0);
    height = std::min(height, static_cast<int>(work.bottom - work.top));
    SetWindowPos(app.window, nullptr, work.left + (work.right - work.left - width) / 2,
                 work.top + (work.bottom - work.top - height) / 2, width, height, SWP_NOZORDER | SWP_NOACTIVATE);

    app.bannerBrush = CreateSolidBrush(bannerBackground);
    app.banner = CreateWindowExW(0, L"STATIC", L"", WS_CHILD | SS_CENTERIMAGE | SS_LEFT | SS_NOPREFIX, 0, 0, 0, 0,
                                 app.window, nullptr, instance, nullptr);
    app.reload = CreateWindowExW(0, L"BUTTON", L"Recharger", WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_PUSHBUTTON, 0, 0, 0, 0,
                                 app.window, reinterpret_cast<HMENU>(static_cast<INT_PTR>(idReload)), instance, nullptr);
    app.cancel = CreateWindowExW(0, L"BUTTON", L"Annuler", WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_PUSHBUTTON, 0, 0, 0, 0,
                                 app.window, reinterpret_cast<HMENU>(static_cast<INT_PTR>(idCancel)), instance, nullptr);
    updateFont();
    layout();
    return true;
}

// MARK: Vue web

/// Cookies de l'hôte Pronote : les seuls effacés, puis ceux de la tentative (chemin `/`, Secure, 5 minutes).
void prepareCookies(ICoreWebView2CookieManager* cookies, const std::wstring& host) {
    double expires = static_cast<double>(time(nullptr) + 5 * 60);
    auto add = [&](const wchar_t* name, const std::wstring& value, double expiry) {
        ComPtr<ICoreWebView2Cookie> cookie;
        if (FAILED(cookies->CreateCookie(name, value.c_str(), host.c_str(), L"/", &cookie))) return;
        cookie->put_IsSecure(TRUE);
        cookie->put_Expires(expiry);
        cookies->AddOrUpdateCookie(cookie.Get());
    };
    add(L"ielang", L"1036", expires);
    if (app.config.casToken) {
        add(L"validationAppliMobile", wide(*app.config.casToken), expires);
        add(L"uuidAppliMobile", wide(app.config.uuid), expires);
        add(L"appliMobile", L"", 1.0); // expiré
    } else {
        add(L"appliMobile", L"1", expires);
    }
}

void handleMessage(ICoreWebView2* sender, ICoreWebView2WebMessageReceivedEventArgs* args) {
    if (app.finished) return;
    LPWSTR raw = nullptr;
    // Le script envoie `JSON.stringify(message)` : tout autre envoi est ignoré.
    if (FAILED(args->TryGetWebMessageAsString(&raw))) return;
    std::string message = take(raw);
    LPWSTR frame = nullptr;
    LPWSTR page = nullptr;
    jm::MessageContext context;
    context.nonce = app.config.nonce;
    context.allowedOrigin = app.config.allowedOrigin;
    context.frameURL = SUCCEEDED(args->get_Source(&frame)) ? take(frame) : std::string();
    context.pageURL = SUCCEEDED(sender->get_Source(&page)) ? take(page) : std::string();
    context.mainFrame = true; // WebMessageReceived du CoreWebView2 : cadre principal seulement.
    auto line = jm::checkMessage(message, context);
    if (!line) return;
    switch (line->kind) {
    case jm::OutputLine::Kind::Progress:
        send(*line);
        if (!app.shown) SetTimer(app.window, timerHooked, 8000, nullptr);
        break;
    case jm::OutputLine::Kind::Error:
        if (line->a == jm::code::entLoginFailed) {
            send(*line);
            if (!app.shown) reveal();
            showBanner(refusedText);
            break;
        }
        finish(*line);
        break;
    default:
        finish(*line);
    }
}

void configureWebView() {
    ICoreWebView2* webview = app.webview.Get();
    ComPtr<ICoreWebView2Settings> settings;
    if (SUCCEEDED(webview->get_Settings(&settings))) {
        settings->put_AreDevToolsEnabled(FALSE);
        settings->put_IsStatusBarEnabled(FALSE);
        settings->put_IsWebMessageEnabled(TRUE);
        ComPtr<ICoreWebView2Settings4> settings4;
        if (SUCCEEDED(settings.As(&settings4))) settings4->put_IsPasswordAutosaveEnabled(FALSE);
    }
    // User-Agent par défaut du moteur : la page appelle son point d'entrée quel qu'il soit.

    EventRegistrationToken token;
    // https seulement, dans le cadre principal comme dans les cadres (about:blank permis dans un cadre).
    webview->add_NavigationStarting(
        Callback<ICoreWebView2NavigationStartingEventHandler>(
            [](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                LPWSTR uri = nullptr;
                std::string target = SUCCEEDED(args->get_Uri(&uri)) ? take(uri) : std::string();
                if (app.finished || !isHttps(target)) args->put_Cancel(TRUE);
                else KillTimer(app.window, timerOffOrigin);
                return S_OK;
            }).Get(),
        &token);
    webview->add_FrameNavigationStarting(
        Callback<ICoreWebView2NavigationStartingEventHandler>(
            [](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                LPWSTR uri = nullptr;
                std::string target = lower(SUCCEEDED(args->get_Uri(&uri)) ? take(uri) : std::string());
                bool blank = target == "about:blank" || target == "about:srcdoc";
                if (app.finished || !(isHttps(target) || blank)) args->put_Cancel(TRUE);
                return S_OK;
            }).Get(),
        &token);
    // `window.open`, `target=_blank` : chargés dans la même vue, jamais dans le navigateur.
    webview->add_NewWindowRequested(
        Callback<ICoreWebView2NewWindowRequestedEventHandler>(
            [](ICoreWebView2* sender, ICoreWebView2NewWindowRequestedEventArgs* args) -> HRESULT {
                args->put_Handled(TRUE);
                LPWSTR uri = nullptr;
                std::string target = SUCCEEDED(args->get_Uri(&uri)) ? take(uri) : std::string();
                if (!app.finished && isHttps(target)) sender->Navigate(wide(target).c_str());
                return S_OK;
            }).Get(),
        &token);
    ComPtr<ICoreWebView2_4> webview4;
    if (SUCCEEDED(app.webview.As(&webview4))) {
        webview4->add_DownloadStarting(
            Callback<ICoreWebView2DownloadStartingEventHandler>(
                [](ICoreWebView2*, ICoreWebView2DownloadStartingEventArgs* args) -> HRESULT {
                    args->put_Cancel(TRUE);
                    args->put_Handled(TRUE);
                    return S_OK;
                }).Get(),
            &token);
    }
    ComPtr<ICoreWebView2_18> webview18;
    if (SUCCEEDED(app.webview.As(&webview18))) {
        webview18->add_LaunchingExternalUriScheme(
            Callback<ICoreWebView2LaunchingExternalUriSchemeEventHandler>(
                [](ICoreWebView2*, ICoreWebView2LaunchingExternalUriSchemeEventArgs* args) -> HRESULT {
                    args->put_Cancel(TRUE);
                    return S_OK;
                }).Get(),
            &token);
    }
    webview->add_WebMessageReceived(
        Callback<ICoreWebView2WebMessageReceivedEventHandler>(
            [](ICoreWebView2* sender, ICoreWebView2WebMessageReceivedEventArgs* args) -> HRESULT {
                handleMessage(sender, args);
                return S_OK;
            }).Get(),
        &token);
    // Mode silencieux : page hors de l'origine Pronote affichée 2 s sans nouvelle navigation.
    webview->add_NavigationCompleted(
        Callback<ICoreWebView2NavigationCompletedEventHandler>(
            [](ICoreWebView2* sender, ICoreWebView2NavigationCompletedEventArgs*) -> HRESULT {
                if (app.shown || app.finished) return S_OK;
                LPWSTR source = nullptr;
                auto page = jm::PageURL::parse(SUCCEEDED(sender->get_Source(&source)) ? take(source) : std::string());
                if (!page || page->origin != app.config.allowedOrigin) SetTimer(app.window, timerOffOrigin, 2000, nullptr);
                return S_OK;
            }).Get(),
        &token);
    webview->add_ProcessFailed(
        Callback<ICoreWebView2ProcessFailedEventHandler>(
            [](ICoreWebView2*, ICoreWebView2ProcessFailedEventArgs* args) -> HRESULT {
                COREWEBVIEW2_PROCESS_FAILED_KIND kind;
                if (SUCCEEDED(args->get_ProcessFailedKind(&kind)) &&
                    (kind == COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED ||
                     kind == COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED)) {
                    finish(jm::OutputLine::error(jm::code::automationFailed));
                }
                return S_OK;
            }).Get(),
        &token);
}

/// Cookies posés, script enregistré : alors seulement, chargement de la page.
void startAttempt() {
    ComPtr<ICoreWebView2_2> webview2;
    ComPtr<ICoreWebView2CookieManager> cookies;
    if (FAILED(app.webview.As(&webview2)) || FAILED(webview2->get_CookieManager(&cookies))) {
        finish(jm::OutputLine::error(jm::code::automationFailed));
        return;
    }
    std::wstring host = wide(app.config.host());
    cookies->GetCookies(
        L"",
        Callback<ICoreWebView2GetCookiesCompletedHandler>(
            [cookies, host](HRESULT result, ICoreWebView2CookieList* list) -> HRESULT {
                if (app.finished) return S_OK;
                UINT count = 0;
                if (SUCCEEDED(result) && list) list->get_Count(&count);
                std::string target = lower(utf8(host.c_str()));
                for (UINT i = 0; i < count; ++i) {
                    ComPtr<ICoreWebView2Cookie> cookie;
                    LPWSTR domain = nullptr;
                    if (FAILED(list->GetValueAtIndex(i, &cookie)) || FAILED(cookie->get_Domain(&domain))) continue;
                    std::string value = lower(take(domain));
                    if (value == target || value == "." + target) cookies->DeleteCookie(cookie.Get());
                }
                prepareCookies(cookies.Get(), host);
                // Les opérations du gestionnaire passent dans l'ordre : une lecture après les écritures
                // garantit qu'elles sont appliquées avant la navigation.
                cookies->GetCookies(
                    (L"https://" + host + L"/").c_str(),
                    Callback<ICoreWebView2GetCookiesCompletedHandler>([](HRESULT, ICoreWebView2CookieList*) -> HRESULT {
                        if (app.finished || !app.webview) return S_OK;
                        app.webview->AddScriptToExecuteOnDocumentCreated(
                            wide(jm::injectedScript(app.config)).c_str(),
                            Callback<ICoreWebView2AddScriptToExecuteOnDocumentCreatedCompletedHandler>(
                                [](HRESULT result, LPCWSTR) -> HRESULT {
                                    if (app.finished || !app.webview) return S_OK;
                                    if (FAILED(result)) {
                                        finish(jm::OutputLine::error(jm::code::automationFailed));
                                        return S_OK;
                                    }
                                    app.webview->Navigate(wide(app.config.url).c_str());
                                    return S_OK;
                                }).Get());
                        return S_OK;
                    }).Get());
                return S_OK;
            }).Get());
}

bool isRuntimeMissing(HRESULT result) {
    return result == HRESULT_FROM_WIN32(ERROR_FILE_NOT_FOUND) || result == HRESULT_FROM_WIN32(ERROR_PATH_NOT_FOUND);
}

void createWebView() {
    auto options = Microsoft::WRL::Make<CoreWebView2EnvironmentOptions>();
    options->put_Language(L"fr-FR");
    HRESULT started = CreateCoreWebView2EnvironmentWithOptions(
        nullptr, app.userDataFolder.c_str(), options.Get(),
        Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            [](HRESULT result, ICoreWebView2Environment* environment) -> HRESULT {
                if (FAILED(result) || !environment) {
                    finish(jm::OutputLine::error(isRuntimeMissing(result) ? jm::code::webviewUnavailable : jm::code::automationFailed));
                    return S_OK;
                }
                app.environment = environment;
                environment->CreateCoreWebView2Controller(
                    app.window,
                    Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                        [](HRESULT result, ICoreWebView2Controller* controller) -> HRESULT {
                            if (app.finished) return S_OK;
                            if (FAILED(result) || !controller) {
                                finish(jm::OutputLine::error(isRuntimeMissing(result) ? jm::code::webviewUnavailable : jm::code::automationFailed));
                                return S_OK;
                            }
                            app.controller = controller;
                            controller->get_CoreWebView2(&app.webview);
                            // Visible même fenêtre masquée (mode silencieux) : taille non nulle, page active.
                            controller->put_IsVisible(TRUE);
                            layout();
                            configureWebView();
                            startAttempt();
                            return S_OK;
                        }).Get());
                return S_OK;
            }).Get());
    if (FAILED(started)) finish(jm::OutputLine::error(isRuntimeMissing(started) ? jm::code::webviewUnavailable : jm::code::automationFailed));
}

/// `dataDirectory`, ou un dossier temporaire propre à la tentative, effacé à la sortie.
bool prepareUserDataFolder() {
    std::error_code error;
    if (app.config.dataDirectory) {
        app.userDataFolder = wide(*app.config.dataDirectory);
        std::filesystem::create_directories(app.userDataFolder, error);
        return !error;
    }
    wchar_t temp[MAX_PATH + 1];
    DWORD length = GetTempPathW(MAX_PATH + 1, temp);
    GUID guid;
    if (length == 0 || length > MAX_PATH || FAILED(CoCreateGuid(&guid))) return false;
    wchar_t name[64];
    swprintf_s(name, L"jmethod-ent-%08lx%04x%04x%02x%02x%02x%02x%02x%02x%02x%02x", guid.Data1, guid.Data2, guid.Data3,
               guid.Data4[0], guid.Data4[1], guid.Data4[2], guid.Data4[3], guid.Data4[4], guid.Data4[5], guid.Data4[6], guid.Data4[7]);
    app.userDataFolder = std::wstring(temp) + name;
    app.temporaryFolder = true;
    return std::filesystem::create_directories(app.userDataFolder, error) && !error;
}

} // namespace

int recognizeAssessment(const wchar_t* input, const wchar_t* output);

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE, PWSTR, int) {
    int argc = 0;
    if (auto* argv = CommandLineToArgvW(GetCommandLineW(), &argc)) {
        if (argc > 1 && std::wcscmp(argv[1], L"--assessment-ocr") == 0) {
            const int result = argc == 4 ? recognizeAssessment(argv[2], argv[3]) : 1;
            LocalFree(argv);
            return result;
        }
        LocalFree(argv);
    }
    app.out = GetStdHandle(STD_OUTPUT_HANDLE);

    auto request = jm::parseRequest(readConfigLine());
    if (!request) {
        send(jm::OutputLine::error(jm::code::badConfig));
        return 0;
    }
    if (request->clear) {
        // Déconnexion : la session conservée n'est que dans dataDirectory, que l'app efface elle-même.
        send(jm::OutputLine::cleared());
        return 0;
    }
    app.config = std::move(*request->config);

    LPWSTR version = nullptr;
    HRESULT available = GetAvailableCoreWebView2BrowserVersionString(nullptr, &version);
    bool runtime = SUCCEEDED(available) && version != nullptr;
    if (version) CoTaskMemFree(version);
    if (!runtime) {
        send(jm::OutputLine::error(jm::code::webviewUnavailable));
        return 0;
    }

    if (FAILED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED))) {
        send(jm::OutputLine::error(jm::code::automationFailed));
        return 0;
    }
    if (!prepareUserDataFolder() || !createWindow(instance)) {
        send(jm::OutputLine::error(jm::code::automationFailed));
        removeTemporaryFolder();
        return 0;
    }

    SetTimer(app.window, timerTimeout, static_cast<UINT>(app.config.timeoutSeconds) * 1000, nullptr);
    if (app.config.visible) show();
    else SetTimer(app.window, timerSilent, 20000, nullptr);
    createWebView();

    // Pas d'IsDialogMessage : Entrée et Tab vont à la page (formulaires de l'ENT), pas aux boutons.
    MSG message;
    while (GetMessageW(&message, nullptr, 0, 0) > 0) {
        TranslateMessage(&message);
        DispatchMessageW(&message);
    }
    app.webview.Reset();
    app.controller.Reset();
    app.environment.Reset();
    removeTemporaryFolder();
    if (!app.finished) send(jm::OutputLine::error(jm::code::automationFailed));
    CoUninitialize();
    return 0;
}
