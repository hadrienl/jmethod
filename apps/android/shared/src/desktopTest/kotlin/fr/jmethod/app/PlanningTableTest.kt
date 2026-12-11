package fr.jmethod.app

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import fr.jmethod.app.ui.planning.PlanningZoom
import fr.jmethod.app.ui.planning.PlanningZoomControl
import fr.jmethod.app.ui.planning.planningZoomGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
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
import androidx.compose.ui.unit.Density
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
import org.junit.Assert.assertTrue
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
                    val pull = remember { mutableFloatStateOf(0f) }
                    PlanningTableHeader(week, metrics, scroll, pull, {}) { opened += it }
                    PlanningTableBody(week, metrics, scroll, pull, { opened += it }, { opened += it.id })
                    // Onglet Emploi du temps : les cours Pronote, sans les J.
                    PlanningTableBody(week, metrics, scroll, pull, { opened += it }, { opened += it.id }, timetable = true)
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
            setContent { Column(Modifier.width(1000.dp)) { PlanningMonthTable(month, planningTableMetrics(1000.dp, 7), rememberScrollState(), remember { mutableFloatStateOf(0f) }, {}, true, { opened += it }, { opened += it }) } }
            onNodeWithContentDescription("lundi 30 novembre, J1 c").assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(0, onAllNodesWithContentDescription("lundi 30 novembre, J1 d").fetchSemanticsNodes().size)
            onNodeWithContentDescription("2 autres séances, lundi 30 novembre").assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf("c", "2026-11-30"), opened)
    }

    /** Barre des jours glissée à la souris : défile, puis change de période en bout de course. */
    @Test fun draggingTheDayBarScrollsThenChangesPeriod() {
        val moves = mutableListOf<Int>()
        val opened = mutableListOf<String>()
        lateinit var scroll: ScrollState
        runComposeUiTest {
            setContent {
                Column(Modifier.width(358.dp).testTag("bar")) {
                    scroll = rememberScrollState()
                    PlanningTableHeader(week, planningTableMetrics(358.dp, 7), scroll, remember { mutableFloatStateOf(0f) }, { moves += it }) { opened += it }
                }
            }
            fun drag(distance: Float) {
                onNodeWithTag("bar").performMouseInput {
                    moveTo(center); press()
                    repeat(20) { moveBy(Offset(distance / 20, 0f)) }
                    advanceEventTime(500)
                    moveBy(Offset.Zero); release()
                }
                waitForIdle()
            }
            drag(-150f)
            assertTrue("${scroll.value}", scroll.value in 100..160)
            assertEquals(emptyList<Int>(), moves)
            // Vers la droite : revient au début, sans changer de semaine.
            drag(170f)
            assertEquals(0, scroll.value)
            assertEquals(emptyList<Int>(), moves)
            drag(170f)
            assertEquals(listOf(-1), moves)
            repeat(3) { drag(-170f) }
            drag(-170f)
            assertEquals(1, moves.last())
        }
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun noStrayScrollAtAnyDensity() {
        for (density in listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 2.625f, 3f, 3.5f)) for (shown in listOf(week, week.take(1))) {
            lateinit var scroll: ScrollState
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(density)) {
                        Column(Modifier.requiredWidth(250.dp * shown.size)) {
                            scroll = rememberScrollState()
                            PlanningTableBody(shown, planningTableMetrics(250.dp * shown.size, shown.size), scroll, remember { mutableFloatStateOf(0f) }, {}, {})
                        }
                    }
                }
                waitForIdle()
            }
            assertEquals("densité $density, ${shown.size} jour(s)", 0, scroll.maxValue)
        }
    }

    @Test fun zoomStepsAndLimits() {
        assertEquals(listOf(1.2f, 0.8f, 1.2f, 1f, 2f, 0.8f), listOf(
            PlanningZoom.step(1f, 1), PlanningZoom.step(1f, -1), PlanningZoom.step(1.07f, 1), PlanningZoom.step(1.07f, -1), PlanningZoom.step(2f, 1), PlanningZoom.step(0.8f, -1),
        ))
        assertEquals(PlanningZoom.MAX, PlanningZoom.clamp(9f))
        var zoom = 0.8f
        val notches = List(6) { PlanningZoom.step(zoom, 1).also { zoom = it } }
        assertEquals(listOf(1f, 1.2f, 1.4f, 1.6f, 1.8f, 2f), notches)
    }

    @Test fun zoomButtonsWheelAndPinch() {
        var zoom by mutableStateOf(1f)
        runComposeUiTest {
            setContent {
                Column(Modifier.width(600.dp).height(200.dp).testTag("zone").planningZoomGestures({ zoom }) { zoom = it }) { PlanningZoomControl(zoom, { zoom = it }) }
            }
            onNodeWithContentDescription("Zoom avant").performClick()
            assertEquals(1.2f, zoom)
            onNodeWithContentDescription("Zoom, 120 %, revenir à 100 %").performClick()
            assertEquals(1f, zoom)
            onNodeWithContentDescription("Zoom arrière").performClick()
            assertEquals(0.8f, zoom)
            onNodeWithTag("zone").performMouseInput { scroll(-3f) }
            assertEquals("la molette seule ne zoome pas", 0.8f, zoom)
            onNodeWithTag("zone").performMultiModalInput { key { keyDown(Key.CtrlLeft) }; mouse { scroll(-3f) }; key { keyUp(Key.CtrlLeft) } }
            waitForIdle()
            assertEquals("Ctrl + molette", 1.02f, zoom, 0.02f)
            val before = zoom
            onNodeWithTag("zone").performMultiModalInput { key { keyDown(Key.CtrlLeft) }; mouse { repeat(60) { scroll(-0.02f) } }; key { keyUp(Key.CtrlLeft) } }
            waitForIdle()
            assertTrue("petits pas cumulés : $zoom", zoom > before + 0.05f)
            onNodeWithTag("zone").performTouchInput { pinch(percentOffset(0.45f, 0.8f), percentOffset(0.2f, 0.8f), percentOffset(0.55f, 0.8f), percentOffset(0.8f, 0.8f)) }
            assertTrue("pincement : $zoom", zoom > 1.2f)
        }
    }

    @Test fun weekShowsOnlyRevisionsAndTimetableOnlyLessons() {
        listOf(false, true).forEach { timetable ->
            runComposeUiTest {
                setContent {
                    Column(Modifier.width(1000.dp)) {
                        PlanningTableBody(week, planningTableMetrics(1000.dp, 7), rememberScrollState(), remember { mutableFloatStateOf(0f) }, {}, {}, timetable = timetable)
                    }
                }
                val tiles = onAllNodesWithContentDescription("lundi 30 novembre, J1 a").fetchSemanticsNodes().size
                val lessons = onAllNodesWithContentDescription("lundi 30 novembre, cours, ANGLAIS, de 08:00 à 09:00, salle B12").fetchSemanticsNodes().size
                assertEquals(if (timetable) 0 to 1 else 1 to 0, tiles to lessons)
            }
        }
    }
}
