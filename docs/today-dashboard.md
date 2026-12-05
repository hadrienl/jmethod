# Aujourd’hui : tableau de bord natif

Maquette validée : https://methodolo-j-aujourdhui-maquette.pearlyflare32.chatgpt.site

- La carte garde la logique du programme du soir (reprise, sélection, séance suivante, accès aux documents). Sa teinte vient de la couleur de la matière. Les illustrations génériques sont embarquées et dérivent de `native/shared/subject-art`.
- La flamme représente les **jours distincts d’utilisation**, au fuseau Europe/Paris, dans le champ optionnel `usageDays`. Elle démarre à la première ouverture de cette version : les journées d’utilisation antérieures ne sont pas inventées depuis le journal de révision. La série de révisions existante n’est pas modifiée.
- Dessin animé natif en trois contours ; compteur superposé séparément. Pause hors écran/arrière-plan et si les animations système sont réduites/désactivées. Cliquer ouvre uniquement la flamme agrandie et une fermeture accessible.
- La mémorisation est calculée sur les 7 ou 30 derniers jours inclus, à partir de la date effective de validation, uniquement pour les cours existants, les séances terminées et les scores valides. J0 est exclu. Absence de bilan : `—`.
- « Ton programme » utilise le nombre de séances terminées dans cette période et les séances encore prévues dans cette période. Il ne présente pas un objectif arbitraire.

## Notes Pronote

Lecture de `DernieresNotes`, onglet 198, avec un unique objet `Periode` (`N`, `L`), après l’authentification existante. Aucune saisie ni modification Pronote. La période par défaut de l’onglet est privilégiée ; à défaut, la période contenant aujourd’hui puis la dernière période commencée.

La référence de protocole est l’implémentation de `Period.grades`, `Period.averages` et `Period.overall_average` de pronotepy : https://github.com/bain3/pronotepy/blob/master/pronotepy/dataClasses.py . Aucune dépendance Python n’est embarquée.

`schoolGrades` contient la dernière réponse de la période et de l’élève courant : notes, barèmes, coefficients, indicateurs bonus/facultatif, moyennes par matière et générale. Les moyennes publiées sont utilisées directement ; aucune approximation ne reconstitue la moyenne générale si elle est masquée. Les notes non chiffrées restent consultables sans entrer dans un calcul. Une note 0 reste valide.

Le cache est lié à une empreinte compte/établissement/enfant. Le changement d’élève et la déconnexion ne réutilisent pas les notes d’un autre élève. Une réponse tardive est refusée par la portée et la génération de session. Les notes ne sont pas incluses dans l’export des cours.

La courbe conserve au maximum 60 valeurs journalières **effectivement lues**, d’une même période et d’une même portée, à raison d’une valeur par jour. Une première lecture ne reconstitue pas de passé. L’échec de lecture des notes ne bloque pas l’emploi du temps ; le cache de la même portée reste daté et consultable.
