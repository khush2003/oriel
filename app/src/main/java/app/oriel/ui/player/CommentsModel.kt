package app.oriel.ui.player

import androidx.compose.runtime.Stable
import app.oriel.core.YouTube
import app.oriel.core.model.Comment
import app.oriel.core.model.CommentsPage
import app.oriel.core.model.SortOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CommentsState(
    val loading: Boolean = false,
    val page: CommentsPage? = null,
    val comments: List<Comment> = emptyList(),
    val continuation: String? = null,
    val loadingMore: Boolean = false,
    /** The next page failed: the list then ends in Try again rather than asking over and over. */
    val moreFailed: Boolean = false,
    val sort: List<SortOption> = emptyList(),
    val error: String? = null,
    /** The last load failed (rather than the comments being off): [error] then offers Try again. */
    val failed: Boolean = false,
    /** The comment whose replies are open under it, and those replies. */
    val thread: Comment? = null,
    val replies: List<Comment> = emptyList(),
    val repliesContinuation: String? = null,
    val loadingReplies: Boolean = false,
    val repliesFailed: Boolean = false,
)

/** The comments under one video or Short: their order, their pages, and one open thread of replies. */
@Stable
class CommentsModel(private val yt: YouTube, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(CommentsState())
    val state: StateFlow<CommentsState> = _state.asStateFlow()

    // Tracked so a new video, order or thread cancels them: a late answer would land on whatever is shown by then.
    private var job: Job? = null
    private var moreJob: Job? = null
    private var repliesJob: Job? = null
    private var firstToken: String? = null

    fun clear(to: CommentsState = CommentsState()) {
        job?.cancel()
        moreJob?.cancel()
        repliesJob?.cancel()
        firstToken = null
        _state.value = to
    }

    /** Loads the comments behind [token]; [sort] is the orders to offer if the page doesn't say. */
    fun load(token: String?, sort: List<SortOption> = emptyList()) {
        firstToken = token
        fetch(token ?: return _state.update { CommentsState(error = "Comments are turned off") }, sort)
    }

    /** [previousSort] is the orders as they were before a change of order, put back if it fails. */
    private fun fetch(token: String, sort: List<SortOption>, previousSort: List<SortOption>? = null) {
        job?.cancel()
        // A page of the old order mustn't be appended to the new list.
        moreJob?.cancel()
        closeReplies()
        _state.update { it.copy(loading = true, loadingMore = false, moreFailed = false, error = null, failed = false, comments = if (it.sort.isEmpty()) emptyList() else it.comments) }
        job = scope.launch {
            val p = answer(token)
            if (p == null) {
                _state.update { it.copy(loading = false, failed = true, error = "Couldn't load comments", sort = previousSort ?: it.sort) }
            } else {
                _state.update {
                    CommentsState(page = p, comments = p.comments, continuation = p.continuation, sort = p.sort.ifEmpty { it.sort }.ifEmpty { sort }, error = p.disabledReason)
                }
            }
        }
    }

    private suspend fun answer(token: String): CommentsPage? = withContext(Dispatchers.IO) { runCatching { yt.comments(token) }.getOrNull() }

    fun loadMore() {
        val token = _state.value.continuation ?: return
        if (_state.value.loadingMore) return
        _state.update { it.copy(loadingMore = true, moreFailed = false) }
        moreJob = scope.launch {
            val more = answer(token)
            _state.update {
                if (it.continuation != token) it
                else if (more == null) it.copy(loadingMore = false, moreFailed = true)
                else it.copy(comments = (it.comments + more.comments).distinctBy { c -> c.id }, continuation = more.continuation, loadingMore = false)
            }
        }
    }

    fun sort(option: SortOption) {
        val before = _state.value.sort
        _state.update { it.copy(sort = it.sort.map { s -> s.copy(selected = s.token == option.token) }) }
        fetch(option.token, before, previousSort = before)
    }

    /** Tries the last load again, in the order that's selected. */
    fun retry() {
        val s = _state.value.sort
        load(s.firstOrNull { it.selected }?.token ?: firstToken, s)
    }

    fun openReplies(comment: Comment) {
        val token = comment.repliesToken ?: return
        repliesJob?.cancel()
        _state.update { it.copy(thread = comment, replies = emptyList(), repliesContinuation = null, loadingReplies = true, repliesFailed = false) }
        repliesJob = scope.launch { addReplies(comment.id, token) }
    }

    fun loadMoreReplies() {
        val c = _state.value
        val token = c.repliesContinuation ?: return
        val thread = c.thread ?: return
        if (c.loadingReplies) return
        _state.update { it.copy(loadingReplies = true, repliesFailed = false) }
        repliesJob = scope.launch { addReplies(thread.id, token) }
    }

    private suspend fun addReplies(threadId: String, token: String) {
        val page = answer(token)
        // Another thread may have been opened meanwhile; these aren't its replies.
        _state.update {
            when {
                it.thread?.id != threadId -> it
                page == null -> it.copy(loadingReplies = false, repliesFailed = true)
                else -> it.copy(replies = (it.replies + page.comments).distinctBy { c -> c.id }, repliesContinuation = page.continuation, loadingReplies = false)
            }
        }
    }

    fun closeReplies() {
        repliesJob?.cancel()
        _state.update { it.copy(thread = null, replies = emptyList(), repliesContinuation = null, loadingReplies = false, repliesFailed = false) }
    }
}
