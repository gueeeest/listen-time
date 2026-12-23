package io.github.marckuku.listentime.core.book.store

import android.graphics.Bitmap
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.BookSource
import io.github.marckuku.listentime.core.book.model.SearchBook
import io.github.marckuku.listentime.core.book.model.normalizeBookKey
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class CoverScope(val byGroup: Boolean = false, val selected: Set<String> = emptySet()) {
    fun includes(source: BookSource): Boolean = selected.isEmpty() ||
        if (byGroup) source.groups().any { it in selected } else source.bookSourceUrl in selected
}

data class CoverAlbum(val id: String, val name: String, val images: List<File>)

/** All file operations run on IO. Album names never become paths. */
class BookCoverStore(private val root: File) {
    private val albums = File(root, "cover-albums")
    private val scopeFile = File(root, "cover-scope.json")
    val coversDirectory: File get() = File(root, "covers")
    private fun cache(book: Book) = File(root, "cover-search/${stableHash(normalizeBookKey(book.name, book.author))}.json")

    fun scope(): CoverScope = runCatching {
        BookJson.decodeFromString(CoverScope.serializer(), scopeFile.readText())
    }.getOrDefault(CoverScope())

    fun saveScope(scope: CoverScope) = atomicWrite(scopeFile, BookJson.encodeToString(CoverScope.serializer(), scope))

    @Synchronized
    internal fun cached(book: Book): List<SearchBook> = runCatching {
        BookJson.decodeFromString<List<SearchBook>>(cache(book).readText())
    }.getOrDefault(emptyList())

    @Synchronized
    internal fun save(book: Book, results: List<SearchBook>) {
        if (results.isEmpty()) return
        // Keep other groups, including duplicate URLs that could belong to a different scope.
        val merged = (results + cached(book)).distinctBy { it.origin }
        atomicWrite(cache(book), BookJson.encodeToString(merged))
    }

    private fun directory(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(albums, id)
    }

    fun listAlbums(): List<CoverAlbum> = albums.listFiles().orEmpty().mapNotNull { dir ->
        runCatching {
            val name = File(directory(dir.name), "name").readText()
            val images = dir.listFiles().orEmpty().filter { it.extension == "jpg" }.sortedByDescending { it.lastModified() }
            CoverAlbum(dir.name, name, images)
        }.getOrNull()
    }.sortedBy { it.name }

    fun nameAlbum(id: String?, name: String): String {
        require(name.isNotBlank())
        val dir = directory(id ?: UUID.randomUUID().toString())
        atomicWrite(File(dir, "name"), name.trim())
        return dir.name
    }

    fun removeAlbum(id: String) = check(directory(id).deleteRecursively())

    fun removeImage(id: String, image: File) {
        require(image.parentFile == directory(id) && image.extension == "jpg")
        check(image.delete())
    }

    fun addImage(id: String, bitmap: Bitmap) {
        val dir = directory(id)
        check(dir.isDirectory)
        val tmp = File.createTempFile("import", ".part", dir)
        try {
            tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            val hash = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
            val target = File(dir, "$hash.jpg")
            if (!target.exists()) check(tmp.renameTo(target))
        } finally {
            tmp.delete()
        }
    }

    // A selected cover belongs to the book even after an album or original document is removed.
    fun pin(bitmap: Bitmap): String = pin { file ->
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
    }

    fun pin(id: String, image: File): String {
        require(image.parentFile == directory(id) && image.extension == "jpg")
        return pin { image.copyTo(it, overwrite = true) }
    }

    private fun pin(write: (File) -> Unit): String {
        val target = File.createTempFile("cover-", ".jpg", File(root, "covers").apply { mkdirs() })
        try {
            write(target)
            return target.absolutePath
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }
}
