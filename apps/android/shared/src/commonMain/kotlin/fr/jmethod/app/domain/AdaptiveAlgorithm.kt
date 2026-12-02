package fr.jmethod.app.domain

import fr.jmethod.app.model.AppSettings
import fr.jmethod.app.model.Course
import fr.jmethod.app.model.Phase
import fr.jmethod.app.model.Revision
import fr.jmethod.app.model.RevisionStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

/** Port de `src/lib/adaptiveAlgorithm.ts` (vérifié par les vecteurs partagés) ; point neutre selon le J (écart D15). */
object AdaptiveAlgorithm {

    fun phaseForStep(stepIndex: Int): Phase = when {
        stepIndex == 0 -> Phase.ENCODAGE
        stepIndex <= 3 -> Phase.CONSOLIDATION
        else -> Phase.RECUPERATION
    }

    fun generateInitialRevisions(course: Course, intervals: List<Int>): List<Revision> {
        val initial = LocalDate.parse(course.date)
        return intervals.mapIndexed { index, days ->
            Revision(
                id = "${course.id}-rev-$index",
                courseId = course.id,
                stepIndex = index,
                stepLabel = "J$days",
                scheduledDate = initial.plusDays(days.toLong()).toString(),
                status = RevisionStatus.PENDING,
                phase = phaseForStep(index),
                adjustedIntervalDays = if (index == 0) 0 else days - intervals[index - 1],
            )
        }
    }

    enum class ActionType(val wire: String) { EMERGENCY("emergency"), SHORTENED("shortened"), EXACT("exact"), EXPANDED("expanded") }

    data class Explanation(
        /** `null` : séance sans note (J0). */
        val score: Int?,
        val factor: Double,
        val message: String,
        val actionType: ActionType,
        val nextDate: String?,
    )

    data class Result(val updatedRevisions: List<Revision>, val explanation: Explanation)

    /** `settings.intervals[i] ?? fallback` : index hors limites → valeur de repli. */
    private fun List<Int>.at(index: Int): Int? = getOrNull(index)

