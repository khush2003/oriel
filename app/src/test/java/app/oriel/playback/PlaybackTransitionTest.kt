package app.oriel.playback

import android.app.Application
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.core.model.Video
import app.oriel.playback.lab.LabRun
import app.oriel.playback.lab.Net
import app.oriel.playback.lab.Scenario
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class PlaybackTransitionTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val rate = AtomicLong(40_000_000)
    private fun start(kind: String, audioPauseMs: Long = 0) = LabRun(
        ApplicationProvider.getApplicationContext(), Scenario(Net("transition", { rate.get() }, audioPauseMs = audioPauseMs), 2f, kind),
    ).also { it.start() }

    @Test fun collapseOnTheNextVideosFirstSegmentCanStillPrepareAnotherFile() {
        val run = start(MediaItems.KIND_ABR, audioPauseMs = 100)
        val player = run.player
        try {
            until { player.isPlaying && player.totalBufferedDuration > 10_000 }
            rate.set(900_000)
            player.setMediaItem(MediaItems.build(Video("inventedABC", "Next"), 1080))
            player.prepare()
            until { player.isPlaying && player.currentPosition > 1_000 && (player.videoFormat?.height ?: 0) in 1 until 1080 }
            assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
        } finally {
            run.finish()
        }
    }

    @Test fun slowAudioCannotRestartACompletedVideoSegment() {
        val run = start(MediaItems.KIND_AV, audioPauseMs = 210)
        val player = run.player
        try {
            until { player.isPlaying && player.currentPosition > 1_000 }
            assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
            assertTrue(player.videoFormat?.height == 1080)
        } finally {
            val result = run.finish()
            assertTrue(result.row(), result.restarts == 0)
        }
    }

    @Test fun changingTheCeilingDuringAnOutageKeepsTheCompletedSegments() {
        val run = start(MediaItems.KIND_AV)
        val player = run.player
        try {
            until { player.isPlaying && player.totalBufferedDuration > 18_000 }
            rate.set(0)
            val position = player.currentPosition
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setMaxVideoSize(854, 854).build()
            until { player.currentPosition > position + 2_000 }
            assertTrue(player.totalBufferedDuration > 10_000)
        } finally {
            run.finish()
        }
    }

    private fun until(condition: () -> Boolean) {
        val start = System.nanoTime()
        val clock = android.os.SystemClock.elapsedRealtimeNanos()
        while (!condition()) {
            Thread.sleep(5)
            val elapsed = System.nanoTime() - start
            assertTrue("playback did not progress within 18 seconds", elapsed < 18_000_000_000L)
            val simulated = android.os.SystemClock.elapsedRealtimeNanos() - clock
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos((elapsed - simulated).coerceAtLeast(0)))
        }
    }
}
