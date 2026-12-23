package io.github.marckuku.listentime.core.speech

import android.content.Context
import android.media.MediaDataSource
import io.github.marckuku.listentime.core.ai.AiSettingsStore
import io.github.marckuku.listentime.core.ai.LlmClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TranscriptError {
    ModelMissing,
    AudioUnavailable,
    DecodeFailed,
    RecognitionFailed,
}

sealed interface EpisodeTranscriptionState {
    data object Idle : EpisodeTranscriptionState
    data class Running(
        val cues: List<TranscriptCue>,
        val waitingForAudio: Boolean = false,
        val refinedCues: List<TranscriptCue> = emptyList(),
        val refinedRanges: List<TimeRange> = emptyList(),
    ) : EpisodeTranscriptionState
    data class Ready(val transcript: GeneratedTranscript) : EpisodeTranscriptionState
    data class Failed(val error: TranscriptError) : EpisodeTranscriptionState
}

/**
 * Coordinates on-device episode transcription, model lifecycle, cached transcripts and per-album glossaries.
 */
class TranscriptManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    val aiSettings: AiSettingsStore? = null,
    val aiClient: LlmClient? = null,
) {
    val models = SpeechModelManager(context, scope)
    val glossaries = AlbumGlossaryStore(context)
    val store = GeneratedTranscriptStore(context)

    private val preferences = context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
    private val mutableAutoTranscribe = MutableStateFlow(preferences.getBoolean(AutoTranscribeKey, false))
    /** Whether missing official transcripts should be transcribed automatically while in the foreground. */
    val autoTranscribe: StateFlow<Boolean> = mutableAutoTranscribe.asStateFlow()

    private val transcriber = SherpaTranscriber()
    private val lock = Any()
    private var activeJob: Job? = null
    private var activeTrack: String? = null
    private var activeAlbumId: String? = null
    private var activeIsManual: Boolean = false
    private var activeFollowBuffer: Boolean = false
    private var activeLatestCues: List<TranscriptCue> = emptyList()
    private var activeLatestRanges: List<TimeRange> = emptyList()
    private var activeLatestDurationMs: Long = 0L
    private var activeAlbumTitle: String = ""
    private var activeEpisodeTitle: String = ""
    private var activeAlbumIntro: String? = null
    private var idleReleaseJob: Job? = null
    private val suppressedAutoTracks = HashSet<String>()
    private val failedAutoTracks = HashSet<String>()

    private val refineLock = Any()
    private val refineJobs = HashMap<String, Job>()
    private val refinePendingTracks = HashSet<String>()
    private val mutableRefineStates = MutableStateFlow<Map<String, TranscriptRefineState>>(emptyMap())
    val refiningStates: StateFlow<Map<String, TranscriptRefineState>> = mutableRefineStates.asStateFlow()

    private val extractLock = Any()
    private val extractJobs = HashMap<String, Job>()
    private val mutableExtractStates = MutableStateFlow<Map<String, GlossaryExtractState>>(emptyMap())
    val glossaryExtractStates: StateFlow<Map<String, GlossaryExtractState>> = mutableExtractStates.asStateFlow()

    private val mutableStates = MutableStateFlow<Map<String, EpisodeTranscriptionState>>(emptyMap())
    val states: StateFlow<Map<String, EpisodeTranscriptionState>> = mutableStates.asStateFlow()

    fun setAutoTranscribe(enabled: Boolean) {
        if (enabled && !preferences.getBoolean(AutoTranscribePromptedKey, false)) {
            preferences.edit().putBoolean(AutoTranscribePromptedKey, true).apply()
        }
        if (mutableAutoTranscribe.value == enabled) return
        mutableAutoTranscribe.value = enabled
        preferences.edit().putBoolean(AutoTranscribeKey, enabled).apply()
        if (!enabled) pauseAutoIfRunning()
    }

    /** True once per install: when auto-transcribe is still off and the user has not yet seen the opt-in prompt. */
    fun shouldPromptAutoTranscribe(): Boolean =
        !mutableAutoTranscribe.value && !preferences.getBoolean(AutoTranscribePromptedKey, false)

    /** Permanently records that the one-time auto-transcribe prompt has been shown. */
    fun markAutoTranscribePrompted() {
        if (!preferences.getBoolean(AutoTranscribePromptedKey, false)) {
            preferences.edit().putBoolean(AutoTranscribePromptedKey, true).apply()
        }
    }

    /** True when the user stopped, deleted, or failed an automatic run on [trackId] during this session. */
    fun isAutoSuppressed(trackId: String): Boolean = synchronized(lock) {
        trackId in suppressedAutoTracks || trackId in failedAutoTracks
    }

    /** True when [trackId] already has a complete generated transcript on disk or in memory. */
    fun hasCompletedTranscript(trackId: String): Boolean {
        val current = mutableStates.value[trackId]
        if (current is EpisodeTranscriptionState.Ready && current.transcript.complete) return true
        return store.read(trackId)?.complete == true
    }

    /** True when [transcript] already covers playback from [positionMs] continuously through the episode end. */
    fun isTailCovered(transcript: GeneratedTranscript, positionMs: Long): Boolean =
        transcript.complete || TimeRanges.isTailCovered(transcript.coveredRanges, positionMs, transcript.durationMs)

    /** True when [trackId] is currently being transcribed. */
    fun isRunning(trackId: String): Boolean = synchronized(lock) { activeTrack == trackId }

    /** Loads any persisted transcript for [trackId] into [states] if not already running. */
    fun loadCached(trackId: String): GeneratedTranscript? {
        val current = mutableStates.value[trackId]
        if (current is EpisodeTranscriptionState.Ready) return current.transcript
        if (current is EpisodeTranscriptionState.Running) return null
        val saved = store.read(trackId) ?: return null
        setState(trackId, EpisodeTranscriptionState.Ready(saved))
        return saved
    }

    /**
     * Starts on-device transcription for a local downloaded [file].
     * Cancels any other running transcription so CPU and memory stay bounded on mobile devices.
     */
    fun transcribeFile(
        albumId: String,
        trackId: String,
        file: File,
        anchorPositionMs: Long,
        manual: Boolean = true,
        resetExisting: Boolean = false,
        albumTitle: String = "",
        episodeTitle: String = "",
        albumIntro: String? = null,
    ) {
        startTranscription(
            albumId = albumId,
            trackId = trackId,
            anchorPositionMs = anchorPositionMs,
            followBuffer = false,
            playbackPositionProvider = { anchorPositionMs },
            manual = manual,
            resetExisting = resetExisting,
            albumTitle = albumTitle,
            episodeTitle = episodeTitle,
            albumIntro = albumIntro,
        ) { AudioPcmDecoder.Input.LocalFile(file) }
    }

    /**
     * Starts on-device transcription backed strictly by playback's local disk cache (zero extra network traffic).
     * When [followBuffer] is true, waits calmly at playback's buffer frontier and follows seek jumps.
     */
    fun transcribeCacheStream(
        albumId: String,
        trackId: String,
        anchorPositionMs: Long,
        followBuffer: Boolean,
        playbackPositionProvider: () -> Long,
        isByteRangeCached: (startPos: Long, endPos: Long) -> Boolean = { _, _ -> false },
        isFullyCached: () -> Boolean = { false },
        hasActiveWriter: () -> Boolean = { false },
        isPlaybackEnded: () -> Boolean = { false },
        manual: Boolean = true,
        resetExisting: Boolean = false,
        albumTitle: String = "",
        episodeTitle: String = "",
        albumIntro: String? = null,
        sourceFactory: (followBuffer: Boolean, shouldAbort: () -> Boolean, onWaitingChanged: (Boolean) -> Unit) -> MediaDataSource,
    ) {
        startTranscription(
            albumId = albumId,
            trackId = trackId,
            anchorPositionMs = anchorPositionMs,
            followBuffer = followBuffer,
            playbackPositionProvider = playbackPositionProvider,
            manual = manual,
            resetExisting = resetExisting,
            albumTitle = albumTitle,
            episodeTitle = episodeTitle,
            albumIntro = albumIntro,
        ) {
            AudioPcmDecoder.Input.DataSource(
                isByteRangeCached = isByteRangeCached,
                isFullyCached = isFullyCached,
                hasActiveWriter = hasActiveWriter,
                isPlaybackEnded = isPlaybackEnded,
                sourceFactory = sourceFactory,
            )
        }
    }

    fun reportAudioUnavailable(trackId: String) {
        setState(trackId, EpisodeTranscriptionState.Failed(TranscriptError.AudioUnavailable))
    }

    /**
     * Pauses any currently running automatic transcription (e.g. after leaving foreground/screen off) while leaving
     * user-initiated manual transcriptions untouched. Partial cues & covered intervals are preserved on disk.
     */
    fun pauseAutoIfRunning() {
        synchronized(lock) {
            if (activeTrack == null || activeIsManual) return
            cancelLocked(suppressForUser = false)
        }
    }

    /**
     * Saves and stops any buffer-following transcription whose episode is no longer the one being played,
     * so an old online episode never lingers waiting for audio or blocks automatic transcription of the next chapter.
     */
    fun releaseStaleFollowStream(currentTrackId: String?) {
        synchronized(lock) {
            val running = activeTrack ?: return
            if (!activeFollowBuffer || running == currentTrackId) return
            cancelLocked(suppressForUser = false)
        }
    }

    fun cancel(trackId: String? = null, byUser: Boolean = true) {
        synchronized(lock) {
            if (trackId != null && activeTrack != trackId) return
            cancelLocked(suppressForUser = byUser)
        }
    }

    fun deleteTranscript(trackId: String) {
        cancelRefine(trackId)
        synchronized(lock) {
            suppressedAutoTracks += trackId
            if (activeTrack == trackId) cancelLocked(suppressForUser = true)
        }
        store.delete(trackId)
        setState(trackId, EpisodeTranscriptionState.Idle)
    }

    fun clearAllTranscripts() {
        cancelAllRefines()
        cancel(byUser = false)
        store.clearAll()
        mutableStates.value = emptyMap()
    }

    /**
     * Refines generated transcript segments in full-segment 1-to-1 context (one request per generated segment,
     * splitting only if unusually long) without merging lines or altering timestamps.
     *
     * Runs both when an online buffered ASR segment pauses waiting for more audio (`waitingForAudio`) and when
     * full-episode ASR completes, as well as on manual user trigger.
     */
    fun refineEpisode(
        albumId: String,
        albumTitle: String,
        trackId: String,
        episodeTitle: String = "",
        albumIntro: String? = null,
        resetExisting: Boolean = true,
        skipIfActive: Boolean = false,
    ) {
        val client = aiClient ?: return
        val cfg = aiSettings?.config?.value ?: return
        if (!cfg.isConfigured) return
        val currentState = mutableStates.value[trackId]
        val activelyDecoding = currentState is EpisodeTranscriptionState.Running && !currentState.waitingForAudio
        if (resetExisting && activelyDecoding) return
        val base = snapshotForRefine(trackId) ?: return
        if (base.cues.isEmpty()) return

        synchronized(refineLock) {
            if (skipIfActive && refineJobs[trackId]?.isActive == true) {
                refinePendingTracks += trackId
                return
            }
            refinePendingTracks -= trackId
            val initialUnrefined = if (resetExisting) {
                base.cues.sortedBy { it.startMs }
            } else {
                TranscriptCueAlignment.unrefinedCues(base.cues, base.refinedCues)
            }
            if (initialUnrefined.isEmpty()) return
            refineJobs[trackId]?.cancel()
            val totalRaw = base.cues.size
            val initialDone = if (resetExisting) 0 else TranscriptCueAlignment.countRefinedRawCues(base.cues, base.refinedCues)
            setRefineState(trackId, TranscriptRefineState.Running(refinedCues = initialDone, totalCues = totalRaw, refinedUpToMs = 0L))
            lateinit var launched: Job
            launched = scope.launch(Dispatchers.IO) {
                try {
                    if (resetExisting) {
                        clearRefined(trackId)
                    }

                    var batchesDone = 0
                    var pendingReset = resetExisting
                    while (true) {
                        val latest = snapshotForRefine(trackId) ?: break
                        val targets = if (pendingReset) {
                            latest.cues.sortedBy { it.startMs }
                        } else {
                            TranscriptCueAlignment.unrefinedCues(latest.cues, latest.refinedCues)
                        }
                        val existingRefined = if (pendingReset) emptyList() else latest.refinedCues
                        pendingReset = false
                        if (targets.isEmpty()) {
                            val keepGoing = synchronized(refineLock) {
                                val hadPending = refinePendingTracks.remove(trackId)
                                val snap = if (hadPending) snapshotForRefine(trackId) else null
                                val hasMore = snap != null &&
                                    TranscriptCueAlignment.unrefinedCues(snap.cues, snap.refinedCues).isNotEmpty()
                                if (hasMore) {
                                    true
                                } else {
                                    if (refineJobs[trackId] === launched) refineJobs.remove(trackId)
                                    false
                                }
                            }
                            if (keepGoing) continue
                            break
                        }

                        val batches = TranscriptRefiner.splitBatches(targets, existingRefined)
                        for (batch in batches) {
                            val liveBefore = snapshotForRefine(trackId) ?: latest
                            val contextPrefix = liveBefore.refinedCues
                                .filter { it.endMs <= batch.first().startMs + 500L }
                                .takeLast(TranscriptRefiner.ContextOverlap)
                            val result = TranscriptRefiner.refineBatch(
                                client = client,
                                albumTitle = albumTitle,
                                episodeTitle = episodeTitle,
                                albumIntro = albumIntro,
                                glossary = glossaries.entriesFor(albumId),
                                contextPrefix = contextPrefix,
                                batchCues = batch,
                            ).getOrElse { err ->
                                if (err is CancellationException) throw err
                                setRefineState(trackId, TranscriptRefineState.Failed(err.message?.trim()?.take(80)))
                                return@launch
                            }
                            val refreshed = commitRefinedBatch(
                                trackId = trackId,
                                incomingRefinedCues = result.cues,
                            ) ?: snapshotForRefine(trackId)
                            batchesDone++
                            if (refreshed != null) {
                                val doneNow = TranscriptCueAlignment.countRefinedRawCues(refreshed.cues, refreshed.refinedCues)
                                setRefineState(
                                    trackId,
                                    TranscriptRefineState.Running(
                                        refinedCues = doneNow,
                                        totalCues = refreshed.cues.size,
                                        refinedUpToMs = result.coveredRange.endMs,
                                    ),
                                )
                            }
                        }

                        // Atomically check for newly decoded cues or pending full-episode triggers before detaching.
                        val keepGoing = synchronized(refineLock) {
                            val hadPending = refinePendingTracks.remove(trackId)
                            val liveNow = mutableStates.value[trackId]
                            val notActivelyDecoding = liveNow !is EpisodeTranscriptionState.Running || liveNow.waitingForAudio
                            val snap = if (hadPending || notActivelyDecoding) snapshotForRefine(trackId) else null
                            val hasMore = snap != null &&
                                TranscriptCueAlignment.unrefinedCues(snap.cues, snap.refinedCues).isNotEmpty()
                            if (hasMore) {
                                true
                            } else {
                                if (refineJobs[trackId] === launched) refineJobs.remove(trackId)
                                false
                            }
                        }
                        if (!keepGoing) break
                    }

                    val finalSnapshot = snapshotForRefine(trackId)
                    if (batchesDone > 0 && finalSnapshot != null) {
                        val finalDone = TranscriptCueAlignment.countRefinedRawCues(finalSnapshot.cues, finalSnapshot.refinedCues)
                        setRefineState(
                            trackId,
                            TranscriptRefineState.Completed(
                                refinedCues = finalDone,
                                totalCues = finalSnapshot.cues.size,
                            ),
                        )
                    } else {
                        setRefineState(trackId, TranscriptRefineState.Idle)
                    }
                } catch (cancelled: CancellationException) {
                    setRefineState(trackId, TranscriptRefineState.Idle)
                    throw cancelled
                } catch (err: Throwable) {
                    setRefineState(trackId, TranscriptRefineState.Failed(err.message?.trim()?.take(80)))
                } finally {
                    synchronized(refineLock) {
                        if (refineJobs[trackId] === launched) refineJobs.remove(trackId)
                    }
                }
            }
            refineJobs[trackId] = launched
        }
    }

    fun cancelRefine(trackId: String) {
        synchronized(refineLock) {
            refinePendingTracks.remove(trackId)
            refineJobs.remove(trackId)?.cancel()
        }
        setRefineState(trackId, TranscriptRefineState.Idle)
    }

    fun dismissRefineNotice(trackId: String) {
        synchronized(refineLock) {
            val cur = mutableRefineStates.value[trackId]
            if (cur is TranscriptRefineState.Completed || cur is TranscriptRefineState.Failed) {
                setRefineState(trackId, TranscriptRefineState.Idle)
            }
        }
    }

    /**
     * Launches album glossary extraction on [TranscriptManager]'s process-wide scope so closing the settings sheet
     * never cancels an in-flight extraction. Progress and result are exposed via [glossaryExtractStates].
     */
    fun startExtractGlossaryFromAlbum(
        albumId: String,
        albumTitle: String,
        albumIntro: String?,
        includeImages: Boolean = false,
        fetchRichIntro: suspend () -> String?,
    ) {
        if (albumId.isBlank()) return
        val client = aiClient ?: return
        val cfg = aiSettings?.config?.value
        if (cfg == null || !cfg.isConfigured) return

        synchronized(extractLock) {
            if (extractJobs[albumId]?.isActive == true) return
            setExtractState(albumId, GlossaryExtractState.Running)
            lateinit var launched: Job
            launched = scope.launch(Dispatchers.IO) {
                try {
                    val richHtml = runCatching { fetchRichIntro() }.getOrNull()
                    val existing = glossaries.entriesFor(albumId)
                    val extracted = AlbumGlossaryExtractor.extractFromAlbum(
                        client = client,
                        albumTitle = albumTitle,
                        albumIntro = albumIntro,
                        richIntroHtml = richHtml,
                        existing = existing,
                        includeImages = includeImages,
                    ).getOrElse { err ->
                        if (err is CancellationException) throw err
                        setExtractState(albumId, GlossaryExtractState.Failed(err.message?.trim()?.take(80)))
                        return@launch
                    }
                    val changed = glossaries.mergeExtractedEntries(albumId, albumTitle, extracted)
                    setExtractState(albumId, GlossaryExtractState.Completed(changed))
                } catch (cancelled: CancellationException) {
                    setExtractState(albumId, GlossaryExtractState.Idle)
                    throw cancelled
                } catch (err: Throwable) {
                    setExtractState(albumId, GlossaryExtractState.Failed(err.message?.trim()?.take(80)))
                } finally {
                    synchronized(extractLock) {
                        if (extractJobs[albumId] === launched) extractJobs.remove(albumId)
                    }
                }
            }
            extractJobs[albumId] = launched
        }
    }

    fun dismissGlossaryExtractNotice(albumId: String) {
        synchronized(extractLock) {
            val cur = mutableExtractStates.value[albumId]
            if (cur is GlossaryExtractState.Completed || cur is GlossaryExtractState.Failed) {
                setExtractState(albumId, GlossaryExtractState.Idle)
            }
        }
    }

    private fun setExtractState(albumId: String, state: GlossaryExtractState) {
        synchronized(extractLock) {
            val next = mutableExtractStates.value.toMutableMap()
            if (state is GlossaryExtractState.Idle) next.remove(albumId) else next[albumId] = state
            mutableExtractStates.value = next
        }
    }

    private fun cancelAllRefines() {
        synchronized(refineLock) {
            refinePendingTracks.clear()
            refineJobs.values.forEach { it.cancel() }
            refineJobs.clear()
        }
        mutableRefineStates.value = emptyMap()
    }

    private fun snapshotForRefine(trackId: String): GeneratedTranscript? = synchronized(lock) {
        val saved = store.read(trackId)
        val live = mutableStates.value[trackId]
        when {
            live is EpisodeTranscriptionState.Running -> {
                val baseCues = live.cues
                if (baseCues.isEmpty()) return@synchronized saved
                val ranges = if (activeTrack == trackId) activeLatestRanges else saved?.coveredRanges.orEmpty()
                val dur = if (activeTrack == trackId && activeLatestDurationMs > 0L) activeLatestDurationMs else (saved?.durationMs ?: 0L)
                val album = if (activeTrack == trackId) activeAlbumId.orEmpty() else saved?.albumId.orEmpty()
                val combinedRefined = TranscriptCueAlignment.mergeRefinedCues(
                    existing = saved?.refinedCues.orEmpty(),
                    incoming = live.refinedCues,
                )
                (saved ?: GeneratedTranscript(
                    trackId = trackId,
                    albumId = album,
                    cues = baseCues,
                    updatedAtMs = System.currentTimeMillis(),
                    complete = false,
                    durationMs = dur,
                    coveredRanges = ranges,
                )).copy(
                    cues = baseCues,
                    durationMs = if (dur > 0L) dur else (saved?.durationMs ?: 0L),
                    coveredRanges = ranges.ifEmpty { saved?.coveredRanges.orEmpty() },
                    refinedCues = combinedRefined,
                    refinedRanges = TranscriptCueAlignment.rangesFromCues(combinedRefined),
                )
            }
            saved != null -> {
                val liveRefined = (live as? EpisodeTranscriptionState.Ready)?.transcript?.refinedCues.orEmpty()
                val combinedRefined = TranscriptCueAlignment.mergeRefinedCues(saved.refinedCues, liveRefined)
                saved.copy(
                    refinedCues = combinedRefined,
                    refinedRanges = TranscriptCueAlignment.rangesFromCues(combinedRefined),
                )
            }
            live is EpisodeTranscriptionState.Ready -> live.transcript
            else -> null
        }
    }

    private fun clearRefined(trackId: String) {
        synchronized(lock) {
            val existingDisk = store.read(trackId)
            val current = mutableStates.value[trackId]
            val baseCues = when {
                current is EpisodeTranscriptionState.Running && current.cues.isNotEmpty() -> current.cues
                existingDisk != null -> existingDisk.cues
                current is EpisodeTranscriptionState.Ready -> current.transcript.cues
                else -> return
            }
            val album = existingDisk?.albumId?.ifBlank { null }
                ?: (if (activeTrack == trackId) activeAlbumId else null)
                ?: (current as? EpisodeTranscriptionState.Ready)?.transcript?.albumId
                ?: ""
            val updated = (existingDisk ?: GeneratedTranscript(
                trackId = trackId,
                albumId = album,
                cues = baseCues,
                updatedAtMs = System.currentTimeMillis(),
                complete = current is EpisodeTranscriptionState.Ready && current.transcript.complete,
                durationMs = if (activeTrack == trackId) activeLatestDurationMs else (current as? EpisodeTranscriptionState.Ready)?.transcript?.durationMs ?: 0L,
                coveredRanges = if (activeTrack == trackId) activeLatestRanges else (current as? EpisodeTranscriptionState.Ready)?.transcript?.coveredRanges.orEmpty(),
            )).copy(
                cues = baseCues,
                updatedAtMs = System.currentTimeMillis(),
                refinedCues = emptyList(),
                refinedRanges = emptyList(),
            )
            store.save(updated)
            val nextState = when (current) {
                is EpisodeTranscriptionState.Running -> current.copy(
                    refinedCues = emptyList(),
                    refinedRanges = emptyList(),
                )
                else -> EpisodeTranscriptionState.Ready(updated)
            }
            val nextMap = mutableStates.value.toMutableMap()
            nextMap[trackId] = nextState
            mutableStates.value = nextMap
        }
    }

    private fun commitRefinedBatch(
        trackId: String,
        incomingRefinedCues: List<TranscriptCue>,
    ): GeneratedTranscript? = synchronized(lock) {
        val existingDisk = store.read(trackId)
        val current = mutableStates.value[trackId]
        val baseCues = when {
            current is EpisodeTranscriptionState.Running && current.cues.isNotEmpty() -> current.cues
            existingDisk != null -> existingDisk.cues
            current is EpisodeTranscriptionState.Ready -> current.transcript.cues
            else -> return@synchronized null
        }
        val currentMemRefined = when (current) {
            is EpisodeTranscriptionState.Running -> current.refinedCues
            is EpisodeTranscriptionState.Ready -> current.transcript.refinedCues
            else -> emptyList()
        }
        val existingRefined = TranscriptCueAlignment.mergeRefinedCues(
            existing = existingDisk?.refinedCues.orEmpty(),
            incoming = currentMemRefined,
        )
        val mergedRefined = TranscriptCueAlignment.mergeRefinedCues(
            existing = existingRefined,
            incoming = incomingRefinedCues,
        )
        val mergedRanges = TranscriptCueAlignment.rangesFromCues(mergedRefined)
        val album = existingDisk?.albumId?.ifBlank { null }
            ?: (if (activeTrack == trackId) activeAlbumId else null)
            ?: (current as? EpisodeTranscriptionState.Ready)?.transcript?.albumId
            ?: ""
        val updated = (existingDisk ?: GeneratedTranscript(
            trackId = trackId,
            albumId = album,
            cues = baseCues,
            updatedAtMs = System.currentTimeMillis(),
            complete = current is EpisodeTranscriptionState.Ready && current.transcript.complete,
            durationMs = if (activeTrack == trackId) activeLatestDurationMs else (current as? EpisodeTranscriptionState.Ready)?.transcript?.durationMs ?: 0L,
            coveredRanges = if (activeTrack == trackId) activeLatestRanges else (current as? EpisodeTranscriptionState.Ready)?.transcript?.coveredRanges.orEmpty(),
        )).copy(
            cues = baseCues,
            updatedAtMs = System.currentTimeMillis(),
            refinedCues = mergedRefined,
            refinedRanges = mergedRanges,
        )
        store.save(updated)
        val nextState = when (current) {
            is EpisodeTranscriptionState.Running -> current.copy(
                refinedCues = mergedRefined,
                refinedRanges = mergedRanges,
            )
            else -> EpisodeTranscriptionState.Ready(updated)
        }
        val nextMap = mutableStates.value.toMutableMap()
        nextMap[trackId] = nextState
        mutableStates.value = nextMap
        updated
    }

    private fun setRefineState(trackId: String, state: TranscriptRefineState) {
        synchronized(refineLock) {
            val next = mutableRefineStates.value.toMutableMap()
            if (state is TranscriptRefineState.Idle) next.remove(trackId) else next[trackId] = state
            mutableRefineStates.value = next
        }
    }

    fun deleteModel() {
        cancel(byUser = false)
        scope.launch {
            transcriber.release()
            models.deleteModel()
        }
    }

    private fun cancelLocked(suppressForUser: Boolean) {
        val cancelledTrack = activeTrack ?: return
        val cancelledAlbum = activeAlbumId
        val partialCues = activeLatestCues
        val partialRanges = activeLatestRanges
        val partialDuration = activeLatestDurationMs
        transcriber.waitingCallback = null
        activeJob?.cancel()
        activeJob = null
        activeTrack = null
        activeAlbumId = null
        activeIsManual = false
        activeFollowBuffer = false
        activeLatestCues = emptyList()
        activeLatestRanges = emptyList()
        activeLatestDurationMs = 0L
        if (suppressForUser) suppressedAutoTracks += cancelledTrack
        val saved = if ((partialCues.isNotEmpty() || partialRanges.isNotEmpty()) && cancelledAlbum != null) {
            val existingDisk = store.read(cancelledTrack)
            val inMemoryRefined = (mutableStates.value[cancelledTrack] as? EpisodeTranscriptionState.Running)?.refinedCues.orEmpty()
            val mergedRefined = TranscriptCueAlignment.mergeRefinedCues(
                existing = existingDisk?.refinedCues.orEmpty(),
                incoming = inMemoryRefined,
            )
            val isDone = partialDuration > 0L && TimeRanges.isFullyCovered(partialRanges, partialDuration)
            GeneratedTranscript(
                trackId = cancelledTrack,
                albumId = cancelledAlbum,
                cues = partialCues,
                updatedAtMs = System.currentTimeMillis(),
                complete = isDone,
                durationMs = partialDuration,
                coveredRanges = partialRanges,
                refinedCues = mergedRefined,
                refinedRanges = TranscriptCueAlignment.rangesFromCues(mergedRefined),
            ).also(store::save)
        } else {
            store.read(cancelledTrack)
        }
        if (saved != null) {
            setState(cancelledTrack, EpisodeTranscriptionState.Ready(saved))
        } else {
            setState(cancelledTrack, EpisodeTranscriptionState.Idle)
        }
        scheduleIdleReleaseLocked()
    }

    private fun startTranscription(
        albumId: String,
        trackId: String,
        anchorPositionMs: Long,
        followBuffer: Boolean,
        playbackPositionProvider: () -> Long,
        manual: Boolean,
        resetExisting: Boolean,
        albumTitle: String,
        episodeTitle: String,
        albumIntro: String?,
        inputFactory: () -> AudioPcmDecoder.Input,
    ) {
        val paths = models.modelPaths()
        if (paths == null) {
            if (manual) setState(trackId, EpisodeTranscriptionState.Failed(TranscriptError.ModelMissing))
            return
        }
        synchronized(lock) {
            if (manual) {
                suppressedAutoTracks -= trackId
                failedAutoTracks -= trackId
            } else {
                if (trackId in suppressedAutoTracks || trackId in failedAutoTracks) return
                if (activeTrack == trackId) return
                // Never interrupt a user-initiated offline full transcription with an automatic one,
                // but allow yielding a stale buffer-following stream belonging to a previous episode.
                if (activeTrack != null && activeIsManual && !(activeFollowBuffer && activeTrack != trackId)) return
            }
            idleReleaseJob?.cancel()
            idleReleaseJob = null
            if (activeTrack != null && activeTrack != trackId) {
                cancelLocked(suppressForUser = false)
            } else {
                transcriber.waitingCallback = null
                activeJob?.cancel()
            }
            val previous = if (resetExisting) null else store.read(trackId)
            val seedCues = previous?.cues.orEmpty()
            val seedRanges = previous?.coveredRanges.orEmpty()
            val seedDuration = previous?.durationMs ?: 0L
            val seedRefined = previous?.refinedCues.orEmpty()
            val seedRefinedRanges = previous?.refinedRanges.orEmpty()
            if (resetExisting) cancelRefine(trackId)
            activeTrack = trackId
            activeAlbumId = albumId
            activeAlbumTitle = albumTitle
            activeEpisodeTitle = episodeTitle
            activeAlbumIntro = albumIntro
            activeIsManual = manual
            activeFollowBuffer = followBuffer
            activeLatestCues = seedCues
            activeLatestRanges = seedRanges
            activeLatestDurationMs = seedDuration
            setState(
                trackId,
                EpisodeTranscriptionState.Running(
                    cues = seedCues,
                    waitingForAudio = false,
                    refinedCues = seedRefined,
                    refinedRanges = seedRefinedRanges,
                ),
            )
            activeJob = scope.launch(Dispatchers.Default) {
                var lastSavedCueCount = seedCues.size
                var lastSavedRanges = seedRanges
                var lastWaitingForAudio = false

                fun recordProgress(progress: TranscriptionProgress) {
                    val shouldFlush = (progress.flushToDisk && (progress.cues.size != lastSavedCueCount || progress.coveredRanges != lastSavedRanges)) ||
                        (progress.cues.size - lastSavedCueCount >= PartialSaveBatch)
                    val stillActive = synchronized(lock) {
                        if (activeTrack != trackId) return@synchronized false
                        activeLatestCues = progress.cues
                        activeLatestRanges = progress.coveredRanges
                        if (progress.durationMs > 0L) activeLatestDurationMs = progress.durationMs
                        val currentState = mutableStates.value[trackId]
                        val memRefined = when (currentState) {
                            is EpisodeTranscriptionState.Running -> currentState.refinedCues
                            is EpisodeTranscriptionState.Ready -> currentState.transcript.refinedCues
                            else -> emptyList()
                        }
                        val memRefinedRanges = when (currentState) {
                            is EpisodeTranscriptionState.Running -> currentState.refinedRanges
                            is EpisodeTranscriptionState.Ready -> currentState.transcript.refinedRanges
                            else -> emptyList()
                        }
                        val nextMap = mutableStates.value.toMutableMap()
                        nextMap[trackId] = EpisodeTranscriptionState.Running(
                            cues = progress.cues,
                            waitingForAudio = progress.waitingForAudio,
                            refinedCues = memRefined,
                            refinedRanges = memRefinedRanges,
                        )
                        mutableStates.value = nextMap
                        if (shouldFlush && (progress.cues.isNotEmpty() || progress.coveredRanges.isNotEmpty())) {
                            lastSavedCueCount = progress.cues.size
                            lastSavedRanges = progress.coveredRanges
                            val existingDisk = store.read(trackId)
                            val mergedRefined = TranscriptCueAlignment.mergeRefinedCues(
                                existing = existingDisk?.refinedCues.orEmpty(),
                                incoming = memRefined,
                            )
                            store.save(
                                GeneratedTranscript(
                                    trackId = trackId,
                                    albumId = albumId,
                                    cues = progress.cues,
                                    updatedAtMs = System.currentTimeMillis(),
                                    complete = false,
                                    durationMs = progress.durationMs,
                                    coveredRanges = progress.coveredRanges,
                                    refinedCues = mergedRefined,
                                    refinedRanges = TranscriptCueAlignment.rangesFromCues(mergedRefined),
                                ),
                            )
                        }
                        true
                    }
                    if (!stillActive) return
                    val segmentJustFinished = progress.waitingForAudio && !lastWaitingForAudio
                    lastWaitingForAudio = progress.waitingForAudio
                    if (segmentJustFinished && progress.cues.isNotEmpty() &&
                        aiSettings?.config?.value?.let { it.isConfigured && it.asrRefineAutoEnabled } == true
                    ) {
                        refineEpisode(
                            albumId = albumId,
                            albumTitle = albumTitle,
                            trackId = trackId,
                            episodeTitle = episodeTitle,
                            albumIntro = albumIntro,
                            resetExisting = false,
                            skipIfActive = true,
                        )
                    }
                }

                transcriber.waitingCallback = { progress -> recordProgress(progress) }
                try {
                    val result = transcriber.transcribe(
                        paths = paths,
                        input = inputFactory(),
                        anchorPositionMs = anchorPositionMs,
                        existingCues = seedCues,
                        existingRanges = seedRanges,
                        existingDurationMs = seedDuration,
                        followBuffer = followBuffer,
                        playbackPositionProvider = playbackPositionProvider,
                        glossaryProvider = { glossaries.entriesFor(albumId) },
                        onProgress = { progress -> recordProgress(progress) },
                    )
                    val finished = synchronized(lock) {
                        if (!coroutineContext.isActive || activeTrack != trackId) return@synchronized null
                        val existingDisk = store.read(trackId)
                        val memRefined = (mutableStates.value[trackId] as? EpisodeTranscriptionState.Running)?.refinedCues.orEmpty()
                        val mergedRefined = TranscriptCueAlignment.mergeRefinedCues(
                            existing = existingDisk?.refinedCues.orEmpty(),
                            incoming = memRefined,
                        )
                        val built = GeneratedTranscript(
                            trackId = trackId,
                            albumId = albumId,
                            cues = result.cues,
                            updatedAtMs = System.currentTimeMillis(),
                            complete = result.complete,
                            durationMs = result.durationMs,
                            coveredRanges = result.coveredRanges,
                            refinedCues = mergedRefined,
                            refinedRanges = TranscriptCueAlignment.rangesFromCues(mergedRefined),
                        )
                        store.save(built)
                        val nextMap = mutableStates.value.toMutableMap()
                        nextMap[trackId] = EpisodeTranscriptionState.Ready(built)
                        mutableStates.value = nextMap
                        transcriber.waitingCallback = null
                        activeTrack = null
                        activeAlbumId = null
                        activeIsManual = false
                        activeFollowBuffer = false
                        activeLatestCues = emptyList()
                        activeLatestRanges = emptyList()
                        activeLatestDurationMs = 0L
                        activeJob = null
                        scheduleIdleReleaseLocked()
                        built
                    } ?: return@launch
                    if (finished.cues.isNotEmpty() && aiSettings?.config?.value?.let { it.isConfigured && it.asrRefineAutoEnabled } == true) {
                        refineEpisode(
                            albumId = albumId,
                            albumTitle = albumTitle,
                            trackId = trackId,
                            episodeTitle = episodeTitle,
                            albumIntro = albumIntro,
                            resetExisting = false,
                            skipIfActive = true,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    val stillActive = coroutineContext.isActive && synchronized(lock) { activeTrack == trackId }
                    if (!stillActive) return@launch
                    if (!manual) synchronized(lock) { failedAutoTracks += trackId }
                    setState(trackId, EpisodeTranscriptionState.Failed(TranscriptError.DecodeFailed))
                } catch (_: Throwable) {
                    val stillActive = coroutineContext.isActive && synchronized(lock) { activeTrack == trackId }
                    if (!stillActive) return@launch
                    if (!manual) synchronized(lock) { failedAutoTracks += trackId }
                    setState(trackId, EpisodeTranscriptionState.Failed(TranscriptError.RecognitionFailed))
                } finally {
                    synchronized(lock) {
                        if (activeTrack == trackId) {
                            transcriber.waitingCallback = null
                            activeTrack = null
                            activeAlbumId = null
                            activeIsManual = false
                            activeFollowBuffer = false
                            activeLatestCues = emptyList()
                            activeLatestRanges = emptyList()
                            activeLatestDurationMs = 0L
                            activeJob = null
                            scheduleIdleReleaseLocked()
                        }
                    }
                }
            }
        }
    }

    private fun scheduleIdleReleaseLocked() {
        idleReleaseJob?.cancel()
        idleReleaseJob = scope.launch {
            delay(IdleReleaseMs)
            transcriber.release()
        }
    }

    private fun setState(trackId: String, state: EpisodeTranscriptionState) {
        synchronized(lock) {
            val next = mutableStates.value.toMutableMap()
            if (state is EpisodeTranscriptionState.Idle) next.remove(trackId) else next[trackId] = state
            mutableStates.value = next
        }
    }

    companion object {
        private const val PrefsName = "speech-settings"
        private const val AutoTranscribeKey = "auto_transcribe"
        private const val AutoTranscribePromptedKey = "auto_transcribe_prompted"
        private const val PartialSaveBatch = 20
        private const val IdleReleaseMs = 90_000L
    }
}
