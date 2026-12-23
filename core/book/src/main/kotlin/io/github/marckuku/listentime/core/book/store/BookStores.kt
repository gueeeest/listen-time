package io.github.marckuku.listentime.core.book.store

import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.BookSource
import io.github.marckuku.listentime.core.book.model.BookSourceImportResult
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.SearchBook
import io.github.marckuku.listentime.core.book.model.normalizeBookKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal fun localBookCover(root: File, path: String): File? {
    val file = File(path)
    return file.takeIf {
        it.parentFile == File(root, "covers") &&
            it.extension.lowercase() in setOf("jpg", "png", "webp")
    }
}

internal fun atomicWrite(target: File, text: String) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    tmp.writeText(text, Charsets.UTF_8)
    if (!tmp.renameTo(target)) {
        target.writeText(text, Charsets.UTF_8)
        tmp.delete()
    }
}

internal fun stableHash(input: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return bytes.take(12).joinToString("") { "%02x".format(it) }
}

/**
 * Persists user-imported Legado v3 [BookSource]s in JSON format.
 */
class BookSourceStore(private val rootDir: File) {
    private val file = File(rootDir, "sources.json")
    private val lock = Any()
    private val mutable = MutableStateFlow(read())
    val sources: StateFlow<List<BookSource>> = mutable.asStateFlow()

