package io.github.marckuku.listentime.core.speech

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class TranscriptionProgress(
    val cues: List<TranscriptCue>,
    val coveredRanges: List<TimeRange>,
    val durationMs: Long,
    val waitingForAudio: Boolean,
    val flushToDisk: Boolean,
)

internal data class TranscriptionResult(
    val cues: List<TranscriptCue>,
    val coveredRanges: List<TimeRange>,
    val durationMs: Long,
    val complete: Boolean,
)

/**
 * Runs Silero VAD + X-ASR Zipformer Transducer (int8, zh-en-punct) via sherpa-onnx to turn an episode's audio into
 * timestamped cues. Uses fast `greedy_search` when no album hotwords are active and upgrades to `modified_beam_search`
 * when hotwords are present; caps buffer-following inference to 2 threads to keep thermals low.
 *
 * Supports two modes:
 * - **Offline full mode (`followBuffer = false`)**: for downloaded or fully-cached episodes; transcribes every
 *   uncovered gap (anchor-first `[pos - 15s, end)` then `[0, anchor)`) until the entire episode is complete.
 * - **Buffer-following mode (`followBuffer = true`)**: for online streaming episodes; strictly reads playback's local
 *   disk cache with zero extra network traffic, waits calmly at the buffer frontier, and follows user seeks into any
 *   uncovered interval while merging cues incrementally.
 */
internal class SherpaTranscriber {
    private data class RecognizerKey(
        val paths: SpeechModelPaths,
        val threads: Int,
        val beamSearch: Boolean,
    )

    private val engineLock = Mutex()
    private var loadedAssetPaths: SpeechModelPaths? = null
    private var loadedRecognizerKey: RecognizerKey? = null
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null
    private var hotwordsFormatter: HotwordsFormatter? = null

