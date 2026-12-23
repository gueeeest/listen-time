package io.github.marckuku.listentime.core.speech

import kotlinx.serialization.Serializable

/** One timestamped line produced by on-device speech recognition or LLM refinement. */
@Serializable
data class TranscriptCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
    val speakers: List<String> = emptyList(),
) {
    /** Ordered distinct speakers speaking in this cue (empty for pure narration). */
    val allSpeakers: List<String>
        get() = when {
            speakers.isNotEmpty() -> speakers
            !speaker.isNullOrBlank() -> listOf(speaker)
            else -> emptyList()
        }
}

/** Refinement lifecycle for one episode's generated transcript. */
sealed interface TranscriptRefineState {
    data object Idle : TranscriptRefineState
    data class Running(
        val refinedCues: Int = 0,
        val totalCues: Int = 0,
        val refinedUpToMs: Long = 0L,
    ) : TranscriptRefineState
    data class Completed(
        val refinedCues: Int,
        val totalCues: Int,
    ) : TranscriptRefineState
    data class Failed(val message: String? = null) : TranscriptRefineState
}

/** Extraction lifecycle for pulling character/term glossaries from an album's intro and poster images. */
sealed interface GlossaryExtractState {
    data object Idle : GlossaryExtractState
    data object Running : GlossaryExtractState
    data class Completed(val addedCount: Int) : GlossaryExtractState
    data class Failed(val message: String? = null) : GlossaryExtractState
}

/** One half-open audio interval `[startMs, endMs)` that has already been decoded by on-device ASR. */
@Serializable
data class TimeRange(
    val startMs: Long,
    val endMs: Long,
)

/** On-device transcript persisted for one episode, supporting incremental interval resume and seek-jump merging. */
@Serializable
data class GeneratedTranscript(
    val trackId: String,
    val albumId: String,
    val cues: List<TranscriptCue>,
    val updatedAtMs: Long,
    val complete: Boolean = true,
    val durationMs: Long = 0L,
    val coveredRanges: List<TimeRange> = emptyList(),
    val refinedCues: List<TranscriptCue> = emptyList(),
    val refinedRanges: List<TimeRange> = emptyList(),
)

/** Pure interval and cue-merging operations for resumable, buffer-following transcription. */
internal object TimeRanges {
    private const val MergeToleranceMs = 1_500L
    private const val CompletionTailToleranceMs = 2_500L

    /** Merges overlapping or nearly-adjacent ranges (`<= 1.5s` apart) into sorted disjoint intervals. */
    fun merge(ranges: List<TimeRange>): List<TimeRange> {
        val valid = ranges
            .mapNotNull { r -> if (r.endMs > r.startMs) TimeRange(r.startMs.coerceAtLeast(0L), r.endMs) else null }
            .sortedBy { it.startMs }
        if (valid.isEmpty()) return emptyList()
        val out = ArrayList<TimeRange>(valid.size)
        var current = valid.first()
        for (i in 1 until valid.size) {
            val next = valid[i]
            if (next.startMs <= current.endMs + MergeToleranceMs) {
                current = TimeRange(current.startMs, maxOf(current.endMs, next.endMs))
            } else {
                out += current
                current = next
            }
        }
        out += current
        return out
    }

    /** True when [positionMs] lies inside any range in [covered]. */
    fun contains(covered: List<TimeRange>, positionMs: Long): Boolean =
        covered.any { positionMs in it.startMs..it.endMs }

    /**
     * Returns the first uncovered position at or after [startMs] given sorted/disjoint [covered] ranges.
     * If [startMs] falls inside a covered range, advances to that range's `endMs`.
     */
    fun nextUncoveredStart(covered: List<TimeRange>, startMs: Long): Long {
        var pos = startMs.coerceAtLeast(0L)
        for (range in merge(covered)) {
            if (pos in range.startMs until range.endMs) {
                pos = range.endMs
            }
        }
        return pos
    }

    /** Returns the uncovered sub-intervals of `[windowStartMs, windowEndMs)` not yet present in [covered]. */
    fun uncoveredGaps(covered: List<TimeRange>, windowStartMs: Long, windowEndMs: Long): List<TimeRange> {
        if (windowEndMs <= windowStartMs) return emptyList()
        val merged = merge(covered)
        val gaps = ArrayList<TimeRange>()
        var cursor = windowStartMs.coerceAtLeast(0L)
        for (range in merged) {
            if (range.endMs <= cursor) continue
            if (range.startMs >= windowEndMs) break
            if (range.startMs > cursor) {
                gaps += TimeRange(cursor, minOf(range.startMs, windowEndMs))
            }
            cursor = maxOf(cursor, range.endMs)
            if (cursor >= windowEndMs) break
        }
        if (cursor < windowEndMs) {
            gaps += TimeRange(cursor, windowEndMs)
        }
        return gaps.filter { it.endMs - it.startMs >= 500L }
    }

