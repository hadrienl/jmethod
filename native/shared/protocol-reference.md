# Native PRONOTE protocol reference

This POC reference and its synthetic fixtures were checked against the installed MIT-licensed `pronotepy` 2.15.7 sources (`clients.py`, `pronoteAPI.py`, `dataClasses.py`). It targets the 2026 authentication flow investigated for this project. It is an unofficial, version-sensitive protocol; fixtures prove byte compatibility offline, not acceptance by every school server.

## Fixture contract

`protocol-vectors.json` contains no real credentials, tokens, school URL or personal information. The QR PIN `1234`, student resources, credentials, session number and cryptographic material are synthetic. Never use these deterministic values in live sessions.

`*Hex` values represent raw bytes in hexadecimal; `*Utf8` values are strings to encode as UTF-8. Explicit uppercase wire values are retained. `serializedDataUtf8` is the exact input to byte comparison tests: do not parse and reserialize it before comparing ciphertext. JSON whitespace, property order and Unicode escaping are not canonical on the wire.

| Section | Checks |
| --- | --- |
| `hashes` | MD5(empty), QR PIN derivation, temporary IV derivation |
| `aesCbcPkcs7` | Empty input, exact-block padding, multiblock UTF-8 |
| `qr` | Encrypted login/token, PIN derivation, mobile URL |
| `initialization` | Initial key, zero request IV, changed response IV, order 1 → 3 |
| `authentication` | Username normalization, uppercase SHA-256, 2026 challenge encryption |
| `afterAuthentication` | Decryption of comma-separated bytes and session key derivation |
| `requests`, `responses` | All four compression/encryption combinations; request order 7 → 9 |
| `parent` | Nested child resources and selected-child signature |
| `htmlParsing`, `dates`, `safety` | Boolean typing, local dates, permitted function identifiers |

Request fixtures also expose intermediate JSON, hexadecimal and deflate values. Deflate encoders can produce different valid byte streams; the supplied streams are the Python zlib level-6 reference. Native decoding must accept them, and encryption comparisons must consume the supplied exact bytes.

## Cryptography and session initialization

Use AES-CBC with PKCS#7 padding and a 16-byte IV. MD5-derived keys are 16 bytes, therefore AES-128, despite older descriptions calling the protocol AES-256. PKCS#7 adds a full padding block for empty or block-aligned plaintext. MD5 and SHA-256 inputs are bytes, not hexadecimal text unless stated below.

Read the mobile HTML `Start({...})` attributes: `a` is the numeric account space, `h` the session, `CrA` enables encryption and `CoA` compression. Parse booleans as booleans; the string `"false"` must not become true through truthiness.

Generate a fresh random 16-byte temporary IV. The initial AES key is MD5(empty bytes), initial IV is 16 zero bytes and initial order is 1. Send `FonctionParametres` with inner `{"data":{"Uuid":"…","identifiantNav":null}}`. `Uuid` is base64 of the temporary bytes, or of their RSA PKCS#1 v1.5 encryption when the server's `http` initialization flag requires it. The fixture covers the non-RSA case. The request and its order use the zero IV. Before decoding its response, change the IV to MD5(raw temporary IV bytes), retaining the initial key. Preserve that IV for authentication and subsequent calls.

## Request and response envelopes

POST to `<pronote-root>/appelfonction/{a}/{h}/{encrypted-order}` with:

```json
{"session":424242,"no":"encrypted-order","id":"PageEmploiDuTemps","dataSec":"encoded-data"}
```

Encrypt the decimal UTF-8 order number with the current key and IV, even when payload encryption is disabled. Use lowercase hex for the order in both URL and envelope. Serialize calls: advance the order by two after each HTTP request; concurrent requests can desynchronize the session. Maintain server cookies through authentication.

The inner payload has optional `Signature` and `data` members. Tab-bound calls use `Signature.onglet`, and must respect the user's authorized tabs from `ParametresUtilisateur`.

Request transformation:

1. JSON → UTF-8.
2. If compressed: lowercase hex of those bytes → ASCII → raw DEFLATE level 6, with no zlib header/checksum.
3. If encrypted: AES-CBC of the previous bytes → uppercase hex in `dataSec`.
4. If compression alone: uppercase hex of deflated bytes. If neither: `dataSec` remains a JSON object.

Response transformation is **asymmetric**: hex-decode/decrypt if encrypted, then raw-inflate if compressed, then parse JSON UTF-8 directly. There is no hexadecimal-text layer after response inflation. The decoded envelope normally contains `dataSec.data` with the requested result. Handle outer `Erreur.G` before decoding: 10 expired session, 22 stale-session object, 25 excessive authentication attempts. Stop retries on 25.

