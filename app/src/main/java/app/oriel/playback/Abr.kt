package app.oriel.playback

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.common.MimeTypes
import app.oriel.util.VideoCaps
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

/**
 * How Auto picks a rung, shared by the main player and Shorts.
 *
 * Media3's defaults start every session on a guess from the country (often 360p-720p on a
 * fast line). Here the first pick comes from what this network actually measured last time
 * (kept per Wi-Fi and per mobile), and [RungSelection] takes it from there, for a height picked by
 * hand too: that plays the same ladder, held at its rung. One meter serves
 * both players, so a Short's measurement helps the next video and the other way round.
 */
@UnstableApi
class Abr(context: Context) {
    private val prefs = context.getSharedPreferences("abr", Context.MODE_PRIVATE)

    val throughput = Throughput()

    /** Whether the main player holds a height picked by hand ([RungSelection]); [QueueController] says. */
    @Volatile var hold = false

    private val finished: DefaultBandwidthMeter = DefaultBandwidthMeter.Builder(context).apply {
        val wifi = prefs.getLong(KEY_WIFI, DEFAULT_WIFI)
        val cell = prefs.getLong(KEY_CELL, DEFAULT_CELL)
        for (t in WIFI_TYPES) setInitialBitrateEstimate(t, wifi)
        for (t in CELL_TYPES) setInitialBitrateEstimate(t, cell)
        // A switch between Wi-Fi and mobile starts from that network's own estimate.
        setResetOnNetworkTypeChange(true)
    }.build()

    /**
     * What every pick goes by: what the line is carrying ([throughput]), which knows of a collapse
     * while Media3's meter still waits for a transfer to end, and that meter's remembered estimate
     * until a second of this network has been seen. [RungSelection] budgets latency itself, so
     * the meter leaves time to first byte unset to keep Media3 from subtracting it twice.
     */
    val meter: BandwidthMeter = object : BandwidthMeter {
        override fun getBitrateEstimate(): Long = throughput.steady() ?: finished.bitrateEstimate
        override fun getTransferListener(): TransferListener? = finished.transferListener
        override fun addEventListener(eventHandler: Handler, eventListener: BandwidthMeter.EventListener) = finished.addEventListener(eventHandler, eventListener)
        override fun removeEventListener(eventListener: BandwidthMeter.EventListener) = finished.removeEventListener(eventListener)
    }

    /** [upstream], the network under any cache, with its waits counted by [throughput]. */
    fun measured(upstream: DataSource.Factory): DataSource.Factory = DataSource.Factory { MeasuredDataSource(upstream.createDataSource(), throughput) }

    /**
     * Media3 adapts within one codec, and given H.264 and VP9 ladders that both stop at the
     * screen's height it takes H.264, which has more rungs. Where VP9 decodes in hardware it's
     * asked for first ([VideoCaps.hardwareVp9]). Above 1080p the ladder is VP9 alone, so a 1440p
     * or 4K screen gets it either way.
     */
    fun trackSelector(context: Context, preferVp9: Boolean = VideoCaps.hardwareVp9(), hold: () -> Boolean = { false }): DefaultTrackSelector =
        DefaultTrackSelector(context, RungSelection.Factory(RungSelection.Line(throughput, hold))).apply {
            if (preferVp9) setParameters(buildUponParameters().setPreferredVideoMimeTypes(MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264))
        }

    /** Remembers this network's measured bandwidth for the next session's first pick. */
    fun save(metered: Boolean) {
        val estimate = meter.bitrateEstimate
        if (estimate <= 0) return
        // A little under what was measured: a first pick that stalls costs more than one a rung low.
        prefs.edit().putLong(if (metered) KEY_CELL else KEY_WIFI, (estimate * 0.85).toLong().coerceIn(MIN, MAX)).apply()
    }

    companion object {
        private const val KEY_WIFI = "wifi"
        private const val KEY_CELL = "cell"
        private const val DEFAULT_WIFI = 12_000_000L
        private const val DEFAULT_CELL = 5_000_000L
        private const val MIN = 200_000L
        private const val MAX = 80_000_000L
        private val WIFI_TYPES = intArrayOf(C.NETWORK_TYPE_WIFI, C.NETWORK_TYPE_ETHERNET, C.NETWORK_TYPE_OTHER, C.NETWORK_TYPE_UNKNOWN)
        private val CELL_TYPES = intArrayOf(C.NETWORK_TYPE_5G_SA, C.NETWORK_TYPE_5G_NSA, C.NETWORK_TYPE_4G, C.NETWORK_TYPE_3G, C.NETWORK_TYPE_2G, C.NETWORK_TYPE_CELLULAR_UNKNOWN)

        /**
         * Starts on 1.5 s (less when [quick]), resumes after a stall as [Refill] says, buffers a minute
         * and a half ahead bounded by bytes too (1440p+ heap), keeps 15 s behind for skip-back.
         */
        fun loadControl(quick: () -> Boolean = { false }): LoadControl = QuickStart(quick)
    }
}

/**
 * Over a fast line ([quick]) half a second is enough to start on: the rest arrives faster than it plays.
 * After running dry it waits for what [Refill] asks. A live stream doesn't: it would fall behind.
 */
