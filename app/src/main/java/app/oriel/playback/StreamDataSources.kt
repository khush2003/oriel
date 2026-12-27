package app.oriel.playback

import app.oriel.util.CrashLog
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.oriel.AppGraph
import app.oriel.core.stream.ResolvedStream
import app.oriel.core.stream.StreamRequest
import app.oriel.core.stream.StreamUnavailableException
import com.metrolist.innertubex.extraction.StreamResolveException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A video that can't be resolved to a stream; the message is user-facing. */
class StreamResolveIOException(val reason: StreamUnavailableException) : IOException(reason.message, reason)

/** A progressive request found the video is live: the item must be replayed as HLS. */
class LiveStreamIOException(val videoId: String) : IOException("Live stream")

/** YouTube couldn't be reached to resolve the stream: retried, but fewer times than a dropped read (each try is a full extraction). */
class ResolveNetworkIOException(cause: StreamUnavailableException) : IOException(cause.message, cause)

/** Asking again can't produce this item's media (no picture, a stream that ended); the message is user-facing. */
class UnplayableIOException(message: String) : IOException(message)

/**
 * The data-source chain every byte of playback goes through:
 *
 *   oriel:// URI → resolve (or find a complete cached copy, skipping the network)
 *     → stream cache (LRU, write-through)
 *     → chunked range requests → OkHttp, or the SABR reader for `sabr://` names
 *
 * Cache keys carry the itag (`a:<id>:<itag>`, `v:<id>:<itag>`), so bytes of
 * one format are never spliced with another's when a later resolve picks a
 * different client or quality. Live HLS skips the caches entirely: its
 * segments are never replayed and would only evict real content.
 */
@OptIn(UnstableApi::class)
class StreamDataSources(private val graph: AppGraph) {
    // Media gives up on a silent socket sooner than the API client does: five seconds without a
    // byte is a dead connection on a train, and the loader's retry (OrielLoadErrorPolicy) picks up
    // from the same byte on a fresh one. Same connection pool, so nothing is re-handshaken.
    private val http = OkHttpDataSource.Factory(
        graph.okHttp.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(SILENT_SECONDS, TimeUnit.SECONDS).build(),
    )

    /**
     * Network bytes: SABR names to the SABR reader, googlevideo URLs as chunked
     * range requests, each of which waits out a fresh URL's warm-up.
     */
    private val chunked = DataSource.Factory {
        val requests = WarmUpDataSource(http.createDataSource(), graph.resolver::streamForUrl)
        MeasuredDataSource(RoutingDataSource(SabrDataSource(graph.resolver), ChunkedDataSource(requests, ::chunkSizeFor)), graph.abr.throughput) {
            graph.resolver.streamForUrl(it.uri.toString())?.isWarmingUp() == true
        }
    }

    private val streamCached = CacheDataSource.Factory()
        .setCache(graph.caches.stream)
        .setUpstreamDataSourceFactory(chunked)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val playback: DataSource.Factory = ResolvingDataSource.Factory(streamCached, PlaybackResolver())

    /** Headers of the live stream last resolved, which its segment requests need too. */
    private val liveHeaders = ConcurrentHashMap<String, Map<String, String>>()

    val live: DataSource.Factory = ResolvingDataSource.Factory(graph.abr.measured(http), LiveResolver())

    private fun chunkSizeFor(spec: DataSpec): Long {
        val host = spec.uri.host ?: return 0
        if (!host.endsWith("googlevideo.com")) return 0
        val stream = graph.resolver.streamForUrl(spec.uri.toString()) ?: return 0
        // InnerTubeX asks for 512 KB–1 MB pieces; each waits on the last, so slow links stall.
        // yt-dlp reads these URLs in 10 MiB; 4 MiB wastes little on a seek.
        return if (stream.requireBoundedRange) maxOf(stream.chunkSize, BOUNDED_CHUNK) else DEFAULT_CHUNK
    }

    private fun quality() = graph.settings.streamQuality(graph.network.metered.value)

