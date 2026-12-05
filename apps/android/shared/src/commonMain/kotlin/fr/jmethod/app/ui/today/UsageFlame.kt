package fr.jmethod.app.ui.today

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.jmethod.app.ui.platform.animationsEnabled
import kotlin.math.sin

@Composable
internal fun UsageFlame(days: Int) {
    var enlarged by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.size(56.dp, 68.dp).testTag("today-usage-flame").clickable(onClickLabel = "Agrandir la flamme", role = Role.Button) { enlarged = true }
        .semantics(mergeDescendants = true) {}) {
        NativeFire(days, false)
    }
    if (enlarged) Dialog(onDismissRequest = { enlarged = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.widthIn(max = 400.dp).fillMaxWidth().heightIn(min = 330.dp, max = 480.dp).padding(24.dp)) {
            NativeFire(days, true, Modifier.align(Alignment.Center).size(280.dp, 350.dp))
            IconButton(onClick = { enlarged = false }, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Default.Close, contentDescription = "Fermer la flamme", tint = Color.White)
            }
        }
    }
}

@Composable
private fun NativeFire(days: Int, large: Boolean, modifier: Modifier = Modifier.fillMaxSize()) {
    val time = remember { mutableDoubleStateOf(0.0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val animate = animationsEnabled()
    LaunchedEffect(lifecycleState, animate) {
        if (animate && lifecycleState.isAtLeast(Lifecycle.State.STARTED)) while (true) {
            withInfiniteAnimationFrameNanos { time.doubleValue = (it / 1_000_000_000.0) % 600.0 }
        }
    }
    val paths = remember { List(3) { Path() } }
    BoxWithConstraints(modifier.clearAndSetSemantics { contentDescription = "$days jour${if (days > 1) "s" else ""} d’utilisation" }) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.doubleValue
            val sway = (sin(t * 2.15) * 3.2 + sin(t * 3.47) * .9).toFloat()
            val lift = (sin(t * 2.15 + .7) * 3.5).toFloat()
            val side = (sin(t * 2.8 + 1.6) * 2.8).toFloat()
            val a = paths[0].apply {
                reset(); moveTo(80f,184f); cubicTo(38f,184f,19f,157f,23f,126f)
                cubicTo(28f,92f,63+sway,70f,80+sway,25+lift); cubicTo(113+sway,50f,122f,73f,116f,111f)
                lineTo(132+side,85-lift*.5f); cubicTo(157f,111f,162f,150f,138f,172f); cubicTo(123f,185f,102f,188f,80f,184f); close()
            }
            val b = paths[1].apply {
                reset(); moveTo(80f,185f); cubicTo(46f,185f,29f,159f,34f,134f)
                cubicTo(39f,106f,66+sway*.8f,86f,82+sway*.8f,51+lift*.8f); cubicTo(106+sway*.6f,73f,112f,94f,109f,122f)
                lineTo(126+side*.8f,102-lift*.4f); cubicTo(145f,124f,146f,154f,126f,173f); cubicTo(113f,184f,97f,187f,80f,185f); close()
            }
            val c = paths[2].apply {
                reset(); moveTo(80f,185f); cubicTo(55f,185f,41f,166f,45f,144f)
                cubicTo(49f,121f,70+sway*.6f,104f,82+sway*.6f,78+lift*.6f); cubicTo(98+sway*.5f,95f,103f,113f,101f,136f)
                lineTo(119+side*.6f,121-lift*.3f); cubicTo(131f,142f,132f,160f,115f,176f); cubicTo(106f,184f,94f,187f,80f,185f); close()
            }
            scale(size.width / 160f, size.height / 200f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                drawPath(a, Color(0xFFFFAD5C)); drawPath(b, Color(0xFFFFDA87)); drawPath(c, Color(0xFFFFF2B0))
                repeat(2) { i ->
                    val p = (t * .24 + i * .55) % 1
                    drawCircle(Color(0xFFFFB663), if (i == 0) 1.7f else 1.2f,
                        androidx.compose.ui.geometry.Offset((40+i*78+sin(t*1.1+i)*3).toFloat(),(102-p*92).toFloat()), alpha = (sin(p*Math.PI)*.8).toFloat())
                }
            }
        }
        Box(Modifier.fillMaxWidth(.65f).height(maxHeight * .24f).align(Alignment.Center).offset(y = maxHeight * .23f), contentAlignment = Alignment.Center) {
            Text(days.toString(), color = Color(0xFF85512E), fontSize = (if (large) 76 else 16).sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = (if (large) 76 else 16).sp))
        }
    }
}