    /** True when [covered] spans `[0, durationMs]` within [CompletionTailToleranceMs]. */
    fun isFullyCovered(covered: List<TimeRange>, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        val merged = merge(covered)
        if (merged.isEmpty()) return false
        val first = merged.first()
        return first.startMs <= MergeToleranceMs && first.endMs >= (durationMs - CompletionTailToleranceMs).coerceAtLeast(0L)
    }

    /**
     * True when [covered] already spans continuously from [positionMs] through the end of [durationMs] within
     * [CompletionTailToleranceMs], so buffer-following ASR has no remaining work ahead of playback.
     */
    fun isTailCovered(covered: List<TimeRange>, positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        val merged = merge(covered)
        if (merged.isEmpty()) return false
        val tailThreshold = (durationMs - CompletionTailToleranceMs).coerceAtLeast(0L)
        val pos = positionMs.coerceAtLeast(0L)
        val last = merged.last()
        return last.endMs >= tailThreshold && pos >= (last.startMs - MergeToleranceMs).coerceAtLeast(0L)
    }

    /**
     * Merges [incoming] cues covering [incomingRange] into [existing] cues without duplicating overlapping lines.
     * Any older cue whose midpoint falls inside [incomingRange] is replaced by the newly decoded cues for that range.
     * An empty [incoming] list never erases already-recognized cues in [existing].
     */
    fun mergeCues(
        existing: List<TranscriptCue>,
        incoming: List<TranscriptCue>,
        incomingRange: TimeRange,
    ): List<TranscriptCue> {
        if (existing.isEmpty()) return incoming.sortedBy { it.startMs }
        if (incoming.isEmpty()) return existing.sortedBy { it.startMs }
        val kept = existing.filterNot { cue ->
            val mid = (cue.startMs + cue.endMs) / 2L
            mid in incomingRange.startMs..incomingRange.endMs
        }
        return (kept + incoming).sortedBy { it.startMs }
    }
}

/**
 * Exact per-cue alignment between raw ASR cues and LLM-refined cues.
 *
 * Refined cues preserve their source raw cue's `(startMs, endMs)`, so matching by cue slot rather than sweeping
 * coarse outer [TimeRange] spans ensures disjoint batches never erase intermediate refined lines and newly decoded
 * raw lines are never hidden before they are refined.
 */
object TranscriptCueAlignment {
    private const val MatchToleranceMs = 250L

    private data class CueKey(val startMs: Long, val endMs: Long)

    private fun TranscriptCue.key(): CueKey = CueKey(startMs, endMs)

    private fun isSameSlot(a: TranscriptCue, b: TranscriptCue): Boolean =
        (a.startMs == b.startMs && a.endMs == b.endMs) ||
            (kotlin.math.abs(a.startMs - b.startMs) <= MatchToleranceMs &&
                kotlin.math.abs(a.endMs - b.endMs) <= MatchToleranceMs)

    /**
     * Merges newly refined [incoming] cues into [existing] refined cues by replacing only the matching cue slots,
     * leaving all other previously refined cues untouched.
     */
    fun mergeRefinedCues(
        existing: List<TranscriptCue>,
        incoming: List<TranscriptCue>,
    ): List<TranscriptCue> {
        if (incoming.isEmpty()) return existing.sortedBy { it.startMs }
        if (existing.isEmpty()) return incoming.sortedBy { it.startMs }
        val incomingKeys = HashSet<CueKey>(incoming.size * 2)
        for (cue in incoming) incomingKeys += cue.key()
        val kept = existing.filterNot { old ->
            old.key() in incomingKeys || incoming.any { inc -> isSameSlot(old, inc) }
        }
        return (kept + incoming).sortedBy { it.startMs }
    }

    /**
     * Derives per-cue [TimeRange] spans directly from [refinedCues] without bridging gaps across unrefined cues,
     * kept for backwards-compatible persistence.
     */
    fun rangesFromCues(refinedCues: List<TranscriptCue>): List<TimeRange> =
        refinedCues
            .filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
            .map { TimeRange(it.startMs, it.endMs) }

    /** Returns every cue in [rawCues] that does not yet have a matching refined cue in [refinedCues]. */
    fun unrefinedCues(
        rawCues: List<TranscriptCue>,
        refinedCues: List<TranscriptCue>,
    ): List<TranscriptCue> {
        if (rawCues.isEmpty()) return emptyList()
        val sortedRaw = rawCues.sortedBy { it.startMs }
        if (refinedCues.isEmpty()) return sortedRaw
        val sortedRefined = refinedCues.sortedBy { it.startMs }
        val byKey = indexByKey(sortedRefined)
        return sortedRaw.filter { findMatchingRefined(it, byKey, sortedRefined) == null }
    }

