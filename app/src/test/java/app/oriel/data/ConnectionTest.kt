package app.oriel.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.TestApp
import app.oriel.core.YouTube
import app.oriel.data.Connection.State
import app.oriel.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Losing YouTube and getting it back, with an invented server that can be switched off. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35])
class ConnectionTest {
    @Volatile private var up = true
    private val asked = AtomicInteger()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        asked.incrementAndGet()
        if (!up) throw IOException("switched off")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("{}".toResponseBody("application/json".toMediaType())).build()
    }.build()
    private val yt = YouTube(http)
    private val connection = Connection(NetworkMonitor(ApplicationProvider.getApplicationContext()), { yt }, scope)

    @After fun stop() = scope.cancel()

    private suspend fun fail() { up = false; runCatching { yt.browse("FEfake", fresh = true) } }

    @Test fun aFailedPageIsAskedForAgainOnceYouTubeAnswers() = runBlocking {
        connection.start()
        fail()
        withTimeout(2_000) { connection.state.first { it == State.RECONNECTING } }
        val again = async(Dispatchers.Default) { connection.resumed() }
        assertNull("not while it's still down", withTimeoutOrNull(300) { again.await() })
        up = true
        withTimeout(10_000) { again.await() }
        assertTrue(connection.state.value == State.ONLINE)
    }

    @Test fun nothingIsTriedWhileTheAppIsAway() = runBlocking {
        connection.start()
        connection.onShown(false)
        fail()
        // The start's own look at the picture host is through by then.
        Thread.sleep(300)
        val before = asked.get()
        Thread.sleep(2_500)
        assertTrue("asked ${asked.get() - before} times", asked.get() == before)
    }

    @Test fun playbackIsWaitedForEvenWithTheAppAway() = runBlocking {
        connection.start()
        connection.onShown(false)
        up = false
        assertFalse(connection.reaches())
        val back = async(Dispatchers.Default) { connection.reached() }
        assertNull("not while it's still down", withTimeoutOrNull(300) { back.await() })
        up = true
        withTimeout(10_000) { back.await() }
        assertTrue(connection.reaches())
    }

    @Test fun aLostPictureWaitsForYouTubeToAnswer() = runBlocking {
        connection.start()
        fail()
        val again = async(Dispatchers.Default) { connection.pictureAgain(0) }
        assertNull("not while it's still down", withTimeoutOrNull(2_500) { again.await() })
        up = true
        withTimeout(10_000) { again.await() }
    }

    @Test fun aFailureThatWasntTheConnectionsWaits() = runBlocking {
        connection.start()
        yt.browse("FEfake", fresh = true)
        assertNull(withTimeoutOrNull(600) { connection.resumed() })
    }
}
