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
import androidx.compose.ui.test.swipeLeft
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
import fr.jmethod.app.ui.components.LocalScreenGutter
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
import kotlinx.coroutines.test.StandardTestDispatcher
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
    private val week = LocalDate.parse("2026-12-03")

    private fun planning(content: Dp = 1040.dp, window: Dp = 1280.dp, top: Dp = 0.dp, density: Float = 1f, height: Dp = 600.dp, gutter: Dp = 0.dp, block: DesktopComposeUiTest.() -> Unit) {
        seed()
        width = content
        // Répartiteur différé, comme l’app : les effets passent après la mise en page.
        runDesktopComposeUiTest((1800 * density).toInt(), (900 * density).toInt(), effectContext = StandardTestDispatcher()) {
            setContent {
                val state by viewModel.uiState.collectAsState()
                CompositionLocalProvider(
                    LocalDensity provides Density(density), LocalPlatform provides platform,
                    LocalWindowLayout provides WindowLayout(window, 820.dp), LocalContentWidth provides width, LocalScreenGutter provides gutter,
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

    /** En pixels : les bornes en dp suivent la densité zoomée du nœud. */
    private fun DesktopComposeUiTest.left(label: String): Float = day(label).fetchSemanticsNode().positionInRoot.x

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

    /** Au bout à droite, dézoomer garde dimanche à l’écran. */
    @Test fun zoomingOutKeepsTheCentre() = planning {
        viewModel.setZoom(2f)
        waitForIdle()
        repeat(6) { day("Jeudi 3 décembre").performTouchInput { swipeLeft(centerX, centerX - 90f, 200) }; waitForIdle() }
        val end = left("Dimanche 6 décembre")
        assertTrue("dimanche à $end", end < 760f)
        // Au bout du tableau, le bord droit reste celui de l’écran : dimanche ne sort jamais.
        for (zoom in listOf(1.8f, 1.4f)) {
            viewModel.setZoom(zoom)
            waitForIdle()
            val sunday = day("Dimanche 6 décembre").fetchSemanticsNode()
            assertEquals("zoom $zoom", 1023f, sunday.positionInRoot.x + sunday.size.width, 4f)
        }
        // Loin des bords, le milieu de jeudi (au centre de l’écran à 100 %) y reste.
        viewModel.setZoom(1f)
        waitForIdle()
        for (zoom in listOf(1.6f, 2f, 1.2f)) {
            viewModel.setZoom(zoom)
            waitForIdle()
            val thursday = day("Jeudi 3 décembre").fetchSemanticsNode()
            assertEquals("zoom $zoom", 520f, thursday.positionInRoot.x + thursday.size.width / 2f, 6f)
        }
        assertEquals(week, viewModel.uiState.value!!.selection.date)
    }

    /** Le jour ouvert ne retient plus le tableau une fois le volet refermé. */
    @Test fun openedDayIsForgotten() = planning {
        viewModel.setZoom(2f)
        waitForIdle()
        day("jeudi 3 décembre, ").performClick()
        mainClock.advanceTimeBy(1_500)
        waitForIdle()
        repeat(6) { day("Jeudi 3 décembre").performTouchInput { swipeLeft(centerX, centerX - 90f, 200) }; waitForIdle() }
        val before = left("Dimanche 6 décembre")
        assertTrue("dimanche à $before", before < 760f)
        width = 1030.dp
        waitForIdle()
        // Recentré et colonnes un peu plus étroites : quelques pixels, pas un retour au jeudi.
        assertEquals(before, left("Dimanche 6 décembre"), 25f)
    }

    /** Très grande fenêtre de largeur impaire : pas de barre de défilement pour un pixel. */
    @Test fun oddWideWindowFits() = planning(1681.dp, 1761.dp, gutter = 120.5.dp) {
        val sunday = day("Dimanche 6 décembre").getUnclippedBoundsInRoot()
        val monday = day("Lundi 30 novembre").getUnclippedBoundsInRoot()
        onNodeWithContentDescription("Zoom avant").assertIsDisplayed()
        assertTrue("${monday.left} – ${sunday.right}", sunday.right - monday.left <= 1681.dp - 121.dp * 2 - 34.dp)
    }
}