    private fun resolve(request: StreamRequest): ResolvedStream = try {
        graph.resolver.resolveBlocking(request)
    } catch (e: StreamUnavailableException) {
        // Not reaching YouTube says nothing about the video: it's retried like a dropped
        // connection, where a resolve failure would skip to the next video.
        if (e.reason == StreamResolveException.Reason.NETWORK) throw ResolveNetworkIOException(e)
        CrashLog.nonFatal(graph.context, "Resolving ${request.videoId}", e)
        throw StreamResolveIOException(e)
    }

    private fun DataSpec.to(url: String, key: String?, stream: ResolvedStream): DataSpec = buildUpon()
        .setUri(url.toUri())
        .apply { if (key != null) setKey(key) }
        .setHttpRequestHeaders(httpRequestHeaders + stream.headers)
        .build()

    private inner class PlaybackResolver : ResolvingDataSource.Resolver {
        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            val uri = dataSpec.uri
            if (uri.scheme != "oriel") return dataSpec
            val id = uri.pathSegments.firstOrNull() ?: throw UnplayableIOException("Malformed media URI")
            return when (uri.host) {
                "video" -> {
                    val height = uri.getQueryParameter("h")?.toIntOrNull() ?: MediaItems.DEFAULT_HEIGHT
                    val stream = resolve(StreamRequest(id, quality(), height))
                    if (stream.isHls) throw LiveStreamIOException(id)
                    val video = stream.video ?: throw UnplayableIOException("No picture for this video")
                    dataSpec.to(video.url, "v:$id:${video.itag}", stream)
                }
                else -> audio(dataSpec, id)
            }
        }

