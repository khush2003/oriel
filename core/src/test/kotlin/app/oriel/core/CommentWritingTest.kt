package app.oriel.core

import app.oriel.core.parse.CommentPages
import app.oriel.core.parse.CommentRefused
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Writing comments, against invented answers in the shape youtube.com sends. No network. */
class CommentWritingTest {
    private val entities = """
        "frameworkUpdates":{"entityBatchUpdate":{"mutations":[
          {"entityKey":"k1","payload":{"commentEntityPayload":{"properties":{"commentId":"c1","content":{"content":"Lovely roof"},"publishedTime":"0 seconds ago"},"author":{"displayName":"@tester"},"toolbar":{}}}},
          {"entityKey":"s1","payload":{"engagementToolbarSurfaceEntityPayload":{"replyCommand":{"innertubeCommand":{"createCommentReplyDialogEndpoint":{"dialog":{"commentReplyDialogRenderer":{"replyButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentReplyEndpoint":{"createReplyParams":"reply-token"}}}}}}}}}}}}
        ]}}
    """
    private val thread = """{"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentKey":"k1","toolbarSurfaceKey":"s1"}}}}"""

    private fun page(header: String) = CommentPages.comments(
        Json.parseToJsonElement("""{"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[{"commentsHeaderRenderer":{$header}}]}},{"reloadContinuationItemsCommand":{"continuationItems":[$thread]}}],$entities}"""),
    )

    @Test fun aSignedInPageSaysHowToWriteAndAnswer() {
        val page = page(""""createRenderer":{"commentSimpleboxRenderer":{"submitButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentEndpoint":{"createCommentParams":"write-token"}}}}}}""")
        assertEquals("write-token", page.writeToken)
        assertEquals("reply-token", page.comments.single().replyToken)
    }

    @Test fun aSignedOutPageDoesnt() = assertNull(page(""""countText":{"simpleText":"1"}""").writeToken)

    private fun youTube(answer: String, seen: (path: String, body: String) -> Unit) = YouTube(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen(request.url.encodedPath, Buffer().also { request.body?.writeTo(it) }.readUtf8())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(answer.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    )

    @Test fun sendsTheWordsWithTheTokenAndReadsTheCommentBack() = runBlocking {
        val sent = ArrayList<Pair<String, String>>()
        val yt = youTube("""{"actionResult":{"status":"STATUS_SUCCEEDED"},"actions":[{"createCommentAction":{"contents":$thread}}],$entities}""") { path, body -> sent += path to body }
        assertEquals("Lovely roof", yt.writeComment("write-token", "Lovely roof")?.text)
        assertEquals(true, yt.writeReply("reply-token", "Thank you")?.isReply)
        assertEquals(listOf("/youtubei/v1/comment/create_comment", "/youtubei/v1/comment/create_comment_reply"), sent.map { it.first })
        val (comment, reply) = sent.map { Json.parseToJsonElement(it.second).jsonObject }
        assertEquals("write-token", comment.getValue("createCommentParams").jsonPrimitive.content)
        assertEquals("Lovely roof", comment.getValue("commentText").jsonPrimitive.content)
        assertEquals("reply-token", reply.getValue("createReplyParams").jsonPrimitive.content)
    }

    @Test fun aRefusalSaysWhy() = runBlocking {
        val yt = youTube("""{"actionResult":{"status":"STATUS_FAILED","feedback":{"simpleText":"Comments are paused"}}}""") { _, _ -> }
        assertEquals("Comments are paused", assertFailsWith<CommentRefused> { yt.writeComment("t", "Hi") }.message)
    }
}
