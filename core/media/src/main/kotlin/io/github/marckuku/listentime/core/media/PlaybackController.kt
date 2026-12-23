package io.github.marckuku.listentime.core.media

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.marckuku.listentime.core.account.AccountRepository
import io.github.marckuku.listentime.core.account.UsageLedger
import io.github.marckuku.listentime.core.download.DownloadManager
import io.github.marckuku.listentime.core.model.AlbumDetail
import io.github.marckuku.listentime.core.model.AlbumSkip
import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.ReadPolicy
import io.github.marckuku.listentime.core.model.Track
import io.github.marckuku.listentime.core.model.XmlyException
import io.github.marckuku.listentime.core.protocol.PlaybackAuthorization
import io.github.marckuku.listentime.core.protocol.XmlyAlbum
import io.github.marckuku.listentime.core.protocol.XmlyHistory
import io.github.marckuku.listentime.core.protocol.XmlyPlayback
import io.github.marckuku.listentime.core.protocol.XmlySkip
import io.github.marckuku.listentime.core.protocol.localFile
import io.github.marckuku.listentime.core.protocol.offline
import io.github.marckuku.listentime.core.protocol.url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The single path from episode selection to audible playback. All player access and immediate meter boundaries
 * belong to the main thread. The mutex serializes quota, sources and credential changes, not player callbacks.
 */
