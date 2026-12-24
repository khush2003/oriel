package app.oriel.core

import app.oriel.core.model.Comment
import app.oriel.core.parse.CommentPages
import kotlinx.serialization.json.put

/** The longest comment YouTube takes. */
const val COMMENT_LIMIT = 10_000

/** Writes [text] under the video whose comments gave [token], in public, as the account signed in. */
suspend fun YouTube.writeComment(token: String, text: String): Comment? =
    CommentPages.written(raw("comment/create_comment") { put("commentText", text); put("createCommentParams", token) })

/** Answers the comment that gave [token]. */
suspend fun YouTube.writeReply(token: String, text: String): Comment? =
    CommentPages.written(raw("comment/create_comment_reply") { put("commentText", text); put("createReplyParams", token) })?.copy(isReply = true)
