package fr.jmethod.app.domain

import fr.jmethod.app.model.Revision

/**
 * Niveau attendu avant une séance (courbe de l’oubli, écart D15) : ce dont l’élève devrait se souvenir
 * sans relire. Il monte avec les J ; c’est le score qui garde le rythme. Vecteurs : `expected-level-vectors.json`.
 */
object ExpectedLevel {
    /** Score neutre d’origine : J1, rattrapages et séances sans J connu. */
    const val NEUTRAL = 50

    private val POINTS = listOf(1 to NEUTRAL, 3 to 70, 7 to 80, 15 to 85, 30 to 90)

    /** `null` à J0 (découverte, aucune note). Interpolation linéaire entre les repères, plafond ensuite. */
    fun atDay(day: Int): Int? {
        if (day <= 0) return null
        POINTS.zipWithNext().forEach { (from, to) ->
            if (day <= to.first) {
                return jsRound(from.second + (day - from.first).toDouble() * (to.second - from.second) / (to.first - from.first))
            }
        }
        return POINTS.last().second
    }

    /** `null` : séance validée sans note. */
    fun of(revision: Revision): Int? {
        val day = revision.nominalOffsetDays
        return if (revision.programmeId == null || revision.isEmergencySession == true || day == null) NEUTRAL else atDay(day)
    }

    /** Écart au niveau attendu au-delà duquel un rattrapage est programmé (réglage 30 : 20 points). */
    fun catchUpGap(threshold: Int): Int = NEUTRAL - threshold

    fun needsCatchUp(score: Int, expected: Int, threshold: Int): Boolean = score < expected - catchUpGap(threshold)

    /** Ligne sous la question de l’autoévaluation. */
    fun hint(revision: Revision, adaptive: Boolean): String {
        val expected = of(revision) ?: return "À J0, tu apprends ton cours : il n’y a encore rien à te rappeler. Valide quand tu l’as appris."
        val level = if (revision.isEmergencySession == true) "Pour ce rattrapage, on attend environ $expected/100."
            else if (revision.programmeId == null || revision.nominalOffsetDays == null) "On attend environ $expected/100."
            else "À J${revision.nominalOffsetDays}, on attend environ $expected/100."
        return "$level " + if (adaptive) "À ce niveau, on garde ton rythme." else "Mode fixe : ton score ne modifie pas les prochaines dates."
    }
}
