package fr.jmethod.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import fr.jmethod.app.ui.today.ScoreSlider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Curseur vide : le premier geste choisit la note visée, jamais 0 par accident. */
@OptIn(ExperimentalTestApi::class)
class ScoreSliderTest {
    private fun after(start: Int? = null, gesture: SemanticsNodeInteraction.() -> Unit): Int? {
        var score by mutableStateOf(start)
        runComposeUiTest {
            setContent { Column(Modifier.width(400.dp)) { ScoreSlider({ score }, 70, { score = it }, "curseur") } }
            onNodeWithContentDescription("curseur").gesture()
            waitForIdle()
        }
        return score
    }

    @Test fun firstTapChoosesTheTouchedScore() {
        for (start in listOf(null, 10)) {
            val tap = after(start) { performTouchInput { click(percentOffset(0.7f, 0.5f)) } }
            val mouse = after(start) { performMouseInput { click(percentOffset(0.7f, 0.5f)) } }
            assertTrue("toucher depuis $start : $tap", tap in 68..72)
            assertTrue("souris depuis $start : $mouse", mouse in 68..72)
        }
    }

    @Test fun firstDragChoosesTheReleasedScore() {
        val score = after { performTouchInput { down(percentOffset(0.1f, 0.5f)); repeat(10) { moveBy(Offset(width * 0.06f, 0f)) }; up() } }
        assertTrue("glisser : $score", score in 60..72)
    }

    @Test fun screenReaderChoosesTheAnnouncedScore() =
        assertEquals(60, after { performSemanticsAction(SemanticsActions.SetProgress) { it(60f) } })

    /** Au centre du bouton à 0 : la valeur ne bouge pas, le choix est quand même pris. */
    @Test fun leftEndChoosesZero() =
        assertEquals(0, after { performTouchInput { click(percentOffset(0.0275f, 0.5f)) } })
}