    suspend fun transcribe(
        paths: SpeechModelPaths,
        input: AudioPcmDecoder.Input,
        anchorPositionMs: Long,
        existingCues: List<TranscriptCue>,
        existingRanges: List<TimeRange>,
        existingDurationMs: Long,
        followBuffer: Boolean,
        playbackPositionProvider: () -> Long,
        glossaryProvider: () -> List<GlossaryEntry>,
        onProgress: suspend (TranscriptionProgress) -> Unit,
    ): TranscriptionResult = engineLock.withLock {
        val threads = threadsFor(followBuffer)
        val assets = ensureAssetsLoaded(paths)
        var mergedCues = existingCues.sortedBy { it.startMs }
        var mergedRanges = TimeRanges.merge(existingRanges)
        var knownDurationMs = existingDurationMs

        // Cache the formatted hotwords string per glossary snapshot so live edits apply on the next segment.
        var lastEntries: List<GlossaryEntry>? = null
        var cachedHotwords = ""
        fun currentHotwords(): String {
            val entries = glossaryProvider()
            if (entries != lastEntries) {
                lastEntries = entries
                cachedHotwords = assets.hotwords.format(entries)
            }
            return cachedHotwords
        }

        // Start in greedy_search when no hotwords exist (25-35% faster & cooler); upgrade on demand if the user
        // adds the album's first glossary entry mid-transcription.
        var activeRecognizer = ensureRecognizer(paths, threads, beamSearch = currentHotwords().isNotEmpty())
        fun recognizerFor(hotwords: String): OfflineRecognizer {
            if (hotwords.isNotEmpty() && loadedRecognizerKey?.beamSearch != true) {
                activeRecognizer = ensureRecognizer(paths, threads, beamSearch = true)
            }
            return activeRecognizer
        }

        if (!followBuffer) {
            return@withLock runOfflineFull(
                vad = assets.vad,
                recognizerFor = ::recognizerFor,
                input = input,
                anchorPositionMs = anchorPositionMs,
                initialCues = mergedCues,
                initialRanges = mergedRanges,
                initialDurationMs = knownDurationMs,
                hotwordsProvider = ::currentHotwords,
                onProgress = onProgress,
            )
        }

        val dataSourceInput = input as? AudioPcmDecoder.Input.DataSource
        val hasActiveWriter: () -> Boolean = { dataSourceInput?.hasActiveWriter?.invoke() == true }
        val isPlaybackEnded: () -> Boolean = { dataSourceInput?.isPlaybackEnded?.invoke() == true }
        val isFullyCached: () -> Boolean = { dataSourceInput?.isFullyCached?.invoke() == true }

        suspend fun backfillCachedGaps() {
            val dataSource = dataSourceInput ?: return
            if (knownDurationMs <= 0L) return
            val gaps = TimeRanges.uncoveredGaps(mergedRanges, 0L, knownDurationMs)
            if (gaps.isEmpty()) return
            val cachedGaps = AudioPcmDecoder.filterCachedGaps(dataSource, gaps)
            val nonBlocking = dataSource.asNonBlocking()
            for (gap in cachedGaps) {
                coroutineContext.ensureActive()
                val gapCues = mutableListOf<TranscriptCue>()
                var gapEmittedEnd = gap.startMs
                val gapOutcome = runPass(
                    recognizerFor = ::recognizerFor,
                    vad = assets.vad,
                    input = nonBlocking,
                    startMs = gap.startMs,
                    minStartMs = gap.startMs,
                    endMs = gap.endMs,
                    hotwordsProvider = ::currentHotwords,
                    shouldAbort = { false },
                    onDurationResolved = {},
                    onEffectiveStart = {},
                    onWaitingChanged = {},
                    onDecodedPts = {},
                    onCue = { cue ->
                        gapCues += cue
                        if (cue.endMs > gapEmittedEnd) gapEmittedEnd = cue.endMs
                        val passRange = TimeRange(gap.startMs, gapEmittedEnd)
                        val liveRanges = TimeRanges.merge(mergedRanges + passRange)
                        val liveCues = TimeRanges.mergeCues(mergedCues, gapCues.toList(), passRange)
                        onProgress(
                            TranscriptionProgress(
                                cues = liveCues,
                                coveredRanges = liveRanges,
                                durationMs = knownDurationMs,
                                waitingForAudio = false,
                                flushToDisk = false,
                            ),
                        )
                    },
                )
                val gapEnd = if (!gapOutcome.aborted && gapOutcome.lastDecodedMs >= gap.endMs - EndToleranceMs) {
                    gap.endMs
                } else {
                    maxOf(gapOutcome.lastDecodedMs, gapEmittedEnd)
                }
                if (gapEnd > gap.startMs) {
                    val range = TimeRange(gap.startMs, gapEnd)
                    mergedRanges = TimeRanges.merge(mergedRanges + range)
                    mergedCues = TimeRanges.mergeCues(mergedCues, gapCues.toList(), range)
                    onProgress(
                        TranscriptionProgress(
                            cues = mergedCues,
                            coveredRanges = mergedRanges,
                            durationMs = knownDurationMs,
                            waitingForAudio = false,
                            flushToDisk = true,
                        ),
                    )
                }
            }
        }

        // Buffer-following mode: follow playback's local cache frontier and seek jumps until the current tail is
        // covered, then backfill any locally cached earlier gaps and finish cleanly.
        var consecutiveEmptyPasses = 0
        while (true) {
            coroutineContext.ensureActive()
            val livePos = playbackPositionProvider().coerceAtLeast(0L)
            val startMs = TimeRanges.nextUncoveredStart(mergedRanges, livePos)
            val minStartMs = if (startMs > livePos) {
                startMs
            } else {
                mergedRanges.lastOrNull { it.endMs <= startMs }?.endMs ?: 0L
            }

            if (knownDurationMs > 0L && TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)) {
                return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = true)
            }

