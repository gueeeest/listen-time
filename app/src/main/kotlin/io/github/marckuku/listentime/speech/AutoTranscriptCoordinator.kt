package io.github.marckuku.listentime.speech

import io.github.marckuku.listentime.core.media.EpisodeAudioSource
import io.github.marckuku.listentime.core.media.EpisodeMediaCache
import io.github.marckuku.listentime.core.media.PlaybackArbiter
import io.github.marckuku.listentime.core.media.PlaybackController
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.core.media.PlaybackHolder
import io.github.marckuku.listentime.core.protocol.XmlyTranscript
import io.github.marckuku.listentime.core.speech.EpisodeTranscriptionState
import io.github.marckuku.listentime.core.speech.ModelDownloadState
import io.github.marckuku.listentime.core.speech.TranscriptManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Automatically starts on-device transcription for the current audiobook episode when no official manuscript exists.
 *
 * Trigger rules:
 * - Only runs while the app is in the foreground with the screen awake (works both with MiniPlayer visible and inside
 *   the full player; no need to stay on the Transcript tab).
 * - Only triggers while an audiobook episode is actively playing (`wantsToPlay`), OR while the listener is on the
 *   Transcript tab (even if paused). Never triggers for music.
 * - Requires the offline speech pack to already be installed (never prompts or downloads automatically) and a local or
 *   already-active audio source (never charges extra listening time).
 * - Pauses auto-started transcription if the app stays in the background / screen-off for more than 15 seconds, while
 *   preserving partial cues so waking back into the app resumes cleanly. Manual transcriptions are never paused.
 */
