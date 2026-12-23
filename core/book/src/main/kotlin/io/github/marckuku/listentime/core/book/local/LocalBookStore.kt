package io.github.marckuku.listentime.core.book.local

import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class LocalImportResult(
    val book: Book,
    val chapters: List<BookChapter>,
    val alreadyOnShelf: Boolean,
)

/**
 * Manages app-private copies of user-imported local TXT and EPUB files under `books/local/`,
 * physically separated from online [ChapterCache] so clearing chapter cache never deletes local books.
 */
class LocalBookStore(private val rootDir: File) {
    private val localDir = File(rootDir, "local")
    private val coversDir = File(rootDir, "covers")
    private val memLock = Any()
    private val chapterMemory = LinkedHashMap<String, String>(16, 0.75f, true)
    private val fileCache = ConcurrentHashMap<String, File>()

    fun bookUrlFor(fileName: String): String = "local://$fileName"

    fun fileFor(book: Book): File? {
        if (!book.isLocal) return null
        val storedName = book.getVariable(Book.VAR_LOCAL_FILE).takeIf { it.isNotBlank() }
            ?: book.bookUrl.removePrefix("local://").takeIf { it.isNotBlank() }
            ?: return null
        val safeName = storedName.substringAfterLast('/').substringAfterLast('\\')
        if (safeName.isBlank()) return null
        val file = fileCache.computeIfAbsent(safeName) { File(localDir, it) }
        return file.takeIf { it.exists() && it.isFile }
    }

