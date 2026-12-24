package app.oriel.ui.screens

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.LiveTestApp
import app.oriel.OrielApp
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A readied short must play from what was loaded, not load again. Opt-in: `-Plive=true`. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = LiveTestApp::class, sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class ShortsReadyTest {
    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val app get() = ApplicationProvider.getApplicationContext<OrielApp>()
    private val id = System.getProperty("oriel.ids")?.substringBefore(',') ?: "dQw4w9WgXcQ"

    @Test
    fun aReadiedShortPlaysFromMemory() {
        assumeTrue("live run (-Plive=true)", System.getProperty("oriel.live") == "true")
        start(primed = false)
        val cold = start(primed = false)
        val readied = start(primed = true)
        println("SHORT manifest=${cold}ms readied=${readied}ms")
        assertTrue("manifest only $cold, readied $readied", readied < cold)
    }

    private fun start(primed: Boolean): Long {
        app.graph.caches.stream.run { keys.toList().forEach(::removeResource) }
        val shorts = ShortsPlayback(app, app.graph, 1920)
        // Robolectric's AudioTrack never advances.
        shorts.player.trackSelectionParameters = shorts.player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        try {
            if (primed) { shorts.prime(id); idle(4_000) { false } }
            app.graph.caches.stream.run { keys.toList().forEach(::removeResource) }
            val began = System.nanoTime()
            shorts.show(listOf(id), 0)
            idle(20_000) { shorts.player.isPlaying }
            assertTrue("plays: ${shorts.player.playerError?.cause}", shorts.player.isPlaying)
            return (System.nanoTime() - began) / 1_000_000
        } finally { shorts.release() }
    }

    private fun idle(ms: Long, until: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        var last = System.nanoTime()
        while (System.nanoTime() < end && !until()) {
            Thread.sleep(5)
            val t = System.nanoTime()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos(t - last))
            last = t
        }
    }
}
