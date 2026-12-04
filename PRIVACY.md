# Politique de confidentialité de J-Method

Dernière mise à jour : 4 décembre 2026.

Cette politique concerne J-Method sur iPhone, Android, Windows et macOS.

## En bref

J-Method ne collecte aucune donnée. L’app n’a pas de serveur. Tes données restent sur ton appareil et ne sont envoyées qu’à Pronote, l’espace numérique de ton établissement, et à ton ENT si tu te connectes par lui.

## Ce que l’app utilise

- **Identifiants Pronote** : le code de l’établissement, ton identifiant et ton mot de passe Pronote. Ils servent seulement à te connecter au serveur Pronote de ton établissement, hébergé par Index Education.
  - Si tu coches « Rester connecté », ils sont gardés sur l’appareil, chiffrés par le système :
    - Trousseau sur iPhone et Mac ;
    - Android Keystore ;
    - chiffrement de Windows (DPAPI).
  - Sinon, ils ne sont pas enregistrés.
- **Recherche de l’établissement** :
  - le nom de ville ou le code postal que tu tapes est envoyé au service public de géocodage de l’IGN (Géoplateforme) pour trouver la ville ;
  - la position de la ville choisie, ou ta position approximative si tu touches « Autour de moi », est arrondie à environ 1 km puis envoyée à Index Education, l’éditeur de Pronote, pour lister les établissements proches ;
  - ta position n’est ni gardée ni envoyée ailleurs. « Autour de moi » est facultatif.
- **Connexion par l’ENT ou ÉduConnect** : la page de connexion de ton ENT s’affiche dans l’app. Tu y tapes tes identifiants directement : l’app ne les lit pas et ne les garde pas. Elle garde seulement le jeton de connexion que Pronote lui donne ensuite et, si tu coches « Rester connecté », la session de l’ENT, sur l’appareil.
- **Données lues dans Pronote** : l’emploi du temps, le cahier de textes (contenus de séance, devoirs, pièces jointes) et les informations de ton compte nécessaires à l’affichage. L’app les lit sans jamais rien modifier dans Pronote.
- **Données de révision** : tes cours, ton programme et tes autoévaluations. Elles sont créées par toi dans l’app.

Toutes ces données sont rangées sur l’appareil. Elles ne sont ni envoyées à l’auteur de l’app, ni partagées, ni vendues.

## Ce que l’app ne fait pas

- **Pas de compte J-Method** et pas de serveur J-Method.
- **Pas de mesure d’audience**, pas de publicité et pas de traceur.
- **Pas de synchronisation** entre appareils.

## Sauvegarde

L’export de sauvegarde crée un fichier JSON là où tu choisis de l’enregistrer. Il contient tes données de révision, mais pas ton mot de passe.

## Supprimer tes données

- **Se déconnecter et oublier mes identifiants** (Réglages › Compte Pronote › Se déconnecter) efface les identifiants enregistrés.
- **Se déconnecter** efface aussi la session de l’ENT gardée sur l’appareil.
- **Désinstaller l’app** efface toutes ses données sur l’appareil.

## Contact

Pour toute question, ouvre une demande sur le dépôt du projet : https://github.com/hadrienl/jmethod/issues
