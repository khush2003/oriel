package app.oriel.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.LiveTestApp
import app.oriel.OrielApp
import app.oriel.core.model.Video
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = LiveTestApp::class, sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class ReadyVideosTest {
    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val app get() = ApplicationProvider.getApplicationContext<OrielApp>()
    private fun item(id: String) = MediaItems.build(Video(id, "Test"), 1080, adaptive = true)

    @Test
    fun handsOverOnlyWhatWasReadiedAndOnlyOnce() {
        val ready = ReadyVideos(app, app.graph)
        try {
            assertNull(ready.take(item("aaaaaaaaaaa"), 0))
            ready.ready(item("aaaaaaaaaaa"), 0, full = false)
            assertNull("another video", ready.take(item("bbbbbbbbbbb"), 0))
            assertNull("another place in it", ready.take(item("aaaaaaaaaaa"), 60_000))
            assertNotNull(ready.take(item("aaaaaaaaaaa"), 0))
            assertNull("taken", ready.take(item("aaaaaaaaaaa"), 0))
        } finally { ready.close() }
    }

    @Test
    fun keepsTheNewestFewAndForgetsAllOnClear() {
        val ready = ReadyVideos(app, app.graph)
        try {
            val ids = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd")
            ids.forEach { ready.ready(item(it), 0, full = false) }
            assertNull(ready.take(item(ids[0]), 0))
            assertNotNull(ready.take(item(ids[3]), 0))
            ready.clear()
            assertNull(ready.take(item(ids[2]), 0))
        } finally { ready.close() }
    }

    /** How long a tap takes to play, cold, with only the manifest fetched, and readied. Opt-in: `-Plive=true`. */
    @Test
    fun readiedStartsSooner() {
        assumeTrue("live run (-Plive=true)", System.getProperty("oriel.live") == "true")
        val id = System.getProperty("oriel.ids")?.substringBefore(',') ?: "dQw4w9WgXcQ"
        // The connection, the visitor id and the code are warm in every case, as in the app.
        start(id) { }
        app.graph.yt.clearCache()
        val a = start(id) { }
        val b = start(id) { }
        val c = start(id) { it.ready(item(id), 0, full = true); idle(4_000) { false } }
        println("READY cold=${a}ms manifest=${b}ms readied=${c}ms")
        assertTrue("cold $a, manifest only $b, readied $c", c in 0 until minOf(a, b))
    }

    private fun start(id: String, before: (ReadyVideos) -> Unit): Long {
        app.graph.caches.stream.run { keys.toList().forEach(::removeResource) }
        val ready = ReadyVideos(app, app.graph)
        val player = ready.player
        // Robolectric's AudioTrack never advances.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        try {
            before(ready)
            app.graph.caches.stream.run { keys.toList().forEach(::removeResource) }
            val began = System.nanoTime()
            val source = ready.take(item(id), 0)
            if (source != null) player.setMediaSource(source, 0) else player.setMediaItem(item(id))
            player.prepare()
            player.play()
            idle(20_000) { player.isPlaying || player.playerError != null }
            assertTrue("$id plays: ${player.playerError?.cause}", player.isPlaying)
            return (System.nanoTime() - began) / 1_000_000
        } finally { ready.close() }
    }

    /** Robolectric's clock follows the real one, so loads take the time they take. */
    private fun idle(ms: Long, until: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        var last = System.nanoTime()
        while (System.nanoTime() < end) {
            Thread.sleep(5)
            val t = System.nanoTime()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos(t - last))
            last = t
            if (until()) return true
        }
        return false
    }
}
