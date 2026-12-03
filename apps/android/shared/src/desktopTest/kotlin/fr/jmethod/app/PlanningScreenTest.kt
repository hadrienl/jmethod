package fr.jmethod.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import fr.jmethod.app.data.AppClock
import fr.jmethod.app.data.AppDocumentStore
import fr.jmethod.app.data.AppRepository
import fr.jmethod.app.model.Course
import fr.jmethod.app.model.Phase
import fr.jmethod.app.model.Revision
import fr.jmethod.app.model.RevisionStatus
import fr.jmethod.app.ui.components.LocalContentWidth
import fr.jmethod.app.ui.components.LocalWindowLayout
import fr.jmethod.app.ui.components.WindowLayout
import fr.jmethod.app.ui.planning.PlanningScreen
import fr.jmethod.app.ui.planning.PlanningViewModel
import fr.jmethod.app.ui.platform.LocalPlatform
import fr.jmethod.app.ui.platform.PlatformServices
import fr.jmethod.app.ui.theme.JMethodTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate

/** Planning complet (#32) : en-tête collant, zoom, volet, barre des jours et retour en semaine. */
@OptIn(ExperimentalTestApi::class)
class PlanningScreenTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir: File = Files.createTempDirectory("jm-planning").toFile()
    private val repository = AppRepository(AppDocumentStore(File(dir, "data.json")), scope, Dispatchers.Unconfined)
    private val viewModel = PlanningViewModel(repository, AppClock { Instant.parse("2026-12-03T11:00:00Z") })
    private val platform = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlatformServices::class.java)) { proxy, method, args ->
        when (method.name) {
            "isDesktop" -> true
            "equals" -> proxy === args[0]
            "hashCode" -> 1
            else -> error(method.name)
        }
    } as PlatformServices

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun seed() = runBlocking {
        repository.document.value ?: repository.current()
        repository.update { document ->
            val dates = listOf("2026-11-30") + List(8) { "2026-12-03" } + "2026-12-06"
            document.copy(
                courses = dates.mapIndexed { i, date -> Course("c$i", document.subjects.first().id, "Chapitre", i + 1, "Cours $i", date, createdAt = "2026-11-01T08:00:00Z") },
                revisions = dates.mapIndexed { i, date -> Revision("r$i", "c$i", 1, "J1", date, status = RevisionStatus.PENDING, phase = Phase.ENCODAGE) },
            )
        }
    }

    private var width by mutableStateOf(1040.dp)

    private fun planning(content: Dp = 1040.dp, window: Dp = 1280.dp, top: Dp = 0.dp, density: Float = 1f, height: Dp = 600.dp, block: DesktopComposeUiTest.() -> Unit) {
        seed()
        width = content
        runDesktopComposeUiTest((1300 * density).toInt(), (900 * density).toInt()) {
            setContent {
                val state by viewModel.uiState.collectAsState()
                CompositionLocalProvider(
                    LocalDensity provides Density(density), LocalPlatform provides platform,
                    LocalWindowLayout provides WindowLayout(window, 820.dp), LocalContentWidth provides width,
                ) {
                    JMethodTheme {
                        Box(Modifier.size(width, height)) {
                            state?.let { PlanningScreen(it, viewModel, PaddingValues(top = top), {}, {}, {}) }
                        }
                    }
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Semaine").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            block()
        }
    }

    private fun DesktopComposeUiTest.day(label: String): SemanticsNodeInteraction = onAllNodesWithContentDescription(label, substring = true).onFirst()

    @Test fun stickyHeaderStaysBelowTheBanner() = planning(top = 64.dp, height = 420.dp) {
        onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(3)
        waitForIdle()
        val bounds = day("Jeudi 3 décembre").getUnclippedBoundsInRoot()
        assertTrue("en-tête à ${bounds.top}", bounds.top >= 64.dp && bounds.top < 72.dp)
    }

    @Test fun dayColumnKeepsTheScreenWidthWhenZoomed() = planning(390.dp, 390.dp) {
        onNodeWithText("Jour").performClick()
        viewModel.setZoom(2f)
        waitForIdle()
        val bounds = day("Jeudi 3 décembre").getUnclippedBoundsInRoot()
        assertTrue("colonne de ${bounds.width}", bounds.width <= 358.dp)
        day("Jeudi 3 décembre, 8 séances").assertIsDisplayed()
        onNodeWithContentDescription("Période suivante").performClick()
        waitForIdle()
        onNodeWithText("Aucune séance prévue.").assertIsDisplayed()
    }

    @Test fun openingARevisionKeepsTheMonthTable() = planning {
        onNodeWithText("Mois").performClick()
        waitForIdle()
        day("dimanche 6 décembre, ").performClick()
        width = 579.dp
        waitForIdle()
        onNodeWithContentDescription("Zoom avant").assertIsDisplayed()
        day("dimanche 6 décembre, ").assertIsDisplayed()
    }

    @Test fun openedRevisionStaysVisibleInTheWeek() = planning {
        day("dimanche 6 décembre, ").performClick()
        width = 579.dp
        waitForIdle()
        val bounds = day("dimanche 6 décembre, ").getUnclippedBoundsInRoot()
        assertTrue("$bounds", bounds.left >= 0.dp && bounds.right <= 579.dp)
    }

    @Test fun pullThresholdIgnoresTheZoom() {
        val dates = mutableListOf<LocalDate>()
        for (zoom in listOf(0.8f, 1f)) for (distance in listOf(88f, 118f)) {
            viewModel.goToToday()
            planning {
                viewModel.setZoom(zoom)
                waitForIdle()
                day("Jeudi 3 décembre").performMouseInput { moveTo(center); press(); repeat(10) { moveBy(Offset(distance / 10, 0f)) }; advanceEventTime(300); release() }
                waitForIdle()
                dates += viewModel.uiState.value!!.selection.date
            }
        }
        val stay = LocalDate.parse("2026-12-03")
        assertEquals(listOf(stay, stay.minusWeeks(1), stay, stay.minusWeeks(1)), dates)
    }

    @Test fun secondFingerCancelsThePull() = planning {
        day("Jeudi 3 décembre").performTouchInput {
            down(0, center)
            repeat(10) { moveBy(0, Offset(20f, 0f)) }
            down(1, center + Offset(-60f, 0f))
            moveBy(1, Offset(-10f, 0f))
            up(1)
            up(0)
        }
        waitForIdle()
        assertEquals(LocalDate.parse("2026-12-03"), viewModel.uiState.value!!.selection.date)
    }

    @Test fun aSlightMouseMoveStillOpensTheDay() = planning {
        day("Mercredi 2 décembre").performMouseInput { moveTo(center); press(); moveBy(Offset(3f, 0f)); release() }
        waitForIdle()
        onNodeWithText("Mercredi 2 décembre 2026").assertIsDisplayed()
    }

    @Test fun backToTheWeekShowsTheChosenDay() = planning(390.dp, 390.dp) {
        viewModel.openDay(LocalDate.parse("2026-11-30"))
        waitForIdle()
        onNodeWithText("Semaine").performClick()
        waitForIdle()
        assertTrue(day("Lundi 30 novembre").getUnclippedBoundsInRoot().left >= 0.dp)
    }
}
