package io.github.marckuku.listentime.core.media

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import io.github.marckuku.listentime.core.protocol.PlaybackAuthorization
import io.github.marckuku.listentime.core.protocol.localFile
import io.github.marckuku.listentime.core.protocol.url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Prefetches the next audiobook episode's link and first 512 KB (two 256 KB cache fragments) shortly before the
 * current episode ends, so chapter transitions and on-device transcription start immediately from local disk cache.
 */
@UnstableApi
internal class EpisodePrefetcher(
    private val scope: CoroutineScope,
    private val resolveLink: suspend (trackId: String) -> PlaybackAuthorization?,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Entry(
        val trackId: String,
        val albumId: String,
        val createdAtMs: Long,
        val link: Deferred<PlaybackAuthorization?>,
    )

    private val cacheWrite = Mutex()
    private var transport: PrefetchTransport? = null
    private var current: Entry? = null
    private var cacheJob: Job? = null
    private var writer: CacheWriter? = null
    private var triggeredRevision: Long = -1L

    fun attach(transport: PrefetchTransport?) {
        this.transport = transport
    }

    fun detach() {
        drop()
        transport = null
        triggeredRevision = -1L
    }

    /** Allows the next episode revision to trigger prefetching without discarding an already-fetched link. */
    fun resetTrigger() {
        triggeredRevision = -1L
    }

    fun hasTriggered(revision: Long): Boolean = triggeredRevision == revision

    fun dropIfDifferentAlbum(albumId: String) {
        val active = current ?: return
        if (active.albumId != albumId) drop()
    }

    fun drop() {
        current?.link?.cancel()
        writer?.cancel()
        transport?.cancelInFlight()
        cacheJob?.cancel()
        current = null
        cacheJob = null
        writer = null
    }

    /**
     * Resolves [nextTrackId] and writes its opening [PrefetchHeadBytes] into the shared episode cache once per [revision].
     * Failures are ignored: prefetching is purely an optimization.
     */
    fun start(revision: Long, albumId: String, nextTrackId: String) {
        if (triggeredRevision == revision) return
        triggeredRevision = revision
        val key = "episode:$albumId:$nextTrackId"
        drop()
        val link = scope.async {
            try {
                resolveLink(nextTrackId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        current = Entry(trackId = nextTrackId, albumId = albumId, createdAtMs = clockMs(), link = link)
        cacheJob = scope.launch {
            val resolved = try {
                link.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@launch
            val url = resolved.url ?: return@launch
            if (resolved.localFile != null) return@launch
            try {
                writeHeadToCache(key, url.toString())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Read-ahead is best effort.
            }
        }
    }

    /**
     * Takes over any prefetched authorization matching [albumId]/[trackId] and aborts the background head download
     * immediately (with a bounded wait) so ExoPlayer can take over writing the rest of the episode without stalling.
     */
    suspend fun take(
        albumId: String,
        trackId: String,
        credentialsVersion: String?,
    ): PlaybackAuthorization? {
        val ready = current ?: return null
        if (ready.trackId != trackId || ready.albumId != albumId) return null
        current = null
        val pendingCache = cacheJob
        cacheJob = null
        val fresh = clockMs() - ready.createdAtMs <= PrefetchTtlMs
        val resolved = try {
            if (!fresh) {
                ready.link.cancel()
                null
            } else {
                val awaited = withTimeoutOrNull(PrefetchLinkTimeoutMs) { ready.link.await() }
                if (awaited == null && !ready.link.isCompleted) {
                    Log.w(Tag, "prefetch link timed out for track=$trackId after ${PrefetchLinkTimeoutMs}ms; falling back")
                    ready.link.cancel()
                }
                awaited
            }
        } catch (cancelled: CancellationException) {
            ready.link.cancel()
            // Cancellation of the speculative task alone must not cancel an active play command.
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            null
        } finally {
            writer?.cancel()
            writer = null
            transport?.cancelInFlight()
            pendingCache?.cancel()
        }
        if (pendingCache != null) {
            withTimeoutOrNull(PrefetchCancelTimeoutMs) { pendingCache.join() }
        }
        if (resolved == null || resolved.credentialsVersion != credentialsVersion) return null
        return resolved
    }

    private suspend fun writeHeadToCache(key: String, url: String) = cacheWrite.withLock {
        val factory = transport?.cacheFactory ?: return@withLock
        val cache = factory.cache ?: return@withLock
        // SimpleCache.isCached requires a non-negative length even for a partially cached item.
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        val headBytes = if (length > 0) minOf(length, PrefetchHeadBytes) else PrefetchHeadBytes
        if (cache.isCached(key, 0, headBytes)) return@withLock
        val activeWriter = CacheWriter(
            factory.createDataSourceForDownloading(),
            DataSpec.Builder().setUri(Uri.parse(url)).setKey(key).setLength(headBytes).build(),
            null,
            null,
        )
        writer = activeWriter
        try {
            runInterruptible(Dispatchers.IO) { activeWriter.cache() }
        } finally {
            activeWriter.cancel()
            if (writer === activeWriter) writer = null
        }
    }

    companion object {
        private const val Tag = "EpisodePrefetcher"

        /** How far into an episode the next one is cached, when its outro does not end it sooner. */
        const val TriggerProgressFraction = 0.9

        /** How long before the episode's real end the next one is read ahead. */
        const val TriggerLeadMs = 30_000L

        /** How long a prefetched link remains trusted before playback asks the server afresh. */
        const val PrefetchTtlMs = 30 * 60_000L

        /** First 512 KB (30–60 s of speech audio) committed on close for instant playback and ASR start. */
        const val PrefetchHeadBytes = 512L * 1024L

        /** Upper bound for waiting on an in-flight prefetch link resolution before falling back to a direct resolve. */
        const val PrefetchLinkTimeoutMs = 3_000L

        /** Upper bound for waiting on a cancelled prefetch writer before opening the next episode. */
        const val PrefetchCancelTimeoutMs = 1_500L
    }
}
