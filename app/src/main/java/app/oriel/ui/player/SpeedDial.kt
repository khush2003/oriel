package app.oriel.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.oriel.playback.PlayerConnection
import app.oriel.ui.components.SHEET_GUTTER
import app.oriel.ui.components.quietInk
import app.oriel.ui.components.toPx
import app.oriel.ui.components.veil
import app.oriel.ui.haptics.Haptic
import app.oriel.ui.haptics.rememberHaptics
import app.oriel.ui.theme.smoothstep
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
private val STEP = 68.dp
private val DIAL_HEIGHT = 48.dp

/** Speeds on a dial that turns under a lens: each step ticks, and the one it stops at is the speed. */
@Composable
internal fun SpeedDial(connection: PlayerConnection) {
    val speed by connection.speed.collectAsState()
    val start = remember { SPEEDS.indices.minBy { abs(SPEEDS[it] - connection.speed.value) } }
    val list = rememberLazyListState(start)
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { STEP.toPx() }
    // How far the dial is turned, in steps; read as it draws.
    val turned = { list.firstVisibleItemIndex + list.firstVisibleItemScrollOffset / step }
    val at by remember(list) { derivedStateOf { turned().roundToInt().coerceIn(SPEEDS.indices) } }
    LaunchedEffect(list) {
        snapshotFlow { at }.drop(1).collect { haptics.play(Haptic.Tick) }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.drop(1).collect { moving -> if (!moving && SPEEDS[at] != connection.speed.value) connection.setSpeed(SPEEDS[at]) }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER), verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", style = MaterialTheme.typography.bodyLarge, color = quietInk(), modifier = Modifier.weight(1f))
            Text(if (list.isScrollInProgress) speedLabel(SPEEDS[at]) else speedLabel(speed), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
            val lens = RoundedCornerShape(16.dp)
            Spacer(Modifier.size(STEP - 8.dp, DIAL_HEIGHT - 2.dp).clip(lens).background(veil()).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f), lens))
            LazyRow(
                Modifier.fillMaxWidth().height(DIAL_HEIGHT), list,
                contentPadding = PaddingValues(horizontal = (maxWidth - STEP) / 2),
                flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Start),
            ) {
                itemsIndexed(SPEEDS) { i, s ->
                    Box(
                        Modifier.width(STEP).fillMaxHeight()
                            .selectable(speed == s, null, null, role = Role.RadioButton) { scope.launch { list.animateScrollToItem(i) } }
                            .graphicsLayer {
                                // Under the lens it reads larger; away from it, it recedes.
                                val away = abs(i - turned())
                                val near = 1f - smoothstep(0f, 1f, away)
                                scaleX = 1f + 0.16f * near
                                scaleY = scaleX
                                alpha = (1f - 0.24f * away).coerceIn(0.2f, 1f)
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(if (s % 1f == 0f) "${s.toInt()}×" else "$s×", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1) }
                }
            }
        }
    }
}