    /**
     * Applique l’algorithme adaptatif après une autoévaluation.
     *
     * @param actualCompletionDate date réelle de validation (historique) ; par défaut, la date locale de [now].
     * @param schedulingReferenceDate jour préparé, point de départ de la replanification ; par défaut [actualCompletionDate].
     * @param now horloge injectée : id d’un rattrapage `<courseId>-emerg-<epochMs>` comme `Date.now()` côté web.
     */
    fun applyAdaptiveReview(
        allRevisionsForCourse: List<Revision>,
        revisionId: String,
        score: Int?,
        settings: AppSettings,
        actualCompletionDate: String? = null,
        schedulingReferenceDate: String? = null,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.of("Europe/Paris"),
    ): Result {
        val completionDate = actualCompletionDate ?: now.atZone(zone).toLocalDate().toString()
        val referenceDate = schedulingReferenceDate ?: completionDate
        val revisions = (if (allRevisionsForCourse.any { it.programmeId != null }) allRevisionsForCourse.sortedWith(compareBy<Revision> { it.nominalOffsetDays ?: 0 }.thenBy { it.isEmergencySession == true }) else allRevisionsForCourse.sortedBy { it.stepIndex }).toMutableList()
        val targetIndex = revisions.indexOfFirst { it.id == revisionId }
        require(targetIndex != -1) { "Revision $revisionId non trouvée" }

        val expected = ExpectedLevel.of(revisions[targetIndex])
        val grade = if (expected == null) null else requireNotNull(score) { "Choisis une note pour valider cette séance." }
        val currentRev = revisions[targetIndex].copy(
            completedDate = completionDate,
            score = grade,
            status = RevisionStatus.COMPLETED,
        )
        revisions[targetIndex] = currentRev

        // J0 : aucune note, aucune date déplacée, même validé en retard.
        if (grade == null || expected == null) {
            val next = revisions.drop(targetIndex + 1).firstOrNull { it.status != RevisionStatus.COMPLETED }?.scheduledDate
            val message = when {
                next == null -> "Bravo ! Tu as validé le cycle complet de révisions de ce cours !"
                next <= referenceDate -> "Séance J0 validée. La prochaine révision est déjà au programme."
                else -> "Séance J0 validée. Prochaine révision ${FrenchDates.relativeDay(LocalDate.parse(next), now.atZone(zone).toLocalDate())}."
            }
            return Result(revisions, Explanation(null, 1.0, message, ActionType.EXACT, next))
        }

        val factor = 1 + ((grade - expected) / 50.0) * settings.sensitivity

        val nextPendingIndex = revisions.withIndex().indexOfFirst { (idx, r) ->
            idx > targetIndex && r.status == RevisionStatus.PENDING && r.isEmergencySession != true
        }

        var actionType = ActionType.EXACT
        val message: String
        var nextDateStr: String? = null
        val reference = LocalDate.parse(referenceDate)

        if (ExpectedLevel.needsCatchUp(grade, expected, settings.emergencyThreshold)) {
            actionType = ActionType.EMERGENCY
            val emergencyDate = reference.plusDays(1).toString()
            nextDateStr = emergencyDate
            val emergency = Revision(
                id = if (currentRev.programmeId == null) "${currentRev.courseId}-emerg-${now.toEpochMilli()}" else "${currentRev.id}-emerg-${now.toEpochMilli()}",
                courseId = currentRev.courseId,
                stepIndex = currentRev.stepIndex,
                stepLabel = "${currentRev.stepLabel}* (Rattrapage)",
                scheduledDate = emergencyDate,
                status = RevisionStatus.PENDING,
                phase = if (currentRev.programmeId == null) Phase.CONSOLIDATION else currentRev.phase,
                programmeId = currentRev.programmeId, courseIds = currentRev.courseIds, rhythmStepId = currentRev.rhythmStepId,
                nominalOffsetDays = currentRev.nominalOffsetDays, originRevisionId = if (currentRev.programmeId == null) null else currentRev.id,
                isEmergencySession = true,
                adjustedIntervalDays = 1,
            )
            revisions.add(targetIndex + 1, emergency)
            message = "Score difficile ($grade/100) : Une session de rattrapage immédiate est programmée pour demain afin de consolider l'ancrage."
        } else if (nextPendingIndex != -1) {
            val nextRev = revisions[nextPendingIndex]
            val intervals = settings.intervals
            val currentIntervalVal = currentRev.nominalOffsetDays ?: intervals.at(currentRev.stepIndex) ?: 0
            val nextIntervalVal = nextRev.nominalOffsetDays ?: intervals.at(nextRev.stepIndex) ?: (currentIntervalVal + 1)
            val defaultStepGap = max(1, nextIntervalVal - currentIntervalVal)

            val adaptedGap = max(1, jsRound(defaultStepGap * factor))
            val nextDate = reference.plusDays(adaptedGap.toLong())
            nextDateStr = nextDate.toString()
            revisions[nextPendingIndex] = nextRev.copy(scheduledDate = nextDateStr, adjustedIntervalDays = adaptedGap)

            var lastDate = nextDate
            var previousNominal = nextIntervalVal
            for (i in nextPendingIndex + 1 until revisions.size) {
                if (currentRev.programmeId != null && (revisions[i].status == RevisionStatus.COMPLETED || revisions[i].isEmergencySession == true)) continue
                val stepGap = max(
                    1,
                    (revisions[i].nominalOffsetDays ?: intervals.at(revisions[i].stepIndex) ?: 0) -
                        (if (currentRev.programmeId != null) previousNominal else intervals.at(revisions[i - 1].stepIndex) ?: 0),
                )
                previousNominal = revisions[i].nominalOffsetDays ?: intervals.at(revisions[i].stepIndex) ?: 0
                val scaledStepGap = max(1, jsRound(stepGap * factor))
                lastDate = lastDate.plusDays(scaledStepGap.toLong())
                revisions[i] = revisions[i].copy(scheduledDate = lastDate.toString(), adjustedIntervalDays = scaledStepGap)
            }

            // Écart D14 : « Prochaine révision demain. » plutôt que la date ISO, par rapport au jour réel.
            val nextDay = FrenchDates.relativeDay(nextDate, now.atZone(zone).toLocalDate())
            // Écart D7 : accord du nombre de jours (« 1 jour », le web écrit « 1 jours »).
            message = when {
                grade == expected -> {
                    actionType = ActionType.EXACT
                    "Niveau idéal ($grade/100) : Intervalle d'origine parfaitement conservé ($adaptedGap ${plural(adaptedGap, "jour")}). Prochaine révision $nextDay."
                }
                // L’arrondi ne change pas l’intervalle : inutile d’annoncer « 4 jours au lieu de 4j ».
                currentRev.programmeId != null && adaptedGap == defaultStepGap -> {
                    actionType = if (grade > expected) ActionType.EXPANDED else ActionType.SHORTENED
                    "${if (grade > expected) "Au-dessus" else "Au-dessous"} du niveau attendu ($grade/100) : intervalle conservé ($adaptedGap ${plural(adaptedGap, "jour")}). Prochaine révision $nextDay."
                }
                grade > expected -> {
                    actionType = ActionType.EXPANDED
                    val percent = jsRound((factor - 1) * 100)
                    "Excellente maîtrise ($grade/100) : Intervalle espacé de +$percent% ($adaptedGap ${plural(adaptedGap, "jour")} au lieu de ${defaultStepGap}j). Prochaine révision $nextDay."
                }
                else -> {
                    actionType = ActionType.SHORTENED
                    val percent = jsRound((1 - factor) * 100)
                    "Difficultés constatées ($grade/100) : Intervalle rapproché de -$percent% ($adaptedGap ${plural(adaptedGap, "jour")} au lieu de ${defaultStepGap}j). Prochaine révision $nextDay."
                }
            }
        } else {
            message = "Bravo ! Tu as validé le cycle complet de révisions de ce cours avec la note de $grade/100 !"
        }

        return Result(revisions, Explanation(grade, factor, message, actionType, nextDateStr))
    }
}
