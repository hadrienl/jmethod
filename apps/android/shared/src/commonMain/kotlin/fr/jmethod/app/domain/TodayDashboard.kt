package fr.jmethod.app.domain

import fr.jmethod.app.model.*
import java.time.LocalDate

/** Statistiques locales de la période ; les notes scolaires restent une source séparée. */
object TodayDashboard {
    data class Point(val day: String, val value: Double)
    /** [grade] : moyenne Pronote (sur 20) des matières Pronote rattachées à [subject]. */
    data class Row(val subject: Subject, val average: Int?, val completed: Int, val grade: Double? = null)
    data class Summary(val average: Int?, val completed: Int, val planned: Int, val points: List<Point>, val subjects: List<Row>)
    fun recordUsage(days: List<String>, today: String): List<String> = (days + today)
        .filter { it.length == 10 && runCatching { LocalDate.parse(it) }.isSuccess }.distinct().sorted()
    fun usageCount(days: List<String>) = days.filter { it.length == 10 && runCatching { LocalDate.parse(it) }.isSuccess }.distinct().size
    fun build(document: AppDocument, today: String, days: Int): Summary {
        val first = LocalDate.parse(today).minusDays((days.coerceAtLeast(1) - 1).toLong()).toString()
        fun within(date: String?) = date != null && date >= first && date <= today && date.length == 10 && runCatching { LocalDate.parse(date) }.isSuccess
        val courseIds = document.courses.mapTo(mutableSetOf()) { it.id }
        val valid = document.revisions.filter { it.courseId in courseIds }
        val completed = valid.filter { it.status == RevisionStatus.COMPLETED && within(it.completedDate) }
        val scored = completed.filter { it.score in 0..100 && it.nominalOffsetDays != 0 && !it.stepLabel.equals("J0", true) && ExpectedLevel.of(it) != null }
        fun mean(revisions: List<Revision>): Int? = if (revisions.isEmpty()) null else jsRound(revisions.sumOf { it.score!! }.toDouble() / revisions.size)
        val pending = valid.count { it.status != RevisionStatus.COMPLETED && within(it.scheduledDate) }
        val grades = subjectGrades(document.schoolGrades, document.subjects)
        val rows = document.subjects.mapNotNull { subject ->
            val ids = document.courses.filter { it.subjectId == subject.id }.mapTo(mutableSetOf()) { it.id }
            if (ids.isEmpty()) null else Row(subject, mean(scored.filter { it.courseId in ids }), completed.count { it.courseId in ids }, grades[subject.id])
        }
        return Summary(mean(scored), completed.size, completed.size + pending,
            scored.groupBy { it.completedDate!! }.toSortedMap().map { (day, rows) -> Point(day, rows.sumOf { it.score!! }.toDouble() / rows.size) }, rows)
    }

    /**
     * Moyenne Pronote sur 20 par matière de l’app. Plusieurs matières Pronote peuvent se rattacher
     * à la même (Histoire-géographie et EMC, par exemple) : on fait alors la moyenne de leurs moyennes.
     */
    fun subjectGrades(grades: SchoolGrades?, subjects: List<Subject>): Map<String, Double> {
        if (grades == null) return emptyMap()
        val matched = mutableMapOf<String, MutableList<Double>>()
        for (row in grades.subjects) {
            val value = row.value?.takeIf { it.isFinite() && it in 0.0..20.0 } ?: continue
            val subject = SubjectMatcher.match(row.subject, subjects) ?: continue
            matched.getOrPut(subject.id) { mutableListOf() } += value
        }
        return matched.mapValues { (_, values) -> values.sum() / values.size }
    }
}
