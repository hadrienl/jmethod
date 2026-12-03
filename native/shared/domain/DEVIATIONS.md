# Écarts volontaires des apps natives par rapport au web

Règle : les apps natives reproduisent le web à l’identique pour les calculs, l’ordre et les données (algorithme adaptatif, programme du soir, planning, numérotation, import/export). Elles **ne recopient pas les défauts d’affichage évidents** listés ici. iOS et Android appliquent exactement la même liste ; un cas de vecteur touché par un écart est ignoré par son nom, avec un renvoi à la ligne correspondante, et remplacé par un test natif du comportement corrigé. Le POC web a été retiré du dépôt (tag `web-poc-final`) : ces écarts sont désormais le comportement de référence.

| # | Écran | Web | Apps natives |
|---|---|---|---|
| D1 | Fiche de cours | « NaN% » pour un cours sans révision | 0 % |
| D2 | Fiche de cours | « Créé le » affiche la date du cours | « Créé le » = `createdAt` ; la date du cours reste affichée comme « Cours du » |
| D3 | Mes progrès | « Régularité » constante « 5 j » | Série réelle : nombre de jours consécutifs, jusqu’à aujourd’hui (ou hier si rien aujourd’hui), ayant au moins une séance validée (`completedDate`) |
| D4 | Mes progrès | Score moyen 50 sans aucun score | « — » quand il n’y a aucun score |
| D5 | Mes progrès | Note d’une séance non faite comptée | Seules les séances `completed` avec un score comptent |
| D6 | Mes progrès | `score: null` importé compté comme 0 | `null` = pas de score |
| D7 | Tous | Pluriels fautifs (« 1 jours », « 1 matières ») | Accord singulier/pluriel |
| D8 | Création de cours | « 10 échéances » en dur | Nombre réel d’échéances générées |
| D9 | Mes cours | Recherche sans `trim` ni repli des accents | Requête `trim`, comparaison insensible à la casse et aux accents ; « c1 » reste un préfixe (C10–C19 inclus, comme le web) |
| D10 | Planning, détail | Libellés Encodage / Consolidation / Récupération | Découvrir / S’entraîner / Se tester partout |
| D11 | Planning | Titres en minuscules capitalisés mot à mot par CSS (« Lundi 30 Mars ») | Typographie française : « lundi 30 mars » en minuscules, majuscule initiale seulement en début de titre |
| D12 | Fiche de cours | Score absent affiché « 50/100 » | « —/100 » comme le Planning |
| D13 | Import | Aucune validation de forme | Refuser un fichier dont `courses`, `revisions` ou `subjects` ne sont pas des tableaux d’objets du bon type, avec un message clair ; les autres règles d’import (remplacement des réglages, conservation des créneaux Pronote) restent identiques |
| D14 | Messages de validation (toast de l’algorithme) | Date ISO brute (« 2026-11-27 ») | Date en français relative quand c’est plus clair : « demain », « après-demain », sinon « vendredi 27 novembre » (année seulement si différente) |
| D15 | Autoévaluation, algorithme, Mes progrès, Réglages | Point neutre fixe à 50 à tous les J, curseur prérempli à 50 par pas de 5, rattrapage sous 30 | Niveau attendu selon le J (courbe de l’oubli) : aucun à J0, 50 à J1, 70 à J3, 80 à J7, 85 à J15, 90 dès J30, interpolation linéaire entre deux. `facteur = 1 + (score − attendu) / 50 × sensibilité`. J0 se valide sans note ni déplacement de date. Rattrapage quand `score < attendu − (50 − seuil)`, dernière séance comprise ; une séance de rattrapage attend 50, comme les séances sans programme ou sans J connu (les vecteurs du web restent donc valables). Curseur vide, pas de 1, repères « Rien / Un peu / La moitié / Presque tout / Tout ». « Équilibre » devient « niveau attendu » dans Mes progrès. Matière à travailler selon l’écart moyen au niveau attendu. Un pourcentage arrondi à 0 % est présenté comme une légère adaptation possible selon l’arrondi en jours. Vecteurs : `expected-level-vectors.json` |
| D16 | Nouveaux programmes | — (rythme natif J0, 1, 3, 7, 14, 25, 45, 60, 100) | J0, 1, 3, 7, 15, 30, 50, 100. L’ancien défaut enregistré tel quel dans les réglages est traité comme non choisi ; programmes en cours et rythmes modifiés inchangés |
| D17 | Planning | Liste de cartes par jour ; en mois, grille compacte puis liste | Grand tableau : une colonne par jour, un J par case, cours Pronote en bas de colonne ; en mois sur grand écran, les J dans leur case et « +n ». Toucher un J ou un cours ouvre son détail. La liste est gardée en très grand texte, la grille compacte en mois sur petit écran. Modèle et chaînes inchangés |

Tout le reste des particularités listées dans `README.md` est reproduit tel quel.
