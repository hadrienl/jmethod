# Auxiliaires de connexion ENT (app ordinateur)

Compose Desktop n'a pas de WebView. Pour se connecter à Pronote par l'ENT ou ÉduConnect (ticket #34), l'app ordinateur lance un petit programme qui ouvre une fenêtre « Connexion à l'ENT » avec le moteur web du système, injecte `native/shared/PronoteEntHook.js` dans la page mobile officielle de Pronote et rend le jeton mobile sur stdout.

| Système | Dossier | Programme | Moteur |
|---|---|---|---|
| macOS 11+ | `macos/` | `jmethod-ent-login` (Swift 6, AppKit) | `WKWebView` |
| Windows 10/11 | `windows/` | `jmethod-ent-login.exe` (C++17, Win32, SDK WebView2 lié en statique) | WebView2 (Edge) |

Le programme est rangé dans `apps/android/desktopApp/resources/<macos|windows>/` (`appResourcesRootDir`), donc dans le DMG, le MSI et le MSIX. La CI (`.github/workflows/desktop.yml`) le construit avant l'installeur ; ces dossiers ne sont pas versionnés.

## Protocole

Contrat : `native/shared/ent-login.md`, sections « Contrôles natifs d'un message », « Déroulé d'une tentative », « Modes d'affichage », « Session » et « Ordinateur : auxiliaire de connexion ». En bref : une ligne JSON de configuration sur stdin (le script y est inclus), des lignes JSON sur stdout (`progress` `hooked` ou `visible`, `token`, `error`, `cancelled`), sortie 0 après la ligne terminale, rien sur stderr ni en argument. À la déconnexion, l'app passe la ligne `{"mode":"clear"}` : sans fenêtre, l'auxiliaire vide sa session conservée (macOS : magasin WebKit ; Windows : rien hors de `dataDirectory`), écrit `{"type":"cleared"}` et sort.

`vectors.json` : vecteurs communs aux deux auxiliaires (configurations valides ou non, lignes `mode`, messages acceptés ou rejetés en silence). `dataDirectory` est un chemin absolu propre au système : `valid` y vaut `{"macos": …, "windows": …}`.

## Construire et tester

macOS (Xcode ou outils en ligne de commande, Swift 6) :

```sh
cd apps/desktop-helpers/macos
swift test                     # vecteurs partagés
swift build -c release         # .build/release/jmethod-ent-login (arm64 sur un Mac Apple Silicon)
cp .build/release/jmethod-ent-login ../../android/desktopApp/resources/macos/
```

Windows (Visual Studio 2022, CMake 3.21+ ; le paquet NuGet `Microsoft.Web.WebView2` est téléchargé à la configuration, version fixe vérifiée par SHA-256) :

```sh
cd apps/desktop-helpers/windows
cmake -S . -B build -A x64
cmake --build build --config Release
ctest --test-dir build -C Release
copy build\Release\jmethod-ent-login.exe ..\..\android\desktopApp\resources\windows\
```

Hors Windows, le même `CMakeLists.txt` ne construit que `vectors_test` (contrôles en C++ sur les vecteurs).

Essai à la main, sans identifiant, sur la démonstration publique : passer sur stdin une configuration avec `"url":"https://demo.index-education.net/pronote/mobile.eleve.html?fd=1"`, `"allowedOrigin":"https://demo.index-education.net"`, `"casToken":null`, `"dataDirectory":null`, `"visible":true` et le contenu de `PronoteEntHook.js` dans `script`. La page s'affiche, `{"type":"progress","stage":"hooked"}` sort ; fermer la fenêtre donne `{"type":"cancelled"}`. Depuis l'app : `JMETHOD_ENT_HELPER=<chemin> ./gradlew :desktopApp:run`.

## Session conservée

- macOS : magasin WebKit propre à l'auxiliaire (`WKWebsiteDataStore(forIdentifier:)` à identifiant fixe sur macOS 14+, magasin par défaut du programme avant). WebKit le range sous `~/Library` ; `dataDirectory` n'en garde qu'un témoin (`webkit-store`). À la déconnexion, l'app lance le mode `clear`, qui vide ce magasin ; par sûreté, une tentative qui ne trouve plus le témoin le vide aussi.
- Windows : dossier de données WebView2 = `dataDirectory`, ou un dossier temporaire supprimé à la sortie.
