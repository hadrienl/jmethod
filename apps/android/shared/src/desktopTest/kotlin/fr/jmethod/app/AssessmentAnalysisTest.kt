package fr.jmethod.app

import fr.jmethod.app.model.*
import fr.jmethod.app.ui.analysis.lessonReminder
import fr.jmethod.app.domain.AssessmentAnalysis
import fr.jmethod.app.domain.PracticeAssessment
import fr.jmethod.app.documents.PdfText
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class AssessmentAnalysisTest {
    @Test
    fun equivalentFractionsAndUnpairedExercisesAreNotErrors() {
        val copy = listOf(listOf("Exercice 1", "3/4"), listOf("Exercice 2", "1. 1/5", "2. 20 %", "3. Réponse : Oui", "Exercice 3", "0"))
        val correction = listOf(listOf("Exercice 1", "0,75", "Exercice 2", "1. 3/5", "2. 0,2", "3. Réponse : Non"))
        val review = AssessmentAnalysis.compare(copy, correction)
        assertEquals(3, review.compared)
        assertEquals(listOf(
            AssessmentFinding("Exercice 2 · 1", "1/5", "3/5", 2, 1, true),
            AssessmentFinding("Exercice 2 · 3", "Oui", "Non", 2, 1, false),
        ), review.findings)
    }

    @Test
    fun duplicateAnswersAreNotTreatedAsConfirmedMistakes() {
        val copy = listOf(listOf("1. 23", "1. 41", "2. 12"))
        val correction = listOf(listOf("1. 37", "2. 12"))
        val result = AssessmentAnalysis.compare(copy, correction)
        assertEquals(1, result.compared)
        assertTrue(result.findings.isEmpty())
    }

    @Test
    fun generatesNewMathProblemsAndQuestionsBasedOnCourseDefinitions() {
        val first = PracticeAssessment.generate("Mathématiques", "Les fractions", "", emptyList(), Random(1))
        val second = PracticeAssessment.generate("Mathématiques", "Les fractions", "", emptyList(), Random(2))
        assertEquals(3, first.size)
        assertTrue(first != second)
        val science = PracticeAssessment.generate("SVT", "Nutrition", "Photosynthèse", listOf(
            "Respiration : consommation de dioxygène par une cellule",
            "Photosynthèse : fabrication de matière organique grâce à la lumière",
        ), Random(1))
        assertEquals("Photosynthèse", science.first().answer)
        assertTrue(science.first().prompt.contains("matière organique"))
    }

    @Test
    fun readsTheAnswerOnTheSecondPdfPage() {
        fun pdf(answer: String): ByteArray = PDDocument().use { document ->
            listOf(listOf("Exercice 1", "3/4"), listOf("Exercice 2", answer)).forEach { lines ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 14f)
                    stream.setLeading(20f)
                    stream.newLineAtOffset(25f, 740f)
                    lines.forEach { line -> stream.showText(line); stream.newLine() }
                    stream.endText()
                }
            }
            ByteArrayOutputStream().also(document::save).toByteArray()
        }
        val result = AssessmentAnalysis.compare(PdfText.assessmentPages(pdf("2/5"), 12), PdfText.assessmentPages(pdf("1/5"), 12))
        assertEquals(2, result.compared)
        assertEquals(2, result.findings.single().copyPage)
        assertEquals(2, result.findings.single().correctionPage)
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