        private fun audio(dataSpec: DataSpec, id: String): DataSpec {
            val uri = dataSpec.uri
            val height = if (uri.host == MediaItems.KIND_AV) uri.getQueryParameter("h")?.toIntOrNull() ?: MediaItems.DEFAULT_HEIGHT else null
            if (height == null) completeCachedKey("a:$id:")?.let { return dataSpec.buildUpon().setKey(it).build() }
            val stream = resolve(StreamRequest(id, quality(), height))
            if (stream.isHls) throw LiveStreamIOException(id)
            if (height != null && dataSpec.position == 0L) rungs.warmOpening(id, height, graph.settings.current.defaultSpeed)
            return dataSpec.to(stream.url, "a:$id:${stream.itag}", stream)
        }
    }

    private inner class LiveResolver : ResolvingDataSource.Resolver {
        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            val uri = dataSpec.uri
            if (uri.scheme != "oriel") {
                // Variant playlists and segments: same session, same headers as the manifest.
                val headers = liveHeaders.values.lastOrNull() ?: return dataSpec
                return dataSpec.buildUpon().setHttpRequestHeaders(headers + dataSpec.httpRequestHeaders).build()
            }
            val id = uri.pathSegments.firstOrNull() ?: throw UnplayableIOException("Malformed media URI")
            val height = uri.getQueryParameter("h")?.toIntOrNull() ?: MediaItems.DEFAULT_HEIGHT
            val stream = resolve(StreamRequest(id, quality(), height))
            if (!stream.isHls) throw UnplayableIOException("This stream has ended")
            liveHeaders.clear()
            liveHeaders[id] = stream.headers
            return dataSpec.to(stream.url, null, stream)
        }
    }

    /** A video's other heights for [RungsMediaSource]: each its own resolve, like the one it opened on. */
    val rungs = object : RungStreams {
        private val warming: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private fun stream(videoId: String, height: Int) = graph.resolver.cached(StreamRequest(videoId, quality(), height))

        override fun offer(videoId: String, top: Int): RungStreams.Offer? =
            stream(videoId, top)?.takeUnless { it.isSabr }?.let { RungStreams.Offer(it.video?.height ?: return null, it.availableHeights) }

        override fun ready(videoId: String, height: Int): Boolean {
            val stream = stream(videoId, height) ?: return false
            val video = stream.video?.takeUnless { stream.isSabr } ?: return false
            return !stream.isWarmingUp() || graph.caches.stream.isCached("v:$videoId:${video.itag}", 0, 1)
        }

        override val throughput get() = graph.abr.throughput

        override fun warm(videoId: String, height: Int, headBytes: Long) {
            if (!warming.add("$videoId:$height")) return
            graph.scope.launch(Dispatchers.IO) {
                try {
                    val stream = runCatching { graph.resolver.resolve(StreamRequest(videoId, quality(), height)) }.getOrNull()
                    val video = stream?.video?.takeIf { !stream.isHls && !stream.isSabr } ?: return@launch
                    val spec = DataSpec.Builder().setUri(video.url.toUri()).setKey("v:$videoId:${video.itag}").setLength(headBytes).setHttpRequestHeaders(stream.headers).build()
                    runCatching { CacheWriter(streamCached.createDataSource(), spec, null, null).cache() }
                } finally {
                    warming.remove("$videoId:$height")
                }
            }
        }
    }

    /** A key under which the stream cache holds a whole stream, so it can play with no network at all. */
    private fun completeCachedKey(prefix: String): String? {
        val cache = graph.caches.stream
        return cache.keys.firstOrNull { key ->
            key.startsWith(prefix) && run {
                val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                length > 0 && cache.isCached(key, 0, length)
            }
        }
    }

    /**
     * Fetches the opening of a video into the stream cache, so the switch to it
     * starts from local bytes. Blocking; call from IO.
     */
    fun precache(videoId: String, height: Int?, speed: Float) {
        val stream = runCatching { graph.resolver.resolveBlocking(StreamRequest(videoId, quality(), height)) }.getOrNull() ?: return
        if (stream.isHls) return
        fun warm(url: String, key: String, bytes: Long) {
            val spec = DataSpec.Builder().setUri(url.toUri()).setKey(key).setPosition(0).setLength(bytes).setHttpRequestHeaders(stream.headers).build()
            runCatching { CacheWriter(streamCached.createDataSource(), spec, null, null).cache() }
        }
        warm(stream.url, "a:$videoId:${stream.itag}", precacheBytes(stream.bitrate, PRECACHE_AUDIO))
        val video = stream.video ?: return
        val lower = if (stream.isSabr || graph.abr.hold) null else {
            precacheFallback(video.height, video.bitrate, stream.availableHeights, graph.abr.meter.bitrateEstimate, speed)
        }
        // Even when starting lower, the top file supplies the ladder's index.
        val bytes = if (lower == null) precacheBytes(video.bitrate, PRECACHE_VIDEO) else Rungs.HEAD_BYTES
        warm(video.url, "v:$videoId:${video.itag}", bytes)
        if (lower != null) rungs.warm(videoId, lower, Rungs.HEAD_BYTES)
    }

    internal companion object {
        /** How long a media read waits on a silent socket. */
        const val SILENT_SECONDS = 5L
        private const val DEFAULT_CHUNK = 10L * 1024 * 1024
        private const val BOUNDED_CHUNK = 4L * 1024 * 1024
        const val PRECACHE_AUDIO = 256L * 1024
        const val PRECACHE_VIDEO = 1024L * 1024
        /** Twice the 1.5 s the player waits for before starting ([Abr.loadControl]), with the stream's index in front. */
        private const val PRECACHE_SECONDS = 3L
        private const val PRECACHE_MAX = 8L * 1024 * 1024

        fun precacheFallback(own: Int?, bitrate: Int?, heights: List<Int>, estimate: Long, speed: Float): Int? {
            if (own == null || bitrate == null || estimate <= 0) return null
            val carries = estimate * RungSelection.FRACTION / speed
            if (bitrate <= carries) return null
            val lower = heights.filter { it in 1 until own }.sortedDescending()
            return lower.firstOrNull { Rungs.bitrate(bitrate, it, own) <= carries } ?: lower.lastOrNull()
        }

        /** Enough of a stream's opening to start on at its bitrate; never less than [floor]. */
        fun precacheBytes(bitrate: Int?, floor: Long): Long =
            if (bitrate == null || bitrate <= 0) floor else (bitrate / 8L * PRECACHE_SECONDS).coerceIn(floor, maxOf(floor, PRECACHE_MAX))
    }
}