class AutoTranscriptCoordinator(
    private val speech: TranscriptManager,
    private val playback: PlaybackController,
    private val arbiter: PlaybackArbiter,
    private val episodeCache: EpisodeMediaCache,
    private val transcriptApi: XmlyTranscript,
    private val scope: CoroutineScope,
) {
    private val foreground = MutableStateFlow(false)
    private val transcriptPageVisible = MutableStateFlow(false)

    private val manuscriptLock = Mutex()
    private val manuscriptCache = object : LinkedHashMap<String, String?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?): Boolean = size > MaxManuscriptCache
    }

    private var started = false
    private var evalJob: Job? = null
    private var backgroundPauseJob: Job? = null

    private data class EpisodeSignal(
        val albumId: String?,
        val trackId: String?,
        val wantsToPlay: Boolean,
        val readyStage: Boolean,
        val needsAtPosition: Boolean,
    )

    private data class TriggerSnapshot(
        val foreground: Boolean,
        val onTranscriptPage: Boolean,
        val autoEnabled: Boolean,
        val modelReady: Boolean,
        val activeKind: PlaybackHolder,
        val episode: EpisodeSignal,
    )

    fun start() {
        if (started) return
        started = true
        val episodeFlow = combine(playback.state, speech.states) { state, speechStates ->
            val trackId = state.selection?.track?.id
            val needsAtPosition = if (trackId == null) {
                false
            } else {
                when (val epState = speechStates[trackId]) {
                    is EpisodeTranscriptionState.Running -> false
                    is EpisodeTranscriptionState.Ready -> !speech.isTailCovered(epState.transcript, state.positionMs)
                    is EpisodeTranscriptionState.Failed -> false
                    EpisodeTranscriptionState.Idle, null -> true
                }
            }
            EpisodeSignal(
                albumId = state.selection?.album?.id,
                trackId = trackId,
                wantsToPlay = state.wantsToPlay,
                readyStage = isReadyPhase(state.phase),
                needsAtPosition = needsAtPosition,
            )
        }.distinctUntilChanged()

        val modelReadyFlow = speech.models.state.map { it is ModelDownloadState.Ready }.distinctUntilChanged()
        val kindFlow = arbiter.nowPlaying.map { it.holder }.distinctUntilChanged()

        scope.launch(Dispatchers.Default) {
            combine(
                combine(foreground, transcriptPageVisible, speech.autoTranscribe, ::Triple),
                combine(modelReadyFlow, kindFlow, episodeFlow, ::Triple),
            ) { left, right ->
                TriggerSnapshot(
                    foreground = left.first,
                    onTranscriptPage = left.second,
                    autoEnabled = left.third,
                    modelReady = right.first,
                    activeKind = right.second,
                    episode = right.third,
                )
            }.distinctUntilChanged().collect { snapshot ->
                handleSnapshot(snapshot)
            }
        }
    }

    fun onForegroundChanged(isForegroundAndInteractive: Boolean) {
        if (foreground.value == isForegroundAndInteractive) return
        foreground.value = isForegroundAndInteractive
        if (isForegroundAndInteractive) {
            backgroundPauseJob?.cancel()
            backgroundPauseJob = null
        } else {
            backgroundPauseJob?.cancel()
            backgroundPauseJob = scope.launch(Dispatchers.Default) {
                delay(BackgroundGraceMs)
                if (!foreground.value) {
                    speech.pauseAutoIfRunning()
                }
            }
        }
    }

    fun setTranscriptPageVisible(visible: Boolean) {
        transcriptPageVisible.value = visible
    }

    /**
     * Single entry point for user-initiated transcription or re-transcription of an episode, sharing the exact same
     * audio-source selection and zero-extra-traffic cache stream wiring as automatic transcription.
     */
    fun startManual(
        albumId: String,
        trackId: String,
        anchorPositionMs: Long,
        resetExisting: Boolean = false,
    ) {
        val audio = playback.transcriptAudioSource(albumId, trackId, episodeCache)
        if (audio == null) {
            speech.reportAudioUnavailable(trackId)
            return
        }
        launchForAudio(
            albumId = albumId,
            trackId = trackId,
            audio = audio,
            anchorPositionMs = anchorPositionMs,
            manual = true,
            resetExisting = resetExisting,
        )
    }

    /**
     * Fetches the official manuscript for [trackId] and caches successful lookups (including `null` for episodes
     * without an official manuscript) so the coordinator and Transcript UI share one request.
     */
    suspend fun officialManuscript(trackId: String, forceRefresh: Boolean = false): String? {
        if (!forceRefresh) {
            manuscriptLock.withLock {
                if (manuscriptCache.containsKey(trackId)) return manuscriptCache[trackId]
            }
        }
        val fetched = transcriptApi.manuscript(trackId)
        manuscriptLock.withLock {
            manuscriptCache[trackId] = fetched
        }
        return fetched
    }

    private fun handleSnapshot(snapshot: TriggerSnapshot) {
        evalJob?.cancel()
        evalJob = null

        // Leaving an episode pauses automatic audiobook transcription and stops any stale online buffer follower.
        if (snapshot.activeKind != PlaybackHolder.Episode) {
            speech.pauseAutoIfRunning()
            speech.releaseStaleFollowStream(null)
            return
        }

        // Once playback moves to another chapter, save and stop any online buffer-following task for the previous one.
        speech.releaseStaleFollowStream(snapshot.episode.trackId)

        if (!isEligible(snapshot)) return
        val albumId = snapshot.episode.albumId ?: return
        val trackId = snapshot.episode.trackId ?: return

        evalJob = scope.launch(Dispatchers.Default) {
            val debounceMs = if (snapshot.onTranscriptPage) TranscriptPageDebounceMs else PlaybackDebounceMs
            delay(debounceMs)
            evaluateAndStart(albumId, trackId)
        }
    }

    private fun isEligible(snapshot: TriggerSnapshot): Boolean {
        if (!snapshot.autoEnabled || !snapshot.foreground || !snapshot.modelReady) return false
        if (snapshot.activeKind != PlaybackHolder.Episode) return false
        val ep = snapshot.episode
        if (ep.albumId.isNullOrBlank() || ep.trackId.isNullOrBlank() || !ep.readyStage || !ep.needsAtPosition) return false
        return ep.wantsToPlay || snapshot.onTranscriptPage
    }

    private fun isReadyPhase(phase: PlaybackPhase): Boolean =
        phase == PlaybackPhase.Buffering ||
            phase == PlaybackPhase.Playing ||
            phase == PlaybackPhase.Paused ||
            phase == PlaybackPhase.Ended

    private suspend fun evaluateAndStart(albumId: String, trackId: String) {
        if (!speech.autoTranscribe.value || !foreground.value || !speech.models.isInstalled()) return
        if (arbiter.nowPlaying.value.holder != PlaybackHolder.Episode) return
        val currentState = playback.state.value
        val currentSelection = currentState.selection ?: return
        if (currentSelection.album.id != albumId || currentSelection.track.id != trackId) return
        if (!isReadyPhase(currentState.phase)) return
        if (!currentState.wantsToPlay && !transcriptPageVisible.value) return
        if (speech.isRunning(trackId) || speech.isAutoSuppressed(trackId)) return

        val existing = withContext(Dispatchers.IO) { speech.loadCached(trackId) }
        if (existing?.complete == true) return

        val audio = playback.transcriptAudioSource(albumId, trackId, episodeCache) ?: return
        val fullyAvailable = audio is EpisodeAudioSource.LocalFile ||
            (audio is EpisodeAudioSource.CachedStream && audio.fullyCached)
        if (!fullyAvailable && existing != null) {
            if (speech.isTailCovered(existing, currentState.positionMs) || currentState.phase == PlaybackPhase.Ended) {
                return
            }
        }

        val official = try {
            officialManuscript(trackId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Network/API error: do not auto-transcribe; let the transcript screen offer manual retry.
            return
        }
        if (official != null) return

        // Re-verify foreground, selection, and audio availability after network check before starting CPU work.
        if (!speech.autoTranscribe.value || !foreground.value || !speech.models.isInstalled()) return
        val latestState = playback.state.value
        val latestSelection = latestState.selection ?: return
        if (latestSelection.album.id != albumId || latestSelection.track.id != trackId) return
        if (!isReadyPhase(latestState.phase)) return
        if (!latestState.wantsToPlay && !transcriptPageVisible.value) return
        if (speech.isRunning(trackId) || speech.isAutoSuppressed(trackId)) return

        val freshAudio = playback.transcriptAudioSource(albumId, trackId, episodeCache) ?: audio
        val freshFullyAvailable = freshAudio is EpisodeAudioSource.LocalFile ||
            (freshAudio is EpisodeAudioSource.CachedStream && freshAudio.fullyCached)
        if (!freshFullyAvailable && existing != null) {
            if (speech.isTailCovered(existing, latestState.positionMs) || latestState.phase == PlaybackPhase.Ended) {
                return
            }
        }
        launchForAudio(
            albumId = albumId,
            trackId = trackId,
            audio = freshAudio,
            anchorPositionMs = latestState.positionMs,
            manual = false,
            resetExisting = false,
        )
    }

    private fun launchForAudio(
        albumId: String,
        trackId: String,
        audio: EpisodeAudioSource,
        anchorPositionMs: Long,
        manual: Boolean,
        resetExisting: Boolean,
    ) {
        val sel = playback.state.value.selection
        val albumTitle = sel?.album?.title?.takeIf { it.isNotBlank() } ?: sel?.track?.albumTitle.orEmpty()
        val episodeTitle = sel?.track?.title.orEmpty()
        val albumIntro = sel?.album?.intro
        when (audio) {
            is EpisodeAudioSource.LocalFile -> speech.transcribeFile(
                albumId = albumId,
                trackId = trackId,
                file = audio.file,
                anchorPositionMs = anchorPositionMs,
                manual = manual,
                resetExisting = resetExisting,
                albumTitle = albumTitle,
                episodeTitle = episodeTitle,
                albumIntro = albumIntro,
            )
            is EpisodeAudioSource.CachedStream -> {
                val followBuffer = !audio.fullyCached
                val isPlaybackEnded: () -> Boolean = {
                    val state = playback.state.value
                    state.selection?.track?.id == trackId && state.phase == PlaybackPhase.Ended
                }
                speech.transcribeCacheStream(
                    albumId = albumId,
                    trackId = trackId,
                    anchorPositionMs = anchorPositionMs,
                    followBuffer = followBuffer,
                    playbackPositionProvider = { playback.state.value.positionMs },
                    isByteRangeCached = { startPos, endPos ->
                        episodeCache.isByteRangeCached(audio.cacheKey, startPos, endPos)
                    },
                    isFullyCached = { episodeCache.isFullyCached(audio.cacheKey) },
                    hasActiveWriter = { episodeCache.hasActiveWriter(audio.cacheKey) },
                    isPlaybackEnded = isPlaybackEnded,
                    manual = manual,
                    resetExisting = resetExisting,
                    albumTitle = albumTitle,
                    episodeTitle = episodeTitle,
                    albumIntro = albumIntro,
                ) { requestFollowBuffer, shouldAbort, onWaitingChanged ->
                    episodeCache.openCacheOnlyDataSource(
                        cacheKey = audio.cacheKey,
                        followBuffer = followBuffer && requestFollowBuffer,
                        shouldAbort = shouldAbort,
                        onWaitingChanged = onWaitingChanged,
                        isStreamEnded = isPlaybackEnded,
                    )
                }
            }
        }
    }

    companion object {
        private const val PlaybackDebounceMs = 1_500L
        private const val TranscriptPageDebounceMs = 250L
        private const val BackgroundGraceMs = 15_000L
        private const val MaxManuscriptCache = 32
    }
}