## QR and mobile authentication

The official QR contains `url`, `login`, `jeton`. Derive its key as MD5(UTF-8 four-digit PIN), use a zero IV, hex-decode and decrypt `login` and `jeton`; decode resulting bytes as UTF-8. Normalize a non-mobile page filename by adding `mobile.` and use the mobile login query `fd=1&bydlg=A6ABB224-12DD-4E31-AD3E-8A39A1C2C335&login=true`. Keep the mobile application UUID stable across reconnects.

`Identification` uses `genreConnexion:0`, numeric `genreEspace`, `identifiant`, `pourENT:false`, `enConnexionAuto:false`, `demandeConnexionAuto:false`, `loginTokenSAV:""`, and `uuidAppliMobile`.

| Mode | `demandeConnexionAppliMobile` | `demandeConnexionAppliMobileJeton` | `enConnexionAppliMobile` |
| --- | --- | --- | --- |
| New QR | true | true | false |
| Saved token | false | false | true |

For the non-ENT QR/token route, read `Identification.dataSec.data`: `modeCompLog` lowercases the username, `modeCompMdp` lowercases the password, and optional `alea` defaults to empty. Compute:

```text
passwordHash = uppercaseHex(SHA256(UTF8(alea + normalizedPassword)))
authKey = MD5(UTF8(normalizedUsername + passwordHash))
challengeResponse = lowercaseHex(AES-CBC(authKey, sessionIV, UTF8(challenge)))
```

The 2026 flow **encrypts** the challenge string; older challenge-decryption/alternate-character algorithms do not apply. Send `Authentification` with `connexion:0`, `challenge:challengeResponse`, numeric `espace`. On success, decrypt `cle` with `authKey` and the current IV. Its plaintext is comma-separated decimal byte values, such as `0,1,2,…`; parse into raw bytes, then MD5 those bytes to obtain the session key. Do not hash the comma string or its UTF-8 bytes.

Persist each returned `jetonConnexionAppliMobile` immediately in Keychain/Keystore-backed storage: it rotates the mobile password token. Retrieve `ParametresUtilisateur` separately after successful authentication. A new QR login can require token reauthentication when `PageInfosPerso` tab 49 returns nonzero `securisation.mode`; retain the stable application UUID and use the rotated token.

`actionsDoubleAuth.V` contains JSON-encoded actions. Action 3 requests account PIN verification plus device registration; action 5 requests device registration. Return control to the visible official login/security UI when additional verification is needed. Do not bypass MFA or silently invoke security mutations. Never log credentials, QR payload, PIN, authentication bodies or refreshed tokens.

## Parent mapping and timetable

Parent children are in **`ParametresUtilisateur.dataSec.data.ressource.listeRessources`**, not a top-level `listeRessources`. Select one child explicitly when multiple exist. For child-specific calls retain the selected raw resource in both `data.ressource` and `data.Ressource`, and add `Signature.membre:{N:childID,G:4}` alongside `onglet:16`.

Read `PageEmploiDuTemps` on tab 16. Supply both `NumeroSemaine` and `numeroSemaine`; week 1 begins at `General.PremierLundi.V`. Use school-local calendar days for the day difference divided by seven. Current source flags are `avecAbsencesEleve:false`, `avecConseilDeClasse:true`, `estEDTPermanence:false`, `avecAbsencesRessource:true`, `avecDisponibilites:true`, `avecInfosPrefsGrille:true`.

Read lessons from `dataSec.data.ListeCours`. `DateDuCours.V` and optional `DateDuCoursFin.V` use local date/time text such as `18/11/2026 08:30:00`; date-only values also occur. Do not append a UTC `Z` or shift these school wall times implicitly.

If the end date is absent, use `General.ListeHeuresFin.V`: calculate `endPlace = place % (count - 1) + duree - 1`; if `endPlace > count`, normalize again modulo `(count - 1)`, matching `Util.place2time`. Find the entry whose `G == endPlace`, parse its `L` as `HHhmm`, and replace the start date's hour/minute. Reject missing/degenerate grids clearly rather than inventing a lesson duration.

`ListeContenus.V` entries use `G:16` subject, `G:3` teacher, `G:17` room, `G:2` group. Preserve `estAnnule` cancellation and `Statut` changes. `P` differentiates alternatives occupying the same slot; do not silently duplicate all variants as independent simultaneous lessons.

## Read-only POC boundary

