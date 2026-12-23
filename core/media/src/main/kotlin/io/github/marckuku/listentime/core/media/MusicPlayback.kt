package io.github.marckuku.listentime.core.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.github.marckuku.listentime.core.model.MusicItem
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

/**
 * Plays songs on the player that 听书 also uses, by MusicFree's `TrackPlayer` rules: qualities are tried in
 * [qualityOrder], a song that cannot play is skipped after 500 ms, and the queue wraps at both ends. Songs never go
 * through the 听时 ledger, accounts or Ximalaya's link checks. All calls belong to the main thread.
 */
@MainThread
@androidx.annotation.OptIn(UnstableApi::class)
class MusicPlayback(
    context: Context,
    private val resolver: SongSourceResolver,
    private val mediaCache: MusicMediaCache,
    private val info: SongInfoResolver? = null,
    /** 最近播放. Songs are written there as episodes are; nothing here touches listening time. */
    private val history: ListenHistoryStore? = null,
    /** The quality playback asks for first; [qualityOrder] falls back from it. */
    private val qualities: MusicQualitySettings? = null,
    /** Resolver-first resolution across ordered qualities; falls back to per-quality [resolver] when null. */
    private val bestResolver: SongBestSourceResolver? = null,
    /** Expected resolver scope (`"own"` or resolver ID) for [MusicItem], isolating disk cache per resolver. */
    private val cacheScope: (MusicItem) -> String = { OwnCacheScope },
    /** Display name for a cached resolver scope, or null for `"own"`. */
    private val resolverNameOf: (String) -> String? = { null },
    /** Attempt-aware resolver enabling stream-level failover and cross-source matching. */
    private val attemptResolver: SongAttemptResolver? = null,
    /** Called once ExoPlayer confirms a newly resolved stream is playable (STATE_READY & non-preview). */
    private val onSourceConfirmed: suspend (MusicItem, MusicQuality, ResolvedSong) -> Unit = { _, _, _ -> },
    /** Called when a stream fails in ExoPlayer or is rejected as a preview clip so its URL cache is evicted. */
    private val onSourceInvalidated: suspend (MusicItem, MusicQuality, ResolvedSong) -> Unit = { _, _, _ -> },
    /** Checks whether a decoded duration looks like a VIP preview clip that should trigger failover. */
    private val isPreviewClip: (MusicItem, Double) -> Boolean = { _, _ -> false },
) {
    /** Wired by [PlaybackArbiter]: 听书 stops when a song takes the player. */
    internal var stopEpisodes: () -> Unit = {}

    private val context = context.applicationContext
    private val sessions = MusicSessionStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine = MutableStateFlow<ExoPlayer?>(null)
    private val list = MusicQueue()
    private val mutableQueue = MutableStateFlow(MusicQueueState(mode = sessions.mode))
    val queue = mutableQueue.asStateFlow()
    private val mutableState = MutableStateFlow(MusicPlaybackState())
    val state = mutableState.asStateFlow()
    private val mutableSpeed = MutableStateFlow(1f)
    /** The speed songs play at until the app closes. */
    val speed = mutableSpeed.asStateFlow()
    private val sleepStore = SleepTimerStore(context)
    private val sleepController = SleepTimerController(
        readMinutes = sleepStore::minutes,
        saveMinutes = sleepStore::setMinutes,
        scope = scope,
        onExpire = ::pause,
    )
    /** [SleepTimerState.atEpisodeEnd] means at the end of the current song. */
    val sleepTimer = sleepController.state
    /** Downloads the playing song whole into the cache, so seeking within it needs no new request. */
    private var preloading: Job? = null
    private var transitionWakeLock: TransitionWakeLock? = null
    private var autoAdvancing = false

    internal val isTransitioning: Boolean
        get() = autoAdvancing || (mutableState.value.phase == PlaybackPhase.Preparing && mutableState.value.wantsToPlay)
    /** Caches the next song once the playing one is nearly over, so it starts without waiting. */
    private var prefetching: Job? = null
    /** The opening ([revision]) whose next song was already fetched, so each song asks once. */
    private var prefetchedFor = -1L
    /** The next song's link found while caching it, used when that song opens so it starts without asking again. */
    private var prefetched: Prefetched? = null
    /** The cache key [prefetching] writes, so the song opening with it takes that download over. */
    private var prefetchKey: String? = null

    /** Plain client: plugin links go anywhere and redirect freely, with no Ximalaya headers or checks. */
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    }

    private var revision = 0L
    private var media = 0L
    private var loading: Job? = null
    private var opened: String? = null
    /** The song [opened] belongs to, so the state can be restored from the player if it was cleared meanwhile. */
    private var openedSong: MusicItem? = null
    /** The quality the playing song came from disk in, so a failure may just mean its link went stale. */
    private var fromCache: Pair<MusicQuality, String>? = null
    /** True while loading a user-initiated resolver switch: failure must NOT auto-skip to the next song. */
    private var manualSwitchActive = false
    /** Stream-level failover tracking for the currently opening song. */
    private val attemptFailedUrls = LinkedHashSet<String>()
    private val attemptFailedScopes = LinkedHashSet<String>()
    private var activeResolved: Pair<MusicQuality, ResolvedSong>? = null
    private var confirmedCurrent = false
    private var streamFailovers = 0
    private var clock: Job? = null
    private var sessionVersion = 0L
    /** Songs that failed one after another; the auto skip stops once every song in the queue failed. */
    private var failures = 0
    private var loadMore: (suspend () -> List<MusicItem>?)? = null
    private var paging: Job? = null
    private var pagesEnded = false
    /** The list last played with [playList], as kept with 最近播放, and the keys of its songs. */
    private var played: SongQueue? = null
    private var playedKeys: Set<String> = emptySet()
    private var playedGeneration = 0L
    /** Where songs queued one by one ([playNow], [addNext]) came from. */
    private val singleSources = HashMap<String, MusicPlaySource>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!isCurrent(player)) return
            val request = revision
            val error = player.playerError
            when {
                error != null -> scope.launch(Dispatchers.Main) {
                    if (request != revision || !isCurrent(player) || player.playerError !== error) return@launch
                    // The copy on disk stopped reading: the stored link likely expired, so ask the plugin once.
                    if (retryCached()) return@launch
                    // Stream-level failover: try next quality / backup resolver / cross-source before failing the song.
                    val exo = engine.value
                    if (exo != null && tryStreamFailover(request, exo, rejectScope = false)) return@launch
                    val shouldAutoSkip = !manualSwitchActive
                    manualSwitchActive = false
                    fail(request, SongUnavailable, autoSkip = shouldAutoSkip)
                }
                player.playbackState == Player.STATE_ENDED -> {
                    val willAdvance = !sleepController.atEpisodeEnd
                    if (willAdvance) {
                        autoAdvancing = true
                        transitionWakeLock?.acquire()
                    }
                    scope.launch(Dispatchers.Main.immediate) {
                        if (request == revision && isCurrent(player) && player.playbackState == Player.STATE_ENDED) {
                            engine.value?.let(::finishSong)
                        } else if (willAdvance) {
                            autoAdvancing = false
                            if (!mutableState.value.wantsToPlay) transitionWakeLock?.release()
                        }
                    }
                }
                else -> publish(player)
            }
        }
    }

    init { restore() }

    internal fun attach(player: ExoPlayer, transitionWakeLock: TransitionWakeLock? = null) {
        check(engine.value == null)
        this.transitionWakeLock = transitionWakeLock
        player.addListener(listener)
        engine.value = player
        clock = scope.launch {
            var ticks = 0
            while (true) {
                delay(250)
                if (isCurrent(player)) {
                    publish(player)
                    if (player.isPlaying) prefetchNext(player)
                    if (player.isPlaying) observeHistory(player)
                    if (player.isPlaying && ++ticks % 20 == 0) remember()
                }
            }
        }
    }

    internal fun detach(player: ExoPlayer) {
        if (engine.value !== player) return
        history?.flush()
        val loaded = isCurrent(player)
        val position = if (loaded) player.currentPosition.coerceAtLeast(0) else mutableState.value.positionMs
        revision++
        loading?.cancel()
        // Jobs that fetch or cache the next song belong to the player that is going away.
        prefetching?.cancel()
        prefetching = null
        preloading?.cancel()
        preloading = null
        prefetched = null
        prefetchKey = null
        player.removeListener(listener)
        engine.value = null
        opened = null
        openedSong = null
        autoAdvancing = false
        transitionWakeLock?.release()
        transitionWakeLock = null
        clock?.cancel()
        val current = mutableState.value
        if (current.song != null && current.phase != PlaybackPhase.Failed) {
            mutableState.value = current.copy(phase = PlaybackPhase.Paused, wantsToPlay = false, positionMs = position)
        }
        remember()
    }

    /**
     * Replaces the queue with [songs] and plays the one at [index]. [loadMore] reads the list's next page. [source] is
     * the list they come from; the list is kept with 最近播放 so the song can bring it back.
     */
    fun playList(
        songs: List<MusicItem>,
        index: Int,
        loadMore: (suspend () -> List<MusicItem>?)? = null,
        source: MusicPlaySource? = null,
        /** Where the chosen song starts, as when 继续听 brings a song back. */
        positionMs: Long = 0,
    ) {
        val target = songs.getOrNull(index) ?: return
        val current = mutableState.value
        val sameSong = current.song?.key == target.key &&
            current.phase != PlaybackPhase.Failed &&
            current.phase != PlaybackPhase.Idle
        if (sameSong) {
            this.loadMore = loadMore
            pagesEnded = false
            val sameQueue = list.items.size == songs.size &&
                list.items.indices.all { list.items[it].key == songs[it].key }
            if (!sameQueue) {
                list.replace(songs, shuffle = mutableQueue.value.mode == MusicPlayMode.Shuffle)
                list.currentKey = target.key
                singleSources.clear()
                setPlayed(SongQueue(UUID.randomUUID().toString(), source, SongQueue.window(songs, index)), save = true)
                publishQueue()
                remember()
            }
            if (!current.wantsToPlay) resume()
            return
        }
        failures = 0
        paging?.cancel()
        this.loadMore = loadMore
        pagesEnded = false
        list.replace(songs, shuffle = mutableQueue.value.mode == MusicPlayMode.Shuffle)
        singleSources.clear()
        setPlayed(SongQueue(UUID.randomUUID().toString(), source, SongQueue.window(songs, index)), save = true)
        open(target, positionMs.coerceAtLeast(0))
    }

    /** Plays [song] now, right after the current song; the rest of the queue is kept. */
    fun playNow(song: MusicItem, source: MusicPlaySource? = null) {
        val current = mutableState.value
        val sameSong = current.song?.key == song.key &&
            current.phase != PlaybackPhase.Failed &&
            current.phase != PlaybackPhase.Idle
        if (sameSong) {
            source?.let { singleSources[song.key] = it }
            if (!current.wantsToPlay) resume()
            return
        }
        failures = 0
        source?.let { singleSources[song.key] = it }
        list.insertAfterCurrent(song)
        open(song)
    }

    /** Queues [song] after the current one, and plays it when nothing is queued. */
    fun addNext(song: MusicItem, source: MusicPlaySource? = null) {
        source?.let { singleSources[song.key] = it }
        val start = list.current == null
        list.insertAfterCurrent(song)
        if (start) {
            failures = 0
            open(song)
        } else {
            publishQueue()
            remember()
        }
    }

    fun playAt(key: String) {
        val song = list.items.firstOrNull { it.key == key } ?: return
        if (key == list.currentKey && engine.value?.let(::isCurrent) == true) {
            resume()
            return
        }
        failures = 0
        open(song)
    }

    fun next() = skip(1)

    fun previous() = skip(-1)

    /** Removing the current song plays the one that took its place, or only shows it when paused. */
    fun remove(key: String) {
        val index = list.items.indexOfFirst { it.key == key }
        if (index == -1) return
        val wasCurrent = key == list.currentKey
        list.remove(key)
        when {
            !wasCurrent -> {
                publishQueue()
                remember()
            }
            list.items.isEmpty() -> clear()
            mutableState.value.wantsToPlay -> open(list.items[index % list.items.size])
            else -> show(list.items[index % list.items.size])
        }
    }

    fun move(from: Int, to: Int) {
        list.move(from, to, keepOrder = mutableQueue.value.mode == MusicPlayMode.Shuffle)
        publishQueue()
        remember()
    }

    fun setSpeed(value: Float) {
        if (!value.isFinite() || value < PlaybackMinSpeed || value > PlaybackMaxSpeed) return
        mutableSpeed.value = value
        engine.value?.takeIf(::isCurrent)?.setPlaybackSpeed(value)
    }

    /** Pause after [minutes] of wall-clock time. */
    fun startSleepTimer(minutes: Int) {
        if (mutableState.value.song == null) return
        sleepController.start(minutes)
    }

    /** Adds [deltaMinutes] to the active countdown timer without altering the saved preset length. */
    fun extendSleepTimer(deltaMinutes: Int) {
        if (mutableState.value.song == null) return
        sleepController.extend(deltaMinutes)
    }

    /** The length of the last sleep timer started on this device, shared with 听书. */
    fun lastSleepMinutes(): Int = sleepController.lastMinutes()

    /** Pause when the current song ends, in place of moving to the next one. */
    fun sleepAtSongEnd() {
        if (mutableState.value.song == null) return
        sleepController.stopAtEpisodeEnd()
    }

    fun cancelSleepTimer() = sleepController.cancel()

    /** Empties the queue and stops. */
    fun clear() {
        history?.flush()
        setPlayed(null)
        singleSources.clear()
        cancelSleepTimer()
        revision++
        loading?.cancel()
        paging?.cancel()
        loadMore = null
        unload()
        prefetching?.cancel()
        prefetching = null
        prefetchKey = null
        prefetched = null
        list.clear()
        mutableState.value = MusicPlaybackState()
        publishQueue()
        remember()
    }

    fun toggleMode() = setMode(mutableQueue.value.mode.next)

    /** Entering 随机 shuffles the queue; leaving it restores the order songs were added in. */
    fun setMode(mode: MusicPlayMode) {
        val old = mutableQueue.value.mode
        if (old == mode) return
        if (mode == MusicPlayMode.Shuffle) list.shuffle() else if (old == MusicPlayMode.Shuffle) list.unshuffle()
        sessions.mode = mode
        mutableQueue.value = mutableQueue.value.copy(mode = mode)
        publishQueue()
        remember()
    }

    fun toggle() {
        if (mutableState.value.wantsToPlay) pause() else resume()
    }

    fun pause() {
        history?.flush()
        val current = mutableState.value
        if (current.song == null) return
        val player = engine.value
        if (player != null && isCurrent(player)) {
            autoAdvancing = false
            transitionWakeLock?.release()
            player.pause()
            publish(player)
        } else if (current.wantsToPlay) {
            // A song still looking for its link stops looking; play asks again.
            revision++
            autoAdvancing = false
            transitionWakeLock?.release()
            loading?.cancel()
            mutableState.value = current.copy(phase = PlaybackPhase.Paused, wantsToPlay = false)
        }
        remember()
    }

    fun resume() {
        val current = mutableState.value
        val song = current.song ?: return
        if (current.wantsToPlay) return
        val player = engine.value
        if (player != null && isCurrent(player) && player.playbackState != Player.STATE_IDLE && current.phase != PlaybackPhase.Failed) {
            stopEpisodes()
            player.setAudioAttributes(MusicAttributes, true)
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
            publish(player)
            return
        }
        failures = 0
        open(song, if (current.phase == PlaybackPhase.Ended) 0L else current.positionMs)
    }

    fun seekTo(positionMs: Long) {
        val current = mutableState.value
        if (current.song == null) return
        val target = positionMs.coerceAtLeast(0).let { if (current.durationMs > 0) it.coerceAtMost(current.durationMs) else it }
        val player = engine.value
        if (player != null && isCurrent(player)) {
            player.seekTo(target)
            publish(player)
        } else {
            mutableState.value = current.copy(positionMs = target)
        }
        remember()
    }

    /**
     * Reloads the current song in [quality] at the same position. False, with the old source kept, when the song has
     * no source in that quality.
     */
    suspend fun changeQuality(quality: MusicQuality): Boolean = withContext(Dispatchers.Main.immediate) {
        val current = mutableState.value
        val song = current.song ?: return@withContext false
        if (quality == current.quality) return@withContext true
        val player = engine.value?.takeIf(::isCurrent) ?: return@withContext false
        val request = revision
        val source = cachedCopy(song, quality)?.second ?: resolve(song, quality) ?: return@withContext false
        if (request != revision || !isCurrent(player)) return@withContext false
        load(request, player, song, quality, source, player.currentPosition.coerceAtLeast(0), play = player.playWhenReady)
        remember()
        true
    }

    /**
     * Re-resolves the current song fresh (ignoring disk cache) after the user switches its playback resolver,
     * keeping the current position and play state. If no link is found, returns false without interrupting playback.
     */
    suspend fun reloadCurrentSource(): Boolean = withContext(Dispatchers.Main.immediate) {
        val current = mutableState.value
        val song = current.song ?: return@withContext false
        val player = engine.value ?: return@withContext false
        val request = revision
        val preferred = current.quality ?: preferredQuality()
        attemptFailedUrls.clear()
        attemptFailedScopes.clear()
        streamFailovers = 0
        confirmedCurrent = false
        val found = resolveAttempt(song, qualityOrder(preferred)) ?: return@withContext false
        if (request != revision) return@withContext false
        val (quality, source) = found
        val position = if (isCurrent(player)) player.currentPosition.coerceAtLeast(0) else current.positionMs
        // Clear any stale cached entry for the target resolver scope so ExoPlayer streams fresh audio.
        cacheKey(song, quality, source)?.let(mediaCache::forgetSource)
        manualSwitchActive = true
        load(request, player, song, quality, source, position, play = true)
        remember()
        true
    }

    /** 听书 took the player: the music queue stops and is not brought back at the next launch. */
    internal fun stopForEpisode() {
        sessionVersion++
        if (mutableState.value.song == null && list.items.isEmpty()) {
            scope.launch { sessions.save(sessionVersion, null) }
            return
        }
        clear()
    }

    private fun skip(step: Int, automatic: Boolean = false) {
        if (list.items.isEmpty()) return
        if (!automatic) failures = 0
        val index = list.currentIndex
        val target = list.at(if (index == -1 && step < 0) 0 else index + step) ?: return
        open(target)
    }

    private fun open(song: MusicItem, positionMs: Long = 0) {
        history?.flush()
        val request = ++revision
        autoAdvancing = false
        transitionWakeLock?.acquire()
        loading?.cancel()
        stopEpisodes()
        unload()
        fromCache = null
        manualSwitchActive = false
        attemptFailedUrls.clear()
        attemptFailedScopes.clear()
        activeResolved = null
        confirmedCurrent = false
        streamFailovers = 0
        list.currentKey = song.key
        val quality = mutableState.value.quality
        mutableState.value = MusicPlaybackState(
            song, PlaybackPhase.Preparing, wantsToPlay = true, positionMs = positionMs,
            durationMs = (song.durationSeconds * 1_000).toLong().coerceAtLeast(0), quality = quality,
        )
        publishQueue()
        remember()
        readNextPage()
        loading = scope.launch {
            val player = withTimeoutOrNull(5_000) { engine.filterNotNull().first() }
            if (request != revision) return@launch
            if (player == null) return@launch fail(request, PlayerUnavailable)
            var found: Pair<MusicQuality, ResolvedSong>? = cachedCopy(song) ?: takePrefetched(song)
            if (found == null) {
                found = resolveAttempt(song, qualityOrder(preferredQuality()))
                if (request != revision) return@launch
            }
            // MusicFree's last resort: the link the song itself carries.
            if (found == null) found = song.ownUrl()?.let { MusicQuality.Standard to ResolvedSong(it) }
            if (found == null) return@launch fail(request, SongUnavailable)
            // Nothing suspended since the last check, but the link may have arrived after another song was chosen.
            if (request != revision) return@launch
            load(request, player, song, found.first, found.second, positionMs, play = true)
            remember()
            supplement(request, song)
        }
    }

    /**
     * MusicFree asks the plugin for the song's details once it plays and shows them in its place: the cover a list gives
     * is often small, the one here full size. The queue and the notification take them too.
     */
    private fun supplement(request: Long, song: MusicItem) {
        val read = info ?: return
        scope.launch {
            val fuller = try {
                read.info(song)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@launch
            if (request != revision || mutableState.value.song?.key != song.key || fuller == song) return@launch
            list.update(fuller)
            mutableState.value = mutableState.value.copy(song = fuller)
            engine.value?.takeIf(::isCurrent)?.let { player ->
                val item = player.currentMediaItem ?: return@let
                player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(metadata(fuller)).build())
            }
            publishQueue()
            remember()
        }
    }

    private fun metadata(song: MusicItem): MediaMetadata = MediaMetadata.Builder()
        .setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album)
        .setArtworkUri(song.artwork?.let(Uri::parse))
        .build()

    private suspend fun resolve(song: MusicItem, quality: MusicQuality): ResolvedSong? = try {
        resolver.resolve(song, quality)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun resolveAttempt(song: MusicItem, qualities: List<MusicQuality>): Pair<MusicQuality, ResolvedSong>? {
        attemptResolver?.let { ar ->
            return try {
                ar.resolveAttempt(song, qualities, attemptFailedUrls.toSet(), attemptFailedScopes.toSet())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        return resolveBest(song, qualities)
    }

    private suspend fun resolveBest(song: MusicItem, qualities: List<MusicQuality>): Pair<MusicQuality, ResolvedSong>? {
        bestResolver?.let { br ->
            return try {
                br.resolveBest(song, qualities)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        for (candidate in qualities) {
            val source = resolve(song, candidate)
            if (source != null) return candidate to source
        }
        return null
    }

    /**
     * The song already on disk for the currently expected resolver scope, played from there with no network.
     * Changing the default resolver or switching resolvers in the player changes [scope] so stale audio is never reused.
     */
    private suspend fun cachedCopy(song: MusicItem, only: MusicQuality? = null): Pair<MusicQuality, ResolvedSong>? {
        val scope = cacheScope(song)
        return withContext(Dispatchers.IO) {
            for (candidate in if (only != null) listOf(only) else qualityOrder(preferredQuality())) {
                val key = cacheKey(song, candidate, scope)
                if (!mediaCache.isCached(key)) continue
                val url = mediaCache.sourceOf(key) ?: continue
                return@withContext candidate to ResolvedSong(
                    url = url,
                    cached = true,
                    resolverPlatform = scope.takeUnless { it == OwnCacheScope },
                    resolverName = resolverNameOf(scope),
                )
            }
            null
        }
    }

    private fun load(
        request: Long,
        player: ExoPlayer,
        song: MusicItem,
        quality: MusicQuality,
        source: ResolvedSong,
        positionMs: Long,
        play: Boolean,
    ) {
        // Another song was chosen while this link was being found: the player is left to the newer one.
        if (request != revision) return
        val metadata = metadata(song)
        val uri = source.uri()
        val mediaId = "song:${++media}"
        val hls = uri.isHls()
        val cacheKey = cacheKey(song, quality, source)
        val item = MediaItem.Builder().setMediaId(mediaId).setUri(uri).setMediaMetadata(metadata)
            .apply { if (hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .apply { cacheKey?.let(::setCustomCacheKey) }
            .build()
        val upstream = upstream(source)
        val cached = cacheKey?.let { cached(upstream) }
        val factory = DefaultMediaSourceFactory(cached ?: upstream)
        preloading?.cancel()
        // The next song cached ahead keeps its download; one for a song not opened stops.
        val ahead = prefetching?.takeIf { it.isActive && cacheKey != null && prefetchKey == cacheKey }
        if (ahead == null) prefetching?.cancel()
        prefetching = null
        prefetchKey = null
        preloading = ahead ?: if (cached != null && cacheKey != null && !source.cached) scope.writeToCache(cached, uri, cacheKey) else null
        fromCache = if (source.cached) quality to source.resolverScope() else null
        activeResolved = quality to source
        confirmedCurrent = source.cached || source.localFile != null
        opened = mediaId
        openedSong = song
        // Music asks other apps' sounds to duck rather than pause it; 听书 sets speech again when it opens.
        player.setAudioAttributes(MusicAttributes, true)
        player.setPlaybackSpeed(mutableSpeed.value)
        player.setMediaSource(factory.createMediaSource(item), positionMs)
        player.prepare()
        player.playWhenReady = play
        autoAdvancing = false
        transitionWakeLock?.release()
        mutableState.value = MusicPlaybackState(
            song, if (play) PlaybackPhase.Buffering else PlaybackPhase.Paused, wantsToPlay = play,
            positionMs = positionMs, durationMs = (song.durationSeconds * 1_000).toLong().coerceAtLeast(0),
            quality = quality,
            resolverPlatform = source.resolverPlatform,
            resolverName = source.resolverName,
            isCrossSource = source.isCrossSource,
        )
        publish(player)
    }

    /**
     * Stream-level failover: blacklists the failing or preview-clip URL (and optionally its scope),
     * evicts bad caches, and resolves the next candidate without aborting the song.
     */
    private suspend fun tryStreamFailover(request: Long, player: ExoPlayer, rejectScope: Boolean): Boolean {
        val song = mutableState.value.song ?: return false
        if (attemptResolver == null || streamFailovers >= MaxStreamFailovers) return false
        val failed = activeResolved ?: return false
        streamFailovers++
        attemptFailedUrls += failed.second.url
        if (rejectScope) {
            attemptFailedScopes += failed.second.resolverScope()
        }
        preloading?.cancel()
        preloading = null
        cacheKey(song, failed.first, failed.second)?.let(mediaCache::forgetSource)
        runCatching { onSourceInvalidated(song, failed.first, failed.second) }
        val position = if (rejectScope) 0L else mutableState.value.positionMs.coerceAtLeast(0)
        val next = resolveAttempt(song, qualityOrder(preferredQuality())) ?: return false
        if (request != revision || engine.value !== player) return false
        load(request, player, song, next.first, next.second, position, play = true)
        remember()
        return true
    }

    private fun finishSong(player: ExoPlayer) {
        failures = 0
        if (sleepController.atEpisodeEnd) {
            autoAdvancing = false
            transitionWakeLock?.release()
            cancelSleepTimer()
            player.pause()
            player.seekTo(0)
            publish(player)
            remember()
            return
        }
        if (mutableQueue.value.mode == MusicPlayMode.Single) {
            autoAdvancing = false
            transitionWakeLock?.release()
            player.seekTo(0)
            player.play()
            publish(player)
        } else {
            val prevKey = list.currentKey
            skip(1, automatic = true)
            if (list.currentKey == prevKey && mutableState.value.phase != PlaybackPhase.Preparing) {
                autoAdvancing = false
                transitionWakeLock?.release()
            }
        }
    }

    /**
     * Re-opens the playing song through the plugin after its copy on disk failed, once: an expired link is the likely
     * cause, and the parts already on disk are still read from there. False when the song did not come from disk.
     */
    private fun retryCached(): Boolean {
        val song = mutableState.value.song ?: return false
        val (quality, scope) = fromCache ?: return false
        fromCache = null
        mediaCache.forgetSource(cacheKey(song, quality, scope))
        val position = engine.value?.takeIf(::isCurrent)?.currentPosition ?: mutableState.value.positionMs
        open(song, position.coerceAtLeast(0))
        return true
    }

    /** MusicFree's `handlePlayFail`: show the error, then try the next song after 500 ms unless [autoSkip] is false. */
    private fun fail(request: Long, code: String, autoSkip: Boolean = true) {
        if (request != revision) return
        autoAdvancing = false
        transitionWakeLock?.release()
        unload()
        val current = mutableState.value
        mutableState.value = current.copy(phase = PlaybackPhase.Failed, wantsToPlay = false, errorCode = code)
        remember()
        if (!autoSkip || ++failures >= list.items.size) return
        loading = scope.launch {
            delay(500)
            if (request == revision) skip(1, automatic = true)
        }
    }

    /** Shows [song] as current, paused and not loaded. */
    private fun show(song: MusicItem) {
        revision++
        autoAdvancing = false
        transitionWakeLock?.release()
        loading?.cancel()
        unload()
        fromCache = null
        list.currentKey = song.key
        mutableState.value = MusicPlaybackState(
            song, PlaybackPhase.Paused, durationMs = (song.durationSeconds * 1_000).toLong().coerceAtLeast(0),
            quality = mutableState.value.quality,
        )
        publishQueue()
        remember()
    }

    /** Near the end of a list that has more pages, its next page joins the queue. */
    private fun readNextPage() {
        val read = loadMore ?: return
        if (pagesEnded || paging?.isActive == true || mutableQueue.value.mode == MusicPlayMode.Single) return
        if (list.currentIndex < list.items.size - PagingDistance) return
        paging = scope.launch {
            val songs = try {
                read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@launch
            if (loadMore !== read) return@launch
            val fresh = if (mutableQueue.value.mode == MusicPlayMode.Shuffle) songs.shuffled() else songs
            if (list.append(fresh) == 0) pagesEnded = true
            played?.let { queue -> queue.plus(songs).takeIf { it !== queue }?.let { setPlayed(it, save = true) } }
            publishQueue()
            remember()
        }
    }

    private fun upstream(source: ResolvedSong): DefaultDataSource.Factory {
        val agent = source.headers.entries.firstOrNull { it.key.equals(UserAgent, true) }?.value
        val http = OkHttpDataSource.Factory(client).setUserAgent(agent)
            .setDefaultRequestProperties(source.headers.filterKeys { !it.equals(UserAgent, true) })
        return DefaultDataSource.Factory(context, http)
    }

    private fun cached(upstream: DefaultDataSource.Factory): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(mediaCache.cache)
        .setUpstreamDataSourceFactory(upstream)
        .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(mediaCache.cache).setFragmentSize(CacheFragmentBytes))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /**
     * Writes the whole song into the cache; parts already there are skipped, so a song cached before costs nothing. The
     * player reads what is there and fetches the rest.
     */
    private fun CoroutineScope.writeToCache(factory: CacheDataSource.Factory, uri: Uri, key: String): Job {
        val writer = CacheWriter(
            factory.createDataSourceForDownloading(), DataSpec.Builder().setUri(uri).setKey(key).build(), null, null,
        )
        return launch(Dispatchers.IO) {
            try {
                runInterruptible { writer.cache() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The player still streams what is missing.
            }
        }.also { job -> job.invokeOnCompletion { writer.cancel() } }
    }

    /**
     * At 90 % of a song, the next one in the queue is cached. Skipped in 单曲循环, when the timer stops at this song's
     * end, and when the next song is already cached whole in any quality.
     */
    private fun prefetchNext(player: Player) {
        if (prefetchedFor == revision) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (player.currentPosition < duration * PrefetchAt) return
        prefetchedFor = revision
        if (mutableQueue.value.mode == MusicPlayMode.Single || sleepController.atEpisodeEnd) return
        val current = list.current ?: return
        val next = list.at(list.currentIndex + 1)?.takeIf { it.key != current.key } ?: return
        val request = revision
        prefetching?.cancel()
        prefetching = scope.launch {
            val qualities = qualityOrder(preferredQuality())
            val expectedScope = cacheScope(next)
            if (withContext(Dispatchers.IO) { qualities.any { mediaCache.isCached(cacheKey(next, it, expectedScope)) } }) return@launch
            val found = resolveBest(next, qualities) ?: return@launch
            if (request != revision) return@launch
            val (candidate, source) = found
            prefetched = Prefetched(next.key, candidate, source, source.resolverScope(), SystemClock.elapsedRealtime())
            val key = cacheKey(next, candidate, source) ?: return@launch
            mediaCache.rememberSource(key, source.url)
            prefetchKey = key
            writeToCache(cached(upstream(source)), source.uri(), key)
        }
    }

    /**
     * The link found for [song] while it was cached as the next song: kept while the whole song is on disk, since then
     * the link is not read, or for [PrefetchLinkMs] otherwise, as plugin links expire.
     */
    private suspend fun takePrefetched(song: MusicItem): Pair<MusicQuality, ResolvedSong>? {
        val expectedScope = cacheScope(song)
        val saved = prefetched?.takeIf { it.songKey == song.key && it.scope == expectedScope } ?: return null
        prefetched = null
        val recent = SystemClock.elapsedRealtime() - saved.foundAt < PrefetchLinkMs
        // Reading the disk, which on first use opens the cache and scans it.
        val onDisk = !recent && withContext(Dispatchers.IO) {
            cacheKey(song, saved.quality, saved.source)?.let(mediaCache::isCached) == true
        }
        return if (recent || onDisk) saved.quality to saved.source else null
    }

    private fun unload() {
        preloading?.cancel()
        preloading = null
        // The next song keeps caching while it plays: the player reads what is written and fetches the rest.
        val player = engine.value
        val loaded = player != null && isCurrent(player)
        opened = null
        openedSong = null
        if (loaded) {
            player.stop()
            player.clearMediaItems()
        }
    }

    private fun publish(player: Player) {
        val current = mutableState.value
        // The player holds a song the state no longer names: the state follows the player rather than going stale.
        val song = current.song ?: openedSong?.takeIf { isCurrent(player) } ?: return
        if (player.playbackState == Player.STATE_READY && !confirmedCurrent) {
            val actualDurationSec = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000.0 } ?: 0.0
            if (!manualSwitchActive && actualDurationSec > 0.0 && isPreviewClip(song, actualDurationSec)) {
                val request = revision
                confirmedCurrent = true
                scope.launch(Dispatchers.Main.immediate) {
                    if (request != revision || !isCurrent(player)) return@launch
                    val exo = engine.value
                    val switched = exo != null && tryStreamFailover(request, exo, rejectScope = true)
                    if (!switched && request == revision) {
                        fail(request, SongUnavailable, autoSkip = !manualSwitchActive)
                    }
                }
                return
            }
            confirmedCurrent = true
            activeResolved?.let { (q, src) ->
                if (!src.cached) {
                    cacheKey(song, q, src)?.let { key -> mediaCache.rememberSource(key, src.url) }
                    scope.launch { runCatching { onSourceConfirmed(song, q, src) } }
                }
            }
        }
        val phase = when (player.playbackState) {
            Player.STATE_BUFFERING -> if (player.playWhenReady) PlaybackPhase.Buffering else PlaybackPhase.Paused
            Player.STATE_READY -> if (player.playWhenReady) PlaybackPhase.Playing else PlaybackPhase.Paused
            Player.STATE_ENDED -> PlaybackPhase.Ended
            else -> current.phase
        }
        if (player.isPlaying) {
            failures = 0
            manualSwitchActive = false
        }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: current.durationMs
        mutableState.value = current.copy(
            song = song, phase = phase, wantsToPlay = player.playWhenReady && phase != PlaybackPhase.Ended,
            positionMs = player.currentPosition.coerceAtLeast(0), durationMs = duration,
        )
    }

    private fun publishQueue() {
        mutableQueue.value = mutableQueue.value.copy(items = list.items, currentKey = list.currentKey)
    }

    /** Saves the queue, the song and where it is; called on changes, on pause and every 5 s while playing. */
    /** The list played with [playList]; [save] keeps it with 最近播放. */
    private fun setPlayed(queue: SongQueue?, save: Boolean = false) {
        playedGeneration++
        played = queue
        playedKeys = queue?.songs?.mapTo(HashSet()) { it.key }.orEmpty()
        if (save && queue != null) history?.saveQueue(queue)
    }

    /** Reports the playing song to 最近播放, with the list it plays from when it came from one. */
    private fun observeHistory(player: Player) {
        val store = history ?: return
        if (player.playbackState != Player.STATE_READY) return
        val song = mutableState.value.song ?: return
        val queue = played?.takeIf { song.key in playedKeys }
        val source = if (queue != null) queue.source else singleSources[song.key] ?: MusicPlaySource(MusicPlaySource.Type.Single)
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: mutableState.value.durationMs
        store.observeSong(song, queue, source, player.currentPosition.coerceAtLeast(0), duration)
    }

    private fun remember() {
        val version = ++sessionVersion
        val player = engine.value
        val position = if (player != null && isCurrent(player)) player.currentPosition.coerceAtLeast(0) else mutableState.value.positionMs
        val session = if (list.items.isEmpty()) null
        else MusicSession(list.items, list.stamps(), list.currentKey, position, mutableState.value.quality, played?.token)
        scope.launch { sessions.save(version, session) }
    }

    /** Brings back, paused, the queue of the last launch. Links are asked again on play. */
    private fun restore() {
        val version = sessionVersion
        val request = revision
        scope.launch {
            val saved = sessions.read() ?: return@launch
            if (version != sessionVersion || request != revision || list.items.isNotEmpty()) return@launch
            list.restore(saved.songs, saved.order, saved.currentKey)
            publishQueue()
            // The list the queue was played from comes back too, so 最近播放 keeps pointing at it.
            saved.playedToken?.let { token ->
                val generation = playedGeneration
                scope.launch {
                    val queue = history?.queue(token) ?: return@launch
                    if (generation == playedGeneration) setPlayed(queue)
                }
            }
            val song = list.current ?: return@launch
            mutableState.value = MusicPlaybackState(
                song, PlaybackPhase.Paused, positionMs = saved.positionMs,
                durationMs = (song.durationSeconds * 1_000).toLong().coerceAtLeast(0), quality = saved.quality,
            )
        }
    }

    /** The quality the listener chose, 标准 when nothing was chosen or no settings were given. */
    private fun preferredQuality(): MusicQuality = qualities?.play?.value ?: MusicQuality.Standard

    private fun isCurrent(player: Player) = player === engine.value && opened != null && player.currentMediaItem?.mediaId == opened

    private companion object {
        const val SongUnavailable = "song_unavailable"
        const val PlayerUnavailable = "playback_unavailable"
        const val UserAgent = "user-agent"
        /** How close to the end of the queue the next page is read. */
        const val PagingDistance = 3
        /** Cache files are split at this size so the oldest parts of a long song can go first, and so a seek never lands
         * in a part still being written. */
        const val CacheFragmentBytes = 1L * 1024 * 1024
        /** How far into a song the next one is cached. */
        const val PrefetchAt = 0.9
        /** How long a link found ahead is trusted. */
        const val PrefetchLinkMs = 10 * 60_000L
        /** Maximum stream-level failover attempts per song open to avoid infinite loops. */
        const val MaxStreamFailovers = 5
    }
}

private const val OwnCacheScope = "own"

private class Prefetched(
    val songKey: String,
    val quality: MusicQuality,
    val source: ResolvedSong,
    val scope: String,
    val foundAt: Long,
)

private fun ResolvedSong.resolverScope(): String = resolverPlatform?.takeIf { it.isNotBlank() } ?: OwnCacheScope

private fun ResolvedSong.uri(): Uri = localFile?.let(Uri::fromFile) ?: Uri.parse(url)

/** MusicFree marks `.m3u8` links as HLS. */
private fun Uri.isHls() = path.orEmpty().endsWith(".m3u8", ignoreCase = true)

/** Cached by song, quality and resolver scope, so switching resolvers never replays stale audio from another resolver. */
private fun cacheKey(song: MusicItem, quality: MusicQuality, scope: String) = "${song.key}#${quality.key}#$scope"

/** Null for local files and HLS, which are not cached. */
private fun cacheKey(song: MusicItem, quality: MusicQuality, source: ResolvedSong): String? =
    if (source.localFile != null || source.uri().isHls()) null else cacheKey(song, quality, source.resolverScope())

private fun MusicItem.ownUrl(): String? =
    (raw["url"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull?.takeIf { it.isNotEmpty() }
