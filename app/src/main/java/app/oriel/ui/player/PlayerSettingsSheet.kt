package app.oriel.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.oriel.core.stream.ResolvedStream
import app.oriel.core.stream.StreamRequest
import app.oriel.ui.AppState
import app.oriel.ui.components.FEED_GAP
import app.oriel.ui.components.Glyphs
import app.oriel.ui.components.LocalSheetClose
import app.oriel.ui.components.OrielIcons
import app.oriel.ui.components.OrielSheet
import app.oriel.ui.components.SHEET_GUTTER
import app.oriel.ui.components.SheetNote
import app.oriel.ui.components.SheetTitle
import app.oriel.ui.components.quietInk
import app.oriel.ui.components.veil
import app.oriel.ui.haptics.Haptic
import app.oriel.ui.haptics.rememberHaptics
import app.oriel.ui.theme.LocalReduceAnimation
import app.oriel.ui.theme.Sp
import app.oriel.ui.theme.TilePress
import app.oriel.ui.theme.motion
import java.util.Locale

/** What the sheet has a choice open for; the rest of the time it's a tile each. */
private enum class Pane { Quality, Captions, Translate, Audio, Sleep }

private val TRANSLATE_TO = listOf("en", "es", "fr", "de", "pt", "it", "hi", "ja", "ko", "zh-Hans", "ar", "ru", "tr", "id")

fun speedLabel(speed: Float): String = if (speed == 1f) "Normal" else (if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×")

/** One answer to a pane's question. */
private class Option(val label: String, val on: Boolean, val pick: () -> Unit)

private class Tile(val pane: Pane?, val icon: ImageVector, val title: String, val value: String, val enabled: Boolean = true, val onClick: (() -> Unit)? = null)

/** The video's settings: a dial for speed, a tile for each choice (which opens in the tiles' place), and what's on or off. */
@Composable
fun PlayerSettingsSheet(app: AppState, onDismiss: () -> Unit, onPip: () -> Unit, onChapters: () -> Unit = {}) {
    // The captions list may still be waiting on its deferred fetch.
    LaunchedEffect(Unit) { app.watch.wantExtras() }
    val isLive by app.connection.isLive.collectAsState()
    var pane by remember { mutableStateOf<Pane?>(null) }
    OrielSheet(onDismiss) {
        val close = LocalSheetClose.current
        SheetTitle("Video settings")
        if (!isLive) SpeedDial(app.connection)
        val picture = rememberPicture(app)
        val tiles = tiles(app, picture) { close { onChapters() } }
        val reduce = LocalReduceAnimation.current
        BackHandler(enabled = pane != null) { pane = if (pane == Pane.Translate) Pane.Captions else null }
        AnimatedContent(
            pane,
            transitionSpec = {
                if (reduce) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(tween(160, delayMillis = 40)) + scaleIn(Sp.Page.spec(), initialScale = 0.94f)).togetherWith(fadeOut(tween(90)))
                    .using(SizeTransform(clip = false) { _, _ -> Sp.Page.spec() })
            },
            modifier = Modifier.fillMaxWidth(), label = "videoPane",
        ) { shown ->
            if (shown == null) Tiles(tiles) { pane = it }
            else Choices(app, shown, picture, tiles.firstOrNull { it.pane == shown }, open = { pane = it })
        }
        Toggles(app) { close { onPip() } }
        picture.info?.let { SheetNote(it) }
    }
}

/** What's playing, as far as the sheet needs to say: the heights there are, the one on screen, and the stream itself. */
private class Picture(val auto: Int, val playing: Int?, val chosen: Int?, val heights: List<Int>, val info: String?)

@Composable
private fun rememberPicture(app: AppState): Picture {
    val connection = app.connection
    val graph = app.graph
    val current by connection.current.collectAsState()
    val audioOnly by connection.audioOnly.collectAsState()
    val chosen by connection.heightOverride.collectAsState()
    val metered = graph.network.metered.collectAsState().value
    val auto = graph.settings.videoHeight(metered)
    val stream = current?.let { v -> graph.resolver.cached(StreamRequest(v.id, graph.settings.streamQuality(metered), connection.currentHeight())) }
    val heights = stream?.availableHeights?.filter { it >= 144 }?.distinct()?.sortedDescending().orEmpty().ifEmpty { listOf(2160, 1440, 1080, 720, 480, 360, 240, 144) }
    // Auto's ladder: the height is whatever the player has moved to, so it's read off the picture.
    val adaptive = current != null && !audioOnly && connection.currentAdaptive()
    val size by connection.videoSize.collectAsState()
    val shown = size.takeIf { it.width > 0 && it.height > 0 }?.let { minOf(it.width, it.height) }
    if (adaptive) return Picture(auto, shown, chosen, heights, listOfNotNull("Adapting to your connection", shown?.let { "${it}p now" }, "up to ${auto}p").joinToString(" · "))
    return Picture(auto, stream?.video?.height, chosen, heights, stream?.takeUnless { it.isHls || audioOnly && it.video != null }?.let(::streamInfo))
}