The native HTTPS allowlist is `FonctionParametres`, `Identification`, `Authentification`, `ParametresUtilisateur`, `PageInfosPerso`, `Navigation`, `PageEmploiDuTemps`. POST transport alone does not imply a school-data write. Official UI QR generation is the separately authorized connection step; it does not authorize arbitrary API writes. Reject unknown functions and school mutations such as `SaisieTAFFaitEleve`, `SaisieMessage`, security mutation `SecurisationCompteDoubleAuth`, and direct QR-generation API `JetonAppliMobile`.

Milestone 5 adds `PageCahierDeTexte` as a READ call (tabs 88 and 89 only, `data` limited to `domaine`) and a same-host `GET /FichiersExternes/…` attachment download capped at 20 MB; see `notebook-reference.md`. Any `Saisie*` function, including `SaisieTAFFaitEleve` (mark homework done), stays refused.


## Session expiry (observed 2026-11-18)

A desktop-less mobile session opened by token login expires after inactivity. About two hours after the last call, `PageEmploiDuTemps` answered `{"Erreur":{"G":8}}` — a code absent from pronotepy's list (10, 22, 25). Do not rely on a closed list of “expired” codes:

- Any `Erreur` on an established session, except 25 (too many attempts), means the session is lost: log in again by token once (fresh cookies, counters, key and IV), persist the rotated token, then replay the request once. A second failure is reported to the user.
- Like pronotepy's session check, re-login by token before a request when the session has been idle for more than 10 minutes, instead of waiting for the error.
- Error 25 stops every automatic attempt for at least one hour.

## ENT in front of Pronote (observed 2026-11-18)

When a school enables its ENT, the web pages `pronote/`, `eleve.html`, `mobile.eleve.html` and `parent.html` answer 302 to the ENT CAS, with `service=<page>?p=daCas`. The CAS then offers ÉduConnect (students and parents) or other identity providers.

- `<page>?login=true` still serves the Pronote login form, so Pronote accounts keep working as long as the school leaves them active. The native form loads this page.
- The mobile token login already uses `mobile.<page>?fd=1&bydlg=…&login=true`. It does not go through the CAS, so existing connections are not affected.
- If a school disables Pronote accounts, `?login=true` refuses the credentials (`LOGIN_REJECTED`). The only way in is then the official ENT page shown in the WebView (CAS and ÉduConnect, typed by the user), followed by the usual QR flow on the trusted Pronote origin.

## Direct login by identifier and password (desktop, observed 2026-11-18)

The desktop app has no WebView. It signs in directly on `<page>?login=true`:

1. Read `Start({...})` in the page: `h` (session number), `a` (space), `d`. The current web page returns `{"h":…,"d":true,"a":3}`, and its exchanges are **plain JSON**: encrypting or compressing them makes Pronote answer `Erreur` 10, "La page a expiré ! (3)".
2. `FonctionParametres`, then `Identification` with the identifier, then `Authentification` with the challenge solved using the key derived from SHA-256(alea + password).
3. `modeCompLog` and `modeCompMdp` come back as numbers 0/1, not booleans. A value of 1 lowercases the identifier or the password.
4. Then the same read-only calls as mobile. Error 25 blocks automatic logins for one hour. Error 8 or a lost session triggers one password re-login and one replay. More than 10 minutes idle triggers a re-login before reading.

Double authentication (personal code or trusted device) is detected and explained to the user. It is not supported yet.

## ENT sign-in through the mobile page (observed 2026-12-04)

Details and rules: `ent-login.md`.

- `infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4` (GET, no cookie) returns `nomEtab`, `version`, `espaces[]` (`URL: mobile.eleve.html`, `genreEspace` 6 = students, 7 = parents) and `CAS {actif, casURL, jetonCAS}`. Four schools sampled at random in Île-de-France all had `CAS.actif: true`, each with a different ENT.
- `mobile.eleve.html?fd=1` with the cookie `validationAppliMobile=<jetonCAS>` answers by a redirect to `casURL`; without it, the page shows the Pronote form.
- The page calls `window.hookAccesDepuisAppli` (any User-Agent). `passerEnModeValidationAppliMobile('', uuid)` there makes it request a mobile token; after a successful login it publishes `window.loginState = {status: 0, libelle, login, mdp}` (`mdp`: 96 characters on the demo) before handling `actionsDoubleAuth`.
- The page reads `modeCompLog` / `modeCompMdp` as numbers (`Genre > 0` lowercases), like the direct web login: token and QR logins treat a non-zero number as true too.
- Public demo: a token obtained this way was refused by a token login (`Authentification`, error 23), and repeated failures locked the demo account ("Vous avez dépassé le nombre d'erreurs d'authentification autorisées"). The demo is known not to keep mobile tokens reliably; validate on a real account before concluding, one attempt at a time.