    private fun read(): List<BookSource> {
        if (!file.exists()) return emptyList()
        return runCatching {
            BookJson.decodeFromString(ListSerializer(BookSource.serializer()), file.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(list: List<BookSource>, importing: Boolean = false) {
        val result = runCatching {
            atomicWrite(file, BookJson.encodeToString(ListSerializer(BookSource.serializer()), list))
        }
        if (importing) result.getOrThrow()
        mutable.value = list
    }

    fun get(sourceUrl: String): BookSource? = mutable.value.firstOrNull { it.bookSourceUrl == sourceUrl }

    fun enabledTextSources(): List<BookSource> = mutable.value.filter { it.enabled && it.isTextSource() }

    fun importJson(rawJson: String) = importSources(BookSource.parseList(rawJson))

    fun importSources(parsed: List<BookSource>): BookSourceImportResult {
        if (parsed.isEmpty()) return BookSourceImportResult(0, 0, 0)
        synchronized(lock) {
            val current = mutable.value.associateBy { it.bookSourceUrl }.toMutableMap()
            var added = 0
            var updated = 0
            var skipped = 0
            for (src in parsed) {
                if (!src.isTextSource() || src.bookSourceUrl.isBlank() || src.bookSourceName.isBlank()) {
                    skipped++
                    continue
                }
                val prev = current[src.bookSourceUrl]
                if (prev == null) {
                    current[src.bookSourceUrl] = src
                    added++
                } else {
                    // Preserve user's enabled toggle when updating an existing source.
                    current[src.bookSourceUrl] = src.copy(enabled = prev.enabled)
                    updated++
                }
            }
            writeLocked(current.values.toList(), importing = true)
            return BookSourceImportResult(added, updated, skipped)
        }
    }

    fun setEnabled(sourceUrl: String, enabled: Boolean) = synchronized(lock) {
        val list = mutable.value.map {
            if (it.bookSourceUrl == sourceUrl) it.copy(enabled = enabled) else it
        }
        writeLocked(list)
    }

    fun setAllEnabled(sourceUrls: Set<String>, enabled: Boolean) = synchronized(lock) {
        val list = mutable.value.map {
            if (it.bookSourceUrl in sourceUrls) it.copy(enabled = enabled) else it
        }
        writeLocked(list)
    }

    fun updateDetails(sourceUrl: String, name: String, group: String?, comment: String?) = synchronized(lock) {
        val list = mutable.value.map {
            if (it.bookSourceUrl == sourceUrl) {
                it.copy(
                    bookSourceName = name,
                    bookSourceGroup = group?.takeIf(String::isNotBlank),
                    bookSourceComment = comment?.takeIf(String::isNotBlank),
                )
            } else {
                it
            }
        }
        writeLocked(list)
    }

    fun remove(sourceUrl: String) = synchronized(lock) {
        writeLocked(mutable.value.filterNot { it.bookSourceUrl == sourceUrl })
    }

    fun removeAll(sourceUrls: Set<String>) = synchronized(lock) {
        writeLocked(mutable.value.filterNot { it.bookSourceUrl in sourceUrls })
    }

    fun exportJson(): String =
        BookJson.encodeToString(ListSerializer(BookSource.serializer()), mutable.value)

    fun replaceAll(list: List<BookSource>) = synchronized(lock) {
        writeLocked(list)
    }
}

/**
 * Persists books on the user's shelf, their reading progress and cached chapter lists.
 */
class BookshelfStore(private val rootDir: File) {
    private val shelfFile = File(rootDir, "shelf.json")
    private val tocDir = File(rootDir, "toc")
    private val originsDir = File(rootDir, "origins")
    private val lock = Any()
    private val diskWriter = Executors.newSingleThreadExecutor()
    private val tocMemory = LinkedHashMap<String, List<BookChapter>>(6, 0.75f, true)
    private val mutable = MutableStateFlow(read())
    val books: StateFlow<List<Book>> = mutable.asStateFlow()

    private fun read(): List<Book> {
        if (!shelfFile.exists()) return emptyList()
        return runCatching {
            BookJson.decodeFromString(ListSerializer(Book.serializer()), shelfFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
            .sortedByDescending(::shelfOrderKey)
    }

    private fun writeLocked(list: List<Book>) {
        val sorted = list.sortedByDescending(::shelfOrderKey)
        mutable.value = sorted
        // Persist sequentially on a background thread so page turns never block the UI thread on disk I/O.
        diskWriter.execute {
            runCatching {
                atomicWrite(shelfFile, BookJson.encodeToString(ListSerializer(Book.serializer()), sorted))
            }
        }
    }

    fun find(bookUrl: String): Book? = mutable.value.firstOrNull { it.bookUrl == bookUrl }

    fun setCover(bookUrl: String, cover: String?): Boolean = synchronized(lock) {
        val old = find(bookUrl) ?: return@synchronized false
        writeLocked(mutable.value.map { if (it.bookUrl == bookUrl) it.copy(customCoverUrl = cover) else it })
        discardUnusedCover(old)
        true
    }

    private fun discardUnusedCover(book: Book) {
        val path = book.customCoverUrl ?: return
        if (mutable.value.none { it.customCoverUrl == path }) {
            diskWriter.execute { localBookCover(rootDir, path)?.delete() }
        }
    }

    fun markOpened(bookUrl: String) = synchronized(lock) {
        if (mutable.value.none { it.bookUrl == bookUrl }) return@synchronized
        val now = System.currentTimeMillis()
        writeLocked(mutable.value.map { if (it.bookUrl == bookUrl) it.copy(lastOpenedAt = now) else it })
    }

    fun isOnShelf(bookUrl: String): Boolean = mutable.value.any { it.bookUrl == bookUrl }

    fun save(book: Book) = synchronized(lock) {
        val snap = book.snapshot()
        val list = mutable.value.toMutableList()
        val idx = list.indexOfFirst { it.bookUrl == snap.bookUrl }
        if (idx >= 0) {
            // A metadata request can complete after the user changes or resets the cover.
            list[idx] = snap.copy(
                customCoverUrl = list[idx].customCoverUrl,
                lastOpenedAt = maxOf(snap.lastOpenedAt, list[idx].lastOpenedAt),
            )
        } else {
            list.add(0, snap)
        }
        writeLocked(list)
    }

    fun replace(oldBookUrl: String, newBook: Book) = synchronized(lock) {
        val previous = mutable.value.firstOrNull { it.bookUrl == oldBookUrl }
        val snap = newBook.snapshot().copy(
            customCoverUrl = if (previous == null) newBook.customCoverUrl else previous.customCoverUrl,
            lastOpenedAt = maxOf(newBook.lastOpenedAt, previous?.lastOpenedAt ?: 0L),
        )
        val list = mutable.value.filterNot { it.bookUrl == oldBookUrl || it.bookUrl == snap.bookUrl }.toMutableList()
        list.add(0, snap)
        writeLocked(list)
        if (oldBookUrl != snap.bookUrl) {
            tocMemory.remove(oldBookUrl)
            tocFile(oldBookUrl).delete()
        }
    }

    fun remove(bookUrl: String) = removeAll(setOf(bookUrl))

    fun removeAll(urls: Set<String>) = synchronized(lock) {
        val removed = mutable.value.filter { it.bookUrl in urls }
        writeLocked(mutable.value.filterNot { it.bookUrl in urls })
        removed.forEach(::discardUnusedCover)
        urls.forEach { url ->
            tocMemory.remove(url)
            tocFile(url).delete()
        }
    }

    fun updateProgress(
        bookUrl: String,
        chapterIndex: Int,
        chapterPos: Int,
        chapterTitle: String?,
        totalChapters: Int,
    ) = synchronized(lock) {
        val list = mutable.value.map { b ->
            if (b.bookUrl == bookUrl) {
                b.copy(
                    durChapterIndex = chapterIndex,
                    durChapterPos = chapterPos,
                    durChapterTitle = chapterTitle ?: b.durChapterTitle,
                    durChapterTime = System.currentTimeMillis(),
                    totalChapterNum = maxOf(totalChapters, b.totalChapterNum),
                )
            } else {
                b
            }
        }
        writeLocked(list)
    }

    private fun shelfOrderKey(book: Book): Long = maxOf(book.lastOpenedAt, book.addedAt)

    private fun tocFile(bookUrl: String): File = File(tocDir, "${stableHash(bookUrl)}.json")

    fun peekChapters(bookUrl: String): List<BookChapter> = synchronized(lock) {
        tocMemory[bookUrl].orEmpty()
    }

    fun readChapters(bookUrl: String): List<BookChapter> {
        synchronized(lock) {
            tocMemory[bookUrl]?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val f = tocFile(bookUrl)
        if (!f.exists()) return emptyList()
        val parsed = runCatching {
            BookJson.decodeFromString(ListSerializer(BookChapter.serializer()), f.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) {
            synchronized(lock) {
                tocMemory[bookUrl] = parsed
                while (tocMemory.size > 6) {
                    val eldest = tocMemory.entries.firstOrNull()?.key ?: break
                    tocMemory.remove(eldest)
                }
            }
        }
        return parsed
    }

    fun writeChapters(bookUrl: String, chapters: List<BookChapter>) {
        if (chapters.isEmpty()) return
        synchronized(lock) {
            tocMemory[bookUrl] = chapters
            while (tocMemory.size > 6) {
                val eldest = tocMemory.entries.firstOrNull()?.key ?: break
                tocMemory.remove(eldest)
            }
        }
        runCatching {
            atomicWrite(tocFile(bookUrl), BookJson.encodeToString(ListSerializer(BookChapter.serializer()), chapters))
        }
    }

    private fun originsFile(bookName: String, author: String): File =
        File(originsDir, "${stableHash(normalizeBookKey(bookName, author))}.json")

    fun readOrigins(bookName: String, author: String): List<SearchBook> {
        val f = originsFile(bookName, author)
        if (!f.exists()) return emptyList()
        return runCatching {
            BookJson.decodeFromString(ListSerializer(SearchBook.serializer()), f.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    fun writeOrigins(bookName: String, author: String, origins: List<SearchBook>) {
        if (bookName.isBlank()) return
        val deduped = LinkedHashMap<String, SearchBook>()
        for (item in origins) {
            deduped["${item.origin}|${item.bookUrl}"] = item
        }
        runCatching {
            atomicWrite(
                originsFile(bookName, author),
                BookJson.encodeToString(ListSerializer(SearchBook.serializer()), deduped.values.toList()),
            )
        }
    }

    fun clearOrigins(bookName: String, author: String) {
        runCatching { originsFile(bookName, author).delete() }
    }

    /** Replaces shelf books from a backup. When [preserveLocalBooks] is true, existing local books on this device are kept intact. */
    fun replaceAll(incoming: List<Book>, preserveLocalBooks: Boolean) = synchronized(lock) {
        val previous = mutable.value
        val next = if (preserveLocalBooks) {
            val keptLocal = previous.filter { it.isLocal }
            val incomingOnline = incoming.filterNot { it.isLocal }
            (keptLocal + incomingOnline).distinctBy { it.bookUrl }
        } else {
            incoming.distinctBy { it.bookUrl }
        }
        val nextUrls = next.map { it.bookUrl }.toSet()
        val removed = previous.filterNot { it.bookUrl in nextUrls }
        val sorted = next.sortedByDescending(::shelfOrderKey)
        mutable.value = sorted
        // Flush synchronously on diskWriter so subsequent reads see the restored shelf immediately.
        runCatching {
            diskWriter.submit {
                runCatching {
                    atomicWrite(shelfFile, BookJson.encodeToString(ListSerializer(Book.serializer()), sorted))
                }
            }.get()
        }
        removed.forEach { old ->
            tocMemory.remove(old.bookUrl)
            runCatching { tocFile(old.bookUrl).delete() }
            discardUnusedCover(old)
        }
    }
}

/**
 * Per-book chapter content cache stored as plain UTF-8 files for instant offline reading,
 * backed by a small in-memory LRU cache and reactive [version] for live TOC indicators.
 */
class ChapterCache(private val rootDir: File) {
    internal fun localCover(path: String) = localBookCover(rootDir, path)

    private val chaptersDir = File(rootDir, "chapters")
    private val memLock = Any()
    private val memory = LinkedHashMap<String, String>(24, 0.75f, true)
    // Lazily populated per-book set of cached chapter filenames so UI & download checks avoid repeated dir.list() scans.
    private val indexedFiles = ConcurrentHashMap<String, MutableSet<String>>()
    private val mutableVersion = MutableStateFlow(0)
    val version: StateFlow<Int> = mutableVersion.asStateFlow()

    private fun bookDir(bookUrl: String): File = File(chaptersDir, stableHash(bookUrl))

    private fun chapterFileName(chapter: BookChapter): String = "${chapter.index}_${stableHash(chapter.url)}.txt"

    private fun chapterFile(bookUrl: String, chapter: BookChapter): File =
        File(bookDir(bookUrl), chapterFileName(chapter))

    private fun memKey(bookUrl: String, chapter: BookChapter): String = "$bookUrl|${chapter.index}|${chapter.url}"

    private fun bookFileSet(bookUrl: String): MutableSet<String> =
        indexedFiles.computeIfAbsent(bookUrl) {
            val set = ConcurrentHashMap.newKeySet<String>()
            val existing = bookDir(bookUrl).list()
            if (existing != null) {
                for (name in existing) {
                    if (name.endsWith(".txt")) set.add(name)
                }
            }
            set
        }

    private fun putMemory(key: String, content: String) = synchronized(memLock) {
        memory[key] = content
        while (memory.size > 24) {
            val eldest = memory.entries.firstOrNull()?.key ?: break
            memory.remove(eldest)
        }
    }

    fun peekMemory(bookUrl: String, chapter: BookChapter): String? = synchronized(memLock) {
        memory[memKey(bookUrl, chapter)]
    }

    fun has(bookUrl: String, chapter: BookChapter): Boolean {
        if (peekMemory(bookUrl, chapter) != null) return true
        return chapterFileName(chapter) in bookFileSet(bookUrl)
    }

    /** Fast batch check returning all cached chapter indices for [bookUrl] using the in-memory filename index. */
    fun cachedIndices(bookUrl: String, chapters: List<BookChapter>): Set<Int> {
        if (chapters.isEmpty()) return emptySet()
        val names = bookFileSet(bookUrl)
        if (names.isEmpty()) return emptySet()
        val result = HashSet<Int>(names.size)
        for (ch in chapters) {
            if (!ch.isVolume && chapterFileName(ch) in names) {
                result.add(ch.index)
            }
        }
        return result
    }

    fun read(bookUrl: String, chapter: BookChapter): String? {
        val key = memKey(bookUrl, chapter)
        synchronized(memLock) { memory[key]?.let { return it } }
        val f = chapterFile(bookUrl, chapter)
        if (!f.exists()) return null
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
        if (text != null) putMemory(key, text)
        return text
    }

    fun write(bookUrl: String, chapter: BookChapter, content: String, notify: Boolean = true) {
        if (content.isBlank()) return
        putMemory(memKey(bookUrl, chapter), content)
        val written = runCatching { atomicWrite(chapterFile(bookUrl, chapter), content) }.isSuccess
        if (written) {
            indexedFiles[bookUrl]?.add(chapterFileName(chapter))
            if (notify) notifyChanged()
        }
    }

    fun notifyChanged() {
        mutableVersion.value = mutableVersion.value + 1
    }

    fun clearBook(bookUrl: String) {
        synchronized(memLock) {
            val prefix = "$bookUrl|"
            memory.keys.removeAll { it.startsWith(prefix) }
        }
        runCatching { bookDir(bookUrl).deleteRecursively() }
        indexedFiles.remove(bookUrl)
        notifyChanged()
    }

    fun totalSizeBytes(): Long {
        if (!chaptersDir.exists()) return 0L
        return runCatching {
            chaptersDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun clearAll() {
        synchronized(memLock) { memory.clear() }
        runCatching { chaptersDir.deleteRecursively() }
        indexedFiles.clear()
        notifyChanged()
    }
}

class ReaderSettingsStore(private val rootDir: File) {
    private val file = File(rootDir, "reader_settings.json")
    private val backgroundsDir = File(rootDir, "backgrounds")
    val backgroundsDirectory: File get() = backgroundsDir
    private val mutable = MutableStateFlow(read())
    val settings: StateFlow<ReaderSettings> = mutable.asStateFlow()

    private fun read(): ReaderSettings {
        if (!file.exists()) return ReaderSettings()
        return runCatching {
            BookJson.decodeFromString(ReaderSettings.serializer(), file.readText(Charsets.UTF_8))
        }.getOrDefault(ReaderSettings())
    }

    fun update(transform: (ReaderSettings) -> ReaderSettings) {
        val next = transform(mutable.value)
        mutable.value = next
        runCatching { atomicWrite(file, BookJson.encodeToString(ReaderSettings.serializer(), next)) }
    }

    fun replace(next: ReaderSettings) {
        mutable.value = next
        runCatching { atomicWrite(file, BookJson.encodeToString(ReaderSettings.serializer(), next)) }
    }

    /** Copies a user-picked background image into app-private storage so permissions never expire. */
    fun saveBackgroundImage(bytes: ByteArray, extension: String = "jpg"): String {
        backgroundsDir.mkdirs()
        val ext = extension.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "jpg" }
        val target = File(backgroundsDir, "bg_${System.currentTimeMillis()}.$ext")
        target.writeBytes(bytes)
        return target.absolutePath
    }

    fun deleteBackgroundImage(path: String?) {
        if (path.isNullOrBlank()) return
        val f = File(path)
        if (f.parentFile?.canonicalPath == backgroundsDir.canonicalPath) {
            runCatching { f.delete() }
        }
    }
}

class BookSearchHistoryStore(private val rootDir: File) {
    private val file = File(rootDir, "search_history.json")
    private val mutable = MutableStateFlow(read())
    val history: StateFlow<List<String>> = mutable.asStateFlow()

    private fun read(): List<String> {
        if (!file.exists()) return emptyList()
        return runCatching {
            BookJson.decodeFromString(ListSerializer(String.serializer()), file.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    fun record(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val next = (listOf(trimmed) + mutable.value.filterNot { it == trimmed }).take(20)
        mutable.value = next
        runCatching { atomicWrite(file, BookJson.encodeToString(ListSerializer(String.serializer()), next)) }
    }

    fun remove(query: String) {
        val next = mutable.value.filterNot { it == query }
        mutable.value = next
        runCatching { atomicWrite(file, BookJson.encodeToString(ListSerializer(String.serializer()), next)) }
    }

    fun clear() {
        mutable.value = emptyList()
        runCatching { file.delete() }
    }
}
