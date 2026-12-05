# Connexion par l'ENT ou ÉduConnect

Ticket #34. Parcours commun à iOS, Android et à l'ordinateur (macOS, Windows). Il s'ajoute au formulaire natif et au flux QR de `CONTRACT.md`, sans les remplacer.

## Principe (observé le 4 décembre 2026)

La page **mobile** officielle de Pronote (`<racine>/mobile.eleve.html` ou `mobile.parent.html`) prévoit d'être ouverte par une application :

- au démarrage de sa connexion, elle appelle `window.hookAccesDepuisAppli` s'il existe ;
- dans ce point d'entrée, `this.passerEnModeValidationAppliMobile('', <UUID appli>)` la met en mode « validation appli mobile » : à l'`Identification`, elle demande un jeton mobile (`demandeConnexionAppliMobile`) pour cet UUID ;
- après une connexion réussie, par l'ENT, ÉduConnect ou le formulaire Pronote, elle publie `window.loginState = {status: 0, libelle, login, mdp}`, où `mdp` est un **jeton mobile** (96 caractères observés), et s'arrête là (avant tout traitement de double authentification) ; un refus donne `{status: 1, message}` ;
- elle n'appelle côté serveur que `Identification` et `Authentification`. `JetonAppliMobile` n'apparaît pas dans son code.

Le cookie `validationAppliMobile=<CAS.jetonCAS>` (posé sur l'hôte Pronote, comme le fait l'application officielle) est **indispensable** pour passer par l'ENT : avec lui, la page renvoie vers le CAS de l'ENT ; sans lui, elle affiche le formulaire Pronote. Le point d'entrée est appelé quel que soit le User-Agent (Safari ou Edge de bureau, iPhone, Android).

Le jeton sert ensuite au login natif **existant** par jeton (`enConnexionAppliMobile`, mode `token`), avec le même UUID appli stable. Aucune fonction n'est ajoutée à la liste blanche.

## Script `PronoteEntHook.js`

Injecté **au début du document**, dans le cadre principal, sur toutes les pages chargées pendant la tentative, précédé d'une configuration posée seulement si l'origine est la bonne :

```js
if (location.origin === "<origine Pronote>" && window.top === window) { window.__JM_ENT = {"version":1,"nonce":"…","uuid":"…","allowedOrigin":"<origine Pronote>"}; }
```

Le script ne fait rien hors des pages `https://<hôte>.index-education.net/…/mobile.(eleve|parent).html` de l'origine attendue : rien n'est défini, injecté ni lu dans les pages de l'ENT ou d'ÉduConnect. Sur la bonne page, il définit le point d'entrée, interroge `window.loginState` toutes les 500 ms, l'efface dès sa lecture et envoie :

| `type` | Contenu | Sens |
|---|---|---|
| `progress` | `stage: "hooked"` | la page Pronote a appelé le point d'entrée (une fois par page) |
| `token` | `login` (1 à 256 caractères), `token` (16 à 512) | connexion réussie ; une seule fois, puis le script s'arrête |
| `error` | `code: "ENT_LOGIN_FAILED"` | refus affiché par la page ; **non terminal**, la page reste ouverte |
| `error` | `code: "LOGIN_TIMEOUT"` | 10 minutes sans connexion ; terminal |
| `error` | `code: "ACCOUNT_NOT_FOUND"` | page « Identification impossible » (texte « Identification impossible » et « pas réussi à vous identifier ») : l'ENT a reconnu l'utilisateur, mais l'espace choisi n'a pas de compte à son nom ; terminal, la page et son formulaire de signalement ne restent pas affichés |
| `error` | `code: "AUTOMATION_FAILED"` | point d'entrée ou état inattendu ; terminal |

Enveloppe : `{version: 1, nonce, type, origin, url}` plus les champs ci-dessus ; `url` est sans requête ni fragment.

Ponts :

| Plateforme | Nom | Envoi |
|---|---|---|
| iOS, macOS | `WKScriptMessageHandler` `jmethodEnt` | objet |
| Android | `WebViewCompat.addWebMessageListener` `JMethodEnt`, règle d'origine = origine Pronote | `JSON.stringify` |
| Windows | `chrome.webview.postMessage` (WebView2) | `JSON.stringify` |

## Contrôles natifs d'un message

Rejet silencieux sauf si : cadre principal ; URL courante de la vue = page mobile Élève/Parent de l'origine attendue ; `version == 1` ; `nonce` de la tentative ; `origin` et `url` cohérents avec la page courante ; message ≤ 4 Ko ; champs du type attendu, sans caractère de contrôle. Le premier `token` valide est **revendiqué une seule fois** ; une annulation de l'utilisateur prime sur un message arrivé ensuite.

## Déroulé d'une tentative

