package fr.jmethod.app.ui.planning

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.tabular
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** Zoom des cases du Planning (#32) : 80 à 200 %, par pas de 20 % aux boutons. */
internal object PlanningZoom {
    const val MIN = 0.8f
    const val MAX = 2f
    private const val STEP = 0.2f

    /** Arrondi au centième : un pincement ne laisse pas de résidu invisible. */
    fun clamp(zoom: Float): Float = (zoom * 100).roundToInt().div(100f).coerceIn(MIN, MAX)

    /** Cran suivant ou précédent, même depuis une valeur intermédiaire (pincement, molette). */
    fun step(zoom: Float, direction: Int): Float {
        val notch = (zoom / STEP * 100).roundToInt() / 100f
        return clamp((if (direction > 0) floor(notch) + 1 else ceil(notch) - 1) * STEP)
    }
}

@Composable
internal fun PlanningZoomControl(zoom: Float, onZoom: (Float) -> Unit, modifier: Modifier = Modifier) {
    val percent = (zoom * 100).roundToInt()
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.clip(shape).background(Color.White).border(1.dp, JColors.Slate200, shape), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { onZoom(PlanningZoom.step(zoom, -1)) }, enabled = zoom > PlanningZoom.MIN,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Zoom arrière" },
        ) { Text("−", style = MaterialTheme.typography.titleLarge) }
        TextButton(
            onClick = { onZoom(1f) }, contentPadding = PaddingValues(0.dp),
            modifier = Modifier.widthIn(min = 60.dp).heightIn(min = 48.dp).semantics { contentDescription = "Zoom, $percent %, revenir à 100 %" },
        ) { Text("$percent %", style = MaterialTheme.typography.labelLarge.tabular(), fontWeight = FontWeight.SemiBold, color = JColors.Violet800) }
        IconButton(
            onClick = { onZoom(PlanningZoom.step(zoom, 1)) }, enabled = zoom < PlanningZoom.MAX,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Zoom avant" },
        ) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}

/** Pincement à deux doigts, ou Ctrl/Cmd + molette à l’ordinateur. Pris avant le défilement. */
internal fun Modifier.planningZoomGestures(zoom: Float, onZoom: (Float) -> Unit): Modifier = composed {
    val current by rememberUpdatedState(zoom)
    val apply by rememberUpdatedState(onZoom)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll) continue
                val keys = event.keyboardModifiers
                if (!keys.isCtrlPressed && !keys.isMetaPressed) continue
                val delta = event.changes.sumOf { it.scrollDelta.y.toDouble() }.toFloat()
                event.changes.forEach { it.consume() }
                if (delta != 0f) apply(PlanningZoom.clamp(current * exp(-delta.coerceIn(-3f, 3f) * 0.08f)))
            }
        }
    }.pointerInput(Unit) {
        awaitEachGesture {
            // Valeur fine du pincement : l’arrondi ne doit pas annuler les petits mouvements.
            var fine: Float? = null
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    val next = ((fine ?: current) * event.calculateZoom()).coerceIn(PlanningZoom.MIN, PlanningZoom.MAX)
                    fine = next
                    apply(PlanningZoom.clamp(next))
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * Barre des jours : la glisser (doigt ou souris maintenue) fait défiler les colonnes. En bout de course,
 * tirer franchement puis relâcher passe à la période voisine (`onMove(1)` vers la gauche : la suivante).
 */
internal fun Modifier.dragDays(horizontal: ScrollState, pull: MutableFloatState, onMove: (Int) -> Unit): Modifier = composed {
    val threshold = with(LocalDensity.current) { PullThreshold.toPx() }
    val fling = ScrollableDefaults.flingBehavior()
    val scope = rememberCoroutineScope()
    val state = rememberDraggableState { delta ->
        if (pull.floatValue == 0f) {
            pull.floatValue = delta + horizontal.dispatchRawDelta(-delta)
            if (abs(pull.floatValue) < 0.01f) pull.floatValue = 0f
        } else {
            val next = pull.floatValue + delta
            // Retour en arrière : le défilement reprend dès que la traction est annulée.
            pull.floatValue = if ((next > 0) != (pull.floatValue > 0)) 0f else next
        }
    }
    pointerHoverIcon(PointerIcon.Hand).draggable(
        state, Orientation.Horizontal,
        onDragStopped = { velocity ->
            val pulled = pull.floatValue
            pull.floatValue = 0f
            if (abs(pulled) >= threshold) onMove(if (pulled < 0) 1 else -1)
            else if (pulled == 0f && horizontal.maxValue in 1 until Int.MAX_VALUE) scope.launch { horizontal.scroll { with(fling) { performFling(-velocity) } } }
        },
    )
}

/** Léger suivi du geste en bout de course. */
internal fun Modifier.followPull(pull: MutableFloatState): Modifier = graphicsLayer {
    val limit = PullThreshold.toPx()
    translationX = pull.floatValue.coerceIn(-limit, limit) * 0.4f
}

private val PullThreshold = 96.dp
