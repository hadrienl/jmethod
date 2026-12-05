package fr.jmethod.app.model

import kotlinx.serialization.Serializable

/** Lecture Pronote d’un élève et d’une période. Les moyennes publiées ne sont jamais recalculées. */
@Serializable data class SchoolMark(val id: String, val subject: String, val date: String, val value: Double?, val outOf: Double?, val coefficient: Double?, val description: String, val bonus: Boolean, val optional: Boolean)
@Serializable data class SchoolSubjectAverage(val id: String, val subject: String, val value: Double?)
@Serializable data class SchoolAveragePoint(val day: String, val value: Double)
@Serializable data class SchoolGrades(val scope: String = "", val periodId: String, val period: String, val readAt: String, val average: Double?, val marks: List<SchoolMark>, val subjects: List<SchoolSubjectAverage>, val history: List<SchoolAveragePoint> = emptyList()) {
    fun retainingHistory(previous: SchoolGrades?): SchoolGrades {
        val old = previous?.takeIf { it.scope == scope && it.periodId == periodId }?.history.orEmpty()
        val day = runCatching { java.time.Instant.parse(readAt).atZone(fr.jmethod.app.data.AppClock.ZONE).toLocalDate().toString() }.getOrElse { readAt.take(10) }
        val points = if (average == null) old else old.filter { it.day != day } + SchoolAveragePoint(day, average)
        return copy(history = points.distinctBy { it.day }.sortedBy { it.day }.takeLast(60))
    }
}
