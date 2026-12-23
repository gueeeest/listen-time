package io.github.marckuku.listentime.core.book

import io.github.marckuku.listentime.core.ai.AiSettingsStore
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.book.engine.BookHttpClient
import io.github.marckuku.listentime.core.book.engine.BookNetworkUtils
import io.github.marckuku.listentime.core.book.engine.BookRateLimiter
import io.github.marckuku.listentime.core.book.engine.DEFAULT_BOOK_USER_AGENT
import io.github.marckuku.listentime.core.book.engine.SourceJsScopeCache
import io.github.marckuku.listentime.core.book.engine.WebBook
import io.github.marckuku.listentime.core.book.model.AggregatedSearchBook
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.BookSource
import io.github.marckuku.listentime.core.book.model.BookSourceImportResult
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.SearchBook
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.book.model.normalizeBookKey
import io.github.marckuku.listentime.core.book.store.BookCoverStore
import io.github.marckuku.listentime.core.book.store.CoverScope
import io.github.marckuku.listentime.core.book.store.BookSearchHistoryStore
import io.github.marckuku.listentime.core.book.store.BookSourceStore
import io.github.marckuku.listentime.core.book.store.BookshelfStore
import io.github.marckuku.listentime.core.book.store.ChapterCache
import io.github.marckuku.listentime.core.book.store.HttpTtsStore
import io.github.marckuku.listentime.core.book.store.HttpTtsUrlRefreshResult
import io.github.marckuku.listentime.core.book.store.ReaderSettingsStore
import io.github.marckuku.listentime.core.book.narration.VoiceReconcileReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import io.github.marckuku.listentime.core.book.local.LocalBookStore
import io.github.marckuku.listentime.core.book.local.LocalEpubParser
import io.github.marckuku.listentime.core.book.local.LocalImportResult
import io.github.marckuku.listentime.core.book.local.LocalTxtParser
import io.github.marckuku.listentime.core.book.local.LocalTxtTocRules
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

data class SearchProgress(
    val results: List<AggregatedSearchBook>,
    val completedSources: Int,
    val totalSources: Int,
    val done: Boolean,
)

data class SourceTestResult(
    val ok: Boolean,
    val hitCount: Int = 0,
    val sampleTitle: String? = null,
    val error: String? = null,
)

data class HttpTtsSyncOutcome(
    val importResult: BookSourceImportResult,
    val refreshDiff: HttpTtsUrlRefreshResult? = null,
    val reconcile: VoiceReconcileReport = VoiceReconcileReport(),
    val singleVoiceResetToSystem: Boolean = false,
)

/**
 * High-level coordinator for book sources, bookshelf, search, chapter loading and source switching.
 */
