# Textes de connexion et aide (« En savoir plus »)

Textes de référence, repris à l'identique par `apps/ios/JMethod/UI/SignIn/` et `apps/android/shared/.../ui/pronote/` (téléphone et ordinateur). Règles de recherche : `school-directory.md` ; parcours ENT : `ent-login.md`.

## Écran « Ton établissement »

- Titre : « Connexion ». Sous-titre : « Cherche ta ville pour trouver ton collège ou ton lycée. »
- Champ : « Ville ou code postal », exemple « Exemple : Rennes ».
- Bouton (téléphone seulement) : « Autour de moi ». Refus de la position : « Sans accès à ta position, cherche ta ville. »
- Ligne de ville : « Rennes · 35000 · Ille-et-Vilaine ».
- Une fois la ville choisie : « Établissements autour de Rennes » (ou « Établissements autour de toi »), champ « Filtrer par nom ».
- Ligne d'établissement : nom, puis « 75012 · 1,2 km ». Non pris en charge (désactivé) : « Non pris en charge par J-Method ».
- Aucun résultat : « Aucun établissement trouvé autour de cette ville. »
- Erreur réseau : « La recherche n'a pas abouti. Vérifie ta connexion et réessaie. »
- Lien : « Je connais le code de l'établissement » (ouvre le champ « Code ou adresse de l'établissement » actuel).
- Bouton « En savoir plus » et « Continuer sans Pronote » inchangés.

## Écran de l'établissement choisi

- Titre : nom de l'établissement. Lien : « Changer d'établissement ».
- « Type de compte » : Élève | Parent, seulement les espaces disponibles (un seul : pas de choix affiché). Rien n'est présélectionné, sauf espace imposé par l'adresse saisie ou établissement mémorisé : tant qu'aucun choix n'est fait, les boutons de connexion sont inactifs et « Choisis Élève ou Parent pour te connecter. » s'affiche sous le choix.
- Avec ENT (ou inconnu) :
  - bouton principal « Se connecter avec l'ENT ou ÉduConnect » ;
  - sous le bouton : « Utilise les identifiants que tu tapes d'habitude pour ouvrir l'ENT ou ÉduConnect. » ;
  - bouton secondaire « J'ai un identifiant Pronote », qui déplie le formulaire natif.
- Sans ENT : formulaire natif directement.
- Formulaire natif : textes actuels (« Utilise ton identifiant et ton mot de passe Pronote, pas ceux d'ÉduConnect. », « Identifiant », « Mot de passe », « Rester connecté », « Se connecter »).
- « Rester connecté » vaut pour les deux parcours. Texte sous l'interrupteur, parcours ENT : « Ta connexion à l'ENT est gardée sur cet appareil pour te reconnecter automatiquement. »

## Page de l'ENT

- Titre de la feuille ou de la fenêtre : « Connexion à l'ENT ». Boutons « Annuler » et « Recharger ».
- `ENT_LOGIN_FAILED` : « Pronote a refusé la connexion. Vérifie ton compte ou réessaie. »
- `LOGIN_TIMEOUT` : « La connexion a pris trop de temps. Réessaie. »
- `ACCOUNT_NOT_FOUND` (page fermée, retour à l'écran de l'établissement) : « Ton compte n'a pas été trouvé dans l'espace Élève. Si tu es parent, choisis Parent et réessaie. » ; espace Parent : « Ton compte n'a pas été trouvé dans l'espace Parent. Si tu es élève, choisis Élève et réessaie. »
- Mode silencieux révélé : « Ta session ENT a expiré : reconnecte-toi. »
- Double authentification (repli page officielle) : « Pronote demande une vérification de sécurité : termine-la dans la page. »
- Jeton refusé, compte ENT : bouton principal « Se reconnecter avec l'ENT », établissement déjà choisi.

## Aide « Se connecter à Pronote »

### Trouver ton établissement

Tape le nom de ta ville ou son code postal, puis choisis ton collège ou ton lycée dans la liste. Il est classé du plus proche au plus éloigné.

### ENT, ÉduConnect ou identifiant Pronote ?

Si tu ouvres d'habitude Pronote depuis l'ENT ou avec ÉduConnect, choisis « Se connecter avec l'ENT ou ÉduConnect » et utilise les mêmes identifiants : la page de connexion de ton ENT s'affiche dans l'app. L'app ne voit pas ce que tu y tapes.

Si ton établissement t'a donné un identifiant et un mot de passe Pronote, choisis « J'ai un identifiant Pronote ».

### Le code de l'établissement

Si ton établissement n'apparaît pas dans la liste, tu peux saisir son code. Si tu passes d'habitude par l'ENT pour ouvrir Pronote, voici comment le trouver :

1. Connecte-toi à l'ENT comme d'habitude, depuis un navigateur.
2. Ouvre Pronote depuis l'ENT.
3. Regarde l'adresse de la page Pronote. Sur téléphone, touche la barre d'adresse pour l'afficher en entier. Elle ressemble à : `https://abcd1234.index-education.net/pronote/eleve.html`
4. Le code est la partie avant « .index-education.net », ici abcd1234. Tu peux aussi coller l'adresse entière.

### Élève ou Parent

Choisis Élève pour le compte de l'élève, Parent pour celui d'un responsable. Chaque compte a ses propres identifiants.

Bouton : « J'ai compris ».

Refus de Pronote (`LOGIN_REJECTED`, formulaire natif) : « Pronote a refusé l'identifiant ou le mot de passe. Utilise ceux de Pronote, pas ceux d'ÉduConnect, puis réessaie. »
