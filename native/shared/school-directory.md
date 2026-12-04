# Recherche d'établissement

Ticket #34. Règles communes à iOS (`SchoolDirectory.swift`) et au module Kotlin `shared` (`SchoolDirectory.kt`, Android et ordinateur). Les vecteurs `school-directory-vectors.json` sont générés par `school_directory_reference.py` (référence exécutable de ces règles) et rejoués par les tests Swift et JVM. Données synthétiques : aucun hôte d'établissement réel dans le dépôt.

## Sources (observées le 4 décembre 2026)

| Étape | Requête | Limites |
|---|---|---|
| Ville → position | `GET https://data.geopf.fr/geocodage/search?q=<texte>&index=address&type=municipality&limit=10` (Géoplateforme IGN, publique) | réponse ≤ 512 Ko |
| Position → établissements | `POST https://www.index-education.com/swie/geoloc.php`, `Content-Type: application/x-www-form-urlencoded`, corps `data=<JSON encodé>` | réponse ≤ 2 Mo, 3 000 entrées au plus |
| Établissement → infos | `GET <racine>/infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4`, sans cookie | réponse ≤ 256 Ko |

Délai de 15 s par requête, HTTPS uniquement, aucune redirection vers un autre hôte. Rien n'est journalisé (ni le texte tapé, ni la position, ni les réponses).

## Ville

- Recherche lancée 350 ms après la dernière frappe, à partir de 3 caractères (espaces ignorés). Une nouvelle frappe annule la requête en cours.
- Lecture de `features[]` (10 au plus) : `properties.name`, `properties.postcode`, département = deuxième élément de `properties.context` séparé par des virgules (`"35, Ille-et-Vilaine, Bretagne"` → `Ille-et-Vilaine`), position = `geometry.coordinates` `[longitude, latitude]`. Une entrée sans nom ou sans position est ignorée.
- Affichage : `Nom · code postal · département` (parties vides omises).

## Autour de moi (téléphone uniquement)

Position approximative demandée à l'usage (iOS : `CLLocationManager` avec précision réduite acceptée, `NSLocationWhenInUseUsageDescription` ; Android : `ACCESS_COARSE_LOCATION` seulement). Une seule lecture, aucune position gardée. Refus : « Sans accès à ta position, cherche ta ville. »

## Établissements autour d'une position

- Corps : `data=` suivi du JSON `{"nomFonction":"geoLoc","lat":"<lat>","long":"<lon>"}` encodé en composant d'URL (tout sauf lettres, chiffres et `-_.~`). Latitude et longitude **arrondies au centième** (moitié loin de zéro), écrites avec deux décimales et un point (`"48.86"`, `"0.00"` pour `-0.004`). C'est la seule position qui quitte l'appareil.
- Réponse `{}` ou `[]` : aucun établissement. Tout autre objet, texte ou HTML : erreur.
- Chaque entrée : `url`, `nomEtab` (non vide), `lat` et `long` (texte numérique), `cp`. Une entrée invalide est ignorée.
- Distance : haversine, rayon terrestre 6 371 km, depuis la position **non arrondie** de la recherche (ville choisie ou position lue). Vecteurs en mètres, tolérance 1 m.
- Doublons : même racine (voir plus bas) → on garde l'entrée la plus proche. Les adresses non prises en charge sont dédoublonnées sur leur `url` brute en minuscules.
- Tri : distance croissante, puis nom affiché replié (minuscules, sans accents).
- Libellé de distance : `< 1 km` sous 1 000 m ; sinon kilomètres à une décimale avec une virgule tant que l'arrondi au dixième est sous 10 (`1,1 km`, `9,9 km`) ; au-delà, kilomètres entiers (`10 km`, `12 km`).
- Filtre local « Filtrer par nom » : chaque mot tapé, replié, doit apparaître dans le nom affiché replié.

## Nom affiché

- Espaces multiples réduits, espaces de début et de fin retirés.
- Si le nom contient au moins une minuscule, il est gardé tel quel.
- Sinon, mot par mot (séparés par des espaces) :
  - un chiffre romain (`I` à `XX`) reste en majuscules ;
  - `COLLEGE`, `LYCEE`, `ECOLE` (sans tenir compte des accents) deviennent `collège`, `lycée`, `école` avant la mise en majuscule ;
  - hors premier mot, `de du des la le les et en sur sous aux au à` restent en minuscules ;
  - sinon le mot passe en minuscules et chaque segment séparé par `-`, `.`, `'` ou `’` prend une majuscule initiale ; hors premier mot, une élision `d'` ou `l'` en tête reste en minuscules (`Lycée d'Alembert`).

## Racine Pronote et prise en charge

On garde l'`url` renvoyée par l'annuaire : **jamais** d'adresse reconstruite à partir du code UAI (environ 4 % des adresses ne suivent pas `https://<uai>.index-education.net/pronote`).

1. Schéma `http` ou `https` (sinon : non pris en charge). L'hôte perd ses espaces et passe en minuscules ; il doit être `<lettres, chiffres, tirets>.index-education.net`. Les hôtes académiques ou personnalisés ne sont **pas pris en charge** (décision du 4 décembre 2026).
2. Requête et fragment ignorés, espaces du chemin retirés.
3. Si le chemin finit par une page `.html`, ce doit être `eleve.html`, `parent.html`, `mobile.eleve.html` ou `mobile.parent.html` (retirée) ; toute autre page n'est pas prise en charge.
4. Barre finale retirée ; chemin vide → `/pronote`. Casse du chemin conservée.
5. Racine = `https://` + hôte + chemin. Un établissement non pris en charge reste dans la liste, désactivé : « Non pris en charge par J-Method ».

L'adresse de l'espace web est `<racine>/eleve.html` ou `<racine>/parent.html` (ce que donne `PronoteURL.normalized` / `PronotePolicy.normalizedAddress`) ; la page mobile est `<racine>/mobile.eleve.html` ou `<racine>/mobile.parent.html`.

## Infos de l'établissement (`infoMobileApp.json`)

Lu dès qu'un établissement est choisi, puis de nouveau au début de chaque connexion par l'ENT (le `jetonCAS` est à usage court).

- `nomEtab` → nom affiché (règle ci-dessus) ; absent → nom de l'annuaire.
- `CAS.actif` booléen → `ent` vrai ou faux ; absent ou d'un autre type → `ent` inconnu.
- `CAS.jetonCAS` chaîne non vide → `casToken` (jamais enregistré ni journalisé).
- `espaces[]` : Élève disponible si une entrée a `URL == "mobile.eleve.html"` ou `genreEspace == 6` ; Parent si `URL == "mobile.parent.html"` ou `genreEspace == 7`. Sans `espaces`, les deux sont proposés.
- Réponse illisible (HTML de maintenance…) : infos inconnues ; l'établissement reste utilisable.

Choix du parcours :

| `ent` | Parcours principal | Secondaire |
|---|---|---|
| vrai | « Se connecter avec l'ENT ou ÉduConnect » | « J'ai un identifiant Pronote » (formulaire natif actuel) |
| inconnu | idem | idem |
| faux | formulaire natif actuel | — |

Sur ordinateur, sans auxiliaire de connexion utilisable, seul le formulaire natif est proposé.

## Saisie manuelle

« Je connais le code de l'établissement » ouvre le champ actuel (code ou adresse, `sign-in-help.md`). L'adresse saisie suit ensuite le même parcours : lecture de `infoMobileApp.json`, puis choix ENT ou identifiant Pronote.
