package app.oriel.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.oriel.playback.PlayerConnection
import app.oriel.ui.components.Glyphs
import app.oriel.ui.haptics.Haptic
import app.oriel.ui.theme.LocalReduceAnimation
import app.oriel.ui.theme.Sp
import app.oriel.ui.glass.videoGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Steps [side] (-1 back, 1 forward) by [seconds]; the arrow gives a turn that way as it does. */
@Composable
internal fun StepButton(side: Int, seconds: Int, onClick: () -> Unit) {
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceAnimation.current
    val step = {
        onClick()
        if (!reduce) scope.launch {
            turn.snapTo(0f)
            turn.animateTo(0f, Sp.Bouncy.unit, initialVelocity = 9f)
        }
        Unit
    }
    Box(
        Modifier.size(48.dp).clearAndSetSemantics {
            contentDescription = if (side < 0) "Back $seconds seconds" else "Forward $seconds seconds"
            role = Role.Button
            onClick { step(); true }
        }.pressClickable(haptic = Haptic.Tick, onClick = step),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (side < 0) Glyphs.SeekBack else Glyphs.SeekForward, null, tint = Color.White, modifier = Modifier.size(34.dp).graphicsLayer { rotationZ = side * turn.value * 60f })
        Text("$seconds", color = Color.White, fontSize = 10.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.offset(y = 1.dp))
    }
}

private val SPEED_STEPS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

/** The speed, a tap away from the next one up; past the fastest it is back to normal. Finer steps are in the settings. */
@Composable
internal fun SpeedPill(connection: PlayerConnection, onClick: () -> Unit) {
    val speed by connection.speed.collectAsState()
    val label = "${speed.toString().removeSuffix(".0")}×"
    Box(
        Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).clearAndSetSemantics {
            contentDescription = "Speed $label"
            role = Role.Button
            onClick { connection.setSpeed(faster(speed)); true }
        }.pressClickable(haptic = Haptic.Select) { connection.setSpeed(faster(speed)); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
    }
}

internal fun faster(speed: Float): Float = SPEED_STEPS.firstOrNull { it > speed + 0.01f } ?: 1f

/** Fullscreen with its touches off: a tap only shows the way back, for a moment. */
@Composable
internal fun LockLayer(onUnlock: () -> Unit) {
    var touches by remember { mutableIntStateOf(1) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(touches) { shown = true; delay(2_600); shown = false }
    BackHandler { touches++ }
    Box(Modifier.fillMaxSize()) {
        // Beside the button, not around it: consuming its touches too would cancel its tap.
        Box(
            Modifier.matchParentSize().pointerInput(Unit) {
                awaitEachGesture {
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    touches++
                }
            },
        )
        AnimatedVisibility(shown, enter = enterMotion(fadeIn(tween(140))), exit = exitMotion(fadeOut(tween(260))), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)) {
            Row(
                Modifier.heightIn(min = 48.dp).videoGlass(RoundedCornerShape(50), 0.6f).pressClickable(haptic = Haptic.Select, onClick = onUnlock).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyphs.LineUnlock, null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Unlock", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
    }
}
