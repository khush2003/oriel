package app.oriel.ui

import app.oriel.core.YouTube
import app.oriel.ui.player.LiveChatModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Keeping up with a live chat: its pages, its end, a connection that fails, a chat put away. Invented answers, no network. */
class LiveChatModelTest {
    private val asked = CopyOnWriteArrayList<String>()

    private fun page(id: String, next: String?) = """{"continuationContents":{"liveChatContinuation":{
        "continuations":[${next?.let { """{"timedContinuationData":{"timeoutMs":1,"continuation":"$it"}}""" }.orEmpty()}],
        "actions":[{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{"id":"$id","authorName":{"simpleText":"@roofer"},"message":{"runs":[{"text":"hello"}]}}}}}]}}}"""

    /** A chat whose page asked for with a token is what [answer] says of it; null is YouTube refusing. */
    private fun model(answer: (token: String) -> String?): LiveChatModel {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val token = Buffer().also { chain.request().body?.writeTo(it) }.readUtf8().substringAfter("\"continuation\":\"").substringBefore('"')
            asked += token
            val said = answer(token)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (said == null) 403 else 200).message("")
                .body((said ?: "{}").toResponseBody("application/json".toMediaType())).build()
        }.build()
        return LiveChatModel(YouTube(http), retryMs = 1)
    }

    @Test fun itsPagesAreFollowedToItsEnd() = runBlocking {
        val model = model { if (it == "open") page("m1", "then") else page("m2", null) }
        withTimeout(10_000) { model.follow("open") }
        assertEquals(listOf("open", "then"), asked.toList())
        assertEquals(listOf("m2", "m1"), model.state.value.messages.map { it.id })
        assertTrue(model.state.value.over)
        withTimeout(10_000) { model.follow("open") }
        assertEquals("one that's over isn't asked for again", 2, asked.size)
    }

    @Test fun oneThatStopsAnsweringSaysSoAndStartsOver() = runBlocking {
        val model = model { if (it == "open") page("m1", "then") else null }
        withTimeout(10_000) { model.follow("open") }
        assertTrue(model.state.value.failed)
        assertEquals("what it had is kept", listOf("m1"), model.state.value.messages.map { it.id })
        assertEquals(listOf("open", "then", "then", "then", "then"), asked.toList())
        asked.clear()
        withTimeout(10_000) { model.follow("open") }
        assertEquals("trying again starts from the page's own", "open", asked.first())
    }

    @Test fun aLateAnswerDoesntReachAChatPutAway() = runBlocking {
        val sent = CountDownLatch(1)
        val hold = CountDownLatch(1)
        val model = model { sent.countDown(); hold.await(5, TimeUnit.SECONDS); page("m1", null) }
        val following = launch { model.follow("open") }
        withContext(Dispatchers.IO) { assertTrue(sent.await(5, TimeUnit.SECONDS)) }
        model.clear()
        hold.countDown()
        withTimeout(10_000) { following.join() }
        assertTrue(model.state.value.messages.isEmpty())
        assertFalse(model.state.value.over)
    }
}
