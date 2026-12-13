package fr.jmethod.app.ui.today

import fr.jmethod.app.domain.SuccessSound
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.channels.BufferOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.jmethod.app.data.AppClock
import fr.jmethod.app.data.AppRepository
import fr.jmethod.app.domain.RevisionSession
import fr.jmethod.app.domain.ScorePreview
import fr.jmethod.app.domain.ScoreSubmission
import fr.jmethod.app.domain.TodayModel
import fr.jmethod.app.model.AppDocument
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TodayUiState(
    val document: AppDocument,
    val model: TodayModel,
    /** Fiche de séance ouverte (section 8 de `notebook-to-course.md`), depuis n’importe quel onglet. */
    val session: SessionSheetState? = null,
)

/** Page affichée dans la fiche de séance ; les documents s’y ouvrent aussi (état tenu par l’écran). */
sealed interface SessionPage {
    /** Fiche : en-tête, le cours, le cahier de textes, séances précédentes, « Faire le point ». */
    data object Main : SessionPage
    /** Autoévaluation (« Faire le point »). */
    data object Score : SessionPage
    /** Résultat de la validation et séance suivante du programme du soir. */
    data class Result(val title: String, val message: String, val warning: Boolean, val nextRevisionId: String) : SessionPage
}

data class SessionSheetState(
    val revisionId: String,
    val page: SessionPage = SessionPage.Main,
    /** Validation en cours : un second appui est ignoré. */
    val submitting: Boolean = false,
)

sealed interface TodayEvent {
    data class Toast(val title: String, val message: String, val warning: Boolean) : TodayEvent
    /** Petite pluie de confettis (autoévaluation nettement au-dessus du niveau attendu). */
    data object Confetti : TodayEvent
    /** Feu d’artifice : la dernière séance due de la soirée vient d’être faite. */
    data object Fireworks : TodayEvent
}