private fun streamInfo(st: ResolvedStream): String = listOfNotNull(
    st.video?.let { v -> listOfNotNull(codecName(v.codecs ?: v.mimeType), v.height?.let { "${it}p" }).joinToString(" ") },
    listOfNotNull(codecName(st.codecs ?: st.mimeType), st.bitrate?.let { "${it / 1000} kbps" }).joinToString(" "),
    st.clientName.replace('_', ' ') + if (st.isSabr) " · SABR" else "",
).joinToString(" · ")

@Composable
private fun tiles(app: AppState, picture: Picture, onChapters: () -> Unit): List<Tile> {
    val connection = app.connection
    val isLive by connection.isLive.collectAsState()
    val audioOnly by connection.audioOnly.collectAsState()
    val captions by app.watch.captions.collectAsState()
    val tracks by connection.audioTracks.collectAsState()
    val sleepAt by connection.sleepAt.collectAsState()
    val sleepAtEnd by connection.sleepAtEnd.collectAsState()
    val chapters = app.watch.state.collectAsState().value.page?.chapters?.distinctBy { it.startMs }?.size ?: 0
    return buildList {
        add(Tile(Pane.Quality, OrielIcons.Quality, "Quality", when {
            audioOnly -> "Audio only"
            isLive -> "Auto"
            picture.chosen != null -> "${picture.chosen}p"
            else -> "Auto · ${picture.playing ?: picture.auto}p"
        }, enabled = !isLive))
        val language = captions.translateTo?.let { Locale.forLanguageTag(it).displayLanguage }
        add(Tile(Pane.Captions, OrielIcons.Captions, "Captions", language ?: captions.selected?.name ?: if (captions.tracks.isEmpty()) "None" else "Off", enabled = captions.tracks.isNotEmpty()))
        // Only a dubbed video has a choice of sound, and only some have chapters.
        if (tracks.size > 1) add(Tile(Pane.Audio, OrielIcons.Language, "Sound", tracks.firstOrNull { it.selected }?.name ?: "Original"))
        add(Tile(Pane.Sleep, OrielIcons.Sleep, "Sleep timer", when {
            sleepAtEnd -> "End of video"
            sleepAt != null -> "${(sleepAt!! - System.currentTimeMillis()) / 60_000 + 1} min left"
            else -> "Off"
        }))
        if (chapters > 0) add(Tile(null, OrielIcons.Chapters, "Chapters", "$chapters", onClick = onChapters))
    }
}

private val TILE_CORNER = 18.dp