    /** Counts how many cues in [rawCues] currently have a matching refined cue in [refinedCues]. */
    fun countRefinedRawCues(
        rawCues: List<TranscriptCue>,
        refinedCues: List<TranscriptCue>,
    ): Int {
        if (rawCues.isEmpty() || refinedCues.isEmpty()) return 0
        val sortedRefined = refinedCues.sortedBy { it.startMs }
        val byKey = indexByKey(sortedRefined)
        return rawCues.count { findMatchingRefined(it, byKey, sortedRefined) != null }
    }

    /**
     * Merges [rawCues] and [refinedCues] for UI display when the user prefers refined text:
     * - Every raw cue with a matching refined cue displays its refined version.
     * - Every raw cue without a matching refined cue ALWAYS displays its raw text (never hidden).
     * - Any extra refined cue outside [rawCues] is preserved if not covered by an existing raw cue.
     */
    fun mergeForDisplay(
        rawCues: List<TranscriptCue>,
        refinedCues: List<TranscriptCue>,
    ): List<TranscriptCue> {
        if (refinedCues.isEmpty()) return rawCues
        if (rawCues.isEmpty()) return refinedCues.sortedBy { it.startMs }
        val sortedRaw = rawCues.sortedBy { it.startMs }
        val sortedRefined = refinedCues.sortedBy { it.startMs }
        val byKey = indexByKey(sortedRefined)
        val matchedKeys = HashSet<CueKey>(sortedRefined.size * 2)
        val out = ArrayList<TranscriptCue>(sortedRaw.size + 4)
        for (raw in sortedRaw) {
            val match = findMatchingRefined(raw, byKey, sortedRefined)
            if (match != null) {
                out += match
                matchedKeys += match.key()
            } else {
                out += raw
            }
        }
        for (ref in sortedRefined) {
            if (ref.key() in matchedKeys) continue
            val mid = (ref.startMs + ref.endMs) / 2L
            val coveredByRaw = sortedRaw.any { mid in it.startMs..it.endMs }
            if (!coveredByRaw) out += ref
        }
        return out.sortedBy { it.startMs }
    }

    private fun indexByKey(cues: List<TranscriptCue>): HashMap<CueKey, TranscriptCue> {
        val map = HashMap<CueKey, TranscriptCue>(cues.size * 2)
        for (cue in cues) map[cue.key()] = cue
        return map
    }

    private fun findMatchingRefined(
        rawCue: TranscriptCue,
        refinedByKey: Map<CueKey, TranscriptCue>,
        refinedSorted: List<TranscriptCue>,
    ): TranscriptCue? {
        refinedByKey[rawCue.key()]?.let { return it }
        if (refinedSorted.isEmpty()) return null
        val minStart = rawCue.startMs - MatchToleranceMs
        val maxStart = rawCue.startMs + MatchToleranceMs
        var lo = 0
        var hi = refinedSorted.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (refinedSorted[mid].startMs < minStart) lo = mid + 1 else hi = mid
        }
        var idx = lo
        while (idx < refinedSorted.size && refinedSorted[idx].startMs <= maxStart) {
            val cand = refinedSorted[idx]
            if (isSameSlot(rawCue, cand)) return cand
            idx++
        }
        return null
    }
}

/** Preferred third-person pronoun for a glossary term when resolving ambiguous Chinese "ta" (他/她/它). */
@Serializable
enum class GlossaryPronoun {
    None,
    He,
    She,
    It,
}

/**
 * One proper noun (character name, cultivation art, place name) configured for an album.
 *
 * [term] is the preferred canonical name.
 * [aliases] holds explicit misrecognitions mapped directly to [term] in transcript text.
 * [nicknames] holds legitimate alternative titles / nicknames for the same character (kept verbatim in text,
 * boosted in ASR hotwords, phonetically corrected on their own spelling, sharing [pronoun], and unified to [term]
 * for speaker attribution).
 * When [strict] is true, 2-character terms also replace homophones that collide with common words.
 * [pronoun] optionally hints whether references to this term should use 他 / 她 / 它.
 */
@Serializable
data class GlossaryEntry(
    val term: String,
    val aliases: List<String> = emptyList(),
    val nicknames: List<String> = emptyList(),
    val strict: Boolean = false,
    val pronoun: GlossaryPronoun = GlossaryPronoun.None,
    val protagonist: Boolean = false,
)

/** All custom proper-noun rules saved for one album. */
@Serializable
data class AlbumGlossary(
    val albumId: String,
    val albumTitle: String = "",
    val entries: List<GlossaryEntry> = emptyList(),
    val updatedAtMs: Long = 0L,
)

enum class ModelError {
    Network,
    Checksum,
    Storage,
    Unknown,
}

sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : ModelDownloadState {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }
    data class Ready(val sizeBytes: Long) : ModelDownloadState
    data class Failed(val error: ModelError) : ModelDownloadState
}
