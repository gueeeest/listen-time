package io.github.marckuku.listentime.book

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.engine.HttpTtsSynthesizer
import io.github.marckuku.listentime.core.book.engine.ReadAloudTextSplitter
import io.github.marckuku.listentime.core.book.engine.ReadAloudUtterance
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.HttpTtsEmotion
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.HttpTtsSpeaker
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.book.narration.ChapterRoleScript
import io.github.marckuku.listentime.core.book.narration.MultiRoleAssigner
import io.github.marckuku.listentime.core.book.narration.RoleGender
import io.github.marckuku.listentime.core.book.narration.RoleTier
import io.github.marckuku.listentime.core.book.narration.ScriptLineRole
import io.github.marckuku.listentime.core.book.narration.SegmentKind
import io.github.marckuku.listentime.core.book.narration.VoiceRef
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.marckuku.listentime.core.media.ListenHistoryStore
import io.github.marckuku.listentime.core.media.ListenRecord
import io.github.marckuku.listentime.core.media.NarrationPlayback
import io.github.marckuku.listentime.core.media.NowPlaying
import io.github.marckuku.listentime.core.media.PlaybackHolder
import io.github.marckuku.listentime.core.media.PlaybackPhase
import io.github.marckuku.listentime.core.media.SleepTimerController
import io.github.marckuku.listentime.core.model.PlaybackItem
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.marckuku.listentime.core.book.ProcessedChapter
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

enum class ReadAloudPhase { Idle, Loading, Speaking, Paused, Error }

data class SystemTtsEngineInfo(
    val packageName: String,
    val label: String,
)

data class SystemTtsVoiceInfo(
    val name: String,
    val displayName: String,
    val localeTag: String,
    val isNetwork: Boolean,
)

private data class ChapterItem(
    override val key: String,
    override val title: String,
    override val subtitle: String,
    override val coverUrl: String?,
) : PlaybackItem

data class ParagraphSpeakerChip(
    val utteranceIndex: Int,
    val speaker: String,
    val isExtra: Boolean,
    val gender: RoleGender,
)

data class ReadAloudState(
    val processed: ProcessedChapter? = null,
    val paragraphs: List<String> = emptyList(),
    val textLength: Int = 0,
    val phase: ReadAloudPhase = ReadAloudPhase.Idle,
    val bookUrl: String? = null,
    val bookName: String = "",
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val totalChapters: Int = 0,
    val utteranceIndex: Int = 0,
    val totalUtterances: Int = 0,
    val paraIndex: Int = -1,
    val charOffset: Int = 0,
    val spokenText: String = "",
    val engineType: TtsEngineType = TtsEngineType.System,
    val engineLabel: String = "",
    val errorMessage: String? = null,
    val speechRate: Float = 1f,
    val speechStartedAt: Long = 0L,
    val pausedPositionMs: Long? = null,
    val chapterFinished: Boolean = false,
    val followPosition: Boolean = true,
    val followRestoreNonce: Int = 0,
    val multiRoleActive: Boolean = false,
    val multiRoleAnalyzing: Boolean = false,
    val multiRoleDoneDialogues: Int = 0,
    val multiRoleTotalDialogues: Int = 0,
    val multiRoleError: String? = null,
    val currentSpeaker: String? = null,
    val paragraphSpeakers: Map<Int, List<ParagraphSpeakerChip>> = emptyMap(),
) {
    internal val timeline = NarrationTimeline(textLength, speechRate)
    val progress get() = if (timeline.durationMs > 0) positionMs().toFloat() / timeline.durationMs else 0f

    /** Interpolate within this utterance only. Never run ahead into an unprepared paragraph. */
    fun positionMs(): Long {
        val start = timeline.timeAt(charOffset)
        if (phase != ReadAloudPhase.Speaking || paraIndex < 0) return pausedPositionMs ?: start
        val elapsed = (SystemClock.elapsedRealtime() - speechStartedAt).coerceAtLeast(0)
        return (start + elapsed).coerceAtMost(timeline.timeAt(charOffset + spokenText.length))
    }
    val isActive: Boolean get() = phase != ReadAloudPhase.Idle
    val isSpeaking: Boolean get() = phase == ReadAloudPhase.Speaking || phase == ReadAloudPhase.Loading
    fun isReadingBook(url: String): Boolean = isActive && bookUrl == url
}

