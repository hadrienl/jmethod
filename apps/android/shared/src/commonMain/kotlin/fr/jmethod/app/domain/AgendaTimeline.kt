package fr.jmethod.app.domain

import java.time.LocalDate

/** Frise des devoirs : groupes par échéance, dans l’ordre d’affichage. */
enum class AgendaDueGroup(val title: String) {
    LATE("En retard"),
    TODAY("Pour aujourd’hui"),
    TOMORROW("Pour demain"),
    LATER("Pour plus tard"),
    PAST("Déjà passés"),
}

object AgendaTimeline {
    /** Un devoir passé reste « en retard » tant qu’il n’est pas fait ; fait, il rejoint les devoirs passés. */
    fun group(due: LocalDate, done: Boolean, today: LocalDate): AgendaDueGroup = when {
        due < today -> if (done) AgendaDueGroup.PAST else AgendaDueGroup.LATE
        due == today -> AgendaDueGroup.TODAY
        due == today.plusDays(1) -> AgendaDueGroup.TOMORROW
        else -> AgendaDueGroup.LATER
    }

    /** Ligne sous le titre du groupe : la date pour aujourd’hui et demain, une borne pour les autres. */
    fun subtitle(group: AgendaDueGroup, dues: List<LocalDate>, today: LocalDate): String = when (group) {
        AgendaDueGroup.LATE -> dues.minOrNull()?.let { "depuis le ${FrenchDates.weekdayDayMonth(it)}" }.orEmpty()
        AgendaDueGroup.TODAY -> FrenchDates.weekdayDayMonthYear(today)
        AgendaDueGroup.TOMORROW -> FrenchDates.weekdayDayMonthYear(today.plusDays(1))
        AgendaDueGroup.LATER -> "à partir du ${FrenchDates.weekdayDayMonth(today.plusDays(2))}"
        AgendaDueGroup.PAST -> "avant aujourd’hui"
    }
}
