package fr.jmethod.desktop

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import fr.jmethod.app.AppContainer
import fr.jmethod.app.model.AppDocument
import fr.jmethod.app.model.Course
import fr.jmethod.app.model.DEFAULT_SUBJECTS
import fr.jmethod.app.pronote.FileThrottle
import fr.jmethod.app.pronote.MemoryVault
import fr.jmethod.app.pronote.NoSecretStore
import fr.jmethod.app.pronote.SecretLoginStore
import fr.jmethod.app.ui.analysis.AnalysisScreen
import fr.jmethod.app.ui.platform.LocalPlatform
import fr.jmethod.app.ui.theme.JMethodTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class PracticeFlowTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun generatesACompletePaperFromAPercentageLessonInAGenericChapter() = runDesktopComposeUiTest(width = 1100, height = 900) {
        val root = folder.root
        val cache = root.resolve("cache")
        val container = AppContainer(root, cache, MemoryVault(), SecretLoginStore(NoSecretStore), FileThrottle(root.resolve("throttle")), null)
        val maths = DEFAULT_SUBJECTS.first { it.id == "maths" }
        val document = AppDocument(
            subjects = listOf(maths),
            courses = listOf(Course("course", maths.id, "Chapitre 2", 1, "Calculer des pourcentages", "2026-12-14",
                createdAt = "2026-12-14T12:00:00Z")),
        )
        setContent {
            CompositionLocalProvider(LocalPlatform provides DesktopPlatform({ null }, cache)) {
                JMethodTheme { AnalysisScreen(document, "2026-12-15", container, PaddingValues()) }
            }
        }
        onNodeWithText("Générer un contrôle blanc").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasText("25 min · Barème sur 20 points")).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("Exercice 1 · Calculer une proportion · 5 pts").assertIsDisplayed()
        onNodeWithText("Voir le corrigé").performClick()
        onAllNodesWithText("pour 100", substring = true).onFirst().assertIsDisplayed()
        onNodeWithText("Équations").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasText("Exercice 3 · Mettre un problème en équation · 8 pts")).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("Voir le corrigé").assertIsDisplayed()
    }
}