class TodayViewModel(
    private val repository: AppRepository,
    private val clock: AppClock,
) : ViewModel() {

    fun recordVisit() = updateWidget { repository.recordTodayVisit() }

    fun saveSelection(ids: List<String>) = updateWidget { repository.saveTodaySelection(ids) }

    fun saveLessonSummary(summary: fr.jmethod.app.model.LessonSummary) {
        viewModelScope.launch {
            try {
                repository.update { document ->
                    document.copy(lessonSummaries = document.lessonSummaries + (summary.lessonId to summary))
                }
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) {
                events.send(TodayEvent.Toast("Résumé non enregistré", "Réessaie dans un instant.", true))
            }
        }
    }

    private fun updateWidget(action: suspend () -> Unit) {
        viewModelScope.launch {
            try { action() }
            catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) {
                events.send(TodayEvent.Toast("Reprise non enregistrée", error.localizedMessage ?: "Réessaie dans un instant.", true))
            }
        }
    }

    /** Date réelle, recalculée toutes les 30 s tant que l’écran est actif (changement de jour). */
    private val todayFlow: Flow<String> = flow {
        var previous: String? = null
        while (true) {
            val date = clock.today().toString()
            if (date != previous) {
                // Un échec d’écriture ne fige pas l’écran : la date change quand même, le gel sera retenté.
                repository.tryOpenRevisionDay()
                recordVisit()
                previous = date
                emit(date)
            }
            delay(30_000)
        }
    }.distinctUntilChanged()

    private val sheet = MutableStateFlow<SessionSheetState?>(null)
    private val events = Channel<TodayEvent>(Channel.BUFFERED)
    val eventFlow: Flow<TodayEvent> = events.receiveAsFlow()
    private val soundEvents = MutableSharedFlow<SuccessSound>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val successSounds = soundEvents.asSharedFlow()

    val uiState: StateFlow<TodayUiState?> = combine(repository.document.filterNotNull(), todayFlow, sheet) { document, today, open ->
        TodayUiState(
            document = document,
            model = TodayModel.build(today, document.courses, document.revisions, document.subjects, document.pronoteEvents),
            session = open,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0), null)

    /** Ouvre la fiche d’une séance (Aujourd’hui, Planning, fiche d’un cours). */
    fun openSession(revisionId: String, page: SessionPage = SessionPage.Main) {
        sheet.value = SessionSheetState(revisionId, page)
    }

    /** « Faire le point » : la fiche s’ouvre directement sur l’autoévaluation (retour vers la fiche). */
    fun openScore(revisionId: String) = openSession(revisionId, SessionPage.Score)

    fun showPage(page: SessionPage) = sheet.update { current -> current?.takeIf { !it.submitting }?.copy(page = page) ?: current }

    fun closeSheets() {
        sheet.value = null
    }

    /**
     * Valide la séance de la fiche : date réelle de validation, replanification à partir du jour préparé.
     * S’il reste des séances dues ce soir, la fiche affiche le résultat et propose la suivante (8.2) ;
     * sinon elle se ferme (feu d’artifice si le programme vient d’être terminé).
     */
    fun submitScore(revisionId: String, score: Int?) {
        val open = sheet.value
        if (open == null || open.revisionId != revisionId || open.submitting) return
        sheet.value = open.copy(submitting = true)
        viewModelScope.launch {
            var outcome: ScoreSubmission.Outcome? = null
            var next: String? = null
            var sound: SuccessSound? = null
            try {
                repository.update { original ->
                    val document = fr.jmethod.app.domain.RevisionStreak.reconcile(original, clock.now(), openCurrent = true)
                    val result = ScoreSubmission.submit(
                        document.courses, document.revisions, document.settings, revisionId, score, clock.now(), AppClock.ZONE, document.programmes,
                    )
                    outcome = result
                    if (!result.ignored) {
                        val selection = document.todayWidgetVisit?.selection.orEmpty()
                        next = if (revisionId in selection) {
                            val due = fr.jmethod.app.domain.EveningProgramme.of(result.revisions, document.courses, result.today).due
                            fr.jmethod.app.domain.TodayWidgetState.orderedSelection(selection, due).firstOrNull()?.id
                        } else {
                            RevisionSession.nextInDisplayOrder(result.revisions, document.courses, document.subjects, result.today, revisionId)?.id
                        }
                    }
                    if (result.ignored) document else {
                        val streak = fr.jmethod.app.domain.RevisionStreak
                        val after = streak.releaseMovedByApp(document,
                            streak.completed(document.copy(revisions = result.revisions), revisionId, clock.now()), clock.now())
                        sound = SuccessSound.afterRevision(document, after, revisionId, result.today, result.celebrate)
                        after
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                sheet.update { active -> active?.takeIf { it.revisionId == revisionId }?.copy(submitting = false) ?: active }
                events.send(TodayEvent.Toast("Séance non enregistrée", error.localizedMessage ?: "Réessaie dans un instant.", true))
                return@launch
            }
            sound?.let(soundEvents::tryEmit)
            val done = outcome
            val toast = done?.toast
            val stillOpen = sheet.value?.revisionId == revisionId
            if (done == null || toast == null) {
                // Séance déjà validée ou disparue : retour à la fiche.
                if (stillOpen) sheet.value = SessionSheetState(revisionId)
                return@launch
            }
            val warning = toast.type == ScoreSubmission.ToastType.WARNING
            val following = next
            if (following != null && stillOpen) {
                sheet.value = SessionSheetState(revisionId, SessionPage.Result(toast.title, toast.message, warning, following))
                return@launch
            }
            if (stillOpen) sheet.value = null
            val settings = repository.current().settings
            val validated = done.revisions.firstOrNull { it.id == revisionId }
            val expected = validated?.let(fr.jmethod.app.domain.ExpectedLevel::of)
            val grade = validated?.score
            if (grade != null && expected != null && !done.celebrate &&
                ScorePreview.of(grade, settings.sensitivity, settings.emergencyThreshold, expected).confettiOnSubmit) events.send(TodayEvent.Confetti)
            if (done.celebrate) {
                events.send(TodayEvent.Fireworks)
                events.send(TodayEvent.Toast("Programme terminé", toast.message, warning))
            } else {
                events.send(TodayEvent.Toast(toast.title, toast.message, warning))
            }
        }
    }
}
