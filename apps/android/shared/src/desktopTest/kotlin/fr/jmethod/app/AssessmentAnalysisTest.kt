package fr.jmethod.app

import fr.jmethod.app.model.*
import fr.jmethod.app.ui.analysis.lessonReminder
import fr.jmethod.app.ui.analysis.numericDifferences
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

class AssessmentAnalysisTest {
    @Test
    fun equivalentFractionsAndUnpairedExercisesAreNotErrors() {
        val copy = "Exercice 1\nRéponse : 3/4\nExercice 2\nRéponse : 1/5\nExercice 3\nRéponse : 0"
        val correction = "Exercice 1\nRéponse : 0,75\nExercice 2\nRéponse : 3/5"
        assertEquals(listOf("Exercice 2 · résultat numérique différent de la correction, à vérifier page 1."), numericDifferences(copy, correction))
    }

    @Test
    fun phaseReminderRequiresTwoAssessmentsFromTheSameTeacher() {
        val lesson = PronoteEvent("next", "Maths", "math", "2026-12-15", "10:00", "11:00",
            teacher = "Mme Laurent", isCancelled = false)
        val summary = LessonSummary("previous", "2026-12-14", "math", "Mme Laurent", "Fractions",
            nextLessonPhase = LessonPhase.START)
        val doc = CourseDocument("doc", "copy.pdf", "application/pdf", 1, "documents/example.pdf")
        fun assessment(id: String, teacher: String) = Assessment(id, "math", teacher, "Fractions", "2026-11-20", doc, doc,
            listOf(AssessmentObservation("Exercice 1", "Comparer les fractions", 1, 1, taughtPhase = LessonPhase.START)))
        val document = AppDocument(
            pronoteEvents = listOf(lesson), lessonSummaries = mapOf(summary.lessonId to summary),
            assessments = listOf(assessment("one", "Mme Laurent"), assessment("two", "M. Martin")),
        )
        assertNull(lessonReminder(document, lesson, "2026-12-14"))
        assertNotNull(lessonReminder(document.copy(assessments = document.assessments + assessment("three", "Mme Laurent")), lesson, "2026-12-14"))
    }
}