1. Lire `infoMobileApp.json` (`school-directory.md`) pour un `jetonCAS` frais.
2. Session web (voir « Session ») : effacer les **seuls cookies de l'hôte Pronote**, puis y poser (chemin `/`, `Secure`, 5 minutes) :
   - avec `jetonCAS` : `validationAppliMobile=<jetonCAS>`, `uuidAppliMobile=<UUID appli>`, `ielang=1036`, et `appliMobile` expiré ;
   - sans `jetonCAS` : `appliMobile=1`, `ielang=1036`.
3. Charger `<racine>/mobile.<eleve|parent>.html?fd=1` avec le User-Agent du moteur, complété du jeton Safari sur iOS et macOS (`applicationNameForUserAgent` : `Version/<version du système>.0 Safari/605.1.15`, ou `… Mobile/15E148 Safari/604.1` sur iPhone ; pas l'UA bureau imposé par `PronoteWebFlow`). Le serveur Pronote refuse le User-Agent nu de WKWebView (`… AppleWebKit/605.1.15 (KHTML, like Gecko)`) avec « Votre navigateur est incompatible avec ce site » (#36) ; Android et WebView2 portent déjà `Chrome/…`.
4. Navigation : `https` seulement (aucun `http`, schéma personnalisé ni téléchargement) ; `window.open` et `target=_blank` sont chargés dans la même vue ; aucune ouverture du navigateur externe.
5. Sur `token` : arrêter le chargement, fermer et détruire la vue, puis appeler le login natif par jeton avec
   `Credentials(url = <racine>/mobile.<page>?fd=1&bydlg=A6ABB224-12DD-4E31-AD3E-8A39A1C2C335&login=true, username = login, password = token, uuid = UUID appli)`.
   Le jeton renouvelé est enregistré tout de suite, comme aujourd'hui.
6. Si ce login signale une double authentification (`actionsDoubleAuth` 3 ou 5) : ne rien contourner, ne jamais appeler `SecurisationCompteDoubleAuth`. Basculer sur le **flux existant** page officielle + QR, page **visible** dès le départ, sans identifiants, sur `<racine>/<page>` (sans `?login=true`, pour passer par l'ENT), où la vérification se fait dans la page officielle.
7. Erreur 25 : règles actuelles (aucun essai automatique pendant une heure).

Une tentative dure 10 minutes au plus. Ni le login, ni le jeton, ni `jetonCAS`, ni les cookies, ni les URL de l'ENT ne sont journalisés.

## Modes d'affichage

- **Visible** (choix de l'utilisateur) : la page s'affiche aussitôt dans une feuille ou une fenêtre « Connexion à l'ENT », avec « Annuler » et « Recharger ». `ENT_LOGIN_FAILED` affiche au-dessus de la page : « Pronote a refusé la connexion. Vérifie ton compte ou réessaie. »
- **Silencieux** (jeton refusé au premier plan, compte ENT, « Rester connecté ») : une seule tentative par jeton refusé, page masquée (taille non nulle). Si la session de l'ENT est encore valide, `token` arrive sans action de l'utilisateur. La page devient visible avec « Ta session ENT a expiré : reconnecte-toi. » si une page hors de l'origine Pronote reste affichée 2 s sans nouvelle navigation, si la page Pronote affiche un formulaire (`hooked` reçu sans `token` dans les 8 s), ou au bout de 20 s.
- En arrière-plan : aucune page ; un jeton refusé échoue sans bruit et l'app le signale à l'ouverture suivante (règle actuelle).

## Session

- « Rester connecté » coché : session web **conservée**, propre à l'app, réservée à ce parcours (iOS `WKWebsiteDataStore(forIdentifier:)` avec un identifiant fixe ; Android cookies de la WebView ; macOS et Windows dossier de données de l'auxiliaire). Les cookies de l'ENT et d'ÉduConnect y restent, ce qui permet le mode silencieux.
- Non coché : session non conservée (`WKWebsiteDataStore.nonPersistent()`, cookies Android effacés après la tentative, dossier temporaire supprimé par l'auxiliaire).
- La déconnexion efface toute cette session web, en plus de ce qu'elle efface déjà.

## Coffre

L'établissement mémorisé gagne deux champs : `name` (nom affiché) et `method` (`"pronote"` ou `"ent"`). Un compte `ent` n'a **aucun mot de passe** enregistré, seulement le jeton rotatif ; un ancien enregistrement sans `method` vaut `"pronote"`. Après un jeton refusé, l'écran de connexion d'un compte `ent` s'ouvre sur l'établissement mémorisé avec « Se reconnecter avec l'ENT ».

## Ordinateur : auxiliaire de connexion

Compose Desktop n'a pas de WebView ; `ASWebAuthenticationSession` ne permet ni d'injecter le script ni de lire `loginState`. L'app lance un petit programme qui utilise le moteur web du système :

| Système | Programme | Moteur |
|---|---|---|
| macOS | `jmethod-ent-login` (Swift, AppKit) | `WKWebView` |
| Windows | `jmethod-ent-login.exe` (C++, Win32, SDK WebView2 lié en statique) | WebView2 (Edge) |

Il est rangé dans les ressources de l'app (`appResourcesRootDir`, dossier `<os>`) et lancé sans argument. Processus séparé : sur macOS, AWT occupe le fil principal dont AppKit a besoin, et le moteur web reste isolé de la JVM.

### Protocole

Entrée standard : **une** ligne JSON UTF-8, puis fermeture.

```json
{"version":1,"nonce":"…","url":"https://…/mobile.eleve.html?fd=1","allowedOrigin":"https://….index-education.net",
 "uuid":"…","casToken":"…ou null","dataDirectory":"/…/ent ou null","visible":true,
 "title":"Connexion à l'ENT","script":"<contenu de PronoteEntHook.js>","timeoutSeconds":600}
```

- `dataDirectory` `null` : session non conservée (macOS `nonPersistent()`, Windows dossier temporaire supprimé à la sortie).
- `visible` `false` : mode silencieux ; la fenêtre ne s'affiche que selon les règles ci-dessus.
- Aucun secret en argument de ligne de commande (visible dans la liste des processus).

Règles de la configuration, sinon `BAD_CONFIG` (champs inconnus ignorés, sauf `mode`). Les deux auxiliaires les rejouent depuis `apps/desktop-helpers/vectors.json` :

| Champ | Règle |
|---|---|
| `version` | nombre 1 |
| `nonce` | 16 à 128 caractères `[A-Za-z0-9_-]` |
| `allowedOrigin` | `https://<sous-domaines>.index-education.net`, en minuscules, sans port ni chemin |
| `url` | préfixe `allowedOrigin/`, page `mobile.(eleve\|parent).html`, requête permise, sans fragment ni espace, 2048 caractères au plus |
| `uuid` | UUID 8-4-4-4-12 hexadécimal |
| `casToken` | présent ; `null` ou 1 à 4096 caractères ASCII imprimables, sans espace, `"`, `,`, `;` ni `\` |
| `dataDirectory` | présent ; `null` ou chemin absolu du système, sans caractère de contrôle, 1024 octets au plus |
| `visible` | booléen |
| `title` | 1 à 200 caractères, sans caractère de contrôle |
| `script` | non vide, 256 Ko au plus |
| `timeoutSeconds` | entier de 1 à 600 |

**Effacement** : la ligne `{"mode":"clear"}`, seule (tout autre champ, ou un `mode` différent, donne `BAD_CONFIG`). Sans fenêtre, l'auxiliaire vide sa session conservée, écrit `{"type":"cleared"}` et sort avec 0. L'app l'envoie à la déconnexion, après avoir effacé `dataDirectory`, et une tentative attend la fin d'un effacement en cours. Sur macOS, cette session est le magasin WebKit de l'auxiliaire, que WebKit range sous `~/Library` et non dans `dataDirectory` ; sur Windows, il n'y a rien hors de `dataDirectory`.

Sortie standard : des lignes JSON, la dernière étant terminale :

```json
{"type":"progress","stage":"visible"}
{"type":"progress","stage":"hooked"}
{"type":"token","login":"…","token":"…"}
{"type":"error","code":"ENT_LOGIN_FAILED|LOGIN_TIMEOUT|AUTOMATION_FAILED|ACCOUNT_NOT_FOUND|WEBVIEW_UNAVAILABLE|BAD_CONFIG"}
{"type":"cancelled"}
{"type":"cleared"}
```

`progress` `visible` n'est écrit qu'à la révélation du mode silencieux ; `cleared` qu'en mode effacement. `ENT_LOGIN_FAILED` n'est pas terminal. L'auxiliaire applique lui-même les contrôles de message, la politique de navigation et les cookies décrits plus haut, puis sort (code 0) après une ligne terminale ; fermer la fenêtre vaut `cancelled`. Rien n'est écrit sur disque hors du dossier de données (sauf, sur macOS, le magasin WebKit), ni sur la sortie d'erreur. L'app lit au plus 64 Ko, valide chaque ligne, tue l'auxiliaire au-delà de `timeoutSeconds` + 30 s et traite une sortie sans ligne terminale comme `AUTOMATION_FAILED`. Auxiliaire absent, non exécutable ou `WEBVIEW_UNAVAILABLE` (WebView2 absent) : seul le formulaire « J'ai un identifiant Pronote » est proposé.

Dossier de données : `~/Library/Application Support/J-Method/ent` (macOS), `%LOCALAPPDATA%\J-Method\ent` (Windows, ou `LocalState\ent` en MSIX).
