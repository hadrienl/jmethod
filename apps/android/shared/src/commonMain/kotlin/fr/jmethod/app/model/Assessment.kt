package fr.jmethod.app.model

import kotlinx.serialization.Serializable

@Serializable
data class LessonSummary(
    val lessonId: String,
    val date: String,
    val subjectId: String,
    val teacher: String?,
    val notes: String,
    val assessmentHint: String = "",
    val assessmentDate: String? = null,
    val nextLessonPhase: LessonPhase? = null,
)

@Serializable
data class Assessment(
    val id: String,
    val subjectId: String,
    val teacher: String,
    val title: String,
    val date: String,
    val copy: CourseDocument,
    val correction: CourseDocument,
    val observations: List<AssessmentObservation> = emptyList(),
    val automaticReview: AssessmentAutomaticReview? = null,
)

@Serializable
data class AssessmentAutomaticReview(
    val compared: Int,
    val unreadable: Boolean,
    val findings: List<AssessmentFinding>,
    val partial: Boolean = false,
)

@Serializable
data class AssessmentFinding(
    val exercise: String,
    val student: String,
    val expected: String,
    val copyPage: Int,
    val correctionPage: Int,
    val verified: Boolean,
)

@Serializable
data class AssessmentObservation(
    val exercise: String,
    val error: String,
    val copyPage: Int,
    val correctionPage: Int,
    val format: String = "",
    val taughtPhase: LessonPhase? = null,
)


@Serializable
enum class LessonPhase(val label: String) {
    START("Début de séquence"),
    MIDDLE("Milieu de séquence"),
    END("Fin de séquence"),
}