@Composable
private fun Tiles(tiles: List<Tile>, open: (Pane) -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(FEED_GAP)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(FEED_GAP)) {
                row.forEach { t ->
                    Row(
                        Modifier.weight(1f)
                            .clickable(null, TilePress, enabled = t.enabled, role = Role.Button) { haptics.play(Haptic.Tap); t.onClick?.invoke() ?: t.pane?.let(open) }
                            .clip(RoundedCornerShape(TILE_CORNER)).background(veil())
                            .graphicsLayer { alpha = if (t.enabled) 1f else 0.45f }
                            .heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(t.icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(t.title, style = MaterialTheme.typography.labelMedium, color = quietInk(), maxLines = 1)
                            Text(t.value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A tile opened: its question's answers, two to a row, in place of the tiles. */
@Composable
private fun Choices(app: AppState, pane: Pane, picture: Picture, tile: Tile?, open: (Pane?) -> Unit) {
    val haptics = rememberHaptics()
    val back = { open(if (pane == Pane.Translate) Pane.Captions else null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER, vertical = 6.dp).clip(RoundedCornerShape(TILE_CORNER + 4.dp)).background(veil().copy(alpha = 0.06f)).padding(6.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(null, TilePress, onClickLabel = "Back to the settings", role = Role.Button) { haptics.play(Haptic.Tap); back() }
                .heightIn(min = 48.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tile?.icon ?: OrielIcons.Captions, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            Text(tile?.title ?: "Translate to", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).padding(start = 10.dp))
            Icon(OrielIcons.Chevron, null, tint = quietInk(), modifier = Modifier.size(13.dp).graphicsLayer { rotationZ = -90f })
        }
        options(app, pane, picture, open).chunked(2).forEach { row ->
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { o -> OptionButton(o, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        val note = when (pane) {
            Pane.Quality -> "Auto moves with your connection, up to ${picture.auto}p on this network."
            Pane.Audio -> "Videos after this one start in the same language when they have it."
            Pane.Translate -> "Machine translation by YouTube."
            else -> null
        }
        note?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = quietInk(), modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) }
    }
}

@Composable
private fun OptionButton(o: Option, modifier: Modifier) {
    val haptics = rememberHaptics()
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier.selectable(o.on, null, TilePress, role = Role.RadioButton) { haptics.play(Haptic.Select); o.pick() }
            .clip(RoundedCornerShape(TILE_CORNER - 4.dp)).background(if (o.on) ink else veil()).heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            o.label, style = MaterialTheme.typography.labelLarge, color = if (o.on) MaterialTheme.colorScheme.surface else ink, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/** A pane's answers. Picking one closes the pane, back to the tiles, where the choice now reads. */
@Composable
private fun options(app: AppState, pane: Pane, picture: Picture, open: (Pane?) -> Unit): List<Option> {
    val connection = app.connection
    val settings = app.graph.settings
    val captions by app.watch.captions.collectAsState()
    val audioOnly by connection.audioOnly.collectAsState()
    val tracks by connection.audioTracks.collectAsState()
    val sleepAt by connection.sleepAt.collectAsState()
    val sleepAtEnd by connection.sleepAtEnd.collectAsState()
    fun option(label: String, on: Boolean, pick: () -> Unit) = Option(label, on) { pick(); open(null) }
    return when (pane) {
        Pane.Quality -> listOf(option("Auto", picture.chosen == null && !audioOnly) { connection.setAudioOnly(false); connection.setHeight(null) }) +
            picture.heights.map { h -> option(if (h >= 2160) "4K" else "${h}p", picture.chosen == h && !audioOnly) { connection.setAudioOnly(false); connection.setHeight(h) } }
        Pane.Captions -> listOf(option("Off", captions.selected == null) { app.watch.selectCaptions(null); settings.update { it.copy(captions = false) } }) +
            captions.tracks.map { t ->
                option(t.name, captions.selected == t && captions.translateTo == null) {
                    app.watch.selectCaptions(t)
                    settings.update { it.copy(captions = true, captionLanguage = t.languageCode) }
                }
            } + Option("Translate…", captions.translateTo != null) { open(Pane.Translate) }
        Pane.Translate -> TRANSLATE_TO.map { lang ->
            option(Locale.forLanguageTag(lang).displayLanguage, captions.translateTo == lang) {
                (captions.selected ?: captions.tracks.firstOrNull { !it.isAuto } ?: captions.tracks.firstOrNull())?.let { app.watch.selectCaptions(it, lang) }
            }
        }
        Pane.Audio -> tracks.map { t -> option(t.name, t.selected) { connection.selectAudioTrack(t) } }
        Pane.Sleep -> listOf(option("Off", sleepAt == null && !sleepAtEnd) { connection.cancelSleepTimer() }) +
            listOf(15, 30, 45, 60, 90).map { m -> option("$m minutes", false) { connection.setSleepTimer(m) } } +
            option("End of video", sleepAtEnd) { connection.sleepAtEndOfVideo() }
    }
}

@Composable
private fun Toggles(app: AppState, onPip: () -> Unit) {
    val connection = app.connection
    val audioOnly by connection.audioOnly.collectAsState()
    val repeat by connection.repeat.collectAsState()
    val autoplay = app.graph.settings.state.collectAsState().value.autoplay
    Row(Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER - 6.dp, vertical = 10.dp)) {
        val each = Modifier.weight(1f)
        RoundToggle(OrielIcons.AudioOnly, "Audio only", audioOnly, each) { connection.setAudioOnly(!audioOnly) }
        RoundToggle(Glyphs.LoopOne, "Loop", repeat == Player.REPEAT_MODE_ONE, each) { connection.toggleLoop() }
        RoundToggle(OrielIcons.Autoplay, "Autoplay", autoplay, each) { app.graph.settings.update { it.copy(autoplay = !autoplay) } }
        RoundToggle(OrielIcons.Pip, "Float", null, each, onPip)
    }
}

/** A round button over its name: filled with the page's ink while it's on. [on] is null for one that only acts. */
@Composable
private fun RoundToggle(icon: ImageVector, label: String, on: Boolean?, modifier: Modifier, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val fill = animateFloatAsState(if (on == true) 1f else 0f, motion(Sp.Snappy.unit), label = "toggle")
    val ink = MaterialTheme.colorScheme.onSurface
    val rest = veil()
    val tap = { haptics.play(if (on == null) Haptic.Tap else if (on) Haptic.ToggleOff else Haptic.ToggleOn); onClick() }
    Column(
        modifier.then(
            if (on == null) Modifier.clickable(null, TilePress, role = Role.Button, onClick = tap)
            else Modifier.toggleable(on, null, TilePress, role = Role.Switch) { tap() },
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).drawBehind {
                drawCircle(rest)
                drawCircle(ink, radius = size.minDimension / 2 * (0.6f + 0.4f * fill.value), alpha = fill.value.coerceIn(0f, 1f))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (on == true) MaterialTheme.colorScheme.surface else ink, modifier = Modifier.size(24.dp)) }
        Text(label, style = MaterialTheme.typography.labelMedium, color = quietInk(), maxLines = 1, modifier = Modifier.padding(top = 7.dp))
    }
}

private fun codecName(codec: String?): String? {
    val c = codec?.lowercase() ?: return null
    return when {
        "vp09" in c || "vp9" in c -> "VP9"
        "av01" in c -> "AV1"
        "avc" in c -> "H.264"
        "opus" in c -> "Opus"
        "mp4a" in c || "aac" in c -> "AAC"
        else -> c.substringAfter('/').substringBefore(';').uppercase()
    }
}