@MainThread
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackController(
    private val accounts: AccountRepository,
    private val ledger: UsageLedger,
    private val resolver: XmlyPlayback,
    private val catalogue: XmlyAlbum,
    private val progress: PlaybackProgressStore,
    private val history: XmlyHistory,
    val historyUpload: HistoryUploader,
    private val bookmarks: PlaybackBookmarkStore,
    private val skips: AlbumSkipStore,
    private val audio: AlbumAudioStore,
    private val sleep: SleepTimerStore,
    private val skipSource: XmlySkip,
    private val sessions: PlaybackSessionStore,
    private val listens: ListenHistoryStore,
    private val downloads: DownloadManager,
    private val awaitLedger: suspend () -> Unit,
) {
    private class OpenSource(
        val mediaId: String,
        val authorization: PlaybackAuthorization,
        var refreshes: Int,
        var startPositionMs: Long,
    ) {
        var observation: PlaybackProgress? = null
        /** Set once audible playback has actually run on this source (survives cloud-restore observation resets). */
        var everPlayed = false
        // A skipped outro finishes the episode while ExoPlayer is still READY at the skip point.
        var finished = false
        var guardingEnd = false
        var bufferWait: BufferWait? = null
        var retriedStall = false
        var checkpoint: PlaybackProgress? = null
        var checkpointAt = SystemClock.elapsedRealtime()
        /** Set when the listener chose to hear the outro by seeking into it. */
        var skipOff = false
        /**
         * Where the listener chose to start (a retry, a resume after the service restarted, a bookmark), until they seek.
         * It keeps the outro only when it lies inside it, and keeps a later intro change from moving them.
         */
        var chosenStartMs: Long? = null
    }

    private class BufferWait(val startedAt: Long, var bufferedMs: Long) {
        var progressedAt = startedAt
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ordered = Mutex()
    private val engine = MutableStateFlow<ExoPlayer?>(null)
    /** Wired by [PlaybackArbiter]: music stops when an episode takes the player. */
    internal var stopMusic: () -> Unit = {}
    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()

    private val queueCoordinator = AlbumQueueCoordinator(
        accounts = accounts,
        resolver = resolver,
        catalogue = catalogue,
        awaitLedger = awaitLedger,
        scope = scope,
        errorCodeOf = ::errorCode,
        canMutate = { accountChanges == 0 },
    )
    val queue = queueCoordinator.state

    private val prefetcher = EpisodePrefetcher(
        scope = scope,
        resolveLink = { trackId -> resolver.resolve(trackId, accounts.primaryCredentials(), ledger::queryQuota) },
    )

    private val sleepController = SleepTimerController(
        readMinutes = sleep::minutes,
        saveMinutes = sleep::setMinutes,
        scope = scope,
        onExpire = ::pause,
    )
    val sleepTimer = sleepController.state

    private val mutableSpeed = MutableStateFlow(1f)
    /** The speed of the album that is loaded. */
    val speed = mutableSpeed.asStateFlow()
    private val mutableVolume = MutableStateFlow(1f)
    /** The volume of the album that is loaded, from 0 to 1. Mute is separate and covers every album until the app closes. */
    val volume = mutableVolume.asStateFlow()
    private val mutableMuted = MutableStateFlow(false)
    val muted = mutableMuted.asStateFlow()
    private val mutableSkip = MutableStateFlow(AlbumSkip())
    /** The intro and outro skipped for the album that is loaded. */
    val skip = mutableSkip.asStateFlow()

    private var revision = 0L
    private var command: Job? = null
    private var clock: Job? = null
    private var sampling: Job? = null
    private var opened: OpenSource? = null
    // A paused item left on ExoPlayer until the next authorized item can replace it.
    private var retainedMediaId: String? = null
    private var cloudRestore: Job? = null
    private var cloudIntent = 0L
    /** Overlaps ExoPlayer's asynchronous lock release and acquisition on either side of a transition. */
    private var transitionWakeLock: TransitionWakeLock? = null
    /** True from episode completion until auto-advance hands off to open() or stops at album end. */
    private var autoAdvancing = false
    private var restoreProgressOnRetry = false

    internal val isTransitioning: Boolean
        get() = autoAdvancing || (mutableState.value.phase == PlaybackPhase.Preparing && mutableState.value.wantsToPlay)
    /** The account of an episode that is not loaded (restored, or left by a detached service). Its bookmarks stay with it until play. */
    private var pendingAccount: String? = null
    private var admitted = false
    private var wasPlaying = false
    private var accountChanges = 0
    private var sessionVersion = 0L

    private val listener = object : Player.Listener {
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val source = opened?.takeIf { it.mediaId == newPosition.mediaItem?.mediaId } ?: return
            historyUpload.resetPositionAnchor()
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            // Seeks from system controls can arrive here without going through seekTo().
            cancelCloudRestore()
            source.bufferWait = null
            if (!autoAdvancing) source.finished = false
            if (source.observation == null) source.startPositionMs = newPosition.positionMs
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!isCurrent(player)) return
            recordPlaying(player, events.contains(Player.EVENT_POSITION_DISCONTINUITY))
            val request = revision
            val error = player.playerError
            when {
                admitted && error != null -> scope.launch(Dispatchers.Main) {
                    if (request == revision && admitted && isCurrent(player) && player.playerError === error) {
                        handleSourceError(player, error)
                    }
                }
                // Already on the application looper. Revoke admission before another event can finish this item.
                admitted && player.playbackState == Player.STATE_ENDED -> finishEpisode("player")
                admitted && player.playbackState == Player.STATE_READY -> {
                    val becameReady = events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
                    opened?.let { guardEpisodeEnd(player, it, becameReady) }
                    publishPlayer(player)
                }
                else -> publishPlayer(player)
            }
        }
    }

    init { restoreSession() }

    /**
     * [cacheWriter] writes the beginning of an episode into the disk cache ahead of play, built from the player's own
     * data source so the same redirects and headers apply. Null keeps only what playing itself caches.
     */
    internal fun attach(
        player: ExoPlayer,
        prefetchTransport: PrefetchTransport? = null,
        transitionWakeLock: TransitionWakeLock? = null,
    ) {
        check(engine.value == null)
        prefetcher.attach(prefetchTransport)
        this.transitionWakeLock = transitionWakeLock
        player.addListener(listener)
        engine.value = player
        clock = scope.launch {
            var ticks = 0
            while (true) {
                delay(250)
                if (isCurrent(player)) {
                    if (admitted && player.isPlaying) opened?.let { source ->
                        observeProgress(player, source)
                        checkpointProgress(source)
                        val end = source.endAt(player.duration, player.currentPosition)
                        if (end != null) {
                            finishEpisode(end)
                            return@let
                        }
                        guardEpisodeEnd(player, source)
                        prefetchNext(player, source)
                        if (cloudRestore == null && player.playbackState == Player.STATE_READY) {
                            val selection = mutableState.value.selection
                            val position = source.observation?.positionMs
                            if (selection != null && position != null) historyUpload.observe(
                                source.authorization, selection.album.id, selection.track.historyDirection, position,
                            )
                            if (selection != null && position != null) listens.observe(
                                selection.album, selection.track, position, (selection.track.durationSeconds * 1_000).toLong(),
                            )
                        }
                    }
                    publishPlayer(player)
                    if (admitted) opened?.let { checkBuffering(player, it) }
                }
                if (++ticks % 4 == 0) sample()
            }
        }
    }

    internal fun detach(player: ExoPlayer) {
        if (engine.value !== player) return
        queueCoordinator.cancelWork()
        val position = if (isCurrent(player) && opened?.finished != true) {
            player.currentPosition.coerceAtLeast(0)
        } else mutableState.value.positionMs
        val request = supersede()
        player.removeListener(listener)
        engine.value = null
        pendingAccount = opened?.authorization?.accountIdentity ?: pendingAccount
        opened = null
        retainedMediaId = null
        autoAdvancing = false
        prefetcher.detach()
        transitionWakeLock?.release()
        transitionWakeLock = null
        clock?.cancel()
        val current = mutableState.value
        if (current.phase != PlaybackPhase.Failed && current.selection != null) {
            val phase = if (current.phase == PlaybackPhase.Ended) PlaybackPhase.Ended else PlaybackPhase.Paused
            mutableState.value = current.copy(phase = phase, wantsToPlay = false, positionMs = position, canSeek = true)
        }
        completeCommand(request) { settleCurrent(keepUnsettled = true) }
    }

    private var pendingQueueTarget: Pair<String, String>? = null

    fun playAlbum(detail: AlbumDetail, track: Track) {
        if (accountChanges > 0) return
        val current = mutableState.value
        val loaded = current.selection?.takeIf { it.track.id == track.id && it.album.id == detail.album.id } != null
        if (!loaded) cancelCloudRestore()
        // With a failed queue, tapping the loaded episode rebuilds the queue and keeps it playing.
        if (loaded && queue.value.errorCode == null) {
            queueCoordinator.cancelWork()
            pendingQueueTarget = null
            resumeAt()
            return
        }
        val target = detail.album.id to track.id
        if (queue.value.isLoading && pendingQueueTarget == target) return
        pendingQueueTarget = target
        // Resolve the official page before replacing the queue or stopping current audio.
        queueCoordinator.readQueue(onApplied = ::applyQueueChoice) { credentials ->
            try {
                queueCoordinator.readChoice(detail, track.id, track, credentials, keepLoaded = loaded)
            } finally {
                if (pendingQueueTarget == target) pendingQueueTarget = null
            }
        }
    }

    /**
     * Plays an episode from its saved position. When [seekIfLoaded] is true (e.g. bookmark jump), tapping the already
     * loaded episode seeks to [positionMs]; when false (e.g. history resume), tapping the already loaded episode
     * keeps its live position and simply resumes if paused without rewinding.
     */
    fun playSaved(albumId: String, trackId: String, positionMs: Long, seekIfLoaded: Boolean = true) {
        if (accountChanges > 0) return
        val selection = mutableState.value.selection
        val loaded = selection != null && selection.track.id == trackId && selection.album.id == albumId
        if (loaded && queue.value.errorCode == null) {
            if (seekIfLoaded) {
                seekOrReopen(positionMs)
            } else {
                queueCoordinator.cancelWork()
                pendingQueueTarget = null
                resumeAt()
            }
            return
        }
        val target = albumId to trackId
        if (queue.value.isLoading && pendingQueueTarget == target) return
        pendingQueueTarget = target
        cancelCloudRestore()
        queueCoordinator.readQueue(onApplied = ::applyQueueChoice) { credentials ->
            try {
                queueCoordinator.readChoice(catalogue.detail(albumId), trackId, null, credentials, positionMs = positionMs)
            } finally {
                if (pendingQueueTarget == target) pendingQueueTarget = null
            }
        }
    }

    /**
     * Plays an episode of an album from its saved progress, as a downloaded episode is played. The album is read from
     * the server unless that episode is already loaded.
     */
    fun playEpisode(albumId: String, trackId: String) {
        if (accountChanges > 0) return
        val selection = mutableState.value.selection
        val loaded = selection != null && selection.track.id == trackId && selection.album.id == albumId
        if (loaded && queue.value.errorCode == null) {
            queueCoordinator.cancelWork()
            pendingQueueTarget = null
            resumeAt()
            return
        }
        val target = albumId to trackId
        if (queue.value.isLoading && pendingQueueTarget == target) return
        pendingQueueTarget = target
        cancelCloudRestore()
        queueCoordinator.readQueue(onApplied = ::applyQueueChoice) { credentials ->
            try {
                queueCoordinator.readChoice(catalogue.detail(albumId), trackId, null, credentials, keepLoaded = loaded)
            } finally {
                if (pendingQueueTarget == target) pendingQueueTarget = null
            }
        }
    }

    /**
     * Adds the album page after ([forward]) or before the queue's window, as the queue sheet scrolls toward that end.
     * What is playing is left alone; a queue rebuilt in the meantime wins over the page.
     */
    fun loadMoreQueue(forward: Boolean) {
        queueCoordinator.loadMore(forward = forward, onApplied = ::applyQueueChoice)
    }

    fun playQueued(trackId: String) {
        if (accountChanges > 0) return
        val choice = queueCoordinator.selectInWindow(trackId) ?: return
        if (mutableState.value.selection?.track?.id == trackId) {
            resumeAt()
        } else {
            applyQueueChoice(choice)
        }
    }

    fun previousEpisode() = moveEpisode(forward = false)

    fun nextEpisode() = moveEpisode(forward = true)

    private fun moveEpisode(forward: Boolean, fromAutoAdvance: Boolean = false) {
        val current = mutableState.value.selection?.track ?: return
        queueCoordinator.move(
            current = current,
            forward = forward,
            fromAutoAdvance = fromAutoAdvance,
            onBeforeMove = ::cancelCloudRestore,
            onApplied = { choice ->
                applyQueueChoice(choice)
                if (fromAutoAdvance && choice.target == null) endAutoAdvance()
            },
            onAutoAdvanceError = { endAutoAdvance(it) },
            onNoAction = { if (fromAutoAdvance) endAutoAdvance() },
        )
    }

    private fun endAutoAdvance(errorCode: String? = null) {
        if (!autoAdvancing) return
        autoAdvancing = false
        transitionWakeLock?.release()
        val current = mutableState.value
        mutableState.value = current.copy(
            phase = if (errorCode == null) PlaybackPhase.Ended else PlaybackPhase.Failed,
            wantsToPlay = false,
            canSeek = errorCode == null && current.canSeek,
            errorCode = errorCode,
        )
    }

    /** Looks for episodes the album gained since the queue was built. What is playing is left alone. */
    fun checkNewEpisodes() {
        queueCoordinator.checkNewEpisodes(onApplied = ::applyQueueChoice)
    }

    private fun clearQueue() {
        queueCoordinator.clear()
        prefetcher.drop()
        pendingAccount = null
    }

    private fun applyQueueChoice(choice: QueueChoice) {
        val target = choice.target
        val currentId = target?.id ?: mutableState.value.selection?.track?.id
        if (currentId != null) rememberSession(choice.queue, currentId)
        queueCoordinator.publishWindow(choice.queue, currentId, added = choice.added)
        // A queue refresh alone owns neither playback state nor the transition lock.
        if (target == null) return
        val album = choice.queue.detail.album
        val loaded = mutableState.value.selection?.takeIf { it.track.id == target.id && it.album.id == album.id }
        if (choice.keepLoaded && loaded != null) {
            resumeAt()
        } else {
            open(PlaybackSelection(target, album), position = choice.positionMs)
        }
    }

    /** Remembers what is loaded, so that it comes back after the app is swiped away, killed or the phone restarts. */
    private fun rememberSession(queue: AlbumPlaybackQueue, trackId: String) {
        val version = ++sessionVersion
        scope.launch {
            // The same identity the source is authorized under, and its saved progress is filed under.
            val account = accounts.primaryCredentials()?.identity ?: "anonymous"
            sessions.save(version, PlaybackSession(account, trackId, queue.detail, queue.items, queue.firstPage, queue.lastPage, queue.total))
        }
    }

    private fun forgetSession() {
        val version = ++sessionVersion
        scope.launch { sessions.save(version, null) }
    }

    /**
     * Brings back, paused, what was loaded when the app last ran. Nothing is resolved or charged until play. Anything
     * the listener starts in the meantime wins.
     */
    private fun restoreSession() {
        val version = sessionVersion
        val request = revision
        val intent = queueCoordinator.currentIntent
        scope.launch {
            try {
                awaitLedger()
                val saved = sessions.read() ?: return@launch
                // Another account's episode stays saved for that account; it is not shown under this one.
                if (saved.account != (accounts.primaryCredentials()?.identity ?: "anonymous")) return@launch
                val queue = AlbumPlaybackQueue.restore(saved.detail, saved.items, saved.firstPage, saved.lastPage, saved.total)
                    ?: return@launch
                val track = queue.items.firstOrNull { it.id == saved.trackId } ?: return@launch
                val local = progress.latest(saved.account, track.id)
                if (version != sessionVersion || request != revision || intent != queueCoordinator.currentIntent ||
                    queueCoordinator.isBusy || accountChanges > 0 || mutableState.value.selection != null
                ) return@launch
                val album = queue.detail.album
                val duration = (track.durationSeconds * 1000).toLong().coerceAtLeast(0)
                val finished = local != null && (local.finished || (duration > 0 && local.positionMs >= duration))
                queueCoordinator.restore(queue, track.id)
                mutableSkip.value = skips.get(album.id)
                audio.get(album.id).let {
                    mutableSpeed.value = it.speed
                    mutableVolume.value = it.volume
                }
                // Play reads the saved progress again, so newer cloud progress from another device still applies.
                restoreProgressOnRetry = true
                pendingAccount = saved.account
                mutableState.value = PlaybackState(
                    PlaybackSelection(track, album),
                    if (finished) PlaybackPhase.Ended else PlaybackPhase.Paused,
                    positionMs = when {
                        finished -> duration
                        local == null -> 0
                        duration > 0 -> local.positionMs.coerceAtMost(duration)
                        else -> local.positionMs
                    },
                    durationMs = duration,
                    canSeek = true,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Nothing to bring back; the player starts empty.
            }
        }
    }

    /** Speed is remembered for the album that is loaded. Listening time before a change is billed at the old speed. */
    fun setSpeed(value: Float) {
        if (!value.isFinite() || value < PlaybackMinSpeed || value > PlaybackMaxSpeed) return
        mutableSpeed.value = value
        mutableState.value.selection?.let { audio.setSpeed(it.album.id, value) }
        engine.value?.setPlaybackSpeed(value)
        if (!admitted) return
        val request = revision
        scope.launch(Dispatchers.Main) {
            ordered.withLock {
                if (admitted && request == revision) try {
                    ledger.sampleCurrentState(speed = value.toDouble())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (request == revision) fail(request, failure)
                }
            }
        }
    }
    /** Volume is remembered for the album that is loaded. */
    fun setVolume(value: Float) {
        if (!value.isFinite()) return
        val level = value.coerceIn(0f, 1f)
        mutableVolume.value = level
        mutableState.value.selection?.let { audio.setVolume(it.album.id, level) }
        applyVolume()
    }

    fun setMuted(muted: Boolean) {
        mutableMuted.value = muted
        applyVolume()
    }

    private fun applyVolume() {
        engine.value?.volume = if (mutableMuted.value) 0f else mutableVolume.value
    }

    fun toggle() {
        val current = mutableState.value
        if (current.wantsToPlay || queueCoordinator.isBusy) pause() else resume()
    }

    fun resume() = resumeAt(advanceFinished = true)

    private fun resumeAt(explicitPosition: Long? = null, advanceFinished: Boolean = false) {
        if (accountChanges > 0) return
        val current = mutableState.value
        val selection = current.selection ?: return
        if (current.wantsToPlay) return
        // A finished episode replays from the beginning. The play button hands it over to the next one when there is one.
        val restart = if (explicitPosition == null && current.phase == PlaybackPhase.Ended) {
            if (advanceFinished && queueCoordinator.hasNext(selection.track.id)) {
                moveEpisode(forward = true)
                return
            }
            0L
        } else explicitPosition
        queueCoordinator.cancelWork()
        val player = engine.value
        val source = opened
        if (player == null || source == null || player.playbackState == Player.STATE_IDLE || current.phase == PlaybackPhase.Failed) {
            val position = restart ?: when {
                current.phase == PlaybackPhase.Ended -> 0L
                restoreProgressOnRetry -> null
                else -> current.positionMs
            }
            open(selection, position)
            return
        }
        // The loaded source plays on: the other kind of content still stops, as when it is opened again.
        stopMusic()
        val request = supersede()
        mutableState.value = current.copy(phase = PlaybackPhase.Preparing, wantsToPlay = true, errorCode = null, canSeek = false)
        prepareCommand(request) {
            verifyAccount(source.authorization)
            settleCurrent(keepUnsettled = true)
            currentCoroutineContext().ensureActive()
            startMeter(source.authorization)
            currentCoroutineContext().ensureActive()
            val target = restart ?: if (current.phase == PlaybackPhase.Ended) 0L else null
            if (target != null) {
                source.finished = false
                val begin = if (target == 0L) introStart(0L, current.durationMs) else target
                source.observation = null
                source.everPlayed = false
                source.startPositionMs = begin
                source.skipOff = false
                source.chosenStartMs = target.takeIf { it != 0L }
                player.seekTo(begin)
            }
            admitted = true
            mutableState.value = mutableState.value.copy(phase = PlaybackPhase.Buffering)
            player.play()
            recordPlaying(player)
            publishPlayer(player)
        }
    }

    fun pause() {
        queueCoordinator.cancelWork()
        autoAdvancing = false
        transitionWakeLock?.release()
        val current = mutableState.value
        if (current.selection == null || (!current.wantsToPlay && !admitted)) return
        val request = supersede()
        if (retainedMediaId != null) clearSource()
        val phase = if (opened?.finished == true) PlaybackPhase.Ended else PlaybackPhase.Paused
        mutableState.value = mutableState.value.copy(phase = phase, wantsToPlay = false)
        completeCommand(request) { settleCurrent() }
    }

    fun seekTo(positionMs: Long) {
        val current = mutableState.value
        if (current.canSeek) {
            cancelCloudRestore()
            if (current.phase == PlaybackPhase.Ended) queueCoordinator.cancelWork()
            val target = positionMs.coerceIn(0, current.durationMs)
            if (opened == null) {
                // Nothing is loaded until play. The position chosen here is where play starts, in place of the saved progress.
                restoreProgressOnRetry = false
                mutableState.value = current.copy(
                    positionMs = target,
                    phase = if (current.phase == PlaybackPhase.Ended) PlaybackPhase.Paused else current.phase,
                )
                return
            }
            // Only a seek into the outro keeps it. Anywhere earlier, the outro still ends the episode.
            opened?.let { source ->
                source.chosenStartMs = null
                val skip = mutableSkip.value
                source.skipOff = skip.outroSeconds > 0 &&
                    skipApplies(current.durationMs, skip) &&
                    target >= current.durationMs - skip.outroSeconds * 1_000L
            }
            engine.value?.seekTo(target)
        }
    }

    /** Back to where an episode begins: past its intro, as when it starts. */
    fun goToStart() = seekTo(introStart(0L, mutableState.value.durationMs))

    fun bookmarkEpisode(): BookmarkEpisode? {
        if (accountChanges > 0) return null
        val selection = mutableState.value.selection ?: return null
        val episode = BookmarkEpisode(selection.album.id, selection.track.id)
        // A restored episode can be bookmarked before it is opened, while its saved account is still pending.
        if (opened == null) return episode.takeIf { pendingAccount != null }
        return episode.takeIf { engine.value?.let(::isCurrent) == true }
    }

    /** Capture the player clock now; the time spent typing a note does not move this point. */
    fun captureBookmark(episode: BookmarkEpisode): BookmarkDraft? {
        val position = bookmarkPosition(episode) ?: return null
        val selection = mutableState.value.selection ?: return null
        val source = BookmarkSource(
            albumTitle = selection.album.title,
            trackTitle = selection.track.title.ifBlank { selection.album.title },
            anchor = selection.album.artist,
            coverUrl = selection.album.coverUrl ?: selection.track.coverUrl,
        )
        return BookmarkDraft(episode, position, System.currentTimeMillis(), source)
    }

    suspend fun listBookmarks(episode: BookmarkEpisode): List<PlaybackBookmark> {
        checkBookmarkEpisode(episode)
        return bookmarks.list(episode)
    }

    suspend fun addBookmark(draft: BookmarkDraft, note: String): PlaybackBookmark {
        checkBookmarkEpisode(draft.episode)
        return bookmarks.add(draft, note)
    }

    suspend fun editBookmark(bookmark: PlaybackBookmark, note: String): PlaybackBookmark {
        checkBookmarkEpisode(bookmark.episode)
        return bookmarks.edit(bookmark, note)
    }

    suspend fun deleteBookmark(bookmark: PlaybackBookmark) {
        checkBookmarkEpisode(bookmark.episode)
        bookmarks.delete(bookmark)
    }

    fun playBookmark(bookmark: PlaybackBookmark): Boolean {
        if (bookmarkPosition(bookmark.episode) == null) return false
        if (mutableState.value.selection == null) return false
        seekOrReopen(bookmark.positionMs)
        return true
    }

    /** A bookmark is a manual position. Neither a pending next episode nor cloud resume may override it. */
    private fun seekOrReopen(positionMs: Long) {
        val current = mutableState.value
        val selection = current.selection ?: return
        val target = positionMs.coerceIn(0, current.durationMs)
        queueCoordinator.cancelWork()
        when {
            // An in-place seek clamps the exact end to the last frame. Reopen with the saved start so that
            // this is not mistaken for a natural finish (which would advance the queue or consume the timer).
            target == current.durationMs -> open(selection, target)
            current.wantsToPlay -> seekTo(target)
            else -> resumeAt(target)
        }
    }

    private fun bookmarkPosition(episode: BookmarkEpisode): Long? {
        val current = mutableState.value
        if (!current.canSeek || bookmarkEpisode() != episode) return null
        val position = if (opened == null) current.positionMs else engine.value?.currentPosition
        return position?.coerceIn(0, current.durationMs)
    }

    private fun checkBookmarkEpisode(episode: BookmarkEpisode) {
        if (bookmarkEpisode() != episode) throw XmlyException("stale_bookmark")
    }

    fun skipBack() = skipBy(-PlaybackSkipMillis)

    fun skipForward() = skipBy(PlaybackSkipMillis)

    private fun skipBy(deltaMs: Long) {
        val position = if (opened == null) mutableState.value.positionMs else (engine.value?.currentPosition ?: return)
        seekTo(position + deltaMs)
    }

    private fun skipApplies(durationMs: Long, skip: AlbumSkip = mutableSkip.value) =
        durationMs > 0 && (skip.introSeconds + skip.outroSeconds) * 1_000L < durationMs

    /** Where an episode that begins at [positionMs] starts: not before the end of the intro. */
    private fun introStart(positionMs: Long, durationMs: Long): Long {
        val intro = mutableSkip.value.introSeconds * 1_000L
        return if (skipApplies(durationMs) && positionMs < intro) intro else positionMs
    }

    /**
     * Reads the episode after this one once it is close to ending: its link is kept for the switch, and its audio is
     * written to the cache. The point is the real end of the episode, which the outro skip brings forward, not the
     * file's last frame; [PrefetchLeadMs] before that, but never past [PrefetchAt] of the episode. Only the next one is
     * read, not the rest of the queue.
     *
     * The link is asked for the way playing it would ask, so what switching skips is the asking alone: the listening
     * time is still started and settled as it always is. A failure is left alone; the cache is an optimisation, and
     * changing episodes finds its own link.
     */
    private fun prefetchNext(player: ExoPlayer, source: OpenSource) {
        if (prefetcher.hasTriggered(revision)) return
        // The episode may already have ended in this tick, and the one that follows is the one playing now.
        if (!isCurrent(player)) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val skip = mutableSkip.value
        val ending = duration - if (skipApplies(duration, skip)) skip.outroSeconds * 1_000L else 0L
        val from = minOf(
            (duration * EpisodePrefetcher.TriggerProgressFraction).toLong(),
            ending - EpisodePrefetcher.TriggerLeadMs,
        ).coerceAtLeast(0L)
        if (player.currentPosition < from) return
        if (sleepController.atEpisodeEnd) return
        val albumId = mutableState.value.selection?.album?.id ?: return
        val current = source.authorization.track
        val next = queueCoordinator.neighbor(current.id, forward = true)
        if (next == null) {
            // Silently page ahead before reaching the end of a 200-episode window so the next tick can prefetch it.
            if (queueCoordinator.hasLaterPage()) loadMoreQueue(forward = true)
            return
        }
        // A finished download plays from its own file; there is nothing to read ahead for.
        if (downloads.completedFile(next.id) != null) return
        prefetcher.start(revision = revision, albumId = albumId, nextTrackId = next.id)
    }

    // ExoPlayer posts its lock release before notifying listeners of ENDED. Cover the last
    // two seconds of wall time, including at 3x speed, and disarm if the listener seeks back.
    private fun guardEpisodeEnd(player: Player, source: OpenSource, becameReady: Boolean = false) {
        val remaining = player.duration - player.currentPosition
        val nearEnd = player.isPlaying && !sleepController.atEpisodeEnd && player.duration > 0 &&
            remaining <= EndGuardMs * player.playbackParameters.speed
        if (!becameReady && source.guardingEnd == nearEnd) return
        source.guardingEnd = nearEnd
        if (nearEnd) transitionWakeLock?.acquire() else transitionWakeLock?.release()
    }

    /**
     * The clock only calls this for active playback. Like XMPlus, finish at the actual duration or
     * the configured outro without seeking there: a seek could stall on an uncached final range.
     */
    private fun OpenSource.endAt(durationMs: Long, positionMs: Long): String? {
        if (!everPlayed || durationMs <= 0) return null
        if (positionMs >= durationMs) return "duration"
        val skip = mutableSkip.value
        if (skipOff || cloudRestore != null || skip.outroSeconds == 0 || !skipApplies(durationMs, skip)) return null
        val outroStart = durationMs - skip.outroSeconds * 1_000L
        if (chosenStartMs?.let { it >= outroStart } == true) return null
        return if (positionMs >= outroStart) "outro" else null
    }

    /** Sets the intro and outro of an album. For the loaded album a listener still inside a new intro moves past it. */
    fun setSkip(albumId: String, value: AlbumSkip) {
        val skip = value.coerced()
        skips.set(albumId, skip)
        if (mutableState.value.selection?.album?.id != albumId) return
        mutableSkip.value = skip
        val player = engine.value ?: return
        val source = opened ?: return
        if (!admitted || source.skipOff || source.chosenStartMs != null || !isCurrent(player) ||
            player.playbackState == Player.STATE_ENDED
        ) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (skipApplies(duration, skip) && player.currentPosition < skip.introSeconds * 1_000L) {
            player.seekTo(skip.introSeconds * 1_000L)
        }
    }

    /** Ximalaya's suggestion for the loaded album; null when the server has none. */
    suspend fun skipRecommendation(): AlbumSkip? {
        val album = mutableState.value.selection?.album?.id ?: throw XmlyException("playback_unavailable")
        val credentials = accounts.primaryCredentials() ?: throw XmlyException("login_required", definitive = true)
        return withContext(Dispatchers.Default) { skipSource.recommendation(credentials, album) }
    }
    /** Pause after [minutes] of wall-clock time, whether or not the audio is running. */
    fun startSleepTimer(minutes: Int) {
        if (mutableState.value.selection == null) return
        sleepController.start(minutes)
    }

    /** Adds [deltaMinutes] to the active countdown timer without altering the saved preset length. */
    fun extendSleepTimer(deltaMinutes: Int) {
        if (mutableState.value.selection == null) return
        sleepController.extend(deltaMinutes)
    }

    /** The length of the last sleep timer started on this device. */
    fun lastSleepMinutes(): Int = sleepController.lastMinutes()

    /** Pause when the current episode ends, in place of moving to the next one. */
    fun sleepAtEpisodeEnd() {
        if (mutableState.value.selection == null) return
        sleepController.stopAtEpisodeEnd()
    }

    fun cancelSleepTimer() = sleepController.cancel()

    /** A song took the player: the episode stops, its progress is kept, and it is not brought back at the next launch. */
    internal fun stopForSong() {
        if (mutableState.value.selection == null && !queueCoordinator.hasWindow) {
            clearQueue()
            supersede()
            forgetSession()
            return
        }
        stop()
        forgetSession()
    }

    fun stop() {
        clearQueue()
        cancelSleepTimer()
        autoAdvancing = false
        transitionWakeLock?.release()
        val request = supersede()
        clearSource()
        mutableState.value = PlaybackState()
        completeCommand(request) { settleCurrent(keepUnsettled = true) }
    }

    /** Do not hold a repository lock while the old watch is saving to the same repository. */
    suspend fun <T> changeAccount(preserveJournal: Boolean = false, change: suspend () -> T): T =
        withContext(Dispatchers.Main.immediate) {
            accountChanges++
            historyUpload.beginAccountChange()
            try {
                clearQueue()
                forgetSession()
                cancelSleepTimer()
                transitionWakeLock?.release()
                supersede()
                clearSource()
                mutableState.value = PlaybackState()
                ordered.withLock {
                    awaitLedger()
                    if (preserveJournal) {
                        withContext(NonCancellable) { ledger.captureForRestore() }
                    } else {
                        settleCurrent(keepUnsettled = true)
                        val identity = accounts.primaryCredentials()?.identity
                        if (identity != null && ledger.hasDeferredUsage(identity)) {
                            withContext(NonCancellable) {
                                try {
                                    ledger.settleBeforeAccountChange(identity)
                                } catch (failure: XmlyException) {
                                    if (failure.code !in AccountSettlementErrors) throw failure
                                }
                            }
                        }
                    }
                    change()
                }
            } finally {
                historyUpload.endAccountChange()
                accountChanges--
            }
        }

    private fun open(
        selection: PlaybackSelection,
        position: Long?,
        refreshing: OpenSource? = null,
    ) {
        // Told before anything is resolved: the other kind of content stops now rather than when the link arrives, so a
        // song starting meanwhile cannot hand the player back once this episode finally loads.
        stopMusic()
        // Resolving can span multiple 25 s API attempts plus the final quota check.
        transitionWakeLock?.acquire(OpenWakeTimeoutMs)
        val handoff = autoAdvancing && opened?.finished == true && engine.value?.let(::isCurrent) == true
        val replacingBuffer = refreshing != null && refreshing === opened &&
            engine.value?.let { isCurrent(it) && it.playbackState == Player.STATE_BUFFERING } == true
        if (replacingBuffer) mutableState.value = mutableState.value.copy(phase = PlaybackPhase.Preparing)
        val request = supersede()
        // What was read ahead was read for another album: left alone it would keep arriving for nothing.
        prefetcher.dropIfDifferentAlbum(selection.album.id)
        pendingAccount = null
        val restoreIntent = cloudIntent
        mutableSkip.value = skips.get(selection.album.id)
        audio.get(selection.album.id).let {
            mutableSpeed.value = it.speed
            mutableVolume.value = it.volume
        }
        restoreProgressOnRetry = position == null
        if (handoff || replacingBuffer) {
            // stop() abandons audio focus and clearMediaItems() removes the session timeline.
            // Ignore the old item's callbacks while resolving, but keep its place until setMediaItem.
            retainedMediaId = opened?.mediaId
            opened = null
        } else {
            clearSource()
        }
        mutableState.value = PlaybackState(
            selection, PlaybackPhase.Preparing, wantsToPlay = true,
            positionMs = position ?: 0, durationMs = (selection.track.durationSeconds * 1000).toLong().coerceAtLeast(0),
        )
        if (handoff) Log.i(Tag, "auto-advance resolving track=${selection.track.id}")
        val openRequestedAt = SystemClock.elapsedRealtime()
        prepareCommand(request) {
            val lockAcquiredAt = SystemClock.elapsedRealtime()
            val lockWaitMs = lockAcquiredAt - openRequestedAt
            if (lockWaitMs >= SlowStepLogMs) {
                Log.w(Tag, "open track=${selection.track.id} waited ${lockWaitMs}ms for ordered lock")
            }
            val player = withTimeoutOrNull(5_000) { engine.filterNotNull().first() }
                ?: throw XmlyException("playback_unavailable")
            awaitLedger()
            val settleStart = SystemClock.elapsedRealtime()
            settleCurrent(keepUnsettled = true)
            currentCoroutineContext().ensureActive()
            val settleMs = SystemClock.elapsedRealtime() - settleStart
            val credentials = accounts.primaryCredentials()
            if (refreshing != null && refreshing.authorization.credentialsVersion != credentials?.cacheIdentity) {
                throw XmlyException("account_mismatch", definitive = true)
            }
            // A finished download plays from its file and is never charged listening time.
            val offline = downloads.completedFile(selection.track.id)
            // A link read ahead near the end of the previous episode saves the round trip; a refresh wants a new one.
            val resolveStart = SystemClock.elapsedRealtime()
            val ahead = if (refreshing == null) {
                prefetcher.take(selection.album.id, selection.track.id, credentials?.cacheIdentity)
            } else {
                null
            }
            val resolveMode: String
            val resolved = when {
                offline != null -> {
                    resolveMode = "offline"
                    PlaybackAuthorization.offline(
                        selection.track, offline, credentials?.identity ?: "anonymous", credentials?.cacheIdentity,
                    )
                }
                ahead != null -> {
                    resolveMode = "prefetch"
                    ahead
                }
                else -> {
                    resolveMode = "remote"
                    resolveForPlayback(selection.track.id, credentials)
                }
            }
            val resolveMs = SystemClock.elapsedRealtime() - resolveStart
            if (resolved.track.id != selection.track.id ||
                (resolved.track.albumId.isNotBlank() && resolved.track.albumId != selection.album.id)
            ) throw XmlyException("id_mismatch", definitive = true)
            val duration = mutableState.value.durationMs
            val local = if (position == null) progress.latest(resolved.accountIdentity, resolved.track.id) else null
            // An episode that played to its end starts over, whether it was recorded as finished or saved at the end.
            val resume = position ?: local?.takeUnless { it.finished || (duration > 0 && it.positionMs >= duration) }?.positionMs?.let {
                if (duration > 0) it.coerceAtMost(duration) else it
            } ?: 0L
            // Only an episode that begins skips its intro; a position the listener picked is kept.
            val start = if (position == null || position == 0L) introStart(resume, duration) else resume
            verifyAccount(resolved)
            currentCoroutineContext().ensureActive()
            val meterStart = SystemClock.elapsedRealtime()
            startMeter(resolved)
            val meterMs = SystemClock.elapsedRealtime() - meterStart
            currentCoroutineContext().ensureActive()

            val metadata = MediaMetadata.Builder()
                .setTitle(selection.title).setAlbumTitle(selection.subtitle)
                .setArtist(selection.track.artist.ifBlank { selection.album.artist })
                .setArtworkUri(selection.coverUrl?.let(Uri::parse))
                .build()
            val mediaId = request.toString()
            // Written down so hearing the same episode again opens from disk, without asking for its link again.
            val uri = resolved.localFile?.let { Uri.fromFile(it).toString() } ?: requireNotNull(resolved.url).toString()
            val item = MediaItem.Builder().setMediaId(mediaId).setUri(uri).setMediaMetadata(metadata)
                .setCustomCacheKey(cacheKey(selection, resolved))
                .build()
            val source = OpenSource(mediaId, resolved, refreshes = refreshing?.let { it.refreshes + 1 } ?: 0, startPositionMs = start)
            if (refreshing != null) {
                source.retriedStall = refreshing.retriedStall
                source.skipOff = refreshing.skipOff
                source.chosenStartMs = refreshing.chosenStartMs
            } else {
                source.chosenStartMs = position?.takeIf { it != 0L }
            }
            opened = source
            player.setAudioAttributes(SpeechAttributes, true)
            player.setMediaItem(item, start)
            retainedMediaId = null
            player.setPlaybackSpeed(mutableSpeed.value)
            applyVolume()
            restoreProgressOnRetry = false
            admitted = true
            player.prepare()
            player.play()
            mutableState.value = mutableState.value.copy(phase = PlaybackPhase.Buffering, positionMs = start)
            recordPlaying(player)
            publishPlayer(player)
            Log.i(
                Tag,
                "open ready track=${selection.track.id} mode=$resolveMode metered=${resolved.requiresListeningTime} " +
                    "lock=${lockWaitMs}ms settle=${settleMs}ms resolve=${resolveMs}ms meter=${meterMs}ms",
            )
            if (position == null && credentials != null && cloudIntent == restoreIntent) {
                restoreCloudProgress(player, source, credentials, selection.album.id, local)
            }
        }
    }

    // Only the idempotent authorization reads get a second deadline. Never replay settlement,
    // a debit, or a definitive rejection. Let the protocol enforce any server cooldown.
    private suspend fun resolveForPlayback(trackId: String, credentials: Credentials?): PlaybackAuthorization =
        withContext(ReadPolicy(rateLimitRetries = 0)) {
            suspend fun read() = withTimeoutOrNull(LinkTimeoutMs) {
                resolver.resolve(trackId, credentials, ledger::queryQuota)
            }
            read() ?: run {
                Log.w(Tag, "authorization timed out track=$trackId, retrying")
                currentCoroutineContext().ensureActive()
                read() ?: throw XmlyException("network")
            }
        }

    // The same clock covers fresh URLs, prefetched URLs, and a stall after a cached prefix played.
    private fun checkBuffering(player: ExoPlayer, source: OpenSource) {
        if (source.authorization.localFile != null) return
        if (player.playbackState != Player.STATE_BUFFERING || !player.playWhenReady || player.playerError != null ||
            player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        ) {
            source.bufferWait = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        val buffered = player.bufferedPosition
        val wait = source.bufferWait ?: BufferWait(now, buffered).also { source.bufferWait = it }
        if (buffered > wait.bufferedMs) {
            wait.bufferedMs = buffered
            wait.progressedAt = now
        }
        if (now - wait.progressedAt < BufferStallMs && now - wait.startedAt < BufferLimitMs) return
        val selection = mutableState.value.selection ?: return
        val position = player.currentPosition.coerceAtLeast(0)
        Log.w(Tag, "audio stalled track=${selection.track.id} pos=$position buffered=$buffered retried=${source.retriedStall}")
        if (source.retriedStall) {
            stopWithError("network", position)
        } else {
            source.retriedStall = true
            open(selection, position, refreshing = source)
        }
    }

    private fun restoreCloudProgress(
        player: ExoPlayer,
        source: OpenSource,
        credentials: Credentials,
        albumId: String,
        local: PlaybackProgress?,
    ) {
        // The local source is already admitted. History never holds the playback or settlement lock.
        val request = revision
        cloudRestore = scope.launch(Dispatchers.Main) {
            val task = currentCoroutineContext()[Job]
            fun active() = cloudRestore === task && request == revision && opened === source && isCurrent(player) &&
                admitted && player.playbackState != Player.STATE_ENDED && player.playerError == null
            try {
                if (!active()) return@launch
                val seekDeadline = SystemClock.elapsedRealtime() + CloudStartupWindowMs
                val cloud = withContext(Dispatchers.Default) { history.progress(credentials, albumId, source.authorization.track.id) }
                    ?: return@launch
                if (local != null && cloud.observedAtMs <= local.observedAtMs) return@launch

                // Give a fast result time to meet the timeline, without starting another wait after a slow query.
                if (!state.value.canSeek) {
                    val seekable = withTimeoutOrNull(seekDeadline - SystemClock.elapsedRealtime()) {
                        state.first { it.canSeek || it.phase == PlaybackPhase.Ended || it.phase == PlaybackPhase.Failed }.canSeek
                    }
                    if (seekable != true) return@launch
                }
                if (!active()) return@launch
                verifyAccount(source.authorization)
                currentCoroutineContext().ensureActive()
                if (!active() || !player.isCurrentMediaItemSeekable) return@launch
                val duration = player.duration.takeIf { it > 0 } ?: mutableState.value.durationMs
                if (duration <= 0) return@launch
                val target = introStart(if (cloud.positionMs >= duration) 0L else cloud.positionMs, duration)
                if (player.currentPosition == target) return@launch

                // Only playback observed after the seek may replace the saved progress.
                cloudRestore = null
                source.observation = null
                source.startPositionMs = target
                player.seekTo(target)
                publishPlayer(player)
            } catch (_: XmlyException) {
                // History is best effort. Keep the already running local position on error.
            } finally {
                if (cloudRestore === task) {
                    cloudRestore = null
                    if (opened === source && isCurrent(player) && !player.isPlaying) checkpointProgress(source, force = true)
                }
            }
        }
    }

    private fun cancelCloudRestore() {
        // New intents can supersede a restore even while its local source is still preparing.
        cloudIntent++
        val pending = cloudRestore ?: return
        cloudRestore = null
        pending.cancel()
    }

    private suspend fun verifyAccount(source: PlaybackAuthorization) {
        val current = accounts.primaryCredentials()
        if (current?.cacheIdentity != source.credentialsVersion ||
            (current?.identity ?: "anonymous") != source.accountIdentity
        ) throw XmlyException("account_mismatch", definitive = true)
    }

    private suspend fun startMeter(source: PlaybackAuthorization) {
        ledger.startWatch(source.accountIdentity, source.track.id, source.requiresListeningTime, speed = mutableSpeed.value.toDouble())
    }

    private suspend fun settleCurrent(keepUnsettled: Boolean = false) = withContext(NonCancellable) {
        try {
            ledger.stopWatch()
        } catch (failure: XmlyException) {
            if (!keepUnsettled || failure.code !in AccountSettlementErrors) throw failure
            // Old credentials or insufficient balance can prevent settlement, not recovery of the account.
            ledger.captureForRestore()
        }
    }

    /** Stop contributing elapsed time now, not when a pending network request next yields. */
    private fun supersede(advancing: Boolean = false): Long {
        revision++
        autoAdvancing = advancing
        command?.cancel()
        // What was read ahead is kept: the next episode is opened right after this, and it is the reason for reading it.
        prefetcher.resetTrigger()
        mute()
        return revision
    }

    private fun mute() {
        admitted = false
        opened?.guardingEnd = false
        opened?.bufferWait = null
        wasPlaying = false
        ledger.recordPlaybackState(playing = false, buffering = false)
        cancelCloudRestore()
        historyUpload.finishPlayback()
        listens.flush()
        engine.value?.takeIf(::isCurrent)?.let { player ->
            opened?.takeIf { it.observation != null }?.let { source ->
                if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) {
                    observeProgress(player, source)
                }
                checkpointProgress(source, force = true)
            }
            // Only the episode's own source is paused: a song holding the player is left to play.
            player.pause()
        }
    }

    /** Stops the loaded episode; a song holding the player is left untouched. */
    private fun clearSource() {
        val player = engine.value?.takeIf {
            isCurrent(it) || (retainedMediaId != null && it.currentMediaItem?.mediaId == retainedMediaId)
        }
        retainedMediaId = null
        opened = null
        player?.let {
            it.stop()
            it.clearMediaItems()
        }
    }

    private fun isCurrent(player: Player) = player === engine.value &&
        opened?.let { it.mediaId == player.currentMediaItem?.mediaId } == true

    /**
     * Returns an already-available audio source for [albumId]/[trackId] without ever resolving a new paid link,
     * spending listening time, or downloading extra bytes on top of playback: completed download first, then an active
     * playback cache stream (strictly reading playback's local disk cache), then any already-cached copy.
     */
    fun transcriptAudioSource(albumId: String, trackId: String, cache: EpisodeMediaCache): EpisodeAudioSource? {
        val downloaded = downloads.completedFile(trackId)
        if (downloaded != null && downloaded.isFile) return EpisodeAudioSource.LocalFile(downloaded)
        val key = "episode:$albumId:$trackId"
        val active = opened
        if (active != null && active.authorization.track.id == trackId) {
            val local = active.authorization.localFile
            if (local != null && local.isFile) return EpisodeAudioSource.LocalFile(local)
            if (active.authorization.url != null) {
                return EpisodeAudioSource.CachedStream(key, fullyCached = cache.isFullyCached(key))
            }
        }
        if (cache.isFullyCached(key)) return EpisodeAudioSource.CachedStream(key, fullyCached = true)
        if (cache.hasCachedData(key)) return EpisodeAudioSource.CachedStream(key, fullyCached = false)
        return null
    }

    /**
     * The cache key of an episode: the album and track, so the same episode heard again plays from disk whatever link
     * the server handed out this time. A finished download is read from its own file and is not cached again.
     */
    private fun cacheKey(selection: PlaybackSelection, resolved: PlaybackAuthorization): String? =
        if (resolved.localFile != null) null else "episode:${selection.album.id}:${selection.track.id}"

    private fun recordPlaying(player: Player, positionChanged: Boolean = false) {
        val playing = admitted && player.isPlaying
        ledger.recordPlaybackState(playing, player.playbackState == Player.STATE_BUFFERING)
        if (wasPlaying && !playing) sample()
        opened?.let { source ->
            if (playing) {
                source.refreshes = 0
                val duration = player.duration
                if (duration <= 0 || maxOf(player.currentPosition.coerceAtLeast(0), source.startPositionMs) < duration) {
                    if (!source.everPlayed) Log.i(Tag, "playing track=${source.authorization.track.id}")
                    source.everPlayed = true
                }
            }
            // Opening or seeking a source that never played must not overwrite a saved position.
            if (playing || (source.observation != null && (wasPlaying || positionChanged || player.playbackState == Player.STATE_ENDED))) {
                observeProgress(player, source)
                checkpointProgress(source, force = !playing)
            }
        }
        wasPlaying = playing
    }

    private fun observeProgress(player: Player, source: OpenSource) {
        if (player.playerError != null || player.playbackState == Player.STATE_IDLE) return
        val position = player.currentPosition.takeIf { it >= 0 } ?: return
        val duration = player.duration
        val bounded = if (duration > 0) position.coerceAtMost(duration) else position
        // Media3 can clamp a start at the exact end to just before it and briefly report isPlaying.
        if (source.observation == null && duration > 0 && maxOf(bounded, source.startPositionMs) >= duration) return
        if (source.observation?.positionMs != bounded) {
            source.observation = PlaybackProgress(bounded, System.currentTimeMillis())
        }
    }

    private fun checkpointProgress(source: OpenSource, force: Boolean = false) {
        if (source === opened && cloudRestore != null) return
        val observation = source.observation ?: return
        // Pausing the completed item during handoff must not replace its finished marker.
        if (source.checkpoint == observation || (!admitted && source.checkpoint?.finished == true)) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - source.checkpointAt < ProgressIntervalMs) return
        source.checkpoint = observation
        source.checkpointAt = now
        // Capture the authorizing identity before changing the selected source. Writes outlive a cancelled command.
        scope.launch {
            val saved = progress.save(source.authorization.accountIdentity, source.authorization.track.id, observation)
            if (!saved && source.checkpoint == observation) source.checkpoint = null
        }
    }

    private fun sample() {
        if (!admitted || sampling?.isActive == true) return
        val request = revision
        // Do not enter the ledger from inside a Player callback: closing/reopening a player can synchronously emit events.
        sampling = scope.launch(Dispatchers.Main) {
            ordered.withLock {
                if (admitted && request == revision) try {
                    val startedAt = SystemClock.elapsedRealtime()
                    ledger.sampleCurrentState()
                    val elapsedMs = SystemClock.elapsedRealtime() - startedAt
                    if (elapsedMs >= SlowStepLogMs) {
                        Log.w(Tag, "sample/settle took ${elapsedMs}ms for track=${opened?.authorization?.track?.id}")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(Tag, "sample/settle failed code=${errorCode(failure)} track=${opened?.authorization?.track?.id}", failure)
                    if (request == revision) fail(request, failure)
                }
            }
        }
    }

    /** A finished episode is saved as finished, so that opening it again starts over instead of resuming at the end. */
    private fun recordFinished(source: OpenSource) {
        val finished = PlaybackProgress(mutableState.value.durationMs, System.currentTimeMillis(), finished = true)
        source.checkpoint = finished
        scope.launch {
            val saved = progress.save(source.authorization.accountIdentity, source.authorization.track.id, finished)
            if (!saved && source.checkpoint == finished) source.checkpoint = null
        }
    }

    private fun finishEpisode(reason: String) {
        val source = opened ?: return
        if (!admitted || source.finished) return
        val advanceIntent = queueCoordinator.currentIntent
        // Restoring a position at the exact end can report ENDED before any audio plays.
        val played = source.everPlayed || source.observation != null
        val sleepAtEnd = played && sleepController.consumeEpisodeEnd()
        val shouldAdvance = played && !sleepAtEnd
        if (played) {
            source.finished = true
            recordFinished(source)
        }
        if (shouldAdvance) transitionWakeLock?.acquire(OpenWakeTimeoutMs) else transitionWakeLock?.release()
        Log.i(Tag, "episode ended track=${source.authorization.track.id} reason=$reason played=$played sleep=$sleepAtEnd")
        val request = supersede(advancing = shouldAdvance)
        val current = mutableState.value
        mutableState.value = current.copy(
            phase = if (shouldAdvance) PlaybackPhase.Preparing else PlaybackPhase.Ended,
            wantsToPlay = shouldAdvance,
            positionMs = current.durationMs,
        )
        completeCommand(request) {
            settleCurrent(keepUnsettled = true)
            if (!shouldAdvance || revision != request) return@completeCommand
            if (queueCoordinator.currentIntent == advanceIntent) {
                moveEpisode(forward = true, fromAutoAdvance = true)
            } else {
                endAutoAdvance()
            }
        }
    }

    private fun handleSourceError(player: Player, error: PlaybackException) {
        val source = opened ?: return
        val current = mutableState.value
        val selected = current.selection ?: return
        val position = player.currentPosition.coerceAtLeast(0)
        Log.w(
            Tag,
            "source error track=${selected.track.id} code=${errorCode(error)} refreshes=${source.refreshes} pos=$position",
            error,
        )
        if (source.refreshes < MaxAuthorizationRefreshes && player.playWhenReady && error.hasExpiredAuthorization()) {
            open(selected, position, refreshing = source)
        } else {
            stopWithError(errorCode(error), position)
        }
    }

    private fun stopWithError(code: String, position: Long) {
        val current = mutableState.value
        transitionWakeLock?.release()
        val request = supersede()
        clearSource()
        mutableState.value = current.copy(
            phase = PlaybackPhase.Failed, wantsToPlay = false, positionMs = position,
            canSeek = false, errorCode = code,
        )
        completeCommand(request) { settleCurrent() }
    }

    private fun publishPlayer(player: Player) {
        val current = mutableState.value
        if (current.phase == PlaybackPhase.Preparing || current.phase == PlaybackPhase.Failed) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it >= 0 } ?: current.durationMs
        val phase = when {
            opened?.finished == true || player.playbackState == Player.STATE_ENDED -> PlaybackPhase.Ended
            player.isPlaying -> PlaybackPhase.Playing
            player.playWhenReady && player.playbackState == Player.STATE_BUFFERING -> PlaybackPhase.Buffering
            else -> PlaybackPhase.Paused
        }
        val position = if (opened?.finished == true) duration else {
            player.currentPosition.coerceAtLeast(0).let { if (duration > 0) it.coerceAtMost(duration) else it }
        }
        mutableState.value = current.copy(
            phase = phase, wantsToPlay = admitted && player.playWhenReady && phase != PlaybackPhase.Ended, positionMs = position,
            durationMs = duration, canSeek = duration > 0 && player.isCurrentMediaItemSeekable,
        )
    }

    // Preparing is already visible while waiting for the command lock, account, link or meter.
    // Keep this deadline outside the lock so even a non-cancellable settlement cannot strand the UI.
    private fun prepareCommand(request: Long, block: suspend () -> Unit) {
        val deadline = scope.launch {
            delay(PrepareTimeoutMs)
            val current = mutableState.value
            if (request == revision && current.phase == PlaybackPhase.Preparing && current.wantsToPlay) {
                Log.w(Tag, "preparation timed out track=${current.selection?.track?.id}")
                stopWithError("playback_unavailable", current.positionMs)
            }
        }
        completeCommand(request, block)
        command?.invokeOnCompletion { deadline.cancel() }
    }

    private fun completeCommand(request: Long, block: suspend () -> Unit) {
        command = scope.launch(Dispatchers.Main) {
            ordered.withLock {
                if (request != revision) return@withLock
                try {
                    block()
                } catch (cancelled: CancellationException) {
                    // A cancelled dependency is a failure only when the play command itself is still current.
                    currentCoroutineContext().ensureActive()
                    if (request == revision) fail(request, cancelled)
                } catch (failure: Exception) {
                    if (request == revision) fail(request, failure)
                }
            }
        }
    }

    private suspend fun fail(request: Long, failure: Exception) {
        Log.w(Tag, "playback failed code=${errorCode(failure)} track=${mutableState.value.selection?.track?.id}", failure)
        autoAdvancing = false
        transitionWakeLock?.release()
        mute()
        clearSource()
        val current = mutableState.value
        if (current.selection != null) {
            mutableState.value = current.copy(
                phase = PlaybackPhase.Failed, wantsToPlay = false, canSeek = false, errorCode = errorCode(failure),
            )
        }
        try {
            withContext(NonCancellable) { ledger.captureForRestore() }
        } catch (storageFailure: Exception) {
            // The ledger retains its in-memory sample when a local write fails. Do not replay a remote charge.
            if (request == revision && mutableState.value.selection != null) {
                mutableState.value = mutableState.value.copy(errorCode = errorCode(storageFailure))
            }
        }
    }

    private fun errorCode(failure: Exception): String =
        generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<XmlyException>().firstOrNull()?.code
            ?: if (failure.hasExpiredAuthorization()) "media_unauthorized" else "playback_unavailable"

    private companion object {
        const val Tag = "PlaybackController"
        const val MaxAuthorizationRefreshes = 3
        const val LinkTimeoutMs = 15_000L
        const val PrepareTimeoutMs = 60_000L
        const val BufferStallMs = 25_000L
        const val BufferLimitMs = 45_000L
        const val OpenWakeTimeoutMs = 90_000L
        const val EndGuardMs = 2_000L
        const val ProgressIntervalMs = 5_000L
        const val CloudStartupWindowMs = 2_000L
        const val SlowStepLogMs = 2_000L

        val AccountSettlementErrors = setOf("login_required", "login_expired", "insufficient_quota")
    }
}
