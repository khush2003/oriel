package app.oriel.ui

import androidx.compose.ui.text.input.TextFieldValue
import app.oriel.core.YouTube
import app.oriel.core.model.AccountInfo
import app.oriel.core.model.Comment
import app.oriel.core.model.CommentsPage
import app.oriel.ui.player.CommentsModel
import app.oriel.ui.player.CommentsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Writing a comment and an answer: where each lands, and what's kept when it fails. Invented answers, no network. */
class CommentsModelTest {
    private val me = AccountInfo("Tester", handle = "@tester")
    private val first = Comment("c1", "@one", text = "First", replyToken = "r1")
    private val second = Comment("c2", "@two", text = "Second", replyCount = 3, repliesToken = "more", replyToken = "r2")

    private fun model(answer: () -> String): CommentsModel {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(answer().toResponseBody("application/json".toMediaType())).build()
        }.build()
        return CommentsModel(YouTube(http), CoroutineScope(Dispatchers.Unconfined)).also {
            it.clear(CommentsState(page = CommentsPage(writeToken = "w"), comments = listOf(first, second)))
        }
    }

    private fun CommentsModel.sent(): String? = runBlocking {
        var said: String? = null
        var done = false
        send(me) { said = it; done = true }
        withTimeout(5_000) { while (!done) delay(10) }
        said
    }

    @Test fun aCommentGoesFirst() {
        val model = model { "{}" }
        model.draft = TextFieldValue("  Lovely roof ")
        assertNull(model.sent())
        val state = model.state.value
        assertEquals(listOf("Lovely roof", "First", "Second"), state.comments.map { it.text })
        assertEquals("@tester", state.comments.first().author)
        assertFalse(state.sending)
        assertEquals("", model.draft.text)
    }

    @Test fun anAnswerOpensItsThread() {
        val model = model { "{}" }
        model.answer(second)
        model.draft = TextFieldValue("Agreed")
        assertNull(model.sent())
        val state = model.state.value
        assertEquals("c2", state.thread?.id)
        assertEquals(listOf("Agreed"), state.replies.map { it.text })
        assertEquals("the older replies can still be loaded", "more", state.repliesContinuation)
        assertEquals(4, state.comments.last().replyCount)
        assertNull(state.answering)
    }

    @Test fun anAnswerToAReplyNamesItsAuthorAndCanBeTakenBack() {
        val model = model { "{}" }
        model.draft = TextFieldValue("Yes")
        model.answer(Comment("r", "@three", text = "Reply", isReply = true, replyToken = "r3"))
        assertEquals("@three Yes", model.draft.text)
        model.answer(null)
        assertEquals("Yes", model.draft.text)
    }

    @Test fun whatFailsIsKept() {
        val model = model { throw IOException("offline") }
        model.draft = TextFieldValue("Lovely roof")
        assertEquals("Couldn't post your comment", model.sent())
        assertEquals("Lovely roof", model.draft.text)
        assertEquals(2, model.state.value.comments.size)
        assertFalse(model.state.value.sending)
    }
}
