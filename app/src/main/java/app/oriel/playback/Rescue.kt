package app.oriel.playback

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The way out when video arrives slower than it plays and the pick of a rung can't help: a segment
 * the picture has already entered can't be given up ([RungSelection]), and a stream that plays as
 * one file has no rungs at all.
 *
 * - A ladder (YouTube's, or the fixed-quality streams stepped between by [RungsMediaSource]): once
 *   the player waits, the item is put in place of itself, which drops the segment and picks a rung
 *   for the line as it is now. No seek does that: Media3 counts anywhere in a segment being loaded
 *   as buffered, and won't change rung within one the picture has entered.
 * - A fixed-quality stream with no other to step to (one that plays as a single file): the item is
 *   rebuilt at a height the line carries, just before it would run dry. It stays there for this
 *   video: climbing back would mean another rebuild, and a pause.
 *
 * [struggling] says when that, or a ladder, shows less than a height picked by hand.
 *
 * Main thread only.
 */
@OptIn(UnstableApi::class)
class Rescue(private val player: ExoPlayer, private val streams: RungStreams, private val auto: () -> Boolean) {
    private val throughput = streams.throughput
    private val handler = Handler(player.applicationLooper)
    private val _struggling = MutableStateFlow(false)
    /** The line can't carry the height picked by hand, and the playing video shows less for now. */
    val struggling: StateFlow<Boolean> = _struggling.asStateFlow()

    /** Where the buffer stood at each look since video first arrived in the stretch being watched: before that it's the request, not the line. */
    private val samples = ArrayDeque<LongArray>()
    private var lastBufferedMs = C.TIME_UNSET
    private var completeUntilMs = C.TIME_UNSET
    private var actedAt = -AGAIN_MS
    private var watching = false
    /** Media3 reports a playlist change synchronously while replacing the item, within the same viewing. */
    var replacing = false
        private set
    /** The video whose picked height was lowered on the fixed-quality streams. */
    private var lowered: String? = null

    private val check = Runnable { check() }

    init {
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                if (eventTime.mediaPeriodId == null || eventTime.mediaPeriodId != eventTime.currentMediaPeriodId) return
                if (mediaLoadData.dataType == C.DATA_TYPE_MEDIA && mediaLoadData.trackType == C.TRACK_TYPE_VIDEO) {
                    completeUntilMs = mediaLoadData.mediaEndTimeMs
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    completeUntilMs = C.TIME_UNSET
                    forget()
                }
                if (events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) tell()
                if (!watching && active()) {
                    watching = true
                    handler.postDelayed(check, STEP_MS)
                }
            }
        })
    }

    /** A height was picked, or Auto: what was lowered before no longer says anything. */
    fun picked() {
        lowered = null
        tell()
    }

    private fun active() = player.playWhenReady && player.playbackState.let { it == Player.STATE_BUFFERING || it == Player.STATE_READY }

    private fun forget() {
        samples.clear()
        lastBufferedMs = C.TIME_UNSET
    }

    private fun tell() {
        val item = player.currentMediaItem
        if (item?.mediaId != lowered) lowered = null
        _struggling.value = !auto() && (lowered != null || underTheTop())
    }

    /** Whether the ladder shows a rung under the highest it may. */
    private fun underTheTop(): Boolean {
        val showing = player.videoFormat?.height?.takeIf { it > 0 } ?: return false
        val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected } ?: return false
        return (0 until group.length).any { group.isTrackSelected(it) && group.getTrackFormat(it).height > showing }
    }

    /**
     * Video arriving as a share of the speed it plays at, over the last second or so of loading. Null
     * while that's not known, and while nothing arrives at all: that's an outage, which no height helps.
     */
    private fun pace(now: Long): Double? {
        val buffered = player.bufferedPosition
        // Coming back from an outage the first of it trickles: that isn't the line's pace either.
        if (!player.isLoading || throughput.silentMs() >= QUIET_MS) return null.also { forget() }
        if (samples.isEmpty() && (lastBufferedMs == C.TIME_UNSET || buffered <= lastBufferedMs)) return null.also { lastBufferedMs = buffered }
        samples.addLast(longArrayOf(now, buffered))
        while (samples.size > 1 && now - samples.elementAt(1)[0] >= WATCH_MS) samples.removeFirst()
        val (since, sinceBuffered) = samples.first()
        if (now - since < WATCH_MS) return null
        return ((buffered - sinceBuffered) / ((now - since).toDouble() * player.playbackParameters.speed)).takeIf { it > 0 }
    }

    private fun check() {
        watching = active()
        if (!watching) return forget()
        handler.postDelayed(check, STEP_MS)
        tell()
        val now = SystemClock.elapsedRealtime()
        val pace = pace(now)
        val item = player.currentMediaItem ?: return
        if (now - actedAt >= AGAIN_MS) act(item, pace, now)
    }

    private fun act(item: MediaItem, pace: Double?, now: Long) {
        val kind = MediaItems.kind(item)
        if (kind != MediaItems.KIND_ABR && kind != MediaItems.KIND_AV) return
        val waiting = player.playbackState == Player.STATE_BUFFERING
        // A connection gone dead under a segment the picture has entered, which can't be given up:
        // asked for again on another, which picks up from the cache.
        val ladder = kind == MediaItems.KIND_ABR || rungs() > 1
        if (waiting && ladder && throughput.stuckMs() >= DEAD_MS) return rebuild(MediaItems.again(item), now, slow = false)
        if (pace == null || pace >= KEEPS_UP) return
        if (!ladder) {
            if (waiting || player.totalBufferedDuration < SOON_MS * player.playbackParameters.speed) lower(item, pace, now)
        } else if (waiting && shouldRestart(item)) {
            rebuild(MediaItems.again(item), now)
        }
    }

    /** While the playhead is inside a complete segment, the selector can still replace the next one. */
    private fun shouldRestart(item: MediaItem): Boolean {
        val untilNextCheckMs = (STEP_MS * player.playbackParameters.speed).toLong()
        if (player.totalBufferedDuration >= untilNextCheckMs && completeUntilMs >= player.currentPosition + untilNextCheckMs) return false
        return lowerRung(item)
    }

    private fun lower(item: MediaItem, pace: Double, now: Long) {
        val video = MediaItems.video(item) ?: return
        val height = lowerHeight(MediaItems.height(item) ?: return, pace) ?: return
        if (!auto()) lowered = item.mediaId
        rebuild(MediaItems.build(video, height), now)
    }

    /** Puts [item] in place of the one playing, from where it stands: what was being waited for is dropped with the old one. */
    private fun rebuild(item: MediaItem, now: Long, slow: Boolean = true) {
        actedAt = now
        if (slow) throughput.lately()?.takeIf { it > 0 }?.let(throughput::doubt)
        val index = player.currentMediaItemIndex
        val position = player.currentPosition
        replacing = true
        try {
            player.replaceMediaItem(index, item)
            player.seekTo(index, position)
        } finally {
            replacing = false
        }
    }

    /** How many heights the picture playing can step between. */
    private fun rungs(): Int = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.length ?: 0

    /** A restart before another file is ready just loads the same bytes and delays the next attempt. */
    private fun lowerRung(item: MediaItem): Boolean {
        val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected } ?: return false
        val playing = player.videoFormat?.bitrate?.takeIf { it > 0 } ?: Int.MAX_VALUE
        if (group.length < 2) return false
        return (0 until group.length).any {
            val format = group.getTrackFormat(it)
            group.isTrackSelected(it) && format.bitrate in 1 until playing && ready(item, format.id)
        }
    }

    private fun ready(item: MediaItem, formatId: String?): Boolean {
        if (MediaItems.kind(item) == MediaItems.KIND_ABR) return true
        // MergingMediaPeriod prefixes the height with the child index.
        val height = formatId?.substringAfterLast(':')?.toIntOrNull() ?: return false
        return streams.ready(item.mediaId, height)
    }

    companion object {
        private const val STEP_MS = 250L
        private const val WATCH_MS = 1_000L
        /** With less than this in hand, as it plays, and video arriving too slowly, the wait is certain. */
        private const val SOON_MS = 2_000L
        /** Not again this soon: what was asked for instead gets its chance. */
        private const val AGAIN_MS = 5_000L
        private const val QUIET_MS = 500L
        private const val DEAD_MS = 1_500L
        /** Video arriving at under this share of the speed it plays at is a wait with no end. */
        private const val KEEPS_UP = 0.8
        private val HEIGHTS = intArrayOf(1440, 1080, 720, 480, 360, 240, 144)

        /**
         * The height to drop to when [height] arrives at [pace] of what playing it takes: the highest
         * that would keep up with room to spare, a stream's bitrate going roughly with its area.
         */
        internal fun lowerHeight(height: Int, pace: Double): Int? {
            val lower = HEIGHTS.filter { it < height }
            val area = height.toDouble() * height
            return lower.firstOrNull { it.toDouble() * it / area <= pace * KEEPS_UP } ?: lower.lastOrNull()
        }
    }
}
