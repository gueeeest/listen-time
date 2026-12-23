package io.github.marckuku.listentime.core.book

import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.BookSource
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.ReaderSettings
import io.github.marckuku.listentime.core.book.model.RssSource
import io.github.marckuku.listentime.core.book.narration.MultiRoleBackupData
import io.github.marckuku.listentime.core.book.store.CoverScope
import io.github.marckuku.listentime.core.book.store.Purification
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

const val BOOK_ASSET_BG_PREFIX = "asset://backgrounds/"
const val BOOK_ASSET_COVER_PREFIX = "asset://covers/"
const val ZIP_ASSET_BG_PREFIX = "assets/backgrounds/"
const val ZIP_ASSET_COVER_PREFIX = "assets/covers/"
const val ZIP_ASSET_LOCAL_PREFIX = "assets/local/"

@Serializable
data class BookBackupData(
    val includeLocalBooks: Boolean = false,
    val sources: List<BookSource> = emptyList(),
    val shelf: List<Book> = emptyList(),
    val rssFeeds: List<RssSource> = emptyList(),
    val rssRecords: RssStore.Records = RssStore.Records(),
    val readerSettings: ReaderSettings = ReaderSettings(),
    val purification: Purification = Purification(),
    val httpTts: List<HttpTtsSource> = emptyList(),
    val coverScope: CoverScope = CoverScope(),
    val localTocs: Map<String, List<BookChapter>> = emptyMap(),
    val multiRole: MultiRoleBackupData? = null,
) {
    val localBookCount: Int get() = if (includeLocalBooks) shelf.count { it.isLocal } else 0

    companion object {
        fun encode(data: BookBackupData): String =
            BookJson.encodeToString(serializer(), data)

        fun decode(rawJson: String): BookBackupData =
            BookJson.decodeFromString(serializer(), rawJson)
    }
}

data class BookBackupAsset(
    val entryPath: String,
    val file: File,
)

data class BookBackupExport(
    val data: BookBackupData,
    val json: String,
    val assets: List<BookBackupAsset>,
)

data class LocalBooksStats(
    val count: Int,
    val totalBytes: Long,
)

internal fun isSafeAssetFileName(name: String): Boolean =
    name.isNotBlank() &&
        !name.startsWith(".") &&
        '/' !in name &&
        '\\' !in name &&
        ".." !in name

internal fun writeStreamAtomically(target: File, input: InputStream) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    try {
        FileOutputStream(tmp).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    } catch (t: Throwable) {
        tmp.delete()
        throw t
    }
}