@UnstableApi
private class QuickStart(private val quick: () -> Boolean) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    45_000, 45_000, 90_000, 90_000, 1_500, 1_500, 1_500, 1_500, C.LENGTH_UNSET, false, false, 15_000, true,
) {
    private val refill = Refill()
    private val opening = Opening()
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val onDemand = parameters.targetLiveOffsetUs == C.TIME_UNSET
        val enough = super.shouldStartPlayback(parameters)
        if (!onDemand) return enough
        if (!parameters.rebuffering) return start(parameters, enough)
        if (!enough) return false
        val need = refill.needUs(parameters.lastRebufferRealtimeMs, SystemClock.elapsedRealtime(), parameters.bufferedDurationUs, parameters.playbackSpeed)
        // In media time, and never more than the buffer may hold at any speed.
        return parameters.bufferedDurationUs >= minOf((need * parameters.playbackSpeed).toLong(), MOST_US)
    }

    private fun start(parameters: LoadControl.Parameters, enough: Boolean): Boolean {
        val speed = parameters.playbackSpeed
        val bufferedUs = parameters.bufferedDurationUs
        val canStart = enough || bufferedUs >= 500_000 * speed && quick()
        if (!separateFiles(parameters)) return canStart
        return opening.ready(parameters.mediaPeriodId, SystemClock.elapsedRealtime(), bufferedUs, speed, canStart)
    }

    private fun separateFiles(parameters: LoadControl.Parameters): Boolean {
        val timeline = parameters.timeline
        val index = timeline.getIndexOfPeriod(parameters.mediaPeriodId.periodUid)
        if (index == C.INDEX_UNSET) return false
        val item = timeline.getWindow(timeline.getPeriod(index, period).windowIndex, window).mediaItem
        return MediaItems.kind(item) == MediaItems.KIND_AV
    }

    private companion object {
        const val MOST_US = 30_000_000L
    }
}

/**
 * Once the renderer enters a segment it cannot switch out. On a marginal line give the first
 * file time to finish a segment or a smaller one to become available.
 */
internal class Opening {
    private var item: Any? = null
    private var sinceMs = 0L
    private var sinceUs = 0L
    private var lastUs = 0L
    private var passedAtMs = 0L
    private var sampledAtMs = 0L
    private var sampledUs = 0L

    fun ready(id: Any, nowMs: Long, bufferedUs: Long, speed: Float, canStart: Boolean): Boolean {
        if (id != item || bufferedUs < lastUs || lastUs == 0L) {
            item = id
            sinceMs = nowMs
            sinceUs = bufferedUs
            passedAtMs = 0L
        }
        lastUs = bufferedUs
        if (!canStart) return false
        val reserveUs = (RESERVE_US * speed).toLong()
        if (bufferedUs >= maxOf(SEGMENT_US, reserveUs)) return true
        val elapsedMs = nowMs - sinceMs
        val playoutUs = elapsedMs * 1_000 * speed
        val keepsUp = bufferedUs - sinceUs >= playoutUs
        if (keepsUp && SEGMENT_US <= reserveUs) return true
        if (bufferedUs - sinceUs >= playoutUs * HEADROOM) return true
        if (passedAtMs == 0L) {
            passedAtMs = nowMs
            sampledAtMs = nowMs
            sampledUs = bufferedUs
        }
        val hasLead = elapsedMs >= STABLE_MS && bufferedUs >= reserveUs
        if (catchingUp(nowMs, bufferedUs, speed, hasLead)) return true
        return nowMs - passedAtMs >= if (keepsUp) SEGMENT_WAIT_MS else PATIENCE_MS
    }

    /** The opening burst can hide a slowdown in the average for the whole file. */
    private fun catchingUp(nowMs: Long, bufferedUs: Long, speed: Float, hasLead: Boolean): Boolean {
        val windowMs = nowMs - sampledAtMs
        if (windowMs < SAMPLE_MS) return false
        val gainedUs = bufferedUs - sampledUs
        sampledAtMs = nowMs
        sampledUs = bufferedUs
        val playoutUs = windowMs * 1_000 * speed
        return gainedUs >= playoutUs * (if (hasLead) 1f else HEADROOM)
    }

    private companion object {
        const val SAMPLE_MS = 500L
        const val HEADROOM = 2f
        const val SEGMENT_US = 5_000_000L
        const val STABLE_MS = 3_000L
        const val SEGMENT_WAIT_MS = 3_000L
        const val RESERVE_US = 3_000_000L
        const val PATIENCE_MS = 2_000L
    }
}

/**
 * How much must be in hand, as it plays, to go on after running dry. Over a line that keeps running
 * dry, going on with little only stutters, so it's more each time within [MEMORY_MS] of the last.
 * Once video arrives well faster than it plays (a lower rung was taken, the line came back) that
 * wait buys nothing, and [QUICK_US] is enough.
 */
internal class Refill {
    private var at = C.TIME_UNSET
    private var count = 0
    /** Where the buffer stood at the start of the stretch being watched, and what the last stretch showed. */
    private var sinceMs = 0L
    private var sinceUs = 0L
    private var fast = false

    /** [stalledAtMs] is when the stall being waited out began; [bufferedUs] of video is in hand at [nowMs]. */
    fun needUs(stalledAtMs: Long, nowMs: Long = stalledAtMs, bufferedUs: Long = 0, speed: Float = 1f): Long {
        if (stalledAtMs != at) {
            count = if (at != C.TIME_UNSET && stalledAtMs - at < MEMORY_MS) count + 1 else 1
            at = stalledAtMs
            sinceMs = nowMs
            sinceUs = bufferedUs
            fast = false
        }
        val watchedMs = nowMs - sinceMs
        if (watchedMs >= WATCH_MS) {
            fast = (bufferedUs - sinceUs) / speed >= watchedMs * 1_000 * FAST
            sinceMs = nowMs
            sinceUs = bufferedUs
        }
        if (fast) return QUICK_US
        return NEED_US[(count - 1).coerceIn(0, NEED_US.lastIndex)]
    }

    private companion object {
        const val MEMORY_MS = 90_000L
        const val WATCH_MS = 700L
        /** Arriving this many times faster than it plays. */
        const val FAST = 2
        const val QUICK_US = 1_500_000L
        val NEED_US = longArrayOf(3_000_000, 6_000_000, 10_000_000)
    }
}
