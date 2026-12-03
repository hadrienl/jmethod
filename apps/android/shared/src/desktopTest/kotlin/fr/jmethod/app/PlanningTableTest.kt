package fr.jmethod.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.jmethod.app.domain.FrenchDates
import fr.jmethod.app.domain.PlanningModel
import fr.jmethod.app.model.Course
import fr.jmethod.app.model.Phase
import fr.jmethod.app.model.PronoteEvent
import fr.jmethod.app.model.Revision
import fr.jmethod.app.model.RevisionStatus
import fr.jmethod.app.model.Subject
import fr.jmethod.app.ui.planning.PlanningMonthTable
import fr.jmethod.app.ui.planning.PlanningTableBody
import fr.jmethod.app.ui.planning.PlanningTableHeader
import fr.jmethod.app.ui.planning.planningTableMetrics
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Tableau du Planning (#32) : chaque J et chaque cours se touche et s’annonce, y compris sur écran étroit. */
@OptIn(ExperimentalTestApi::class)
class PlanningTableTest {
    private val subject = Subject("maths", "Mathématiques", "#38bdf8")
    private val monday = LocalDate.parse("2026-11-30")

    private fun tile(id: String, done: Boolean = false): PlanningModel.Tile {
        val course = Course("c$id", subject.id, "Chapitre", 1, "Cours $id", "2026-11-30", createdAt = "2026-11-30T08:00:00Z")
        val status = if (done) RevisionStatus.COMPLETED else RevisionStatus.PENDING
        val revision = Revision(id, course.id, 1, "J1", "2026-11-30", status = status, phase = Phase.ENCODAGE)
        return PlanningModel.Tile(revision, course, subject, id, subject.name, "J1", "Encodage · C1", course.title, "Chapitre", done, "", "J1 $id")
    }

    private fun event(id: String, cancelled: Boolean = false, end: String = "09:00") = PlanningModel.EventLine(
        PronoteEvent(id, "ANGLAIS", null, "2026-11-30", "08:00", end, "B12", "Prof", cancelled), id, "", null, null, canAddCourse = !cancelled,
    )

    private fun day(date: LocalDate, tiles: List<PlanningModel.Tile> = emptyList(), events: List<PlanningModel.EventLine> = emptyList()) = PlanningModel.Day(
        date.toString(), "", FrenchDates.weekdayDayMonth(date), "${tiles.size} séances", false, false, null, events, tiles, null,
    )

    private val week = (0L..6L).map { monday.plusDays(it) }.mapIndexed { index, date ->
        if (index == 0) day(date, listOf(tile("a"), tile("b", done = true)), listOf(event("e1"), event("e2", cancelled = true, end = ""))) else day(date)
    }

    @Test fun revisionsLessonsAndDaysAreActivable() = listOf(1000.dp, 358.dp).forEach { width: Dp ->
        val opened = mutableListOf<String>()
        runComposeUiTest {
            setContent {
                Column(Modifier.width(width)) {
                    val scroll = rememberScrollState()
                    val metrics = planningTableMetrics(width, 7)
                    PlanningTableHeader(week, metrics, scroll) { opened += it }
                    PlanningTableBody(week, metrics, scroll, { opened += it }, { opened += it.id })
                }
            }
            onNodeWithContentDescription("lundi 30 novembre, J1 a").assertHeightIsAtLeast(48.dp).performClick()
            onNodeWithContentDescription("lundi 30 novembre, J1 b").performClick()
            onNodeWithContentDescription("lundi 30 novembre, cours, ANGLAIS, de 08:00 à 09:00, salle B12").assertHeightIsAtLeast(44.dp).performClick()
            onNodeWithContentDescription("lundi 30 novembre, cours, ANGLAIS, 08:00, salle B12, annulé").performClick()
            onNodeWithContentDescription("Lundi 30 novembre, 2 séances").performClick()
            onNodeWithContentDescription("lundi 30 novembre, J1 a").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithContentDescription("Dimanche 6 décembre, 0 séances").performSemanticsAction(SemanticsActions.OnClick)
        }
        assertEquals("$width", listOf("a", "b", "e1", "e2", "2026-11-30", "a", "2026-12-06"), opened)
    }

    @Test fun monthShowsThreeRevisionsThenOpensTheDay() {
        val opened = mutableListOf<String>()
        val month = listOf(day(monday, ('a'..'e').map { tile("$it") })) + (1L..6L).map { day(monday.plusDays(it)) }
        runComposeUiTest {
            setContent { Column(Modifier.width(1000.dp)) { PlanningMonthTable(month, { opened += it }, { opened += it }) } }
            onNodeWithContentDescription("lundi 30 novembre, J1 c").performClick()
            assertEquals(0, onAllNodesWithContentDescription("lundi 30 novembre, J1 d").fetchSemanticsNodes().size)
            onNodeWithContentDescription("2 autres séances, lundi 30 novembre").performClick()
        }
        assertEquals(listOf("c", "2026-11-30"), opened)
    }
}