/**
 * Process-wide novel read-aloud controller supporting both Android System TTS and Legado-compatible
 * HTTP TTS engines with prefetch caching, audio focus arbitration, sleep timer, and background
 * cross-chapter playback using the shared media session.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class BookReadAloudController(
    context: Context,
    private val bookManager: BookManager,
    private val history: ListenHistoryStore,
    private val onWillStartPlayback: () -> Unit = {},
    private val onPreview: () -> Unit = {},
) : NarrationPlayback {
    private val appContext = context.applicationContext
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val ttsCacheDir = File(appContext.cacheDir, "book_tts").apply { mkdirs() }

    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    // Active book session
    private var bookKey = ""
    val currentBookKey: String get() = bookKey
    var currentBook: Book? = null
        private set(value) {
            field = value
            bookKey = value?.let { sha256(it.bookUrl) }.orEmpty()
        }
    var currentChapters: List<BookChapter> = emptyList()
        private set
    private var utterances: List<ReadAloudUtterance> = emptyList()
    private var activeChapterIndex: Int = 0
    private var activeChapterHash: String = ""
    private var chapterAssignments: MutableMap<Int, ScriptLineRole> = ConcurrentHashMap()
    private var llmAssignedIndices: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private var roleAnalysisJob: Job? = null
    private var firstWindowReady: CompletableDeferred<Unit> = CompletableDeferred<Unit>().apply { complete(Unit) }
    private var nextChapterPrewarmJob: Job? = null
    private var prewarmedTargetKey: String = ""
    private val systemSynthMutex = Mutex()
    private val pendingFileSynths = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val synthCounter = AtomicLong(0L)
    private var seekChunk: ReadAloudUtterance? = null
    private var activeUtteranceIndex: Int = 0
        set(value) {
            if (field != value) {
                activeUtteranceVoice = null
                if (seekChunk != null) {
                    prefetchMap.remove(field)
                    prefetchedVoiceMap.remove(field)
                    seekChunk = null
                }
            }
            field = value
        }

    private fun chunkAt(index: Int) = seekChunk?.takeIf { it.index == index } ?: utterances.getOrNull(index)

    // Monotonic session generation to discard stale callbacks from previous plays/pauses/seeks.
    private val generation = AtomicLong(0L)
    private var playJob: Job? = null
    private var historyJob: Job? = null
    private val timerPrefs = appContext.getSharedPreferences("narration-timer", Context.MODE_PRIVATE)
    val sleepTimer = SleepTimerController(
        readMinutes = { timerPrefs.getInt("minutes", 30) },
        saveMinutes = { timerPrefs.edit().putInt("minutes", it).apply() },
        scope = mainScope,
        onExpire = { pause() },
    )

    // System TTS state (accessed on Main thread)
    private var systemTts: TextToSpeech? = null
    private var systemTtsEnginePkg: String = ""
    private var systemTtsReady: CompletableDeferred<Boolean>? = null
    private var cachedVoices: List<Voice>? = null
    private var cachedDefaultVoice: Voice? = null
    private var lastAppliedVoiceName: String = ""
    private var lastAppliedRate: Float = -1f
    private var lastAppliedPitch: Float = -1f
    private var queuedUpToIndex: Int = -1

    // HTTP TTS state
    private val sharedPlayer = MutableStateFlow<ExoPlayer?>(null)
    private val exoPlayer get() = sharedPlayer.value?.takeIf { it.currentMediaItem?.mediaId?.startsWith("tts:") == true }
    private var previewGeneration = 0L
    private val session = appContext.getSharedPreferences("narration", Context.MODE_PRIVATE)
    private val wakeLock = appContext.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ListenTime:ReadAloud")?.apply { setReferenceCounted(false) }
    override val active get() = state.value.isActive
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val playback = state.transformLatest { st ->
        val book = currentBook
        if (!st.isActive || book == null || st.bookUrl != book.bookUrl || st.chapterIndex !in currentChapters.indices) {
            emit(NowPlaying())
            return@transformLatest
        }
        fun item(index: Int) = chapterItem(book, index)
        val now = NowPlaying(
            item = item(st.chapterIndex),
            holder = PlaybackHolder.Narration,
            wantsToPlay = st.isSpeaking,
            phase = when (st.phase) {
                ReadAloudPhase.Idle -> PlaybackPhase.Idle
                ReadAloudPhase.Loading -> PlaybackPhase.Preparing
                ReadAloudPhase.Speaking -> PlaybackPhase.Playing
                ReadAloudPhase.Paused -> PlaybackPhase.Paused
                ReadAloudPhase.Error -> PlaybackPhase.Failed
            },
            durationMs = st.timeline.durationMs,
            canSeek = st.textLength > 0 && st.totalUtterances > 0,
            previous = findReadableNeighborIndex(st.chapterIndex, -1)?.let(::item),
            next = findReadableNeighborIndex(st.chapterIndex, 1)?.let(::item),
        )
        var position = st.positionMs()
        recordPosition(st, position)
        emit(now.copy(positionMs = position))
        while (st.phase == ReadAloudPhase.Speaking && st.paraIndex >= 0) {
            delay(1000L - position % 1000L)
            val updated = st.positionMs()
            if (updated == position) break
            position = updated
            recordPosition(st, position)
            emit(now.copy(positionMs = position))
        }
    }

    private fun chapterItem(book: Book, index: Int) =
        ChapterItem("tts:$bookKey:$index", state.value.processed?.takeIf { it.index == index }?.title ?: currentChapters[index].title, book.name, book.displayCoverUrl)

    private fun recordPosition(st: ReadAloudState, position: Long) {
        val book = currentBook ?: return
        if (st.phase != ReadAloudPhase.Speaking || st !== state.value) return
        val saved = Json.encodeToString(NarrationBookmark.serializer(), NarrationBookmark(
            book.copy(intro = null, variableJson = null), st.chapterIndex,
            currentChapters[st.chapterIndex].url, st.textLength,
            st.processed?.originalOffset(st.timeline.offsetAt(position)), currentChapters[st.chapterIndex].title,
        ))
        history.observeNarration(bookKey, book.author, chapterItem(book, st.chapterIndex), saved,
            position, st.timeline.durationMs)
    }

    private fun savePosition() {
        val st = state.value
        if (!st.isActive) return
        val position = if (st.chapterFinished) st.timeline.durationMs else st.positionMs()
        recordPosition(st, position)
        history.flush()
        if (st.phase == ReadAloudPhase.Speaking && st.paraIndex >= 0) {
            session.edit().putInt("offset", sourceOffset(st.timeline.offsetAt(position))).apply()
        }
    }

    override fun attach(player: ExoPlayer) {
        player.addListener(clipListener)
        sharedPlayer.value = player
    }

    override fun detach(player: ExoPlayer) {
        if (sharedPlayer.value !== player) return
        if (state.value.isSpeaking) pause()
        player.removeListener(clipListener)
        sharedPlayer.value = null
    }

    private val prefetchMap = ConcurrentHashMap<Int, Deferred<File>>()
    private val prefetchedVoiceMap = ConcurrentHashMap<Int, EffectiveVoice>()
    private var activeUtteranceVoice: EffectiveVoice? = null
    private var activeClipMediaId: String? = null
    private var lastLoadedAudioFile: File? = null
    private var lastLoadedUtteranceIndex: Int = -1
    private var pausedExoUtteranceIndex: Int = -1
    private var pausedExoPositionMs: Long = 0L
    private var pausedExoAudioFile: File? = null
    private var pausedElapsedInUtteranceMs: Long = 0L
    private var previewPlayer: ExoPlayer? = null
    private var previewTts: TextToSpeech? = null

    // Audio focus & becoming noisy
    private var focusRequest: AudioFocusRequest? = null
    private var pausedByTransientFocusLoss: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (_state.value.isSpeaking) pause()
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        mainScope.launch {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByTransientFocusLoss = false
                    if (_state.value.isSpeaking) pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                -> {
                    if (_state.value.isSpeaking) {
                        pausedByTransientFocusLoss = true
                        pause(keepFocus = true)
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (pausedByTransientFocusLoss && _state.value.phase == ReadAloudPhase.Paused) {
                        pausedByTransientFocusLoss = false
                        resume()
                    }
                }
            }
        }
    }

    init {
        mainScope.launch {
            bookManager.replaceRules.state.drop(1).collectLatest { config ->
                val book = currentBook ?: return@collectLatest
                val previous = state.value.processed ?: return@collectLatest
                val chapter = currentChapters.getOrNull(previous.index) ?: return@collectLatest
                val next = bookManager.contentProcessor.process(book, chapter, previous.original, config)
                val st = state.value
                if (st.processed !== previous || currentBook !== book || !st.isActive) return@collectLatest
                if (previous.text == next.text && previous.title == next.title) {
                    _state.value = st.copy(processed = next)
                    return@collectLatest
                }
                val offset = previous.originalOffset(st.timeline.offsetAt(st.positionMs()))
                val play = st.isSpeaking
                if (play) pause(keepFocus = true)
                clearPrefetch()
                setText(next)
                if (st.paraIndex < 0) activeUtteranceIndex = 0 else selectOffset(next.displayOffset(offset))
                if (play) beginSpeakingCurrentUtterance() else {
                    publishPosition()
                    persistProgress(book, next.index, next.title, state.value.charOffset)
                    if (st.chapterFinished) _state.value = state.value.copy(chapterFinished = true)
                }
            }
        }
        // Restore only local data. A missing chapter is fetched on an explicit play request.
        val saved = session.getString("book", null)
        if (saved != null) mainScope.launch {
            val gen = generation.get()
            val book = runCatching { Json.decodeFromString<Book>(saved) }.getOrNull() ?: return@launch
            val index = session.getInt("chapter", 0)
            val offset = session.getInt("offset", 0)
            val (chapters, body) = withContext(Dispatchers.IO) {
                val chapters = bookManager.shelfStore.readChapters(book.bookUrl)
                chapters to chapters.getOrNull(index)?.let { bookManager.readCachedChapterContent(book.bookUrl, it) }
            }
            if (generation.get() != gen || !session.contains("book")) return@launch
            val chapter = chapters.getOrNull(index) ?: return@launch
            currentBook = book
            currentChapters = chapters
            activeChapterIndex = index
            _state.value = ReadAloudState(phase = ReadAloudPhase.Paused, bookUrl = book.bookUrl,
                bookName = book.name, chapterIndex = index, chapterTitle = chapter.title,
                totalChapters = chapters.size, charOffset = offset, engineLabel = resolvedEngineLabel(),
                engineType = resolvedEngineType())
            if (body != null) {
                val content = processCurrent(book, chapter, body)
                if (generation.get() != gen || !session.contains("book")) return@launch
                setText(content)
                selectOffset(content.displayOffset(offset))
                publishPosition()
            }
        }
        mainScope.launch {
            state.collect {
                if (it.isSpeaking) wakeLock?.acquire(30 * 60_000L)
                else if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    fun sourceOffset(display: Int): Int = state.value.processed?.originalOffset(display) ?: display

    private suspend fun processCurrent(book: Book, chapter: BookChapter, body: String): ProcessedChapter {
        while (true) {
            val config = bookManager.replaceRules.state.value
            val processed = bookManager.contentProcessor.process(book, chapter, body, config)
            if (config == bookManager.replaceRules.state.value) return processed
        }
    }

    private fun isMultiRoleActive(): Boolean {
        val cfg = bookManager.aiSettings?.config?.value ?: return false
        return cfg.isConfigured && cfg.multiRoleEnabled && bookManager.aiClient != null
    }

    private fun setText(content: ProcessedChapter) {
        val title = content.title
        val body = content.text
        seekChunk = null
        roleAnalysisJob?.cancel()
        roleAnalysisJob = null
        chapterAssignments.clear()
        llmAssignedIndices.clear()
        chapterDynamicVoices.clear()

        val multiRole = isMultiRoleActive()
        utterances = if (multiRole) {
            ReadAloudTextSplitter.splitChapterForMultiRole(title, body)
        } else {
            ReadAloudTextSplitter.splitChapter(title, body)
        }
        activeChapterHash = if (multiRole) sha256("$bookKey|$title|$body") else ""

        if (multiRole && activeChapterHash.isNotEmpty()) {
            val cached = bookManager.multiRoleStore.readScript(activeChapterHash)
            if (cached != null) {
                chapterAssignments.putAll(cached.assignments)
                llmAssignedIndices.addAll(cached.assignments.keys)
            }
            val cast = bookManager.multiRoleStore.castFor(bookKey)
            val fallback = MultiRoleAssigner.heuristicAssign(utterances, utterances.indices, cast)
            for ((idx, role) in fallback) {
                if (!chapterAssignments.containsKey(idx)) {
                    chapterAssignments[idx] = role
                }
            }
        }

        val paragraphs = body.replace("\r\n", "\n")
            .lineSequence()
            .map { it.trim { ch -> ch <= ' ' || ch == '\u3000' } }
            .filter { it.isNotEmpty() }
            .toList()
        _state.value = state.value.copy(
            processed = content, chapterTitle = title, paragraphs = paragraphs, textLength = (paragraphs.sumOf { it.length + 1 } - 1).coerceAtLeast(0),
            speechRate = bookManager.readerSettings.value.ttsSpeechRate, pausedPositionMs = null, chapterFinished = false,
            multiRoleActive = multiRole,
            multiRoleAnalyzing = false,
            currentSpeaker = null,
            paragraphSpeakers = if (multiRole) buildParagraphSpeakers() else emptyMap(),
        )
    }

    fun refreshMultiRoleBindings(requeue: Boolean = true) {
        mainScope.launch {
            val st = _state.value
            val multiNow = isMultiRoleActive()
            if (!st.isActive) {
                _state.value = st.copy(multiRoleActive = multiNow)
                return@launch
            }
            val processed = st.processed
            if (multiNow != st.multiRoleActive && processed != null) {
                val curOffset = st.timeline.offsetAt(st.positionMs())
                val wasSpeaking = st.isSpeaking
                if (wasSpeaking) pause(keepFocus = true)
                clearPrefetch()
                setText(processed)
                selectOffset(curOffset)
                if (wasSpeaking) {
                    beginSpeakingCurrentUtterance()
                } else {
                    publishPosition()
                }
                return@launch
            }
            if (multiNow) {
                chapterDynamicVoices.clear()
                _state.value = _state.value.copy(
                    paragraphSpeakers = buildParagraphSpeakers(),
                    currentSpeaker = resolvedSpeakerName(activeUtteranceIndex),
                )
                if (requeue) {
                    clearPrefetch()
                    if (st.isSpeaking && utterances.isNotEmpty()) {
                        val updatedVoice = resolveEffectiveVoice(activeUtteranceIndex)
                        if (activeUtteranceVoice != null && updatedVoice == activeUtteranceVoice) {
                            // Keep the currently playing utterance uninterrupted when its own voice did not change;
                            // only refresh upcoming lookahead prefetches with the new bindings.
                            scheduleMultiRoleLookahead(activeUtteranceIndex)
                        } else {
                            keepCursor(_state.value)
                            beginSpeakingCurrentUtterance()
                        }
                    }
                }
            }
        }
    }

    /** Refreshes both single-voice and multi-role bindings and invalidates stale prewarms after HTTP TTS changes. */
    fun onHttpTtsChanged() {
        mainScope.launch {
            nextChapterPrewarmJob?.cancel()
            nextChapterPrewarmJob = null
            prewarmedTargetKey = ""
            val st = _state.value
            val updatedLabel = resolvedEngineLabel()
            val updatedType = resolvedEngineType()
            val multiNow = isMultiRoleActive()
            _state.value = st.copy(
                engineType = updatedType,
                engineLabel = updatedLabel,
                multiRoleActive = multiNow,
            )
            if (!st.isActive) return@launch
            clearPrefetch()
            if (multiNow) {
                chapterDynamicVoices.clear()
                _state.value = _state.value.copy(
                    paragraphSpeakers = buildParagraphSpeakers(),
                    currentSpeaker = resolvedSpeakerName(activeUtteranceIndex),
                )
            }
            if (st.isSpeaking && utterances.isNotEmpty()) {
                if (multiNow) {
                    val updatedVoice = resolveEffectiveVoice(activeUtteranceIndex)
                    if (activeUtteranceVoice != null && updatedVoice == activeUtteranceVoice) {
                        scheduleMultiRoleLookahead(activeUtteranceIndex)
                    } else {
                        beginSpeakingCurrentUtterance()
                    }
                } else {
                    keepCursor(_state.value)
                    beginSpeakingCurrentUtterance()
                }
            }
        }
    }

    fun reassignUtteranceSpeaker(utteranceIndex: Int, speakerName: String) {
        mainScope.launch {
            val clean = speakerName.trim()
            if (clean.isEmpty() || bookKey.isBlank()) return@launch
            val bookName = currentBook?.name.orEmpty()
            bookManager.multiRoleStore.upsertManualCharacter(bookKey, bookName, clean)
            val prev = chapterAssignments[utteranceIndex]
            chapterAssignments[utteranceIndex] = ScriptLineRole(
                segmentIndex = utteranceIndex,
                speaker = clean,
                emotion = prev?.emotion,
                manualOverride = true,
            )
            llmAssignedIndices.add(utteranceIndex)
            if (activeChapterHash.isNotEmpty()) {
                val script = ChapterRoleScript(
                    chapterHash = activeChapterHash,
                    assignments = HashMap(chapterAssignments),
                    complete = true,
                )
                withContext(Dispatchers.IO) { bookManager.multiRoleStore.saveScript(script) }
            }
            _state.value = _state.value.copy(
                paragraphSpeakers = buildParagraphSpeakers(),
                currentSpeaker = resolvedSpeakerName(activeUtteranceIndex),
            )
            clearPrefetch()
            if (_state.value.isSpeaking && utteranceIndex == activeUtteranceIndex) {
                beginSpeakingCurrentUtterance()
            }
        }
    }

    private fun buildParagraphSpeakers(): Map<Int, List<ParagraphSpeakerChip>> {
        if (!isMultiRoleActive() || utterances.isEmpty()) return emptyMap()
        val cast = bookManager.multiRoleStore.castFor(bookKey)
        val byPara = LinkedHashMap<Int, MutableList<ParagraphSpeakerChip>>()
        for (u in utterances) {
            if (u.kind != SegmentKind.Dialogue || u.paraIndex < 0) continue
            val assigned = chapterAssignments[u.index]?.speaker?.takeIf { it.isNotBlank() } ?: continue
            val character = cast.findByNameOrAlias(assigned)
            val chip = ParagraphSpeakerChip(
                utteranceIndex = u.index,
                speaker = character?.name ?: assigned,
                isExtra = character == null || character.tier == RoleTier.Extra,
                gender = character?.gender ?: RoleGender.Unknown,
            )
            val list = byPara.getOrPut(u.paraIndex) { mutableListOf() }
            if (list.none { it.speaker == chip.speaker }) {
                list += chip
            }
        }
        return byPara
    }

    private fun resolvedSpeakerName(idx: Int): String? {
        val u = chunkAt(idx) ?: return null
        if (u.kind != SegmentKind.Dialogue) return null
        return chapterAssignments[u.index]?.speaker?.takeIf { it.isNotBlank() }
    }

    private fun ensureRoleAnalysisRunning(startIdx: Int) {
        if (!isMultiRoleActive()) return
        val client = bookManager.aiClient ?: return
        val book = currentBook ?: return
        val hash = activeChapterHash
        if (hash.isEmpty() || utterances.isEmpty()) return
        val allDialogueIndices = utterances.filter { it.kind == SegmentKind.Dialogue }.map { it.index }
        if (allDialogueIndices.isEmpty() || allDialogueIndices.all { it in llmAssignedIndices }) {
            if (!firstWindowReady.isCompleted) firstWindowReady.complete(Unit)
            return
        }
        if (roleAnalysisJob?.isActive == true) return

        val readySignal = CompletableDeferred<Unit>()
        firstWindowReady = readySignal
        val snapshotUtterances = utterances.toList()
        val targetBookKey = bookKey
        val targetBookName = book.name
        val targetBookIntro = book.intro
        val emotions = availableEmotionNames()

        _state.value = _state.value.copy(
            multiRoleAnalyzing = true,
            multiRoleDoneDialogues = allDialogueIndices.count { it in llmAssignedIndices },
            multiRoleTotalDialogues = allDialogueIndices.size,
            multiRoleError = null,
        )
        roleAnalysisJob = mainScope.launch(Dispatchers.IO) {
            var anySucceeded = false
            var lastError: String? = null
            try {
                val safeStart = startIdx.coerceIn(0, snapshotUtterances.lastIndex)
                val remainingCount = snapshotUtterances.size - safeStart
                val totalDialogues = allDialogueIndices.size
                // Non-uniform hierarchical strategy:
                // - Short chapters finish in one single request.
                // - Normal/long chapters use a small fast first window (25 utterances) for early multi-role payoff,
                //   then process the entire remainder (and any earlier backfill) in large whole-chapter chunks (up to 220).
                val stage1End = if (remainingCount <= MultiRoleAssigner.SingleShotMaxUtterances || totalDialogues <= 20) {
                    snapshotUtterances.lastIndex
                } else {
                    minOf(safeStart + MultiRoleAssigner.FirstWindowSize - 1, snapshotUtterances.lastIndex)
                }
                val firstRange = safeStart..stage1End
                runRoleWindow(client, targetBookKey, targetBookName, targetBookIntro, hash, snapshotUtterances, firstRange, emotions, totalDialogues)
                    .onSuccess { if (it) anySucceeded = true }
                    .onFailure { lastError = it.message?.trim()?.take(80) }
                readySignal.complete(Unit)

                // Stage 2: Remaining chapter in large chunks (typically 1 single call for the whole rest of the chapter).
                val tailChunks = MultiRoleAssigner.buildLargeChunks(snapshotUtterances, stage1End + 1, snapshotUtterances.lastIndex)
                for (chunkRange in tailChunks) {
                    if (!isActive || activeChapterHash != hash) break
                    runRoleWindow(client, targetBookKey, targetBookName, targetBookIntro, hash, snapshotUtterances, chunkRange, emotions, totalDialogues)
                        .onSuccess { if (it) anySucceeded = true }
                        .onFailure { lastError = it.message?.trim()?.take(80) }
                }

                // Stage 3: Backfill earlier utterances in one large chunk if playback started mid-chapter.
                if (safeStart > 0) {
                    val headChunks = MultiRoleAssigner.buildLargeChunks(snapshotUtterances, 0, safeStart - 1)
                    for (chunkRange in headChunks) {
                        if (!isActive || activeChapterHash != hash) break
                        runRoleWindow(client, targetBookKey, targetBookName, targetBookIntro, hash, snapshotUtterances, chunkRange, emotions, totalDialogues)
                            .onSuccess { if (it) anySucceeded = true }
                            .onFailure { lastError = it.message?.trim()?.take(80) }
                    }
                }
                if (activeChapterHash == hash && (anySucceeded || lastError == null)) {
                    bookManager.multiRoleStore.saveScript(
                        ChapterRoleScript(
                            chapterHash = hash,
                            assignments = HashMap(chapterAssignments),
                            complete = lastError == null,
                        ),
                    )
                }
            } finally {
                if (!readySignal.isCompleted) readySignal.complete(Unit)
                withContext(Dispatchers.Main.immediate) {
                    if (activeChapterHash == hash) {
                        val doneCount = allDialogueIndices.count { it in llmAssignedIndices }
                        _state.value = _state.value.copy(
                            multiRoleAnalyzing = false,
                            multiRoleDoneDialogues = doneCount,
                            multiRoleTotalDialogues = allDialogueIndices.size,
                            multiRoleError = if (!anySucceeded) lastError else null,
                            paragraphSpeakers = buildParagraphSpeakers(),
                            currentSpeaker = resolvedSpeakerName(activeUtteranceIndex),
                        )
                        if (_state.value.isSpeaking) {
                            scheduleMultiRoleLookahead(activeUtteranceIndex, ignoreAnalysisRunning = true)
                        }
                    }
                }
            }
        }
    }

    fun retryMultiRoleAnalysis() {
        if (activeChapterHash.isBlank()) return
        _state.value = _state.value.copy(multiRoleError = null)
        roleAnalysisJob?.cancel()
        roleAnalysisJob = null
        ensureRoleAnalysisRunning(activeUtteranceIndex.coerceAtLeast(0))
    }

    fun dismissMultiRoleError() {
        _state.value = _state.value.copy(multiRoleError = null)
    }

    private suspend fun runRoleWindow(
        client: io.github.marckuku.listentime.core.ai.LlmClient,
        targetBookKey: String,
        targetBookName: String,
        targetBookIntro: String?,
        hash: String,
        snapshotUtterances: List<ReadAloudUtterance>,
        range: IntRange,
        emotions: List<String>,
        totalDialogues: Int,
    ): Result<Boolean> {
        val windowDialogues = snapshotUtterances
            .subList(range.first, range.last + 1)
            .filter { it.kind == SegmentKind.Dialogue }
        if (windowDialogues.isEmpty() || windowDialogues.all { it.index in llmAssignedIndices }) {
            return Result.success(false)
        }
        val cast = bookManager.multiRoleStore.castFor(targetBookKey)
        val result = MultiRoleAssigner.assignWindow(
            client = client,
            bookName = targetBookName,
            bookIntro = targetBookIntro,
            utterances = snapshotUtterances,
            range = range,
            existingCast = cast,
            availableEmotions = emotions,
            previousAssignments = HashMap(chapterAssignments),
        ).getOrElse { err ->
            if (err is kotlinx.coroutines.CancellationException) throw err
            return Result.failure(err)
        }

        if (activeChapterHash != hash) return Result.success(false)
        if (result.discoveredCharacters.isNotEmpty()) {
            bookManager.multiRoleStore.mergeDiscoveredCharacters(targetBookKey, targetBookName, result.discoveredCharacters)
        }
        val mentionedSpeakers = result.lineRoles.values.mapNotNull { it.speaker }
        if (mentionedSpeakers.isNotEmpty()) {
            bookManager.multiRoleStore.ensureSpeakersRegistered(targetBookKey, targetBookName, mentionedSpeakers)
        }
        for ((idx, role) in result.lineRoles) {
            val existing = chapterAssignments[idx]
            if (existing?.manualOverride == true) continue
            chapterAssignments[idx] = role
            llmAssignedIndices.add(idx)
        }
        for (d in windowDialogues) {
            chapterAssignments.putIfAbsent(d.index, ScriptLineRole(segmentIndex = d.index, speaker = null))
            llmAssignedIndices.add(d.index)
        }
        bookManager.multiRoleStore.saveScript(
            ChapterRoleScript(
                chapterHash = hash,
                assignments = HashMap(chapterAssignments),
                complete = false,
            ),
        )
        withContext(Dispatchers.Main.immediate) {
            if (activeChapterHash == hash) {
                val doneCount = snapshotUtterances.count { it.kind == SegmentKind.Dialogue && it.index in llmAssignedIndices }
                _state.value = _state.value.copy(
                    multiRoleDoneDialogues = doneCount,
                    multiRoleTotalDialogues = totalDialogues,
                    multiRoleError = null,
                    paragraphSpeakers = buildParagraphSpeakers(),
                    currentSpeaker = resolvedSpeakerName(activeUtteranceIndex),
                )
                // Invalidate any future prefetched audio whose resolved voice changed after LLM role assignment,
                // then trigger fresh lookahead prefetches with the accurate voices.
                for (updatedIdx in result.lineRoles.keys) {
                    if (updatedIdx > activeUtteranceIndex && prefetchMap.containsKey(updatedIdx)) {
                        val freshVoice = resolveEffectiveVoice(updatedIdx)
                        if (prefetchedVoiceMap[updatedIdx] != freshVoice) {
                            prefetchMap.remove(updatedIdx)?.cancel()
                            prefetchedVoiceMap.remove(updatedIdx)
                        }
                    }
                }
                if (_state.value.isSpeaking) {
                    scheduleMultiRoleLookahead(activeUtteranceIndex)
                }
            }
        }
        return Result.success(true)
    }

    private fun availableEmotionNames(): List<String> {
        val pool = bookManager.multiRoleStore.voicePool.value
        val sourceIds = buildSet {
            pool.narrator?.httpSourceId?.let(::add)
            pool.maleMainVoices.mapNotNull { it.httpSourceId }.forEach(::add)
            pool.femaleMainVoices.mapNotNull { it.httpSourceId }.forEach(::add)
            activeHttpSource()?.id?.let(::add)
        }
        return bookManager.httpTtsSources.value
            .filter { it.id in sourceIds }
            .flatMap { it.emotions }
            .map { it.emotionName }
            .distinct()
    }

    fun detachFollow() {
        val st = _state.value
        if (st.isActive && st.followPosition) {
            _state.value = st.copy(followPosition = false)
        }
    }

    fun restoreFollow(explicitReturn: Boolean = false) {
        val st = _state.value
        if (!st.isActive) return
        if (!st.followPosition || explicitReturn) {
            _state.value = st.copy(
                followPosition = true,
                followRestoreNonce = if (explicitReturn) st.followRestoreNonce + 1 else st.followRestoreNonce,
            )
        }
    }

    private fun publishPosition() {
        val u = chunkAt(activeUtteranceIndex) ?: return
        _state.value = state.value.copy(pausedPositionMs = null, chapterFinished = false, utteranceIndex = activeUtteranceIndex, totalUtterances = utterances.size,
            paraIndex = u.paraIndex, charOffset = u.charOffset, spokenText = u.text)
    }

    fun jumpToChapter(index: Int) {
        if (currentChapters.getOrNull(index)?.isVolume == false) loadAndSpeakChapter(index)
    }

    override fun restartChapter() = seekTo(0L)

    fun jumpToParagraph(index: Int) {
        val target = utterances.indexOfFirst { it.paraIndex >= index }
        if (target < 0) return
        if (seekChunk != null) clearPrefetch()
        seekChunk = null
        pausedExoUtteranceIndex = -1
        pausedExoAudioFile = null
        pausedExoPositionMs = 0L
        activeUtteranceIndex = target
        beginSpeakingCurrentUtterance()
    }

    /** Requeue from the cursor instead of restarting a long paragraph on resume or a rate change. */
    private fun keepCursor(st: ReadAloudState) {
        if (st.paraIndex < 0 || st.spokenText.isEmpty()) return
        val offset = st.timeline.offsetAt(st.positionMs()).coerceIn(st.charOffset, st.charOffset + st.spokenText.lastIndex)
        if (offset <= st.charOffset) return
        clearPrefetch()
        selectOffset(offset)
    }

    private fun selectOffset(offset: Int) {
        val target = utterances.speechAt(offset)
        activeUtteranceIndex = target?.index ?: 0
        seekChunk = target
    }

    override fun seekTo(positionMs: Long) {
        val book = currentBook ?: return
        val st = state.value
        if (st.textLength == 0 || utterances.isEmpty()) return
        clearPrefetch()
        selectOffset(st.timeline.offsetAt(positionMs))
        if (st.isSpeaking) {
            beginSpeakingCurrentUtterance()
        } else {
            publishPosition()
            persistProgress(book, activeChapterIndex, st.chapterTitle, state.value.charOffset)
        }
    }

    /** Leave the current player alone until the saved chapter can be located. */
    private var pendingHistoryTrackId: String? = null

    fun resumeHistory(record: ListenRecord) {
        if (historyJob?.isActive == true && pendingHistoryTrackId == record.trackId) return
        historyJob?.cancel()
        if (active && !state.value.chapterFinished && record.trackId == "tts:$bookKey:$activeChapterIndex") {
            pendingHistoryTrackId = null
            resume()
            return
        }
        pendingHistoryTrackId = record.trackId
        historyJob = mainScope.launch {
            try {
                val saved = record.item?.let { runCatching { Json.decodeFromString<NarrationBookmark>(it) }.getOrNull() }
                val book = saved?.book?.let { snapshot ->
                    bookManager.shelf.value.firstOrNull { it.bookUrl == snapshot.bookUrl } ?: snapshot
                }
                val chapters = book?.let { bookManager.loadChapters(it).getOrNull() }.orEmpty()
                if (!isActive) return@launch
                val index = saved?.locate(chapters, record.trackTitle) ?: -1
                if (saved == null || book == null || index < 0) {
                    Toast.makeText(appContext, R.string.book_reader_load_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                historyJob = null
                openSession(book, chapters)
                _state.value = ReadAloudState(bookUrl = book.bookUrl, bookName = book.name, totalChapters = chapters.size,
                    engineType = resolvedEngineType(), engineLabel = resolvedEngineLabel())
                loadAndSpeakChapter(index, saved.offset(record.positionMs, record.durationMs))
            } finally {
                if (pendingHistoryTrackId == record.trackId) pendingHistoryTrackId = null
            }
        }
    }

    private fun openSession(book: Book, chapters: List<BookChapter>) {
        stopInternal()
        onWillStartPlayback()
        session.edit().putString("book", Json.encodeToString(Book.serializer(), book)).apply()
        currentBook = book
        currentChapters = chapters
    }

    fun start(
        book: Book,
        chapters: List<BookChapter>,
        chapterIndex: Int,
        content: ProcessedChapter,
        startParaIndex: Int = -1,
        startCharOffset: Int = -1,
    ) {
        mainScope.launch {
            if (chapterIndex !in chapters.indices || chapters[chapterIndex].isVolume) return@launch
            openSession(book, chapters)
            activeChapterIndex = chapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
            setText(content)
            if (utterances.isEmpty()) {
                _state.value = ReadAloudState(
                    phase = ReadAloudPhase.Error,
                    bookUrl = book.bookUrl,
                    bookName = book.name,
                    chapterIndex = activeChapterIndex,
                    chapterTitle = content.title,
                    totalChapters = chapters.size,
                    engineType = resolvedEngineType(),
                    engineLabel = resolvedEngineLabel(),
                    errorMessage = "Empty chapter",
                )
                return@launch
            }
            when {
                startCharOffset >= 0 -> {
                    val target = utterances.speechAt(startCharOffset)
                    if (target != null) {
                        activeUtteranceIndex = target.index
                        seekChunk = target
                    } else {
                        activeUtteranceIndex = utterances.lastIndex
                        seekChunk = null
                    }
                }
                startParaIndex < 0 -> {
                    activeUtteranceIndex = 0
                }
                else -> {
                    activeUtteranceIndex = utterances.indexOfFirst { it.paraIndex >= startParaIndex }.takeIf { it >= 0 } ?: 0
                }
            }
            _state.value = _state.value.copy(followPosition = true)
            beginSpeakingCurrentUtterance()
        }
    }

    override fun pause() = pause(keepFocus = false)

    private fun pause(keepFocus: Boolean) {
        mainScope.launch {
            val st = _state.value
            if (!st.isActive) return@launch
            savePosition()
            if (!keepFocus) pausedByTransientFocusLoss = false
            val activePlayer = sharedPlayer.value
            if (st.phase == ReadAloudPhase.Speaking &&
                activeClipMediaId != null &&
                lastLoadedUtteranceIndex == activeUtteranceIndex &&
                activePlayer != null &&
                activePlayer.currentMediaItem?.mediaId == activeClipMediaId &&
                activePlayer.playbackState != Player.STATE_IDLE &&
                activePlayer.playbackState != Player.STATE_ENDED
            ) {
                pausedExoUtteranceIndex = activeUtteranceIndex
                pausedExoPositionMs = activePlayer.currentPosition.coerceAtLeast(0L)
                pausedExoAudioFile = lastLoadedAudioFile
                pausedElapsedInUtteranceMs = (SystemClock.elapsedRealtime() - st.speechStartedAt).coerceAtLeast(0L)
            } else if (st.phase != ReadAloudPhase.Paused) {
                pausedExoUtteranceIndex = -1
                pausedExoAudioFile = null
                pausedExoPositionMs = 0L
            }
            generation.incrementAndGet()
            playJob?.cancel()
            playJob = null
            cancelPendingPrefetch()
            stopSystemTtsSpeaking()
            exoPlayer?.pause()
            unregisterNoisyReceiver()
            if (!keepFocus) abandonFocus()
            _state.value = state.value.copy(phase = ReadAloudPhase.Paused, errorMessage = null,
                pausedPositionMs = state.value.positionMs())
        }
    }

    override fun resume() {
        mainScope.launch {
            val st = _state.value
            if (!st.isActive || currentBook == null) return@launch
            if (st.phase == ReadAloudPhase.Speaking || st.phase == ReadAloudPhase.Loading) return@launch
            if (utterances.isEmpty()) {
                loadAndSpeakChapter(activeChapterIndex, st.charOffset)
                return@launch
            }
            if (st.chapterFinished) {
                loadAndSpeakChapter(findReadableNeighborIndex(activeChapterIndex, 1) ?: activeChapterIndex)
                return@launch
            }
            val multiRole = isMultiRoleActive()
            val engineType = resolvedEngineType()
            val usesExo = multiRole || engineType == TtsEngineType.Http
            val resolvedMultiVoice = if (multiRole) resolveEffectiveVoice(activeUtteranceIndex) else null
            val voiceUnchanged = !multiRole || (activeUtteranceVoice != null && resolvedMultiVoice == activeUtteranceVoice)
            val savedFile = pausedExoAudioFile
            if (usesExo && voiceUnchanged &&
                pausedExoUtteranceIndex == activeUtteranceIndex &&
                savedFile != null && savedFile.exists() && savedFile.length() > 0L
            ) {
                val player = sharedPlayer.first { it != null } ?: return@launch
                player.setAudioAttributes(
                    Media3AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                    false,
                )
                if (!requestAudioFocus()) return@launch
                registerNoisyReceiver()
                val rate = bookManager.readerSettings.value.ttsSpeechRate.coerceIn(0.5f, 3.0f)
                val playbackRate = if (multiRole) {
                    val rv = resolvedMultiVoice!!
                    if (rv.useSystem || (rv.httpSource != null && sourceUsesSpeakSpeed(rv.httpSource))) 1.0f else rate
                } else {
                    val src = activeHttpSource()
                    if (src != null && sourceUsesSpeakSpeed(src)) 1.0f else rate
                }
                player.volume = 1f
                player.playbackParameters = PlaybackParameters(playbackRate)
                val canResumeInPlace = activeClipMediaId != null &&
                    player.currentMediaItem?.mediaId == activeClipMediaId &&
                    (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
                if (canResumeInPlace) {
                    player.play()
                } else {
                    val gen = generation.incrementAndGet()
                    val mediaId = "tts:$gen"
                    activeClipMediaId = mediaId
                    lastLoadedAudioFile = savedFile
                    lastLoadedUtteranceIndex = activeUtteranceIndex
                    val clip = MediaItem.Builder().setMediaId(mediaId).setUri(Uri.fromFile(savedFile)).build()
                    player.setMediaSource(
                        androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                            androidx.media3.datasource.FileDataSource.Factory(),
                        ).createMediaSource(clip),
                        pausedExoPositionMs,
                    )
                    player.prepare()
                    player.play()
                }
                pausedExoUtteranceIndex = -1
                _state.value = st.copy(
                    phase = ReadAloudPhase.Speaking,
                    pausedPositionMs = null,
                    errorMessage = null,
                    engineType = engineType,
                    engineLabel = resolvedEngineLabel(),
                    multiRoleActive = multiRole,
                    speechStartedAt = SystemClock.elapsedRealtime() - pausedElapsedInUtteranceMs,
                )
                if (multiRole) {
                    scheduleMultiRoleLookahead(activeUtteranceIndex)
                } else {
                    activeHttpSource()?.let { src ->
                        for (lookahead in (activeUtteranceIndex + 1)..minOf(activeUtteranceIndex + HTTP_PREFETCH_COUNT, utterances.lastIndex)) {
                            scheduleHttpPrefetch(lookahead, src, rate)
                        }
                    }
                }
                maybePrefetchNextChapter()
                return@launch
            }
            if (st.pausedPositionMs != null) keepCursor(st)
            beginSpeakingCurrentUtterance()
        }
    }

    override fun togglePlayPause() {
        when (_state.value.phase) {
            ReadAloudPhase.Speaking, ReadAloudPhase.Loading -> pause()
            ReadAloudPhase.Paused, ReadAloudPhase.Error -> resume()
            ReadAloudPhase.Idle -> Unit
        }
    }

    override fun stop() {
        mainScope.launch {
            historyJob?.cancel()
            // Also invalidate a pending cold restore or voice preview before other media starts.
            if (currentBook == null && !session.contains("book")) {
                stopPreview()
                return@launch
            }
            stopInternal()
        }
    }

    fun previousParagraph() {
        mainScope.launch {
            if (!_state.value.isActive || utterances.isEmpty()) return@launch
            val curPara = utterances.getOrNull(activeUtteranceIndex)?.paraIndex ?: -1
            val prevIdx = utterances.indexOfLast { it.index < activeUtteranceIndex && it.paraIndex < curPara }
            if (prevIdx >= 0) {
                pausedExoUtteranceIndex = -1
                pausedExoAudioFile = null
                pausedExoPositionMs = 0L
                activeUtteranceIndex = utterances.indexOfFirst { it.paraIndex == utterances[prevIdx].paraIndex }
                beginSpeakingCurrentUtterance()
            } else {
                previousChapter()
            }
        }
    }

    fun nextParagraph() {
        mainScope.launch {
            if (!_state.value.isActive || utterances.isEmpty()) return@launch
            val curPara = utterances.getOrNull(activeUtteranceIndex)?.paraIndex ?: -1
            val nextIdx = utterances.indexOfFirst { it.index > activeUtteranceIndex && it.paraIndex > curPara }
            if (nextIdx >= 0) {
                pausedExoUtteranceIndex = -1
                pausedExoAudioFile = null
                pausedExoPositionMs = 0L
                activeUtteranceIndex = nextIdx
                beginSpeakingCurrentUtterance()
            } else {
                nextChapter()
            }
        }
    }

    override fun previousChapter() {
        mainScope.launch {
            if (!_state.value.isActive || currentChapters.isEmpty()) return@launch
            val prev = findReadableNeighborIndex(activeChapterIndex, -1) ?: return@launch
            loadAndSpeakChapter(prev)
        }
    }

    override fun nextChapter() {
        mainScope.launch {
            if (!_state.value.isActive || currentChapters.isEmpty()) return@launch
            val next = findReadableNeighborIndex(activeChapterIndex, 1) ?: return@launch
            loadAndSpeakChapter(next)
        }
    }

    /** Re-applies changed engine/voice/speed/pitch immediately if currently speaking. */
    fun applySettingsChanged(requeueAudio: Boolean = true, speedOnly: Boolean = false) {
        mainScope.launch {
            val st = _state.value
            val updatedLabel = resolvedEngineLabel()
            val updatedType = resolvedEngineType()
            val rate = bookManager.readerSettings.value.ttsSpeechRate.coerceIn(0.5f, 3.0f)
            val timeline = NarrationTimeline(st.textLength, rate)
            val source = if (updatedType == TtsEngineType.Http) activeHttpSource() else null
            val localSpeedOnly = !st.multiRoleActive && speedOnly && updatedType == TtsEngineType.Http &&
                (source == null || !sourceUsesSpeakSpeed(source))

            val adjustedStartAt = if (st.phase == ReadAloudPhase.Speaking && st.paraIndex >= 0) {
                val curOffset = st.timeline.offsetAt(st.positionMs())
                val deltaFromUtteranceStart = (timeline.timeAt(curOffset) - timeline.timeAt(st.charOffset)).coerceAtLeast(0L)
                SystemClock.elapsedRealtime() - deltaFromUtteranceStart
            } else {
                st.speechStartedAt
            }

            _state.value = st.copy(
                engineType = updatedType,
                engineLabel = updatedLabel,
                speechRate = rate,
                speechStartedAt = adjustedStartAt,
                pausedPositionMs = st.pausedPositionMs?.let { timeline.timeAt(st.timeline.offsetAt(it)) },
            )
            if (!st.isActive) return@launch

            if (localSpeedOnly) {
                exoPlayer?.let { player ->
                    player.playbackParameters = PlaybackParameters(rate)
                }
                return@launch
            }

            clearPrefetch()
            if (st.isSpeaking && requeueAudio && utterances.isNotEmpty()) {
                keepCursor(st)
                beginSpeakingCurrentUtterance()
            } else if (updatedType == TtsEngineType.Http) {
                exoPlayer?.let { player ->
                    val playbackRate = if (source != null && sourceUsesSpeakSpeed(source)) 1.0f else rate
                    player.playbackParameters = PlaybackParameters(playbackRate)
                }
            }
        }
    }

    suspend fun querySystemEngines(): List<SystemTtsEngineInfo> = withContext(Dispatchers.Main.immediate) {
        val result = CompletableDeferred<List<SystemTtsEngineInfo>>()
        var temp: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val list = if (status == TextToSpeech.SUCCESS) {
                runCatching {
                    temp?.engines.orEmpty().map { SystemTtsEngineInfo(it.name, it.label.ifBlank { it.name }) }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            runCatching { temp?.shutdown() }
            result.complete(list)
        }
        temp = runCatching { TextToSpeech(appContext, listener) }.getOrNull()
        if (temp == null) return@withContext emptyList()
        withTimeoutOrNull(4_000L) { result.await() } ?: run {
            runCatching { temp.shutdown() }
            emptyList()
        }
    }

    suspend fun querySystemVoices(enginePkg: String): List<SystemTtsVoiceInfo> = withContext(Dispatchers.Main.immediate) {
        val ready = ensureSystemTts(enginePkg)
        if (!ready) return@withContext emptyList()
        val voices = cachedVoices.orEmpty()
        val defaultLang = Locale.getDefault().language
        voices
            .mapNotNull { v ->
                runCatching {
                    val shortName = v.name?.trim().orEmpty()
                    if (shortName.isEmpty()) return@mapNotNull null
                    val locale = v.locale
                    if (v.isNetworkConnectionRequired && locale == null) return@mapNotNull null
                    val localeDisplay = locale?.getDisplayName(Locale.getDefault()).orEmpty()
                    SystemTtsVoiceInfo(
                        name = shortName,
                        displayName = if (localeDisplay.isNotBlank()) "$localeDisplay ($shortName)" else shortName,
                        localeTag = locale?.toLanguageTag().orEmpty(),
                        isNetwork = v.isNetworkConnectionRequired,
                    )
                }.getOrNull()
            }
            .distinctBy { it.name }
            .sortedWith(
                compareByDescending<SystemTtsVoiceInfo> { it.localeTag.startsWith("zh", ignoreCase = true) }
                    .thenByDescending { it.localeTag.startsWith(defaultLang, ignoreCase = true) }
                    .thenBy { it.isNetwork }
                    .thenBy { it.displayName },
            )
    }

    /** Plays a short sample using System TTS so the user can audition an engine/voice in Settings. */
    suspend fun previewSystemTts(sampleText: String, enginePkg: String, voiceName: String): Result<Unit> =
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                stopPreview()
                onPreview()
                val preview = previewGeneration
                val initDone = CompletableDeferred<Boolean>()
                var tts: TextToSpeech? = null
                val listener = TextToSpeech.OnInitListener { status ->
                    initDone.complete(status == TextToSpeech.SUCCESS)
                }
                tts = if (enginePkg.isBlank()) TextToSpeech(appContext, listener)
                else TextToSpeech(appContext, listener, enginePkg)
                previewTts = tts
                val ok = withTimeoutOrNull(5_000L) { initDone.await() } == true
                if (!ok || preview != previewGeneration) error("TTS init failed")
                if (voiceName.isNotBlank()) {
                    runCatching { tts.voices?.firstOrNull { it.name == voiceName } }
                        .getOrNull()
                        ?.let { tts.voice = it }
                }
                val settings = bookManager.readerSettings.value
                tts.setSpeechRate(settings.ttsSpeechRate.coerceIn(0.5f, 3.0f))
                tts.setPitch(settings.ttsPitch.coerceIn(0.5f, 2.0f))
                val res = tts.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, "preview-${System.currentTimeMillis()}")
                if (res != TextToSpeech.SUCCESS) error("TTS speak failed")
            }
        }

    /** Synthesizes and plays a short sample using a specific [HttpTtsSource] (and optional [speaker]) to validate it. */
    suspend fun previewHttpTts(
        source: HttpTtsSource,
        sampleText: String,
        speaker: HttpTtsSpeaker? = null,
    ): Result<Unit> =
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                stopPreview()
                onPreview()
                val preview = previewGeneration
                val settings = bookManager.readerSettings.value
                val audio = HttpTtsSynthesizer.synthesize(
                    source = source,
                    text = sampleText,
                    rateMultiplier = settings.ttsSpeechRate,
                    speakerOverride = speaker,
                )
                val outFile = withContext(Dispatchers.IO) {
                    val f = File(ttsCacheDir, "preview_${source.id}.audio")
                    f.writeBytes(audio.bytes)
                    f
                }
                if (preview != previewGeneration) return@runCatching
                val player = ExoPlayer.Builder(appContext)
                    .setAudioAttributes(
                        Media3AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                            .build(),
                        false,
                    )
                    .build()
                previewPlayer = player
                val playbackRate = if (sourceUsesSpeakSpeed(source)) 1.0f else settings.ttsSpeechRate.coerceIn(0.5f, 3.0f)
                player.playbackParameters = PlaybackParameters(playbackRate)
                player.addListener(
                    object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) {
                                player.release()
                                if (previewPlayer === player) previewPlayer = null
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            player.release()
                            if (previewPlayer === player) previewPlayer = null
                        }
                    },
                )
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(outFile)))
                player.prepare()
                player.play()
            }
        }

    fun stopPreview() {
        previewGeneration++
        runCatching { previewPlayer?.release() }
        previewPlayer = null
        runCatching {
            previewTts?.stop()
            previewTts?.shutdown()
        }
        previewTts = null
    }

    private fun beginSpeakingCurrentUtterance() {
        val book = currentBook ?: return
        val utterance = chunkAt(activeUtteranceIndex) ?: run {
            onChapterFinished()
            return
        }
        stopPreview()
        pausedByTransientFocusLoss = false
        val gen = generation.incrementAndGet()
        playJob?.cancel()
        stopSystemTtsSpeaking()
        exoPlayer?.pause()

        val engineType = resolvedEngineType()
        val label = resolvedEngineLabel()
        val chTitle = _state.value.chapterTitle
        val multiRole = isMultiRoleActive()

        _state.value = _state.value.copy(
            phase = ReadAloudPhase.Loading, pausedPositionMs = null, chapterFinished = false,
            bookUrl = book.bookUrl,
            bookName = book.name,
            chapterIndex = activeChapterIndex,
            chapterTitle = chTitle,
            totalChapters = currentChapters.size,
            utteranceIndex = activeUtteranceIndex,
            totalUtterances = utterances.size,
            paraIndex = utterance.paraIndex,
            charOffset = utterance.charOffset,
            spokenText = utterance.text,
            engineType = engineType,
            engineLabel = label,
            errorMessage = null,
            multiRoleActive = multiRole,
            currentSpeaker = if (multiRole) resolvedSpeakerName(activeUtteranceIndex) else null,
        )
        persistProgress(book, activeChapterIndex, chTitle, utterance.charOffset)
        if (multiRole) ensureRoleAnalysisRunning(activeUtteranceIndex)
        maybePrefetchNextChapter()

        playJob = mainScope.launch {
            val player = sharedPlayer.first { it != null } ?: return@launch
            if (gen != generation.get()) return@launch
            player.setAudioAttributes(Media3AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
            if (!requestAudioFocus()) {
                pause()
                return@launch
            }
            registerNoisyReceiver()
            if (multiRole) {
                runMultiRoleTts(gen, activeUtteranceIndex)
            } else {
                when (engineType) {
                    TtsEngineType.System -> runSystemTts(gen, activeUtteranceIndex)
                    TtsEngineType.Http -> runHttpTts(gen, activeUtteranceIndex)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // System TTS backend
    // -------------------------------------------------------------------------

    private suspend fun runSystemTts(gen: Long, startIdx: Int) {
        val settings = bookManager.readerSettings.value
        val ready = ensureSystemTts(settings.ttsSystemEnginePkg)
        if (generation.get() != gen) return
        if (!ready) {
            failPlayback("System TTS unavailable")
            return
        }
        val tts = systemTts ?: run {
            failPlayback("System TTS unavailable")
            return
        }
        applySystemTtsParams(tts, settings.ttsSystemVoiceName, settings.ttsSpeechRate, settings.ttsPitch)
        queuedUpToIndex = startIdx - 1
        enqueueSystemUtterance(tts, gen, startIdx, flush = true)
        if (generation.get() == gen && startIdx + 1 < utterances.size) {
            enqueueSystemUtterance(tts, gen, startIdx + 1, flush = false)
        }
    }

    private fun enqueueSystemUtterance(tts: TextToSpeech, gen: Long, idx: Int, flush: Boolean) {
        val u = chunkAt(idx) ?: return
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = "g$gen:$idx"
        val res = tts.speak(u.text, mode, null, utteranceId)
        if (res == TextToSpeech.SUCCESS) {
            queuedUpToIndex = maxOf(queuedUpToIndex, idx)
        } else {
            failPlayback("System TTS error ($res)")
        }
    }

    private suspend fun ensureSystemTts(requestedPkg: String): Boolean {
        val existing = systemTts
        val existingDeferred = systemTtsReady
        if (existing != null && existingDeferred != null && systemTtsEnginePkg == requestedPkg) {
            return existingDeferred.await()
        }
        shutdownSystemTts()
        systemTtsEnginePkg = requestedPkg
        val deferred = CompletableDeferred<Boolean>()
        systemTtsReady = deferred
        val listener = TextToSpeech.OnInitListener { status ->
            mainScope.launch {
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    cachedVoices = runCatching { systemTts?.voices?.toList() }.getOrNull()
                    cachedDefaultVoice = runCatching { systemTts?.defaultVoice }.getOrNull()
                    systemTts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    systemTts?.setOnUtteranceProgressListener(systemUtteranceListener)
                }
                deferred.complete(ok)
            }
        }
        systemTts = runCatching {
            if (requestedPkg.isBlank()) TextToSpeech(appContext, listener)
            else TextToSpeech(appContext, listener, requestedPkg)
        }.getOrNull()
        if (systemTts == null) {
            deferred.complete(false)
            return false
        }
        return withTimeoutOrNull(6_000L) { deferred.await() } ?: false
    }

    private fun applySystemTtsParams(tts: TextToSpeech, voiceName: String, rate: Float, pitch: Float) {
        val clampedRate = rate.coerceIn(0.5f, 3.0f)
        val clampedPitch = pitch.coerceIn(0.5f, 2.0f)
        if (lastAppliedVoiceName != voiceName) {
            lastAppliedVoiceName = voiceName
            if (voiceName.isNotBlank()) {
                val match = cachedVoices?.firstOrNull { it.name == voiceName }
                if (match != null) {
                    runCatching { tts.voice = match }
                }
            } else {
                cachedDefaultVoice?.let { runCatching { tts.voice = it } }
            }
        }
        if (lastAppliedRate != clampedRate) {
            lastAppliedRate = clampedRate
            tts.setSpeechRate(clampedRate)
        }
        if (lastAppliedPitch != clampedPitch) {
            lastAppliedPitch = clampedPitch
            tts.setPitch(clampedPitch)
        }
    }

    private val systemUtteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val (gen, idx) = parseUtteranceId(utteranceId) ?: return
            mainScope.launch {
                if (generation.get() != gen) return@launch
                activeUtteranceIndex = idx
                val u = chunkAt(idx) ?: return@launch
                val book = currentBook
                _state.value = _state.value.copy(
                    phase = ReadAloudPhase.Speaking, speechStartedAt = SystemClock.elapsedRealtime(),
                    utteranceIndex = idx,
                    paraIndex = u.paraIndex,
                    charOffset = u.charOffset,
                    spokenText = u.text,
                    errorMessage = null,
                )
                if (book != null) {
                    persistProgress(book, activeChapterIndex, _state.value.chapterTitle, u.charOffset)
                }
                maybePrefetchNextChapter()
                // Keep 1 lookahead utterance queued inside Android TTS for zero gap.
                val tts = systemTts
                if (tts != null && queuedUpToIndex < idx + 1 && idx + 1 < utterances.size) {
                    enqueueSystemUtterance(tts, gen, idx + 1, flush = false)
                }
            }
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId != null && utteranceId.startsWith("synth:")) {
                pendingFileSynths.remove(utteranceId)?.complete(true)
                return
            }
            val (gen, idx) = parseUtteranceId(utteranceId) ?: return
            mainScope.launch {
                if (generation.get() != gen) return@launch
                if (idx >= utterances.lastIndex) {
                    onChapterFinished()
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            onError(utteranceId, -1)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId != null && utteranceId.startsWith("synth:")) {
                pendingFileSynths.remove(utteranceId)?.complete(false)
                return
            }
            val (gen, _) = parseUtteranceId(utteranceId) ?: return
            mainScope.launch {
                if (generation.get() != gen) return@launch
                failPlayback("System TTS error ($errorCode)")
            }
        }
    }

    private fun stopSystemTtsSpeaking() {
        runCatching { systemTts?.stop() }
    }

    private fun shutdownSystemTts() {
        runCatching {
            systemTts?.stop()
            systemTts?.shutdown()
        }
        systemTts = null
        systemTtsReady = null
        cachedVoices = null
        cachedDefaultVoice = null
        lastAppliedVoiceName = ""
        lastAppliedRate = -1f
        lastAppliedPitch = -1f
        queuedUpToIndex = -1
    }

    // -------------------------------------------------------------------------
    // Multi-role TTS backend (Unified HTTP + System synthesizeToFile -> ExoPlayer)
    // -------------------------------------------------------------------------

    private suspend fun runMultiRoleTts(gen: Long, idx: Int) {
        val u = chunkAt(idx) ?: return
        // Zero-wait for narration; bounded grace wait for dialogue so playback never stalls on slow networks.
        if (u.kind == SegmentKind.Dialogue && u.index !in llmAssignedIndices) {
            withTimeoutOrNull(1_600L) { firstWindowReady.await() }
            if (generation.get() != gen) return
        }
        val settings = bookManager.readerSettings.value
        val rate = settings.ttsSpeechRate.coerceIn(0.5f, 3.0f)
        val pitch = settings.ttsPitch.coerceIn(0.5f, 2.0f)
        val resolved = resolveEffectiveVoice(idx)
        activeUtteranceVoice = resolved

        val audioFile = try {
            scheduleMultiRolePrefetch(idx, rate, pitch, resolved).await()
        } catch (e: Exception) {
            if (generation.get() != gen) return
            failPlayback(e.message ?: "Multi-role TTS failed")
            return
        }
        if (generation.get() != gen) return

        val player = sharedPlayer.value ?: return
        player.volume = 1f
        val httpSrc = resolved.httpSource
        val playbackRate = if (resolved.useSystem || (httpSrc != null && sourceUsesSpeakSpeed(httpSrc))) 1.0f else rate
        player.playbackParameters = PlaybackParameters(playbackRate)
        val mediaId = "tts:$gen"
        activeClipMediaId = mediaId
        lastLoadedAudioFile = audioFile
        lastLoadedUtteranceIndex = idx
        pausedExoUtteranceIndex = -1
        val clip = MediaItem.Builder().setMediaId(mediaId).setUri(Uri.fromFile(audioFile)).build()
        player.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
            androidx.media3.datasource.FileDataSource.Factory(),
        ).createMediaSource(clip))
        player.prepare()
        player.play()
        _state.value = _state.value.copy(
            phase = ReadAloudPhase.Speaking,
            speechStartedAt = SystemClock.elapsedRealtime(),
            errorMessage = null,
            currentSpeaker = resolvedSpeakerName(idx),
        )

        scheduleMultiRoleLookahead(idx)
    }

    private fun scheduleMultiRoleLookahead(fromIdx: Int, ignoreAnalysisRunning: Boolean = false) {
        if (!isMultiRoleActive() || utterances.isEmpty()) return
        val settings = bookManager.readerSettings.value
        val rate = settings.ttsSpeechRate.coerceIn(0.5f, 3.0f)
        val pitch = settings.ttsPitch.coerceIn(0.5f, 2.0f)
        val analysisRunning = !ignoreAnalysisRunning && roleAnalysisJob?.isActive == true
        for (lookahead in (fromIdx + 1)..minOf(fromIdx + MULTI_ROLE_PREFETCH_COUNT, utterances.lastIndex)) {
            val u = chunkAt(lookahead) ?: continue
            // While LLM role assignment is still in flight, avoid wasting synthesis on unassigned dialogue lines;
            // narration lines prefetch immediately, and dialogues prefetch as soon as their window finishes.
            if (analysisRunning && u.kind == SegmentKind.Dialogue && u.index !in llmAssignedIndices) continue
            val nextVoice = resolveEffectiveVoice(lookahead)
            scheduleMultiRolePrefetch(lookahead, rate, pitch, nextVoice)
        }
    }

    private data class EffectiveVoice(
        val useSystem: Boolean,
        val httpSource: HttpTtsSource? = null,
        val httpSpeaker: HttpTtsSpeaker? = null,
        val httpEmotion: HttpTtsEmotion? = null,
        val systemEnginePkg: String = "",
        val systemVoiceName: String = "",
    )

    private val chapterDynamicVoices = HashMap<String, VoiceRef>()

    private fun resolveEffectiveVoice(idx: Int): EffectiveVoice = resolveEffectiveVoiceForUtterance(
        idx = idx,
        allUtterances = utterances,
        assignments = chapterAssignments,
        dynamicCache = chapterDynamicVoices,
    )

    private fun resolveEffectiveVoiceForUtterance(
        idx: Int,
        allUtterances: List<ReadAloudUtterance>,
        assignments: Map<Int, ScriptLineRole>,
        dynamicCache: MutableMap<String, VoiceRef>,
    ): EffectiveVoice {
        val u = if (allUtterances === utterances) chunkAt(idx) else allUtterances.getOrNull(idx)
        val role = u?.let { assignments[it.index] }
        val pool = bookManager.multiRoleStore.voicePool.value
        val cast = bookManager.multiRoleStore.castFor(bookKey)
        val speakerName = role?.speaker
        val currentChar = speakerName?.let { cast.findByNameOrAlias(it) }
        val ref: VoiceRef? = when {
            u == null || u.kind == SegmentKind.Narration || speakerName.isNullOrBlank() -> pool.narrator
            currentChar?.pinnedVoice != null -> currentChar.pinnedVoice
            else -> {
                val canonicalKey = currentChar?.name ?: speakerName
                dynamicCache[canonicalKey] ?: run {
                    // Avoid colliding with the voices already chosen for earlier speakers in the same scene
                    // as well as any user-pinned voices nearby.
                    val avoid = buildSet {
                        for (neighbor in (idx - 3)..(idx + 2)) {
                            if (neighbor == idx) continue
                            val nU = allUtterances.getOrNull(neighbor) ?: continue
                            if (nU.kind != SegmentKind.Dialogue) continue
                            val nSp = assignments[nU.index]?.speaker ?: continue
                            val nChar = cast.findByNameOrAlias(nSp)
                            val nCanonical = nChar?.name ?: nSp
                            if (nCanonical == canonicalKey) continue
                            val pinned = nChar?.pinnedVoice
                            val dynamic = dynamicCache[nCanonical]
                            when {
                                pinned != null -> add(pinned.storageKey)
                                dynamic != null -> add(dynamic.storageKey)
                                neighbor < idx -> nChar?.autoVoiceKey?.let(::add)
                            }
                        }
                    }
                    val chosen = bookManager.multiRoleStore.resolveVoiceForSegment(
                        kind = u.kind,
                        speakerName = speakerName,
                        bookKey = bookKey,
                        pool = pool,
                        avoidVoiceKeys = avoid,
                    )
                    if (chosen != null && currentChar?.tier == RoleTier.Main) {
                        dynamicCache[canonicalKey] = chosen
                    }
                    chosen
                }
            }
        }
        val settings = bookManager.readerSettings.value
        if (ref != null) {
            if (ref.engineType == TtsEngineType.Http) {
                val src = ref.httpSourceId?.let { bookManager.httpTtsStore.get(it) }
                val speaker = when {
                    src == null -> null
                    !ref.httpToneId.isNullOrBlank() -> src.speakers.firstOrNull { it.toneID == ref.httpToneId }
                    else -> src.activeSpeaker()
                }
                if (src != null && (ref.httpToneId.isNullOrBlank() || speaker != null)) {
                    val emotion = role?.emotion?.takeIf { it.isNotBlank() }?.let { emo ->
                        src.emotions.firstOrNull { it.emotionName == emo || it.emotionTag.equals(emo, ignoreCase = true) }
                    } ?: src.activeEmotion()
                    return EffectiveVoice(
                        useSystem = false,
                        httpSource = src,
                        httpSpeaker = speaker,
                        httpEmotion = emotion,
                    )
                }
                // Deleted HTTP source or removed voice switches directly to System Default.
                return EffectiveVoice(
                    useSystem = true,
                    systemEnginePkg = settings.ttsSystemEnginePkg,
                    systemVoiceName = settings.ttsSystemVoiceName,
                )
            } else {
                return EffectiveVoice(
                    useSystem = true,
                    systemEnginePkg = ref.systemEnginePkg.ifBlank { settings.ttsSystemEnginePkg },
                    systemVoiceName = ref.systemVoiceName.ifBlank { settings.ttsSystemVoiceName },
                )
            }
        }
        // Fallback to active default TTS engine.
        val defaultSrc = if (resolvedEngineType() == TtsEngineType.Http) activeHttpSource() else null
        return if (defaultSrc != null) {
            val emotion = role?.emotion?.takeIf { it.isNotBlank() }?.let { emo ->
                defaultSrc.emotions.firstOrNull { it.emotionName == emo || it.emotionTag.equals(emo, ignoreCase = true) }
            } ?: defaultSrc.activeEmotion()
            EffectiveVoice(
                useSystem = false,
                httpSource = defaultSrc,
                httpSpeaker = defaultSrc.activeSpeaker(),
                httpEmotion = emotion,
            )
        } else {
            EffectiveVoice(
                useSystem = true,
                systemEnginePkg = settings.ttsSystemEnginePkg,
                systemVoiceName = settings.ttsSystemVoiceName,
            )
        }
    }

    private suspend fun synthesizeMultiRoleClipToCache(
        voice: EffectiveVoice,
        text: String,
        rate: Float,
        pitch: Float,
    ): File {
        if (!voice.useSystem && voice.httpSource != null) {
            val source = voice.httpSource
            val stateSig = io.github.marckuku.listentime.core.book.store.SourceStateStore.stateSignature(source.getKey())
            val cacheVer = io.github.marckuku.listentime.core.book.engine.BookMemoryCache.version
            val cacheKey = sha256(
                "mr:http|${source.id}|${source.url}|${voice.httpSpeaker?.toneID}|${voice.httpEmotion?.emotionTag}|" +
                    "$stateSig|$cacheVer|${if (sourceUsesSpeakSpeed(source)) rate else 1f}|$text",
            )
            val cachedFile = File(ttsCacheDir, "$cacheKey.audio")
            if (cachedFile.exists() && cachedFile.length() > 0L) {
                cachedFile.setLastModified(System.currentTimeMillis())
                return cachedFile
            }
            var lastErr: Exception? = null
            for (attempt in 0 until 2) {
                try {
                    val res = HttpTtsSynthesizer.synthesize(
                        source = source,
                        text = text,
                        rateMultiplier = rate,
                        speakerOverride = voice.httpSpeaker,
                        emotionOverride = voice.httpEmotion,
                    )
                    val tmp = File(ttsCacheDir, "$cacheKey.tmp")
                    tmp.writeBytes(res.bytes)
                    if (!tmp.renameTo(cachedFile)) {
                        cachedFile.writeBytes(res.bytes)
                        tmp.delete()
                    }
                    trimTtsCacheIfNeeded()
                    return cachedFile
                } catch (e: Exception) {
                    lastErr = e
                    if (attempt == 0) delay(400L)
                }
            }
            throw lastErr ?: IllegalStateException("HTTP TTS synthesis failed")
        } else {
            val cacheKey = sha256("mr:sys|${voice.systemEnginePkg}|${voice.systemVoiceName}|$rate|$pitch|$text")
            val cachedFile = File(ttsCacheDir, "$cacheKey.wav")
            if (cachedFile.exists() && cachedFile.length() > 44L) {
                cachedFile.setLastModified(System.currentTimeMillis())
                return cachedFile
            }
            synthesizeSystemToFile(voice.systemEnginePkg, voice.systemVoiceName, text, rate, pitch, cachedFile)
            trimTtsCacheIfNeeded()
            return cachedFile
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun scheduleMultiRolePrefetch(
        idx: Int,
        rate: Float,
        pitch: Float,
        voice: EffectiveVoice,
    ): Deferred<File> {
        prefetchMap[idx]?.let { existing ->
            val completedOk = existing.isCompleted && !existing.isCancelled && existing.getCompletionExceptionOrNull() == null
            if ((existing.isActive || completedOk) && prefetchedVoiceMap[idx] == voice) return existing
            existing.cancel()
        }
        prefetchedVoiceMap[idx] = voice
        val text = chunkAt(idx)?.text.orEmpty()
        val job = mainScope.async(Dispatchers.IO) {
            synthesizeMultiRoleClipToCache(voice, text, rate, pitch)
        }
        prefetchMap[idx] = job
        return job
    }

    private suspend fun synthesizeSystemToFile(
        enginePkg: String,
        voiceName: String,
        text: String,
        rate: Float,
        pitch: Float,
        targetFile: File,
    ) {
        systemSynthMutex.withLock {
            val synthId = "synth:${synthCounter.incrementAndGet()}"
            val done = CompletableDeferred<Boolean>()
            pendingFileSynths[synthId] = done
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp.wav")
            try {
                val started = withContext(Dispatchers.Main.immediate) {
                    val ready = ensureSystemTts(enginePkg)
                    val tts = if (ready) systemTts else null
                    if (tts == null) return@withContext false
                    applySystemTtsParams(tts, voiceName, rate, pitch)
                    tts.synthesizeToFile(text, null, tmpFile, synthId) == TextToSpeech.SUCCESS
                }
                if (!started) error("System TTS synthesizeToFile failed")
                val ok = withTimeoutOrNull(25_000L) { done.await() } == true
                if (!ok || !tmpFile.exists() || tmpFile.length() <= 0L) {
                    error("System TTS audio output empty")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            } finally {
                pendingFileSynths.remove(synthId)
                tmpFile.delete()
            }
        }
    }

    // -------------------------------------------------------------------------
    // HTTP TTS backend (AnalyzeUrl + prefetch cache + ExoPlayer)
    // -------------------------------------------------------------------------

    private suspend fun runHttpTts(gen: Long, idx: Int) {
        val source = activeHttpSource()
        if (source == null) {
            failPlayback("No HTTP TTS source selected")
            return
        }
        val settings = bookManager.readerSettings.value
        val rate = settings.ttsSpeechRate.coerceIn(0.5f, 3.0f)

        val audioFile = try {
            val deferred = scheduleHttpPrefetch(idx, source, rate)
            deferred.await()
        } catch (e: Exception) {
            if (generation.get() != gen) return
            failPlayback(e.message ?: "HTTP TTS failed")
            return
        }

        if (generation.get() != gen) return

        val player = sharedPlayer.value ?: return
        player.volume = 1f
        val playbackRate = if (sourceUsesSpeakSpeed(source)) 1.0f else rate
        player.playbackParameters = PlaybackParameters(playbackRate)
        val mediaId = "tts:$gen"
        activeClipMediaId = mediaId
        lastLoadedAudioFile = audioFile
        lastLoadedUtteranceIndex = idx
        pausedExoUtteranceIndex = -1
        val clip = MediaItem.Builder().setMediaId(mediaId).setUri(Uri.fromFile(audioFile)).build()
        player.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
            androidx.media3.datasource.FileDataSource.Factory(),
        ).createMediaSource(clip))
        player.prepare()
        player.play()
        _state.value = _state.value.copy(phase = ReadAloudPhase.Speaking, speechStartedAt = SystemClock.elapsedRealtime(), errorMessage = null)

        // Prefetch next 2 utterances only after current audio has succeeded and started playing.
        for (lookahead in (idx + 1)..minOf(idx + HTTP_PREFETCH_COUNT, utterances.lastIndex)) {
            scheduleHttpPrefetch(lookahead, source, rate)
        }
    }

    private suspend fun synthesizeHttpClipToCache(
        source: HttpTtsSource,
        text: String,
        rate: Float,
    ): File {
        val stateSig = io.github.marckuku.listentime.core.book.store.SourceStateStore.stateSignature(source.getKey())
        val cacheVer = io.github.marckuku.listentime.core.book.engine.BookMemoryCache.version
        val cacheKey = sha256("${source.id}|${source.url}|${source.header}|${source.speed}|$stateSig|$cacheVer|${if (sourceUsesSpeakSpeed(source)) rate else 1f}|$text")
        val cachedFile = File(ttsCacheDir, "$cacheKey.audio")
        if (cachedFile.exists() && cachedFile.length() > 0L) {
            cachedFile.setLastModified(System.currentTimeMillis())
            return cachedFile
        }
        var lastErr: Exception? = null
        for (attempt in 0 until 2) {
            try {
                val res = HttpTtsSynthesizer.synthesize(source, text, rate)
                val tmp = File(ttsCacheDir, "$cacheKey.tmp")
                tmp.writeBytes(res.bytes)
                if (!tmp.renameTo(cachedFile)) {
                    cachedFile.writeBytes(res.bytes)
                    tmp.delete()
                }
                trimTtsCacheIfNeeded()
                return cachedFile
            } catch (e: Exception) {
                lastErr = e
                if (attempt == 0) delay(400L)
            }
        }
        throw lastErr ?: IllegalStateException("HTTP TTS synthesis failed")
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun scheduleHttpPrefetch(idx: Int, source: HttpTtsSource, rate: Float): Deferred<File> {
        prefetchMap[idx]?.let { existing ->
            val completedOk = existing.isCompleted && !existing.isCancelled && existing.getCompletionExceptionOrNull() == null
            if (existing.isActive || completedOk) return existing
        }
        val text = chunkAt(idx)?.text.orEmpty()
        val job = mainScope.async(Dispatchers.IO) {
            synthesizeHttpClipToCache(source, text, rate)
        }
        prefetchMap[idx] = job
        return job
    }

    private val clipListener = object : Player.Listener {
        private fun current() = state.value.isSpeaking &&
            activeClipMediaId != null &&
            exoPlayer?.currentMediaItem?.mediaId == activeClipMediaId

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED || !current()) return
            if (activeUtteranceIndex < utterances.lastIndex) {
                activeUtteranceIndex++
                beginSpeakingCurrentUtterance()
            } else onChapterFinished()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (current()) failPlayback(error.message.orEmpty())
        }
    }

    private fun cancelPendingPrefetch() {
        val iterator = prefetchMap.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.value.isCompleted) {
                entry.value.cancel()
                prefetchedVoiceMap.remove(entry.key)
                iterator.remove()
            }
        }
    }

    private fun clearPrefetch() {
        prefetchMap.values.forEach { it.cancel() }
        prefetchMap.clear()
        prefetchedVoiceMap.clear()
        pausedExoUtteranceIndex = -1
        pausedExoAudioFile = null
        pausedExoPositionMs = 0L
    }

    private fun trimTtsCacheIfNeeded() {
        val files = ttsCacheDir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_TTS_CACHE_BYTES) return
        val sorted = files.sortedBy { it.lastModified() }
        for (f in sorted) {
            if (total <= MAX_TTS_CACHE_BYTES * 3 / 4) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    // -------------------------------------------------------------------------
    // Chapter transitions & lifecycle helpers
    // -------------------------------------------------------------------------

    private fun onChapterFinished() {
        _state.value = state.value.copy(chapterFinished = true)
        if (sleepTimer.consumeEpisodeEnd() || !bookManager.readerSettings.value.ttsAutoNextChapter) {
            pause()
            _state.value = state.value.copy(chapterFinished = true, pausedPositionMs = state.value.timeline.durationMs)
            return
        }
        val nextIdx = findReadableNeighborIndex(activeChapterIndex, 1)
        if (nextIdx == null) {
            stop()
            return
        }
        loadAndSpeakChapter(nextIdx)
    }

    private fun loadAndSpeakChapter(targetChapterIndex: Int, offset: Int = 0) {
        val book = currentBook ?: return
        val chapter = currentChapters.getOrNull(targetChapterIndex) ?: return
        savePosition()
        val gen = generation.incrementAndGet()
        playJob?.cancel()
        stopSystemTtsSpeaking()
        exoPlayer?.pause()
        clearPrefetch()

        utterances = emptyList()
        activeChapterIndex = targetChapterIndex
        activeUtteranceIndex = 0
        _state.value = _state.value.copy(
            phase = ReadAloudPhase.Loading, pausedPositionMs = null, chapterFinished = false,
            chapterIndex = targetChapterIndex,
            processed = null, paragraphs = emptyList(), textLength = 0, spokenText = "", utteranceIndex = 0, totalUtterances = 0,
            chapterTitle = chapter.title,
            paraIndex = -1,
            charOffset = offset,
            errorMessage = null,
        )

        playJob = mainScope.launch {
            val cached = withContext(Dispatchers.IO) { bookManager.readCachedChapterContent(book.bookUrl, chapter) }
            val bodyResult = if (cached != null) {
                Result.success(cached)
            } else {
                bookManager.loadChapterContent(book, chapter, currentChapters, forceRefresh = false)
            }
            if (generation.get() != gen) return@launch
            bodyResult.onSuccess { text ->
                val content = processCurrent(book, chapter, text)
                if (generation.get() != gen) return@launch
                setText(content)
                if (utterances.isEmpty()) {
                    onChapterFinished()
                } else {
                    if (offset <= 0) activeUtteranceIndex = 0 else selectOffset(content.displayOffset(offset))
                    beginSpeakingCurrentUtterance()
                }
            }.onFailure { err ->
                failPlayback(err.message ?: "Chapter load failed")
            }
        }
    }

    private fun maybePrefetchNextChapter() {
        val book = currentBook ?: return
        if (!bookManager.readerSettings.value.ttsAutoNextChapter) return
        val multiRole = isMultiRoleActive()
        val threshold = if (multiRole) {
            minOf((utterances.size * 0.6f).toInt(), (utterances.size - 15).coerceAtLeast(0))
        } else {
            minOf((utterances.size * 0.75f).toInt(), (utterances.size - 6).coerceAtLeast(0))
        }
        if (utterances.isEmpty() || activeUtteranceIndex < threshold) return
        val nextIdx = findReadableNeighborIndex(activeChapterIndex, 1) ?: return
        val nextCh = currentChapters.getOrNull(nextIdx) ?: return
        val targetBookKey = bookKey
        val settings = bookManager.readerSettings.value
        val rate = settings.ttsSpeechRate.coerceIn(0.5f, 3.0f)
        val pitch = settings.ttsPitch.coerceIn(0.5f, 2.0f)
        val engineType = resolvedEngineType()
        val httpSource = if (!multiRole && engineType == TtsEngineType.Http) activeHttpSource() else null
        val targetKey = "$targetBookKey|$nextIdx|${if (multiRole) "mr" else engineType.name}|${httpSource?.id ?: 0L}|$rate|$pitch"
        if (targetKey == prewarmedTargetKey && nextChapterPrewarmJob?.isActive == true) return
        if (targetKey == prewarmedTargetKey) return
        nextChapterPrewarmJob?.cancel()
        prewarmedTargetKey = targetKey

        nextChapterPrewarmJob = mainScope.launch(Dispatchers.IO) {
            try {
                val body = bookManager.readCachedChapterContent(book.bookUrl, nextCh)
                    ?: bookManager.loadChapterContent(book, nextCh, currentChapters, forceRefresh = false).getOrNull()
                    ?: return@launch
                if (!isActive || currentBook?.bookUrl != book.bookUrl) return@launch
                val processed = processCurrent(book, nextCh, body)
                if (!multiRole) {
                    if (httpSource == null) return@launch
                    val nextUtterances = ReadAloudTextSplitter.splitChapter(processed.title, processed.text)
                    for (u in nextUtterances.take(HTTP_PREFETCH_COUNT + 1)) {
                        if (!isActive || currentBook?.bookUrl != book.bookUrl) return@launch
                        runCatching { synthesizeHttpClipToCache(httpSource, u.text, rate) }
                    }
                    return@launch
                }

                val nextHash = sha256("$targetBookKey|${processed.title}|${processed.text}")
                val nextUtterances = ReadAloudTextSplitter.splitChapterForMultiRole(processed.title, processed.text)
                if (nextUtterances.isEmpty()) return@launch

                val cachedScript = bookManager.multiRoleStore.readScript(nextHash)
                val persistedAssignments = LinkedHashMap<Int, ScriptLineRole>(cachedScript?.assignments.orEmpty())
                val allDialogueIndices = nextUtterances.filter { it.kind == SegmentKind.Dialogue }.map { it.index }
                val client = bookManager.aiClient
                val emotions = availableEmotionNames()

                var firstEnd = nextUtterances.lastIndex
                if (cachedScript?.complete != true && client != null && allDialogueIndices.isNotEmpty()) {
                    firstEnd = if (nextUtterances.size <= MultiRoleAssigner.SingleShotMaxUtterances || allDialogueIndices.size <= 20) {
                        nextUtterances.lastIndex
                    } else {
                        minOf(MultiRoleAssigner.FirstWindowSize - 1, nextUtterances.lastIndex)
                    }
                    val firstWindowDialogues = nextUtterances.subList(0, firstEnd + 1).filter { it.kind == SegmentKind.Dialogue }
                    if (firstWindowDialogues.any { it.index !in persistedAssignments }) {
                        val cast = bookManager.multiRoleStore.castFor(targetBookKey)
                        val res = MultiRoleAssigner.assignWindow(
                            client = client,
                            bookName = book.name,
                            bookIntro = book.intro,
                            utterances = nextUtterances,
                            range = 0..firstEnd,
                            existingCast = cast,
                            availableEmotions = emotions,
                            previousAssignments = HashMap(persistedAssignments),
                        ).getOrNull()
                        if (res != null && isActive && currentBook?.bookUrl == book.bookUrl) {
                            if (res.discoveredCharacters.isNotEmpty()) {
                                bookManager.multiRoleStore.mergeDiscoveredCharacters(targetBookKey, book.name, res.discoveredCharacters)
                            }
                            val mentioned = res.lineRoles.values.mapNotNull { it.speaker }
                            if (mentioned.isNotEmpty()) {
                                bookManager.multiRoleStore.ensureSpeakersRegistered(targetBookKey, book.name, mentioned)
                            }
                            for ((idx, role) in res.lineRoles) {
                                if (persistedAssignments[idx]?.manualOverride != true) {
                                    persistedAssignments[idx] = role
                                }
                            }
                            for (d in firstWindowDialogues) {
                                persistedAssignments.putIfAbsent(d.index, ScriptLineRole(segmentIndex = d.index, speaker = null))
                            }
                            bookManager.multiRoleStore.saveScript(
                                ChapterRoleScript(
                                    chapterHash = nextHash,
                                    assignments = HashMap(persistedAssignments),
                                    complete = firstEnd >= nextUtterances.lastIndex,
                                ),
                            )
                        }
                    }
                }

                // Pre-synthesize the opening utterances using resolved roles so switching chapters is seamless.
                val resolveMap = HashMap<Int, ScriptLineRole>(persistedAssignments)
                val tempDynamic = HashMap<String, VoiceRef>()
                val opening = nextUtterances.take(MULTI_ROLE_PREFETCH_COUNT + 1)
                for (u in opening) {
                    if (!isActive || currentBook?.bookUrl != book.bookUrl) return@launch
                    val voice = resolveEffectiveVoiceForUtterance(
                        idx = u.index,
                        allUtterances = nextUtterances,
                        assignments = resolveMap,
                        dynamicCache = tempDynamic,
                    )
                    runCatching { synthesizeMultiRoleClipToCache(voice, u.text, rate, pitch) }
                }

                // Continue background LLM analysis for the remaining chunks of the next chapter.
                if (cachedScript?.complete != true && client != null && firstEnd < nextUtterances.lastIndex) {
                    var tailFailed = false
                    val tailChunks = MultiRoleAssigner.buildLargeChunks(nextUtterances, firstEnd + 1, nextUtterances.lastIndex)
                    for (chunkRange in tailChunks) {
                        if (!isActive || currentBook?.bookUrl != book.bookUrl) return@launch
                        val chunkDialogues = nextUtterances
                            .subList(chunkRange.first, chunkRange.last + 1)
                            .filter { it.kind == SegmentKind.Dialogue }
                        if (chunkDialogues.isEmpty() || chunkDialogues.all { it.index in persistedAssignments }) continue
                        val cast = bookManager.multiRoleStore.castFor(targetBookKey)
                        val res = MultiRoleAssigner.assignWindow(
                            client = client,
                            bookName = book.name,
                            bookIntro = book.intro,
                            utterances = nextUtterances,
                            range = chunkRange,
                            existingCast = cast,
                            availableEmotions = emotions,
                            previousAssignments = HashMap(persistedAssignments),
                        ).getOrNull()
                        if (res == null) {
                            tailFailed = true
                            continue
                        }
                        if (res.discoveredCharacters.isNotEmpty()) {
                            bookManager.multiRoleStore.mergeDiscoveredCharacters(targetBookKey, book.name, res.discoveredCharacters)
                        }
                        val mentioned = res.lineRoles.values.mapNotNull { it.speaker }
                        if (mentioned.isNotEmpty()) {
                            bookManager.multiRoleStore.ensureSpeakersRegistered(targetBookKey, book.name, mentioned)
                        }
                        for ((idx, role) in res.lineRoles) {
                            if (persistedAssignments[idx]?.manualOverride != true) {
                                persistedAssignments[idx] = role
                            }
                        }
                        for (d in chunkDialogues) {
                            persistedAssignments.putIfAbsent(d.index, ScriptLineRole(segmentIndex = d.index, speaker = null))
                        }
                        bookManager.multiRoleStore.saveScript(
                            ChapterRoleScript(
                                chapterHash = nextHash,
                                assignments = HashMap(persistedAssignments),
                                complete = false,
                            ),
                        )
                    }
                    if (!tailFailed && isActive && currentBook?.bookUrl == book.bookUrl) {
                        bookManager.multiRoleStore.saveScript(
                            ChapterRoleScript(
                                chapterHash = nextHash,
                                assignments = HashMap(persistedAssignments),
                                complete = true,
                            ),
                        )
                    }
                }
            } finally {
                if (isActive && nextChapterPrewarmJob === coroutineContext[Job]) {
                    nextChapterPrewarmJob = null
                }
            }
        }
    }

    private fun persistProgress(book: Book, chapterIdx: Int, chapterTitle: String, charOffset: Int) {
        val original = sourceOffset(charOffset)
        session.edit().putInt("chapter", chapterIdx).putInt("offset", original).apply()
        bookManager.updateReadingProgress(
            bookUrl = book.bookUrl,
            chapterIndex = chapterIdx,
            chapterPos = original,
            chapterTitle = chapterTitle,
            totalChapters = currentChapters.size,
        )
    }

    private fun failPlayback(message: String) {
        savePosition()
        generation.incrementAndGet()
        playJob?.cancel()
        playJob = null
        cancelPendingPrefetch()
        stopSystemTtsSpeaking()
        exoPlayer?.pause()
        unregisterNoisyReceiver()
        abandonFocus()
        _state.value = _state.value.copy(
            phase = ReadAloudPhase.Error,
            errorMessage = message,
        )
    }

    private fun stopInternal() {
        historyJob?.cancel()
        historyJob = null
        savePosition()
        generation.incrementAndGet()
        playJob?.cancel()
        playJob = null
        roleAnalysisJob?.cancel()
        roleAnalysisJob = null
        nextChapterPrewarmJob?.cancel()
        nextChapterPrewarmJob = null
        prewarmedTargetKey = ""
        activeClipMediaId = null
        lastLoadedAudioFile = null
        lastLoadedUtteranceIndex = -1
        activeChapterHash = ""
        chapterAssignments.clear()
        llmAssignedIndices.clear()
        chapterDynamicVoices.clear()
        sleepTimer.cancel()
        seekChunk = null
        pausedByTransientFocusLoss = false
        clearPrefetch()
        exoPlayer?.let {
            it.stop()
            it.clearMediaItems()
        }
        stopPreview()
        shutdownSystemTts()
        session.edit().clear().apply()
        unregisterNoisyReceiver()
        abandonFocus()
        currentBook = null
        currentChapters = emptyList()
        utterances = emptyList()
        _state.value = ReadAloudState()
    }

    private fun findReadableNeighborIndex(fromIndex: Int, delta: Int): Int? {
        var cursor = fromIndex + delta
        while (cursor in currentChapters.indices) {
            if (!currentChapters[cursor].isVolume) return cursor
            cursor += delta
        }
        return null
    }

    private fun activeHttpSource(): HttpTtsSource? {
        val id = bookManager.readerSettings.value.ttsHttpSourceId ?: return null
        return bookManager.httpTtsSources.value.firstOrNull { it.id == id }
    }

    private fun resolvedEngineType(): TtsEngineType {
        val pref = bookManager.readerSettings.value.ttsEngineType
        return if (pref == TtsEngineType.Http && activeHttpSource() != null) TtsEngineType.Http else TtsEngineType.System
    }

    private fun resolvedEngineLabel(): String {
        val type = resolvedEngineType()
        return if (type == TtsEngineType.Http) {
            val src = activeHttpSource() ?: return ""
            val speaker = src.activeSpeaker()
            if (speaker != null) "${src.name} · ${speaker.speakerName}" else src.name
        } else {
            val voice = bookManager.readerSettings.value.ttsSystemVoiceName
            voice.ifBlank { bookManager.readerSettings.value.ttsSystemEnginePkg }
        }
    }

    private fun sourceUsesSpeakSpeed(source: HttpTtsSource): Boolean =
        source.url.contains("speakSpeed") || source.jsLib.orEmpty().contains("speakSpeed")

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
            .also { focusRequest = it }
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        focusRequest?.let { am.abandonAudioFocusRequest(it) }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.registerReceiver(appContext, noisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(noisyReceiver, filter)
        }
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        runCatching { appContext.unregisterReceiver(noisyReceiver) }
        noisyReceiverRegistered = false
    }

    private fun parseUtteranceId(id: String?): Pair<Long, Int>? {
        if (id == null || !id.startsWith("g")) return null
        val sep = id.indexOf(':')
        if (sep <= 1) return null
        val gen = id.substring(1, sep).toLongOrNull() ?: return null
        val idx = id.substring(sep + 1).toIntOrNull() ?: return null
        return gen to idx
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        private const val HTTP_PREFETCH_COUNT = 2
        private const val MULTI_ROLE_PREFETCH_COUNT = 3
        private const val MAX_TTS_CACHE_BYTES = 40L * 1024L * 1024L
    }
}
