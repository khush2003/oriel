/*
 * The iOS capsule scrubber with no thumb, adapted from BitChord's
 * ThinSlider.kt (GPL-3.0), without its DJ-crossfade pulse. Added: a buffered
 * track, chapter gaps, and SponsorBlock segments drawn in place.
 */
package app.oriel.ui.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.oriel.core.extras.Segment
import app.oriel.ui.theme.motion
import kotlin.math.abs

/** SponsorBlock's own category colours, so a sponsor reads as one wherever it's seen. */
fun segmentColor(category: String): Color = when (category) {
    "sponsor" -> Color(0xFF00D400)
    "selfpromo" -> Color(0xFFFFFF00)
    "interaction" -> Color(0xFFCC00FF)
    "intro" -> Color(0xFF00FFFF)
    "outro" -> Color(0xFF0202ED)
    "music_offtopic" -> Color(0xFFFF9900)
    "preview" -> Color(0xFF008FD6)
    "filler" -> Color(0xFF7300FF)
    else -> Color.White
}

private val SWIPE_UP = 48.dp

/**
 * [value] and [buffered] are read while drawing, so the playing position moves the fill
 * without recomposing anything.
 */
@Composable
fun ThinSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragStateChange: (Boolean) -> Unit = {},
    onValueChangeFinished: (() -> Unit)? = null,
    buffered: () -> Float = { 0f },
    loading: Boolean = false,
    durationMs: Long = 0,
    chapterStartsMs: List<Long> = emptyList(),
    segments: List<Segment> = emptyList(),
    idleHeight: Dp = 5.dp,
    activeHeight: Dp = 11.dp,
    activeColor: Color = Color.White.copy(alpha = 0.92f),
    bufferedColor: Color = Color.White.copy(alpha = 0.40f),
    inactiveColor: Color = Color.White.copy(alpha = 0.22f),
    enabled: Boolean = true,
) {
    var dragging by remember { mutableStateOf(false) }
    val onChange by rememberUpdatedState(onValueChange)
    val onFinished by rememberUpdatedState(onValueChangeFinished)
    val onDrag by rememberUpdatedState(onDragStateChange)
    val currentValue by rememberUpdatedState(value)
    // Read in draw only: the capsule swells under the finger without re-measuring anything.
    val grow = animateFloatAsState(if (dragging) 1f else 0f, motion(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)), label = "sliderHeight")
    val atStart by remember { derivedStateOf { currentValue() <= 0f } }
    val fillFactor = animateFloatAsState(if (loading && atStart) 0f else 1f, motion(tween(450, easing = FastOutSlowInEasing)), label = "fill")
    // One path, refilled each frame, rather than a new one per frame of a drag.
    val capsule = remember { Path() }
    // The loading sheen runs only while loading, not every frame the controls are up.
    val sheen = remember { Animatable(0f) }
    // Its gradient is made once per width and slid along, not rebuilt (with a new shader) every frame.
    val sheenColors = remember(activeColor) { listOf(Color.Transparent, activeColor.copy(alpha = 0.45f), Color.Transparent) }
    val sheenBrush = remember(sheenColors) { SheenBrush(sheenColors) }
    LaunchedEffect(loading) {
        if (!loading) return@LaunchedEffect
        while (true) { sheen.snapTo(0f); sheen.animateTo(1f, tween(1000, easing = LinearEasing)) }
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(activeHeight + 22.dp)
            // TalkBack: announced as a position, and swiping up or down (or "set progress") seeks.
            .semantics {
                contentDescription = "Seek"
                progressBarRangeInfo = ProgressBarRangeInfo(currentValue().coerceIn(0f, 1f), 0f..1f)
                if (enabled) setProgress { target ->
                    onChange(target.coerceIn(0f, 1f))
                    onFinished?.invoke()
                    true
                }
            }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        dragging = true
                        onDrag(true)
                        onChange((down.position.x / size.width).coerceIn(0f, 1f))
                        down.consume()
                        var last = down.position
                        while (true) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                            last = pointer.position
                            if (!pointer.pressed) {
                                pointer.consume()
                                break
                            }
                            if (pointer.positionChanged()) {
                                onChange((pointer.position.x / size.width).coerceIn(0f, 1f))
                                pointer.consume()
                            }
                        }
                        dragging = false
                        onDrag(false)
                        // Lifted well above the bar having hardly moved along it: a swipe up the screen that began here, not a seek.
                        val up = down.position.y - last.y
                        if (up < SWIPE_UP.toPx() || abs(last.x - down.position.x) > up / 2) onFinished?.invoke()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(activeHeight)) {
            val h = idleHeight.toPx() + (activeHeight.toPx() - idleHeight.toPx()) * grow.value
            val radius = CornerRadius(h / 2f)
            capsule.reset()
            capsule.addRoundRect(RoundRect(0f, 0f, size.width, h, radius))
            translate(top = (size.height - h) / 2f) { clipPath(capsule) {
                val size = Size(this.size.width, h)
                drawRect(inactiveColor)
                val buffered = buffered()
                if (buffered > 0f) drawRect(bufferedColor, size = Size(size.width * buffered.coerceIn(0f, 1f), size.height))
                if (durationMs > 0) segments.forEach { s ->
                    val from = size.width * (s.startMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    val to = size.width * (s.endMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    if (to > from) drawRect(segmentColor(s.category).copy(alpha = 0.85f), Offset(from, 0f), Size(to - from, size.height))
                }
                val filled = size.width * value().coerceIn(0f, 1f) * fillFactor.value
                if (filled > 0f) drawRoundRect(activeColor, size = Size(filled.coerceAtLeast(size.height).coerceAtMost(size.width), size.height), cornerRadius = radius)
                if (loading) {
                    val band = size.width * 0.34f
                    val x = -band + (size.width + band) * sheen.value
                    val brush = sheenBrush.of(band)
                    translate(left = x) { drawRect(brush, topLeft = Offset(-x, 0f), size = size) }
                }
                // Chapters part the capsule with hairline gaps, as YouTube's scrubber does.
                if (durationMs > 0) {
                    val gap = 2.dp.toPx()
                    chapterStartsMs.forEach { start ->
                        if (start <= 0) return@forEach
                        val x = size.width * (start.toFloat() / durationMs)
                        drawRect(Color.Black.copy(alpha = 0.55f), Offset(x - gap / 2, 0f), Size(gap, size.height))
                    }
                }
            } }
        }
    }
}

/** The loading sheen's gradient over [0, band], kept until the band's width changes. */
private class SheenBrush(private val colors: List<Color>) {
    private var band = -1f
    private var brush: Brush = Brush.horizontalGradient(colors)

    fun of(width: Float): Brush {
        if (width != band) { band = width; brush = Brush.horizontalGradient(colors, startX = 0f, endX = width) }
        return brush
    }
}