    fun copyFromStream(
        input: InputStream,
        displayName: String,
        mimeType: String? = null,
    ): Pair<File, String> {
        localDir.mkdirs()
        val tmp = File.createTempFile("import_", ".tmp", localDir)
        var head = ByteArray(4)
        var headLen = 0
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            BufferedInputStream(input, 64 * 1024).use { bis ->
                FileOutputStream(tmp).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = bis.read(buf)
                        if (n <= 0) break
                        if (headLen < 4) {
                            val take = minOf(4 - headLen, n)
                            System.arraycopy(buf, 0, head, headLen, take)
                            headLen += take
                        }
                        digest.update(buf, 0, n)
                        fos.write(buf, 0, n)
                    }
                }
            }
            if (tmp.length() <= 0L) error("Empty file")
            val format = detectFormat(displayName, mimeType, head, headLen)
                ?: error("Unsupported book format")
            val hash = digest.digest().take(12).joinToString("") { "%02x".format(it) }
            val ext = if (format == Book.LOCAL_FORMAT_EPUB) "epub" else "txt"
            val target = File(localDir, "$hash.$ext")
            if (target.exists() && target.length() == tmp.length()) {
                tmp.delete()
            } else {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            fileCache[target.name] = target
            return target to format
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    fun saveExtractedCover(fileNameStem: String, bytes: ByteArray, ext: String = "jpg"): String? {
        if (bytes.isEmpty()) return null
        coversDir.mkdirs()
        val safeExt = when (ext.lowercase()) {
            "png" -> "png"
            "webp" -> "webp"
            else -> "jpg"
        }
        val target = File(coversDir, "local_${fileNameStem}.$safeExt")
        return runCatching {
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrNull()
    }

    fun readChapter(book: Book, chapter: BookChapter): String? {
        val key = "${book.bookUrl}|${chapter.index}|${chapter.url}"
        synchronized(memLock) { chapterMemory[key]?.let { return it } }
        val file = fileFor(book) ?: return null
        val text = runCatching {
            when {
                LocalTxtParser.isTxtChapterUrl(chapter.url) || book.localFormat == Book.LOCAL_FORMAT_TXT ->
                    LocalTxtParser.readChapter(file, chapter, book.localCharset)
                LocalEpubParser.isEpubChapterUrl(chapter.url) || book.localFormat == Book.LOCAL_FORMAT_EPUB ->
                    LocalEpubParser.readChapter(file, chapter)
                else -> ""
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (text != null) {
            synchronized(memLock) {
                chapterMemory[key] = text
                while (chapterMemory.size > 16) {
                    val eldest = chapterMemory.entries.firstOrNull()?.key ?: break
                    chapterMemory.remove(eldest)
                }
            }
        }
        return text
    }

    fun peekMemory(bookUrl: String, chapter: BookChapter): String? = synchronized(memLock) {
        chapterMemory["$bookUrl|${chapter.index}|${chapter.url}"]
    }

    fun clearMemory(bookUrl: String) = synchronized(memLock) {
        val prefix = "$bookUrl|"
        chapterMemory.entries.removeIf { it.key.startsWith(prefix) }
    }

    fun clearAllMemory() = synchronized(memLock) {
        chapterMemory.clear()
        fileCache.clear()
    }

    fun localFileName(book: Book): String? {
        if (!book.isLocal) return null
        val storedName = book.getVariable(Book.VAR_LOCAL_FILE).takeIf { it.isNotBlank() }
            ?: book.bookUrl.removePrefix("local://").takeIf { it.isNotBlank() }
            ?: return null
        val safeName = storedName.substringAfterLast('/').substringAfterLast('\\')
        return safeName.takeIf { it.isNotBlank() && ".." !in it && !it.startsWith(".") }
    }

    fun writeRestoredFile(fileName: String, input: InputStream): File? {
        if (fileName.isBlank() || '/' in fileName || '\\' in fileName || ".." in fileName || fileName.startsWith(".")) {
            return null
        }
        localDir.mkdirs()
        val target = File(localDir, fileName)
        val tmp = File(localDir, "$fileName.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            fileCache[target.name] = target
            return target
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    fun pruneUnused(keepFileNames: Set<String>) {
        localDir.listFiles().orEmpty().forEach { f ->
            if (f.isFile && f.name !in keepFileNames) {
                f.delete()
                fileCache.remove(f.name)
            }
        }
    }

    fun deleteLocalAssets(book: Book, remainingBooks: List<Book>) {
        if (!book.isLocal) return
        clearMemory(book.bookUrl)
        val fileName = book.getVariable(Book.VAR_LOCAL_FILE).takeIf { it.isNotBlank() }
            ?: book.bookUrl.removePrefix("local://")
        val stillUsed = remainingBooks.any { other ->
            other.isLocal && (
                other.bookUrl == book.bookUrl ||
                    other.getVariable(Book.VAR_LOCAL_FILE) == fileName
                )
        }
        if (!stillUsed && fileName.isNotBlank()) {
            val f = File(localDir, fileName.substringAfterLast('/'))
            f.delete()
            fileCache.remove(f.name)
        }
        book.coverUrl?.let { coverPath ->
            val coverFile = File(coverPath)
            if (coverFile.parentFile == coversDir && coverFile.name.startsWith("local_")) {
                val coverStillUsed = remainingBooks.any { it.coverUrl == coverPath || it.customCoverUrl == coverPath }
                if (!coverStillUsed) coverFile.delete()
            }
        }
    }

    companion object {
        fun detectFormat(
            displayName: String,
            mimeType: String?,
            head: ByteArray,
            headLen: Int,
        ): String? {
            val lower = displayName.lowercase()
            val isZipMagic = headLen >= 4 &&
                head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
                (head[2] == 0x03.toByte() || head[2] == 0x05.toByte())
            return when {
                lower.endsWith(".epub") || mimeType.equals("application/epub+zip", ignoreCase = true) ->
                    Book.LOCAL_FORMAT_EPUB
                lower.endsWith(".txt") || mimeType?.startsWith("text/", ignoreCase = true) == true ->
                    if (isZipMagic) Book.LOCAL_FORMAT_EPUB else Book.LOCAL_FORMAT_TXT
                isZipMagic -> Book.LOCAL_FORMAT_EPUB
                mimeType.isNullOrBlank() || mimeType.equals("application/octet-stream", ignoreCase = true) -> {
                    val isUtf16Bom = headLen >= 2 && (
                        (head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) ||
                            (head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte())
                        )
                    val hasNull = (0 until headLen).any { head[it] == 0.toByte() }
                    if (isUtf16Bom || !hasNull) Book.LOCAL_FORMAT_TXT else null
                }
                else -> null
            }
        }
    }
}