class BookManager(
    rootDir: File,
    val aiSettings: AiSettingsStore? = null,
    val aiClient: LlmClient? = null,
) {
    private val bookDir = File(rootDir, "books").apply {
        mkdirs()
        io.github.marckuku.listentime.core.book.store.SourceStateStore.init(this)
        io.github.marckuku.listentime.core.book.engine.BookMemoryCache.init(this)
    }
    val subscriptions by lazy { RssStore(bookDir) }
    val sourceStore = BookSourceStore(bookDir)
    val shelfStore = BookshelfStore(bookDir)
    val covers = BookCoverStore(bookDir)
    val localStore = LocalBookStore(bookDir)
    val chapterCache = ChapterCache(bookDir)
    val replaceRules = io.github.marckuku.listentime.core.book.store.ReplaceRuleStore(bookDir)
    val contentProcessor = BookContentProcessor(replaceRules)
    val readerSettingsStore = ReaderSettingsStore(bookDir)
    val httpTtsStore = HttpTtsStore(bookDir)
    val multiRoleStore = io.github.marckuku.listentime.core.book.narration.MultiRoleStore(bookDir)
    val cacheDownloader = BookCacheDownloader(
        sourceStore = sourceStore,
        chapterCache = chapterCache,
        concurrencyProvider = { readerSettingsStore.settings.value.cacheConcurrency },
    )
    val searchHistoryStore = BookSearchHistoryStore(bookDir)

    val sources: StateFlow<List<BookSource>> = sourceStore.sources
    val httpTtsSources: StateFlow<List<HttpTtsSource>> = httpTtsStore.sources
    val shelf: StateFlow<List<Book>> = shelfStore.books
    val readerSettings: StateFlow<ReaderSettings> = readerSettingsStore.settings
    val searchHistory: StateFlow<List<String>> = searchHistoryStore.history
    val chapterCacheVersion: StateFlow<Int> = chapterCache.version
    val cacheTasks: StateFlow<Map<String, BookCacheTask>> = cacheDownloader.tasks

    init {
        reconcileTtsReferences()
    }

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchSemaphore = Semaphore(MAX_PREFETCH_CONCURRENCY)
    private val inFlightPrefetch = ConcurrentHashMap.newKeySet<String>()

    /** Fast synchronous lookup for instant first-frame reader rendering during 3D book open. */
    fun peekChapters(bookUrl: String): List<BookChapter> = shelfStore.peekChapters(bookUrl)

    fun peekChapterContent(bookUrl: String, chapter: BookChapter): String? =
        if (bookUrl.startsWith("local://")) localStore.peekMemory(bookUrl, chapter)
        else chapterCache.peekMemory(bookUrl, chapter)

    /** Reads cached chapter text from memory or local disk without network I/O so cached chapters never show a spinner. */
    fun readCachedChapterContent(bookUrl: String, chapter: BookChapter): String? {
        if (bookUrl.startsWith("local://")) {
            val book = shelfStore.find(bookUrl) ?: return null
            return localStore.readChapter(book, chapter)
        }
        return chapterCache.read(bookUrl, chapter)
    }

    /** Reads TOC + current and adjacent cached chapters into memory so opening and turning chapters are instant. */
    fun warmCacheSync(book: Book, chapterIndex: Int = -1) {
        val chapters = shelfStore.readChapters(book.bookUrl)
        if (chapters.isEmpty()) return
        val idx = (if (chapterIndex >= 0) chapterIndex else book.durChapterIndex).coerceIn(0, chapters.lastIndex)
        readCachedChapterContent(book.bookUrl, chapters[idx])
        // Also warm previous and next readable chapters from disk so cross-chapter turns animate with zero spinner.
        var prev = idx - 1
        while (prev >= 0 && chapters[prev].isVolume) prev--
        if (prev >= 0) readCachedChapterContent(book.bookUrl, chapters[prev])
        var next = idx + 1
        while (next <= chapters.lastIndex && chapters[next].isVolume) next++
        if (next <= chapters.lastIndex) readCachedChapterContent(book.bookUrl, chapters[next])
    }

    fun cachedChapterIndices(bookUrl: String, chapters: List<BookChapter>): Set<Int> {
        if (bookUrl.startsWith("local://")) {
            return chapters.asSequence().filterNot { it.isVolume }.mapTo(HashSet()) { it.index }
        }
        return chapterCache.cachedIndices(bookUrl, chapters)
    }

    fun triggerPrefetch(book: Book, currentIndex: Int, chapters: List<BookChapter>) {
        if (book.isLocal) return
        prefetchAhead(book, currentIndex, chapters)
    }

    /** Imports a local TXT or EPUB stream into app-private storage, parses its TOC and adds it to the shelf. */
    suspend fun importLocalBook(
        input: InputStream,
        displayName: String,
        mimeType: String? = null,
        prefaceTitle: String = "Preface",
        partTitle: (Int) -> String = { index -> "Part $index" },
    ): Result<LocalImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val (file, format) = localStore.copyFromStream(input, displayName, mimeType)
            val bookUrl = localStore.bookUrlFor(file.name)
            shelfStore.find(bookUrl)?.let { existing ->
                val chapters = shelfStore.readChapters(bookUrl).ifEmpty {
                    parseLocalChapters(existing, file, prefaceTitle, partTitle).also { parsed ->
                        if (parsed.isNotEmpty()) shelfStore.writeChapters(bookUrl, parsed)
                    }
                }
                return@runCatching LocalImportResult(existing, chapters, alreadyOnShelf = true)
            }

            val (fileTitle, fileAuthor) = LocalTxtParser.parseFileNameMeta(displayName)
            val now = System.currentTimeMillis()
            val (book, chapters) = if (format == Book.LOCAL_FORMAT_EPUB) {
                val parsed = LocalEpubParser.parse(file, bookUrl, partTitle)
                if (parsed.chapters.isEmpty()) error("Empty EPUB")
                val coverPath = parsed.metadata.coverBytes?.let { bytes ->
                    localStore.saveExtractedCover(file.nameWithoutExtension, bytes, parsed.metadata.coverExtension ?: "jpg")
                }
                val b = Book(
                    bookUrl = bookUrl,
                    origin = Book.LOCAL_ORIGIN,
                    originName = Book.LOCAL_FORMAT_EPUB,
                    name = parsed.metadata.title?.takeIf { it.isNotBlank() } ?: fileTitle,
                    author = parsed.metadata.author?.takeIf { it.isNotBlank() } ?: fileAuthor,
                    coverUrl = coverPath,
                    intro = parsed.metadata.intro,
                    latestChapterTitle = parsed.chapters.lastOrNull()?.title,
                    totalChapterNum = parsed.chapters.size,
                    addedAt = now,
                    lastOpenedAt = now,
                ).apply {
                    putVariable(Book.VAR_LOCAL_FORMAT, Book.LOCAL_FORMAT_EPUB)
                    putVariable(Book.VAR_LOCAL_FILE, file.name)
                }
                b to parsed.chapters
            } else {
                val parsed = LocalTxtParser.parseChapters(
                    file = file,
                    bookUrl = bookUrl,
                    ruleId = LocalTxtTocRules.AUTO_ID,
                    prefaceTitle = prefaceTitle,
                    partTitle = partTitle,
                )
                if (parsed.chapters.isEmpty()) error("Empty TXT")
                val b = Book(
                    bookUrl = bookUrl,
                    origin = Book.LOCAL_ORIGIN,
                    originName = Book.LOCAL_FORMAT_TXT,
                    name = fileTitle,
                    author = fileAuthor,
                    wordCount = formatWordCount(parsed.charCount),
                    latestChapterTitle = parsed.chapters.lastOrNull()?.title,
                    totalChapterNum = parsed.chapters.size,
                    addedAt = now,
                    lastOpenedAt = now,
                ).apply {
                    putVariable(Book.VAR_LOCAL_FORMAT, Book.LOCAL_FORMAT_TXT)
                    putVariable(Book.VAR_LOCAL_FILE, file.name)
                    putVariable(Book.VAR_LOCAL_CHARSET, parsed.charsetName)
                    putVariable(Book.VAR_LOCAL_TOC_RULE, parsed.resolvedRuleId)
                }
                b to parsed.chapters
            }

            shelfStore.writeChapters(book.bookUrl, chapters)
            shelfStore.save(book)
            LocalImportResult(book, chapters, alreadyOnShelf = false)
        }
    }

    /** Re-splits a local TXT book with [ruleId]/[customRegex] (or re-parses EPUB TOC) while preserving progress. */
    suspend fun resplitLocalBook(
        book: Book,
        ruleId: String = book.localTocRuleId,
        customRegex: String? = null,
        prefaceTitle: String = "Preface",
        partTitle: (Int) -> String = { index -> "Part $index" },
    ): Result<Pair<Book, List<BookChapter>>> = withContext(Dispatchers.IO) {
        runCatching {
            require(book.isLocal) { "Not a local book" }
            val file = localStore.fileFor(book) ?: error("Local book file missing")
            val oldChapters = shelfStore.readChapters(book.bookUrl)
            val oldChapter = oldChapters.getOrNull(book.durChapterIndex)
            val oldByteOffset = oldChapter?.url?.let(LocalTxtParser::parseRange)?.first

            val updatedBook = book.snapshot()
            val newChapters = if (book.localFormat == Book.LOCAL_FORMAT_EPUB) {
                val parsed = LocalEpubParser.parse(file, book.bookUrl, partTitle)
                if (parsed.chapters.isEmpty()) error("Empty EPUB")
                parsed.chapters
            } else {
                val parsed = LocalTxtParser.parseChapters(
                    file = file,
                    bookUrl = book.bookUrl,
                    charsetName = book.localCharset,
                    ruleId = ruleId,
                    customRegex = customRegex,
                    prefaceTitle = prefaceTitle,
                    partTitle = partTitle,
                )
                if (parsed.chapters.isEmpty()) error("Empty TXT")
                updatedBook.putVariable(Book.VAR_LOCAL_CHARSET, parsed.charsetName)
                updatedBook.putVariable(Book.VAR_LOCAL_TOC_RULE, ruleId)
                if (ruleId == LocalTxtTocRules.CUSTOM_ID && !customRegex.isNullOrBlank()) {
                    updatedBook.putVariable(Book.VAR_LOCAL_TOC_CUSTOM, customRegex.trim())
                }
                updatedBook.wordCount = formatWordCount(parsed.charCount)
                parsed.chapters
            }

            val mappedIndex = if (oldByteOffset != null && book.localFormat == Book.LOCAL_FORMAT_TXT) {
                newChapters.indexOfLast { ch ->
                    !ch.isVolume && (LocalTxtParser.parseRange(ch.url)?.first ?: Long.MAX_VALUE) <= oldByteOffset
                }.takeIf { it >= 0 } ?: 0
            } else {
                matchChapterIndex(newChapters, oldChapter?.title ?: book.durChapterTitle, book.durChapterIndex)
            }

            val finalBook = updatedBook.copy(
                totalChapterNum = newChapters.size,
                latestChapterTitle = newChapters.lastOrNull()?.title ?: updatedBook.latestChapterTitle,
                durChapterIndex = mappedIndex,
                durChapterPos = if (mappedIndex == book.durChapterIndex) book.durChapterPos else 0,
                durChapterTitle = newChapters.getOrNull(mappedIndex)?.title,
            )
            localStore.clearMemory(book.bookUrl)
            shelfStore.writeChapters(finalBook.bookUrl, newChapters)
            if (shelfStore.isOnShelf(finalBook.bookUrl)) {
                shelfStore.save(finalBook)
            }
            finalBook to newChapters
        }
    }

    suspend fun previewLocalTxtRules(book: Book): Map<String, Int> = withContext(Dispatchers.IO) {
        if (!book.isLocal || book.localFormat != Book.LOCAL_FORMAT_TXT) return@withContext emptyMap()
        val file = localStore.fileFor(book) ?: return@withContext emptyMap()
        runCatching { LocalTxtParser.previewRuleCounts(file, book.localCharset) }.getOrDefault(emptyMap())
    }

    private fun parseLocalChapters(
        book: Book,
        file: File,
        prefaceTitle: String = "Preface",
        partTitle: (Int) -> String = { index -> "Part $index" },
    ): List<BookChapter> = if (book.localFormat == Book.LOCAL_FORMAT_EPUB) {
        LocalEpubParser.parse(file, book.bookUrl, partTitle).chapters
    } else {
        LocalTxtParser.parseChapters(
            file = file,
            bookUrl = book.bookUrl,
            charsetName = book.localCharset,
            ruleId = book.localTocRuleId,
            customRegex = book.localCustomTocRegex.takeIf { it.isNotBlank() },
            prefaceTitle = prefaceTitle,
            partTitle = partTitle,
        ).chapters
    }

    private fun formatWordCount(chars: Int): String? {
        if (chars <= 0) return null
        return if (chars >= 10_000) {
            String.format(java.util.Locale.US, "%.1fW", chars / 10_000f)
        } else {
            chars.toString()
        }
    }

    fun importSourcesFromText(rawJson: String): BookSourceImportResult {
        val result = sourceStore.importJson(rawJson)
        return result
    }

    suspend fun importSourcesFromUrl(url: String): Result<BookSourceImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            require(BookNetworkUtils.isAbsUrl(trimmed)) { "Invalid URL" }
            val req = Request.Builder()
                .url(trimmed)
                .header("User-Agent", DEFAULT_BOOK_USER_AGENT)
                .get()
                .build()
            val body = BookHttpClient.defaultClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                BookNetworkUtils.decodeResponse(resp, "UTF-8")
            }
            sourceStore.importJson(body)
        }
    }

    fun setSourcesEnabled(urls: Set<String>, enabled: Boolean) = sourceStore.setAllEnabled(urls, enabled)

    fun removeSources(urls: Set<String>) {
        urls.forEach { url ->
            SourceJsScopeCache.clear(url)
            BookRateLimiter.clear(url)
        }
        sourceStore.removeAll(urls)
    }

    fun removeSource(sourceUrl: String) = removeSources(setOf(sourceUrl))

    fun importHttpTtsFromText(rawJson: String): BookSourceImportResult {
        val result = httpTtsStore.importJson(rawJson)
        reconcileTtsReferences()
        return result
    }

    suspend fun importHttpTtsFromUrl(url: String): Result<BookSourceImportResult> =
        syncHttpTtsUrl(url, isRefresh = false).map { it.importResult }

    suspend fun refreshHttpTtsSource(sourceId: Long): Result<HttpTtsSyncOutcome> {
        val targetUrl = httpTtsStore.get(sourceId)?.importUrl?.trim().orEmpty()
        if (targetUrl.isEmpty()) {
            return Result.failure(IllegalArgumentException("No import URL"))
        }
        return syncHttpTtsUrl(targetUrl, isRefresh = true)
    }

    suspend fun refreshAllHttpTtsUrls(): Result<HttpTtsSyncOutcome> = withContext(Dispatchers.IO) {
        val urls = httpTtsStore.sources.value.mapNotNull { it.importUrl?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        if (urls.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No linked HTTP TTS sources"))
        }
        var addedSources = 0
        var updatedSources = 0
        var removedSources = 0
        var addedVoices = 0
        var removedVoices = 0
        val removedIds = LinkedHashSet<Long>()
        val updatedIds = LinkedHashSet<Long>()
        val removedTones = LinkedHashMap<Long, Set<String>>()
        var resetPoolSlots = 0
        var removedPoolVoices = 0
        var resetCharacters = 0
        var singleReset = false
        var succeeded = 0
        var lastErr: Throwable? = null

        for (url in urls) {
            val res = syncHttpTtsUrl(url, isRefresh = true)
            res.onSuccess { outcome ->
                succeeded++
                outcome.refreshDiff?.let { d ->
                    addedSources += d.addedSources
                    updatedSources += d.updatedSources
                    removedSources += d.removedSources
                    addedVoices += d.addedVoices
                    removedVoices += d.removedVoices
                    removedIds.addAll(d.removedSourceIds)
                    updatedIds.addAll(d.updatedSourceIds)
                    d.removedTonesBySource.forEach { (k, v) -> removedTones[k] = removedTones[k].orEmpty() + v }
                }
                resetPoolSlots += outcome.reconcile.resetPoolSlots
                removedPoolVoices += outcome.reconcile.removedPoolVoices
                resetCharacters += outcome.reconcile.resetCharacters
                if (outcome.singleVoiceResetToSystem) singleReset = true
            }.onFailure { lastErr = it }
        }

        if (succeeded == 0) {
            return@withContext Result.failure(lastErr ?: IllegalStateException("Refresh failed"))
        }
        val combinedDiff = HttpTtsUrlRefreshResult(
            addedSources = addedSources,
            updatedSources = updatedSources,
            removedSources = removedSources,
            addedVoices = addedVoices,
            removedVoices = removedVoices,
            removedSourceIds = removedIds,
            updatedSourceIds = updatedIds,
            removedTonesBySource = removedTones,
        )
        Result.success(
            HttpTtsSyncOutcome(
                importResult = BookSourceImportResult(addedSources, updatedSources, 0),
                refreshDiff = combinedDiff,
                reconcile = VoiceReconcileReport(resetPoolSlots, removedPoolVoices, resetCharacters),
                singleVoiceResetToSystem = singleReset,
            ),
        )
    }

    private suspend fun syncHttpTtsUrl(url: String, isRefresh: Boolean): Result<HttpTtsSyncOutcome> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = url.trim()
                require(BookNetworkUtils.isAbsUrl(trimmed)) { "Invalid URL" }
                val req = Request.Builder()
                    .url(trimmed)
                    .header("User-Agent", DEFAULT_BOOK_USER_AGENT)
                    .get()
                    .build()
                val body = BookHttpClient.defaultClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    BookNetworkUtils.decodeResponse(resp, "UTF-8")
                }
                val parsed = HttpTtsSource.parseList(body)
                if (parsed.isEmpty()) error("No valid HTTP TTS config")
                val diff = httpTtsStore.refreshFromUrl(trimmed, parsed, isInitialImport = !isRefresh)
                (diff.updatedSourceIds + diff.removedSourceIds).forEach { id ->
                    val key = "httpTts:$id"
                    SourceJsScopeCache.clear(key)
                    BookRateLimiter.clear(key)
                }
                diff.removedSourceIds.forEach { id ->
                    io.github.marckuku.listentime.core.book.store.SourceStateStore.removeAll("httpTts:$id")
                }
                var activeToneRemoved = false
                val curSettings = readerSettingsStore.settings.value
                diff.removedTonesBySource.forEach { (srcId, removedTones) ->
                    val key = "httpTts:$srcId"
                    val selectedTone = io.github.marckuku.listentime.core.book.store.SourceStateStore.getSelectedToneId(key)
                    if (selectedTone != null && selectedTone in removedTones) {
                        io.github.marckuku.listentime.core.book.store.SourceStateStore.setSelectedToneId(key, null)
                        if (curSettings.ttsHttpSourceId == srcId && curSettings.ttsEngineType == TtsEngineType.Http) {
                            activeToneRemoved = true
                        }
                    }
                }
                val (reconcile, singleReset) = reconcileTtsReferences(forceSingleSystemFallback = activeToneRemoved)
                HttpTtsSyncOutcome(
                    importResult = BookSourceImportResult(diff.addedSources, diff.updatedSources, 0),
                    refreshDiff = diff,
                    reconcile = reconcile,
                    singleVoiceResetToSystem = singleReset,
                )
            }
        }

    fun saveHttpTts(source: HttpTtsSource): HttpTtsSource {
        val key = source.getKey()
        SourceJsScopeCache.clear(key)
        BookRateLimiter.clear(key)
        val saved = httpTtsStore.upsert(source)
        val selectedTone = io.github.marckuku.listentime.core.book.store.SourceStateStore.getSelectedToneId(key)
        val toneRemoved = selectedTone != null && saved.speakers.none { it.toneID == selectedTone }
        if (toneRemoved) {
            io.github.marckuku.listentime.core.book.store.SourceStateStore.setSelectedToneId(key, null)
        }
        val curSettings = readerSettingsStore.settings.value
        val activeToneRemoved = toneRemoved &&
            curSettings.ttsHttpSourceId == saved.id &&
            curSettings.ttsEngineType == TtsEngineType.Http
        reconcileTtsReferences(forceSingleSystemFallback = activeToneRemoved)
        return saved
    }

    fun removeHttpTts(id: Long) = removeHttpTts(setOf(id))

    fun removeHttpTts(ids: Set<Long>) {
        ids.forEach { id ->
            val key = "httpTts:$id"
            SourceJsScopeCache.clear(key)
            BookRateLimiter.clear(key)
            io.github.marckuku.listentime.core.book.store.SourceStateStore.removeAll(key)
        }
        httpTtsStore.removeAll(ids)
        if (readerSettingsStore.settings.value.ttsHttpSourceId in ids) {
            readerSettingsStore.update { cur ->
                cur.copy(
                    ttsHttpSourceId = null,
                    ttsEngineType = TtsEngineType.System,
                )
            }
        }
        reconcileTtsReferences()
    }

    fun clearHttpTts() {
        val existing = httpTtsStore.sources.value
        existing.forEach { src ->
            val key = src.getKey()
            SourceJsScopeCache.clear(key)
            BookRateLimiter.clear(key)
            io.github.marckuku.listentime.core.book.store.SourceStateStore.removeAll(key)
        }
        httpTtsStore.clear()
        readerSettingsStore.update { cur ->
            cur.copy(
                ttsHttpSourceId = null,
                ttsEngineType = if (cur.ttsEngineType == TtsEngineType.Http) TtsEngineType.System else cur.ttsEngineType,
            )
        }
        reconcileTtsReferences()
    }

    fun reconcileTtsReferences(forceSingleSystemFallback: Boolean = false): Pair<VoiceReconcileReport, Boolean> {
        val valid = httpTtsStore.sources.value
        val validIds = valid.mapTo(HashSet()) { it.id }
        val curSettings = readerSettingsStore.settings.value
        val curHttpId = curSettings.ttsHttpSourceId
        val invalidSingleSource = curHttpId != null && curHttpId !in validIds
        var singleReset = false
        if (invalidSingleSource || forceSingleSystemFallback) {
            val wasHttp = curSettings.ttsEngineType == TtsEngineType.Http
            readerSettingsStore.update { cur ->
                cur.copy(
                    ttsHttpSourceId = if (invalidSingleSource) null else cur.ttsHttpSourceId,
                    ttsEngineType = if (wasHttp && (invalidSingleSource || forceSingleSystemFallback)) TtsEngineType.System else cur.ttsEngineType,
                )
            }
            singleReset = wasHttp
        }
        val report = multiRoleStore.reconcileHttpSources(valid)
        return report to singleReset
    }

    fun setSourceEnabled(sourceUrl: String, enabled: Boolean) {
        sourceStore.setEnabled(sourceUrl, enabled)
    }

    fun updateSourceDetails(sourceUrl: String, name: String, group: String?, comment: String?) {
        sourceStore.updateDetails(sourceUrl, name, group, comment)
    }

    suspend fun testSource(source: BookSource, keyword: String? = null): SourceTestResult = withContext(Dispatchers.IO) {
        val query = keyword?.takeIf { it.isNotBlank() }
            ?: source.ruleSearch?.checkKeyWord?.takeIf { it.isNotBlank() }
            ?: "我的" // ui-text: data
        try {
            val hits = withTimeoutOrNull(15_000L) {
                WebBook.searchBook(source, query, page = 1)
            } ?: return@withContext SourceTestResult(ok = false, error = "timeout")
            if (hits.isEmpty()) {
                SourceTestResult(ok = false, hitCount = 0)
            } else {
                SourceTestResult(ok = true, hitCount = hits.size, sampleTitle = hits.first().name)
            }
        } catch (e: Exception) {
            SourceTestResult(ok = false, error = e.message)
        }
    }

    /**
     * Concurrently searches enabled text sources and streams progressively aggregated results.
     */
    fun searchBooks(keyword: String): Flow<SearchProgress> = channelFlow {
        val trimmed = keyword.trim()
        val enabled = sourceStore.enabledTextSources()
        if (trimmed.isEmpty() || enabled.isEmpty()) {
            send(SearchProgress(emptyList(), 0, enabled.size, done = true))
            return@channelFlow
        }
        searchHistoryStore.record(trimmed)
        send(SearchProgress(emptyList(), 0, enabled.size, done = false))

        val semaphore = Semaphore(MAX_SEARCH_CONCURRENCY)
        val mutex = Mutex()
        val grouped = LinkedHashMap<String, MutableList<SearchBook>>()
        var completed = 0

        coroutineScope {
            enabled.map { src ->
                async(Dispatchers.IO) {
                    val items = semaphore.withPermit {
                        runCatching {
                            withTimeoutOrNull(12_000L) {
                                WebBook.searchBook(src, trimmed, page = 1)
                            }.orEmpty()
                        }.getOrDefault(emptyList())
                    }
                    val snapshot = mutex.withLock {
                        completed++
                        for (item in items) {
                            val key = normalizeBookKey(item.name, item.author)
                            val bucket = grouped.getOrPut(key) { ArrayList() }
                            if (bucket.none { it.origin == item.origin && it.bookUrl == item.bookUrl }) {
                                bucket.add(item)
                            }
                        }
                        val sorted = grouped.values
                            .map { list -> AggregatedSearchBook(primary = list.first(), origins = list.toList()) }
                            .sortedWith(
                                compareByDescending<AggregatedSearchBook> { relevanceScore(it.name, it.author, trimmed) }
                                    .thenByDescending { it.origins.size },
                            )
                        SearchProgress(sorted, completed, enabled.size, done = completed >= enabled.size)
                    }
                    send(snapshot)
                }
            }.awaitAll()
        }
    }

    suspend fun loadBookInfo(book: Book): Result<Book> = withContext(Dispatchers.IO) {
        if (book.isLocal) return@withContext Result.success(shelfStore.find(book.bookUrl) ?: book)
        val source = sourceStore.get(book.origin)
            ?: return@withContext Result.failure(IllegalStateException("Book source not found"))
        runCatching {
            val updated = WebBook.getBookInfo(source, book)
            if (shelfStore.isOnShelf(updated.bookUrl)) {
                shelfStore.save(updated)
            }
            updated
        }
    }

    suspend fun loadChapters(book: Book, forceRefresh: Boolean = false): Result<List<BookChapter>> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                val cached = shelfStore.readChapters(book.bookUrl)
                if (cached.isNotEmpty()) return@withContext Result.success(cached)
            }
            if (book.isLocal) {
                return@withContext runCatching {
                    val file = localStore.fileFor(book) ?: error("Local book file missing")
                    val chapters = parseLocalChapters(book, file)
                    if (chapters.isNotEmpty()) {
                        shelfStore.writeChapters(book.bookUrl, chapters)
                        if (shelfStore.isOnShelf(book.bookUrl)) {
                            shelfStore.save(
                                book.copy(
                                    totalChapterNum = chapters.size,
                                    latestChapterTitle = chapters.lastOrNull()?.title ?: book.latestChapterTitle,
                                ),
                            )
                        }
                    }
                    chapters
                }
            }
            val source = sourceStore.get(book.origin)
                ?: return@withContext Result.failure(IllegalStateException("Book source not found"))
            runCatching {
                var target = book
                if (target.tocUrl.isBlank() && source.ruleBookInfo?.tocUrl?.isNotBlank() == true) {
                    target = WebBook.getBookInfo(source, target)
                }
                val chapters = WebBook.getChapterList(source, target)
                if (chapters.isNotEmpty()) {
                    shelfStore.writeChapters(book.bookUrl, chapters)
                    if (shelfStore.isOnShelf(book.bookUrl)) {
                        shelfStore.save(
                            target.copy(
                                totalChapterNum = chapters.size,
                                latestChapterTitle = chapters.lastOrNull()?.title ?: target.latestChapterTitle,
                            ),
                        )
                    }
                }
                chapters
            }
        }

    suspend fun loadChapterContent(
        book: Book,
        chapter: BookChapter,
        chapters: List<BookChapter>,
        forceRefresh: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (book.isLocal) {
            if (forceRefresh) localStore.clearMemory(book.bookUrl)
            return@withContext runCatching {
                localStore.readChapter(book, chapter) ?: error("Local chapter unreadable")
            }
        }
        if (!forceRefresh) {
            chapterCache.read(book.bookUrl, chapter)?.let { cached ->
                prefetchAhead(book, chapter.index, chapters)
                return@withContext Result.success(cached)
            }
        }
        val source = sourceStore.get(book.origin)
            ?: return@withContext Result.failure(IllegalStateException("Book source not found"))
        val nextUrl = chapters.getOrNull(chapter.index + 1)?.url
        runCatching {
            val content = WebBook.getChapterContent(source, book, chapter, nextUrl)
            if (content.isNotBlank()) {
                chapterCache.write(book.bookUrl, chapter, content)
            }
            prefetchAhead(book, chapter.index, chapters)
            content
        }
    }

    private fun prefetchAhead(book: Book, currentIndex: Int, chapters: List<BookChapter>) {
        if (book.isLocal) return
        val count = readerSettings.value.prefetchChapterCount.coerceIn(0, 50)
        if (count <= 0) return
        val source = sourceStore.get(book.origin) ?: return
        val targets = ArrayList<BookChapter>(count)
        var cursor = currentIndex + 1
        var seenReadable = 0
        while (cursor <= chapters.lastIndex && seenReadable < count) {
            val ch = chapters[cursor]
            cursor++
            if (ch.isVolume) continue
            seenReadable++
            if (!chapterCache.has(book.bookUrl, ch)) {
                targets.add(ch)
            }
        }
        if (targets.isEmpty()) return
        for (ch in targets) {
            val key = "${book.bookUrl}|${ch.index}|${ch.url}"
            if (!inFlightPrefetch.add(key)) continue
            prefetchScope.launch {
                try {
                    prefetchSemaphore.withPermit {
                        if (chapterCache.has(book.bookUrl, ch)) return@withPermit
                        val nextUrl = chapters.getOrNull(ch.index + 1)?.url
                        runCatching {
                            val text = WebBook.getChapterContent(source, book, ch, nextUrl)
                            if (text.isNotBlank()) chapterCache.write(book.bookUrl, ch, text)
                        }
                    }
                } finally {
                    inFlightPrefetch.remove(key)
                }
            }
        }
    }

    /** Reads persisted switch-source candidates for [book], filtering out deleted book sources. */
    fun getSavedSwitchSources(book: Book): List<SearchBook> {
        val saved = shelfStore.readOrigins(book.name, book.author)
        if (saved.isEmpty()) return emptyList()
        return saved.filter { sourceStore.get(it.origin) != null }
    }

    /** Saves [origins] as the persisted switch-source list for [book] until the next manual refresh. */
    fun saveSwitchSources(book: Book, origins: List<SearchBook>) {
        if (origins.isEmpty()) return
        shelfStore.writeOrigins(book.name, book.author, origins)
    }

    fun coverSources() = sourceStore.enabledTextSources()
        .filter { !it.ruleSearch?.coverUrl.isNullOrBlank() && !it.searchUrl.isNullOrBlank() }
        .sortedBy { it.customOrder }

    /** Cache and search scope are independent of source switching and normal search history. */
    fun coverOptions(book: Book, scope: CoverScope, refresh: Boolean): Flow<List<SearchBook>> = channelFlow {
        val sources = coverSources().filter(scope::includes)
        val names = sources.associate { it.bookSourceUrl to it.bookSourceName }
        val hits = covers.cached(book).mapNotNull { hit ->
            names[hit.origin]?.let { hit.copy(originName = it) }
        }.associateBy { it.origin }.toMutableMap()
        fun visible() = sources.mapNotNull { source ->
            hits[source.bookSourceUrl]
        }.filterNot { it.coverUrl.isNullOrBlank() }.distinctBy { it.coverUrl }

        val cached = visible()
        send(cached)
        if (!refresh && cached.size > 1) return@channelFlow
        val semaphore = Semaphore(MAX_SEARCH_CONCURRENCY)
        val mutex = Mutex()
        val key = normalizeBookKey(book.name, book.author)
        val fresh = mutableListOf<SearchBook>()
        try {
            coroutineScope {
                for (source in sources) launch {
                    val result = semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        try {
                            withTimeoutOrNull(60_000L) {
                                WebBook.searchBook(source, book.name, coverLookup = true).firstOrNull()
                            }
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            null
                        }
                    } ?: return@launch
                    if (result.coverUrl.isNullOrBlank() || normalizeBookKey(result.name, result.author) != key) return@launch
                    mutex.withLock {
                        if (refresh && fresh.isEmpty()) hits.clear()
                        val cover = result.copy(intro = null, variable = null)
                        hits[source.bookSourceUrl] = cover
                        fresh.add(cover)
                        send(visible())
                    }
                }
            }
        } finally {
            runCatching { covers.save(book, fresh) }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Searches other enabled text sources for matching books to enable one-tap source switching.
     */
    fun findSwitchSources(book: Book): Flow<List<SearchBook>> = channelFlow {
        val enabled = sourceStore.enabledTextSources()
        val targetKey = normalizeBookKey(book.name, book.author)
        val targetNameKey = normalizeBookKey(book.name, "")
        val semaphore = Semaphore(MAX_SEARCH_CONCURRENCY)
        val mutex = Mutex()
        val found = ArrayList<SearchBook>()

        coroutineScope {
            enabled.map { src ->
                async(Dispatchers.IO) {
                    val items = semaphore.withPermit {
                        runCatching {
                            withTimeoutOrNull(10_000L) {
                                WebBook.searchBook(src, book.name, page = 1)
                            }.orEmpty()
                        }.getOrDefault(emptyList())
                    }
                    val exact = items.firstOrNull {
                        normalizeBookKey(it.name, it.author) == targetKey
                    }
                    val match = exact
                        ?: items.firstOrNull { normalizeBookKey(it.name, "") == targetNameKey }
                    if (match != null) {
                        val snapshot = mutex.withLock {
                            if (found.none { it.origin == match.origin && it.bookUrl == match.bookUrl }) {
                                found.add(match)
                            }
                            found.toList()
                        }
                        send(snapshot)
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Switches [currentBook] to [target] source and maps the reader to the best matching chapter.
     */
    suspend fun switchSource(
        currentBook: Book,
        target: SearchBook,
        currentChapterTitle: String?,
    ): Result<Pair<Book, List<BookChapter>>> = withContext(Dispatchers.IO) {
        val targetSource = sourceStore.get(target.origin)
            ?: return@withContext Result.failure(IllegalStateException("Target book source not found"))
        runCatching {
            val baseBook = target.toBook().copy(
                author = target.author.ifBlank { currentBook.author },
                addedAt = currentBook.addedAt,
                customCoverUrl = currentBook.customCoverUrl,
                durChapterTime = System.currentTimeMillis(),
                durChapterPos = 0,
            )
            val detailed = runCatching { WebBook.getBookInfo(targetSource, baseBook) }.getOrDefault(baseBook)
            val chapters = WebBook.getChapterList(targetSource, detailed)
            val matchedIndex = matchChapterIndex(chapters, currentChapterTitle, currentBook.durChapterIndex)
            val finalBook = detailed.copy(
                author = detailed.author.ifBlank { currentBook.author },
                totalChapterNum = chapters.size,
                durChapterIndex = matchedIndex,
                durChapterPos = 0,
                durChapterTitle = chapters.getOrNull(matchedIndex)?.title,
                latestChapterTitle = chapters.lastOrNull()?.title ?: detailed.latestChapterTitle,
            )
            val prevOrigins = shelfStore.readOrigins(currentBook.name, currentBook.author)
            if (prevOrigins.isNotEmpty() &&
                normalizeBookKey(currentBook.name, currentBook.author) != normalizeBookKey(finalBook.name, finalBook.author)
            ) {
                shelfStore.writeOrigins(finalBook.name, finalBook.author, prevOrigins)
            }
            if (shelfStore.isOnShelf(currentBook.bookUrl)) {
                cacheDownloader.clear(currentBook.bookUrl)
                chapterCache.clearBook(currentBook.bookUrl)
                shelfStore.replace(currentBook.bookUrl, finalBook)
            }
            if (chapters.isNotEmpty()) {
                shelfStore.writeChapters(finalBook.bookUrl, chapters)
            }
            finalBook to chapters
        }
    }

    fun addToShelf(book: Book) {
        val now = System.currentTimeMillis()
        shelfStore.save(book.copy(addedAt = now, lastOpenedAt = now))
    }

    fun markBookOpened(bookUrl: String) = shelfStore.markOpened(bookUrl)

    fun removeFromShelf(bookUrl: String) = removeFromShelf(setOf(bookUrl))

    fun removeFromShelf(urls: Set<String>) {
        val removed = shelfStore.books.value.filter { it.bookUrl in urls }
        urls.forEach(cacheDownloader::clear)
        shelfStore.removeAll(urls)
        urls.forEach(chapterCache::clearBook)
        val remainingBooks = shelfStore.books.value
        val remaining = remainingBooks.mapTo(hashSetOf()) { normalizeBookKey(it.name, it.author) }
        removed.forEach { book ->
            if (book.isLocal) {
                localStore.deleteLocalAssets(book, remainingBooks)
            }
            if (normalizeBookKey(book.name, book.author) !in remaining) {
                shelfStore.clearOrigins(book.name, book.author)
            }
        }
    }

    fun updateReadingProgress(
        bookUrl: String,
        chapterIndex: Int,
        chapterPos: Int,
        chapterTitle: String?,
        totalChapters: Int,
    ) {
        shelfStore.updateProgress(bookUrl, chapterIndex, chapterPos, chapterTitle, totalChapters)
    }

    fun updateReaderSettings(transform: (ReaderSettings) -> ReaderSettings) {
        readerSettingsStore.update(transform)
    }

    /** Counts locally imported TXT/EPUB files on shelf and their total disk size for backup UI hints. */
    fun localBooksStats(): LocalBooksStats {
        val seen = HashSet<String>()
        var totalBytes = 0L
        var count = 0
        for (book in shelfStore.books.value) {
            if (!book.isLocal) continue
            val f = localStore.fileFor(book) ?: continue
            count++
            if (seen.add(f.name)) {
                totalBytes += f.length()
            }
        }
        return LocalBooksStats(count = count, totalBytes = totalBytes)
    }

    /** Exports all reading-side state (sources, shelf, RSS, settings, purification, HTTP TTS, covers, and optional local files). */
    fun exportBackup(includeLocalBooks: Boolean): BookBackupExport {
        val assets = LinkedHashMap<String, File>()
        val coversDirCanonical = runCatching { covers.coversDirectory.canonicalPath }.getOrNull()
        val bgDirCanonical = runCatching { readerSettingsStore.backgroundsDirectory.canonicalPath }.getOrNull()

        fun remapExportCover(path: String?): String? {
            if (path.isNullOrBlank() || coversDirCanonical == null) return path
            val f = File(path)
            val parent = runCatching { f.parentFile?.canonicalPath }.getOrNull()
            if (parent == coversDirCanonical && f.isFile && isSafeAssetFileName(f.name)) {
                assets[ZIP_ASSET_COVER_PREFIX + f.name] = f
                return BOOK_ASSET_COVER_PREFIX + f.name
            }
            return path
        }

        val localTocs = LinkedHashMap<String, List<BookChapter>>()
        val exportedShelf = mutableListOf<Book>()
        for (book in shelfStore.books.value) {
            if (book.isLocal) {
                if (!includeLocalBooks) continue
                val file = localStore.fileFor(book) ?: continue
                val safeName = localStore.localFileName(book) ?: continue
                assets[ZIP_ASSET_LOCAL_PREFIX + safeName] = file
                val toc = shelfStore.readChapters(book.bookUrl)
                if (toc.isNotEmpty()) localTocs[book.bookUrl] = toc
            }
            exportedShelf.add(
                book.snapshot().copy(
                    coverUrl = remapExportCover(book.coverUrl),
                    customCoverUrl = remapExportCover(book.customCoverUrl),
                ),
            )
        }

        val currentSettings = readerSettingsStore.settings.value
        val exportedSettings = currentSettings.copy(
            themePresets = currentSettings.themePresets.map { preset ->
                val bgPath = preset.bgImagePath
                if (bgPath.isNullOrBlank() || bgDirCanonical == null) {
                    preset
                } else {
                    val f = File(bgPath)
                    val parent = runCatching { f.parentFile?.canonicalPath }.getOrNull()
                    if (parent == bgDirCanonical && f.isFile && isSafeAssetFileName(f.name)) {
                        assets[ZIP_ASSET_BG_PREFIX + f.name] = f
                        preset.copy(bgImagePath = BOOK_ASSET_BG_PREFIX + f.name)
                    } else {
                        preset.copy(bgImagePath = null)
                    }
                }
            },
        )

        val data = BookBackupData(
            includeLocalBooks = includeLocalBooks,
            sources = sourceStore.sources.value,
            shelf = exportedShelf,
            rssFeeds = subscriptions.feeds.value,
            rssRecords = subscriptions.reading.value,
            readerSettings = exportedSettings,
            purification = replaceRules.state.value,
            httpTts = httpTtsStore.sources.value,
            coverScope = covers.scope(),
            localTocs = localTocs,
            multiRole = multiRoleStore.exportBackup(),
        )
        return BookBackupExport(
            data = data,
            json = BookBackupData.encode(data),
            assets = assets.entries.map { BookBackupAsset(it.key, it.value) },
        )
    }

    /** Restores reading-side state from a validated [BookBackupData] and streaming asset opener. */
    fun restoreBackup(
        data: BookBackupData,
        openAsset: (String) -> InputStream?,
    ) {
        cacheDownloader.cancelAll()

        val bgDir = readerSettingsStore.backgroundsDirectory
        val coversDir = covers.coversDirectory

        fun restoreAssetFile(dir: File, entryPrefix: String, refPrefix: String, rawPath: String?): String? {
            if (rawPath.isNullOrBlank()) return rawPath
            if (!rawPath.startsWith(refPrefix)) return rawPath
            val name = rawPath.removePrefix(refPrefix)
            if (!isSafeAssetFileName(name)) return null
            val stream = openAsset(entryPrefix + name) ?: return null
            val target = File(dir, name)
            return runCatching {
                stream.use { writeStreamAtomically(target, it) }
                target.absolutePath
            }.getOrNull()
        }

        val restoredSettings = data.readerSettings.copy(
            themePresets = data.readerSettings.themePresets.map { preset ->
                val raw = preset.bgImagePath
                if (raw.isNullOrBlank()) preset
                else if (raw.startsWith(BOOK_ASSET_BG_PREFIX)) {
                    preset.copy(bgImagePath = restoreAssetFile(bgDir, ZIP_ASSET_BG_PREFIX, BOOK_ASSET_BG_PREFIX, raw))
                } else {
                    // Drop device-specific paths that do not exist on this device.
                    val existing = File(raw).takeIf { it.isFile }?.absolutePath
                    preset.copy(bgImagePath = existing)
                }
            },
        )

        val keptLocalNames = HashSet<String>()
        val restoredShelf = mutableListOf<Book>()
        for (rawBook in data.shelf) {
            if (rawBook.isLocal) {
                if (!data.includeLocalBooks) continue
                val fileName = localStore.localFileName(rawBook) ?: continue
                val stream = openAsset(ZIP_ASSET_LOCAL_PREFIX + fileName)
                if (stream != null) {
                    val saved = runCatching { stream.use { localStore.writeRestoredFile(fileName, it) } }.getOrNull()
                    if (saved == null) continue
                    keptLocalNames.add(fileName)
                } else if (localStore.fileFor(rawBook) != null) {
                    keptLocalNames.add(fileName)
                } else {
                    continue
                }
            }
            restoredShelf.add(
                rawBook.copy(
                    coverUrl = restoreAssetFile(coversDir, ZIP_ASSET_COVER_PREFIX, BOOK_ASSET_COVER_PREFIX, rawBook.coverUrl),
                    customCoverUrl = restoreAssetFile(coversDir, ZIP_ASSET_COVER_PREFIX, BOOK_ASSET_COVER_PREFIX, rawBook.customCoverUrl),
                ),
            )
        }

        sourceStore.replaceAll(data.sources)
        if (data.includeLocalBooks) {
            localStore.clearAllMemory()
            shelfStore.replaceAll(restoredShelf, preserveLocalBooks = false)
            for ((bookUrl, chapters) in data.localTocs) {
                if (restoredShelf.any { it.bookUrl == bookUrl }) {
                    shelfStore.writeChapters(bookUrl, chapters)
                }
            }
            localStore.pruneUnused(keptLocalNames)
        } else {
            shelfStore.replaceAll(restoredShelf, preserveLocalBooks = true)
        }
        subscriptions.replaceAll(data.rssFeeds, data.rssRecords)
        readerSettingsStore.replace(restoredSettings)
        replaceRules.replace(data.purification)
        httpTtsStore.replaceAll(data.httpTts)
        covers.saveScope(data.coverScope)
        data.multiRole?.let { multiRoleStore.restoreBackup(it) }
        reconcileTtsReferences()
    }

    private fun matchChapterIndex(
        chapters: List<BookChapter>,
        currentTitle: String?,
        fallbackIndex: Int,
    ): Int {
        if (chapters.isEmpty()) return 0
        val cleanTarget = normalizeChapterTitle(currentTitle)
        if (cleanTarget.isNotEmpty()) {
            val exact = chapters.indexOfFirst { normalizeChapterTitle(it.title) == cleanTarget }
            if (exact >= 0) return exact
            val partial = chapters.indexOfFirst {
                val c = normalizeChapterTitle(it.title)
                c.contains(cleanTarget) || cleanTarget.contains(c)
            }
            if (partial >= 0) return partial
        }
        return fallbackIndex.coerceIn(0, chapters.lastIndex)
    }

    private fun normalizeChapterTitle(title: String?): String =
        title.orEmpty().trim().lowercase().replace(Regex("[\\s\\p{Punct}：:，,。.！？!?（）()【】]"), "")

    private fun relevanceScore(name: String, author: String, query: String): Int {
        val n = name.lowercase()
        val a = author.lowercase()
        val q = query.lowercase()
        return when {
            n == q -> 100
            n.startsWith(q) -> 80
            n.contains(q) -> 60
            a == q -> 50
            a.contains(q) -> 40
            else -> 10
        }
    }

    private companion object {
        const val MAX_SEARCH_CONCURRENCY = 6
        const val MAX_PREFETCH_CONCURRENCY = 2
    }
}
