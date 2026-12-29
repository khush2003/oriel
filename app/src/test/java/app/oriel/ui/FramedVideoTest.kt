package app.oriel.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.playUntilPosition
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.runUntilPlaybackState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.ui.player.FramedVideo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** The poster lifts off each video however it came to play: two generated clips through a real player. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = app.oriel.TestApp::class, sdk = [35])
class FramedVideoTest {
    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private lateinit var player: ExoPlayer
    private lateinit var framed: FramedVideo

    private fun clip(name: String) =
        MediaItem.Builder().setMediaId(name).setUri(File(javaClass.getResource("/video/$name.mp4")!!.toURI()).toURI().toString()).build()

    @Before
    fun setUp() {
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).setClock(FakeClock(true)).build()
        framed = FramedVideo(player)
        player.addListener(framed)
        player.setVideoSurface(Surface(SurfaceTexture(1)))
        player.setMediaItems(listOf(clip("a"), clip("b")))
        player.prepare()
    }

    @After
    fun tearDown() = player.release()

    @Test
    fun runningOnIntoTheNext() {
        player.play()
        runUntilPlaybackState(player, Player.STATE_ENDED)
        assertEquals("b", player.currentMediaItem?.mediaId)
        assertEquals("b", framed.id)
    }

    @Test
    fun skippingToTheNext() {
        playUntilPosition(player, 0, 500)
        player.seekToNextMediaItem()
        assertNotEquals("the last one's picture isn't the new one's", "b", framed.id)
        playUntilPosition(player, 1, 500)
        assertEquals("b", framed.id)
    }

    @Test
    fun runningOnWhileThePictureIsOff() {
        picture(false)
        playUntilPosition(player, 1, 500)
        assertNotEquals("b", framed.id)
        // Held inside the clip: the fake clock can reach its end before a frame is decoded.
        player.pause()
        player.seekTo(500)
        picture(true)
        runMainLooperUntil { framed.id == "b" }
    }

    private fun picture(on: Boolean) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }
}