            if (knownDurationMs > 0L && startMs >= (knownDurationMs - EndToleranceMs).coerceAtLeast(0L)) {
                // Playback's tail is already covered through the end of the episode. Backfill any earlier gaps that
                // are already present in local disk cache (zero traffic), then finish so the status pill hides cleanly.
                backfillCachedGaps()
                val complete = TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)
                return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = complete)
            }

            val nextCoveredStart = mergedRanges.firstOrNull { it.startMs > startMs }?.startMs
            val passCuesLock = Any()
            val passCues = mutableListOf<TranscriptCue>()
            val passStartMs = AtomicLong(startMs)
            val passDecodedMs = AtomicLong(startMs)
            val passEmittedMs = AtomicLong(startMs)
            val passDurationMs = AtomicLong(knownDurationMs)
            val currentlyWaiting = AtomicBoolean(false)
            val waitingSinceMs = AtomicLong(0L)
            val tailStallAborted = AtomicBoolean(false)

            // Abort a waiting pass when playback sought outside both merged and in-flight coverage, OR when decoding
            // has already reached the episode tail and stalled with no new bytes arriving (e.g. missing Content-Length
            // or trailing non-audio metadata bytes after the final audio frame).
            val shouldAbortPass = {
                if (!currentlyWaiting.get()) {
                    false
                } else {
                    val nowPos = playbackPositionProvider().coerceAtLeast(0L)
                    val pStart = passStartMs.get()
                    val pDecoded = passDecodedMs.get()
                    val insideCurrentPass = nowPos in (pStart - SeekCoverSlackMs)..(pDecoded + SeekCoverSlackMs)
                    val insideMerged = TimeRanges.contains(mergedRanges, nowPos)
                    if (!insideCurrentPass && !insideMerged) {
                        true
                    } else if (nextCoveredStart == null) {
                        val dur = passDurationMs.get()
                        val atTail = dur > 0L && pDecoded >= (dur - TailStallToleranceMs).coerceAtLeast(0L)
                        if (atTail) {
                            val startedAt = waitingSinceMs.get()
                            val waitedMs = if (startedAt > 0L) System.currentTimeMillis() - startedAt else 0L
                            val graceMs = if (hasActiveWriter()) TailEofActiveWriterGraceMs else TailEofIdleGraceMs
                            if (waitedMs >= graceMs) {
                                tailStallAborted.set(true)
                                true
                            } else {
                                false
                            }
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                }
            }

            val outcome = runPass(
                recognizerFor = ::recognizerFor,
                vad = assets.vad,
                input = input,
                startMs = startMs,
                minStartMs = minStartMs,
                endMs = nextCoveredStart,
                hotwordsProvider = ::currentHotwords,
                shouldAbort = shouldAbortPass,
                onDurationResolved = { dur ->
                    if (dur > 0L) passDurationMs.set(dur)
                },
                onEffectiveStart = { effectiveStart ->
                    passStartMs.set(effectiveStart)
                    passDecodedMs.set(effectiveStart)
                    passEmittedMs.set(effectiveStart)
                },
                onWaitingChanged = { waiting ->
                    currentlyWaiting.set(waiting)
                    waitingSinceMs.set(if (waiting) System.currentTimeMillis() else 0L)
                    if (waiting) {
                        val pStart = passStartMs.get()
                        val emittedEnd = passEmittedMs.get()
                        val snapshotCues = synchronized(passCuesLock) { passCues.toList() }
                        val passRange = TimeRange(pStart, emittedEnd)
                        val hasEmitted = snapshotCues.isNotEmpty() && emittedEnd > pStart
                        val tempRanges = if (hasEmitted) {
                            TimeRanges.merge(mergedRanges + passRange)
                        } else {
                            mergedRanges
                        }
                        val tempCues = if (hasEmitted) {
                            TimeRanges.mergeCues(mergedCues, snapshotCues, passRange)
                        } else {
                            mergedCues
                        }
                        onWaitingFlush(tempCues, tempRanges, maxOf(knownDurationMs, passDurationMs.get()))
                    }
                },
                onDecodedPts = { ptsMs ->
                    passDecodedMs.accumulateAndGet(ptsMs, ::maxOf)
                },
                onCue = { cue ->
                    val snapshotCues = synchronized(passCuesLock) {
                        passCues += cue
                        passCues.toList()
                    }
                    val pStart = passStartMs.get()
                    val emittedEnd = passEmittedMs.accumulateAndGet(cue.endMs, ::maxOf)
                    passDecodedMs.accumulateAndGet(emittedEnd, ::maxOf)
                    val passRange = TimeRange(pStart, emittedEnd)
                    val liveRanges = if (emittedEnd > pStart) {
                        TimeRanges.merge(mergedRanges + passRange)
                    } else {
                        mergedRanges
                    }
                    val liveCues = if (emittedEnd > pStart) {
                        TimeRanges.mergeCues(mergedCues, snapshotCues, passRange)
                    } else {
                        mergedCues
                    }
                    onProgress(
                        TranscriptionProgress(
                            cues = liveCues,
                            coveredRanges = liveRanges,
                            durationMs = maxOf(knownDurationMs, passDurationMs.get()),
                            waitingForAudio = false,
                            flushToDisk = false,
                        ),
                    )
                },
            )

            if (outcome.durationMs > 0L) knownDurationMs = outcome.durationMs
            val pStart = passStartMs.get()
            val finalPassCues = synchronized(passCuesLock) { passCues.toList() }
            val actualDecodedEnd = maxOf(outcome.lastDecodedMs, passEmittedMs.get())
            val endedEarly = !outcome.aborted &&
                isPlaybackEnded() &&
                !isFullyCached() &&
                !hasActiveWriter() &&
                when {
                    nextCoveredStart != null -> actualDecodedEnd < (nextCoveredStart - EndToleranceMs).coerceAtLeast(pStart)
                    knownDurationMs > 0L -> actualDecodedEnd < (knownDurationMs - EndToleranceMs).coerceAtLeast(pStart)
                    else -> false
                }
            // Only snap coverage to nextCoveredStart / knownDurationMs when decoding genuinely reached within
            // tolerance of that boundary, so an unexpected early EOF never marks undecoded audio as covered or
            // erases existing cues in that span.
            val reachedNextCovered = !outcome.aborted && nextCoveredStart != null &&
                actualDecodedEnd >= (nextCoveredStart - EndToleranceMs).coerceAtLeast(pStart)
            val reachedEpisodeEnd = (!outcome.aborted || tailStallAborted.get()) &&
                nextCoveredStart == null && knownDurationMs > 0L &&
                actualDecodedEnd >= (knownDurationMs - TailSnapToleranceMs).coerceAtLeast(pStart)
            val reachedEndMs = when {
                endedEarly -> actualDecodedEnd
                reachedNextCovered -> nextCoveredStart!!
                reachedEpisodeEnd -> maxOf(actualDecodedEnd, knownDurationMs)
                else -> actualDecodedEnd
            }
            if (reachedEndMs > pStart) {
                consecutiveEmptyPasses = 0
                val range = TimeRange(pStart, reachedEndMs)
                mergedRanges = TimeRanges.merge(mergedRanges + range)
                mergedCues = TimeRanges.mergeCues(mergedCues, finalPassCues, range)
                onProgress(
                    TranscriptionProgress(
                        cues = mergedCues,
                        coveredRanges = mergedRanges,
                        durationMs = knownDurationMs,
                        waitingForAudio = false,
                        flushToDisk = true,
                    ),
                )
            } else if (!outcome.aborted) {
                consecutiveEmptyPasses++
                if (!hasActiveWriter() || consecutiveEmptyPasses >= MaxConsecutiveEmptyPasses) {
                    backfillCachedGaps()
                    val complete = knownDurationMs > 0L && TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)
                    return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = complete)
                }
                delay(EmptyPassRetryDelayMs)
            }

            if (knownDurationMs > 0L && TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)) {
                return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = true)
            }
            if (endedEarly) {
                backfillCachedGaps()
                val complete = knownDurationMs > 0L && TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)
                return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = complete)
            }
            if (!outcome.aborted && nextCoveredStart == null && knownDurationMs <= 0L) {
                return@withLock TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = true)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        TranscriptionResult(mergedCues, mergedRanges, knownDurationMs, complete = false)
    }

    private fun onWaitingFlush(
        cues: List<TranscriptCue>,
        ranges: List<TimeRange>,
        durationMs: Long,
    ) {
        waitingCallback?.invoke(TranscriptionProgress(cues, ranges, durationMs, waitingForAudio = true, flushToDisk = true))
    }

    @Volatile
    internal var waitingCallback: ((TranscriptionProgress) -> Unit)? = null

    private suspend fun runOfflineFull(
        vad: Vad,
        recognizerFor: (String) -> OfflineRecognizer,
        input: AudioPcmDecoder.Input,
        anchorPositionMs: Long,
        initialCues: List<TranscriptCue>,
        initialRanges: List<TimeRange>,
        initialDurationMs: Long,
        hotwordsProvider: () -> String,
        onProgress: suspend (TranscriptionProgress) -> Unit,
    ): TranscriptionResult {
        var mergedCues = initialCues
        var mergedRanges = initialRanges
        var knownDurationMs = initialDurationMs

        val anchorStartMs = (anchorPositionMs - AnchorLeadMs).coerceAtLeast(0L)
        val firstStart = TimeRanges.nextUncoveredStart(mergedRanges, anchorStartMs)

        suspend fun decodeWindow(startMs: Long, endMs: Long?) {
            val passCues = mutableListOf<TranscriptCue>()
            var passEmittedEnd = startMs
            val outcome = runPass(
                recognizerFor = recognizerFor,
                vad = vad,
                input = input,
                startMs = startMs,
                minStartMs = startMs,
                endMs = endMs,
                hotwordsProvider = hotwordsProvider,
                shouldAbort = { false },
                onDurationResolved = {},
                onEffectiveStart = {},
                onWaitingChanged = {},
                onDecodedPts = {},
                onCue = { cue ->
                    passCues += cue
                    if (cue.endMs > passEmittedEnd) passEmittedEnd = cue.endMs
                    val passRange = TimeRange(startMs, passEmittedEnd)
                    val liveRanges = TimeRanges.merge(mergedRanges + passRange)
                    val liveCues = TimeRanges.mergeCues(mergedCues, passCues.toList(), passRange)
                    onProgress(
                        TranscriptionProgress(
                            cues = liveCues,
                            coveredRanges = liveRanges,
                            durationMs = knownDurationMs,
                            waitingForAudio = false,
                            flushToDisk = false,
                        ),
                    )
                },
            )
            if (outcome.durationMs > 0L) knownDurationMs = outcome.durationMs
            val actualDecodedEnd = maxOf(outcome.lastDecodedMs, passEmittedEnd)
            val effectiveEnd = when {
                endMs != null && actualDecodedEnd >= (endMs - EndToleranceMs).coerceAtLeast(startMs) -> endMs
                endMs == null && knownDurationMs > 0L &&
                    actualDecodedEnd >= (knownDurationMs - TailSnapToleranceMs).coerceAtLeast(startMs) ->
                    maxOf(actualDecodedEnd, knownDurationMs)
                else -> actualDecodedEnd
            }
            if (effectiveEnd > startMs) {
                val range = TimeRange(startMs, effectiveEnd)
                mergedRanges = TimeRanges.merge(mergedRanges + range)
                mergedCues = TimeRanges.mergeCues(mergedCues, passCues.toList(), range)
                onProgress(
                    TranscriptionProgress(
                        cues = mergedCues,
                        coveredRanges = mergedRanges,
                        durationMs = knownDurationMs,
                        waitingForAudio = false,
                        flushToDisk = true,
                    ),
                )
            }
        }

        // First pass: decode from anchor to end (skipping already-covered gaps).
        if (knownDurationMs <= 0L) {
            decodeWindow(firstStart, null)
        } else {
            for (gap in TimeRanges.uncoveredGaps(mergedRanges, anchorStartMs, knownDurationMs)) {
                decodeWindow(gap.startMs, gap.endMs)
            }
        }

        // Backfill pass: fill any uncovered gaps before the anchor so the complete episode is saved.
        if (anchorStartMs > 0L) {
            for (gap in TimeRanges.uncoveredGaps(mergedRanges, 0L, anchorStartMs)) {
                decodeWindow(gap.startMs, gap.endMs)
            }
        }

        val complete = knownDurationMs <= 0L || TimeRanges.isFullyCovered(mergedRanges, knownDurationMs)
        val fullRanges = if (complete && knownDurationMs > 0L) listOf(TimeRange(0L, knownDurationMs)) else mergedRanges
        return TranscriptionResult(mergedCues, fullRanges, knownDurationMs, complete = complete)
    }

    suspend fun release() = engineLock.withLock {
        releaseInternal()
    }

    private data class LoadedAssets(
        val vad: Vad,
        val hotwords: HotwordsFormatter,
    )

    private fun threadsFor(followBuffer: Boolean): Int {
        val halfCores = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        return if (followBuffer) minOf(FollowBufferThreads, halfCores) else halfCores
    }

    private fun ensureAssetsLoaded(paths: SpeechModelPaths): LoadedAssets {
        val existingVad = vad
        val existingHotwords = hotwordsFormatter
        if (existingVad != null && existingHotwords != null && loadedAssetPaths == paths) {
            return LoadedAssets(existingVad, existingHotwords)
        }
        releaseInternal()
        if (!paths.encoder.isFile || !paths.decoder.isFile || !paths.joiner.isFile || !paths.tokens.isFile || !paths.sileroVad.isFile) {
            throw IOException("Speech model files missing")
        }
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = paths.sileroVad.absolutePath,
                threshold = 0.45f,
                minSilenceDuration = 0.35f,
                minSpeechDuration = 0.25f,
                windowSize = VadWindowSize,
                maxSpeechDuration = 12.0f,
            ),
            sampleRate = AudioPcmDecoder.TargetSampleRate,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
        val createdHotwords = HotwordsFormatter.fromTokensFile(paths.tokens)
        val createdVad = Vad(assetManager = null, config = vadConfig)
        vad = createdVad
        hotwordsFormatter = createdHotwords
        loadedAssetPaths = paths
        return LoadedAssets(createdVad, createdHotwords)
    }

    private fun ensureRecognizer(
        paths: SpeechModelPaths,
        threads: Int,
        beamSearch: Boolean,
    ): OfflineRecognizer {
        val key = RecognizerKey(paths = paths, threads = threads, beamSearch = beamSearch)
        val existing = recognizer
        if (existing != null && loadedRecognizerKey == key) return existing
        runCatching { existing?.release() }
        recognizer = null
        loadedRecognizerKey = null
        val recConfig = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = paths.encoder.absolutePath,
                    decoder = paths.decoder.absolutePath,
                    joiner = paths.joiner.absolutePath,
                ),
                tokens = paths.tokens.absolutePath,
                numThreads = threads,
                provider = "cpu",
                debug = false,
                modelingUnit = "cjkchar",
            ),
            decodingMethod = if (beamSearch) "modified_beam_search" else "greedy_search",
            maxActivePaths = 4,
            hotwordsScore = if (beamSearch) 1.5f else 0f,
        )
        val createdRec = OfflineRecognizer(assetManager = null, config = recConfig)
        recognizer = createdRec
        loadedRecognizerKey = key
        return createdRec
    }

    private fun releaseInternal() {
        runCatching { vad?.release() }
        runCatching { recognizer?.release() }
        vad = null
        recognizer = null
        hotwordsFormatter = null
        loadedAssetPaths = null
        loadedRecognizerKey = null
    }

    private suspend fun runPass(
        recognizerFor: (String) -> OfflineRecognizer,
        vad: Vad,
        input: AudioPcmDecoder.Input,
        startMs: Long,
        minStartMs: Long,
        endMs: Long?,
        hotwordsProvider: () -> String,
        shouldAbort: () -> Boolean,
        onDurationResolved: (Long) -> Unit,
        onEffectiveStart: (Long) -> Unit,
        onWaitingChanged: (Boolean) -> Unit,
        onDecodedPts: (Long) -> Unit,
        onCue: suspend (cue: TranscriptCue) -> Unit,
    ): AudioPcmDecoder.DecodeOutcome {
        vad.reset()
        var effectiveStartMs = startMs
        var passAnchorPtsMs = -1L
        val pending = FloatArray(VadWindowSize)
        var pendingLen = 0

        suspend fun drainSegments() {
            while (!vad.empty()) {
                coroutineContext.ensureActive()
                val segment = vad.front()
                vad.pop()
                val samples = segment.samples
                if (samples.size < MinSpeechSamples) continue
                val baseMs = if (passAnchorPtsMs >= 0L) passAnchorPtsMs else effectiveStartMs
                val segmentStartMs = baseMs + (segment.start * 1000L) / AudioPcmDecoder.TargetSampleRate
                val segmentDurationMs = (samples.size.toLong() * 1000L) / AudioPcmDecoder.TargetSampleRate
                val segmentEndMs = segmentStartMs + segmentDurationMs
                val hotwords = hotwordsProvider()
                val text = decodeSegment(recognizerFor(hotwords), samples, hotwords)
                if (text.isNotEmpty()) {
                    onCue(TranscriptCue(segmentStartMs, segmentEndMs, text))
                }
            }
        }

        val outcome = AudioPcmDecoder.decodeRange(
            input = input,
            startMs = startMs,
            minStartMs = minStartMs,
            endMs = endMs,
            shouldAbort = shouldAbort,
            onDurationResolved = onDurationResolved,
            onEffectiveStart = { resolved ->
                effectiveStartMs = resolved
                onEffectiveStart(resolved)
            },
            onWaitingChanged = onWaitingChanged,
        ) { chunk, chunkPtsMs ->
            if (passAnchorPtsMs < 0L) passAnchorPtsMs = chunkPtsMs
            val chunkEndMs = chunkPtsMs + (chunk.size.toLong() * 1000L) / AudioPcmDecoder.TargetSampleRate
            onDecodedPts(chunkEndMs)
            var offset = 0
            while (offset < chunk.size) {
                coroutineContext.ensureActive()
                val take = minOf(VadWindowSize - pendingLen, chunk.size - offset)
                chunk.copyInto(pending, pendingLen, offset, offset + take)
                pendingLen += take
                offset += take
                if (pendingLen == VadWindowSize) {
                    vad.acceptWaveform(pending)
                    pendingLen = 0
                    drainSegments()
                }
            }
        }
        if (pendingLen > 0) {
            pending.fill(0f, pendingLen, VadWindowSize)
            vad.acceptWaveform(pending)
        }
        vad.flush()
        drainSegments()
        return outcome
    }

    private fun decodeSegment(
        recognizer: OfflineRecognizer,
        samples: FloatArray,
        hotwords: String,
    ): String {
        val stream = if (hotwords.isNotEmpty()) recognizer.createStream(hotwords) else recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, AudioPcmDecoder.TargetSampleRate)
            recognizer.decode(stream)
            cleanDecodedText(recognizer.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    companion object {
        private const val FollowBufferThreads = 2
        private const val VadWindowSize = 512
        private const val AnchorLeadMs = 15_000L
        private const val SeekCoverSlackMs = 5_000L
        private const val EndToleranceMs = 2_500L
        private const val TailSnapToleranceMs = 5_000L
        private const val EmptyPassRetryDelayMs = 300L
        private const val MaxConsecutiveEmptyPasses = 6
        private const val TailStallToleranceMs = 2_000L
        private const val TailEofIdleGraceMs = 2_000L
        private const val TailEofActiveWriterGraceMs = 5_000L
        private const val MinSpeechSamples = AudioPcmDecoder.TargetSampleRate / 5
        private val SpaceAroundCjkPunct = Regex("""\s*([，。！？：；、])\s*""") // ui-text: data
        private val MultiSpace = Regex("""\s{2,}""")

        internal fun cleanDecodedText(raw: String): String =
            raw.replace('\u2581', ' ')
                .replace(SpaceAroundCjkPunct, "$1")
                .replace(MultiSpace, " ")
                .trim()
    }
}
