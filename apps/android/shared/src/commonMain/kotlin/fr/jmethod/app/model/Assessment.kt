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
