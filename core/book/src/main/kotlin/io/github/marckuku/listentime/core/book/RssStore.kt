package io.github.marckuku.listentime.core.book

import io.github.marckuku.listentime.core.book.model.*
import io.github.marckuku.listentime.core.book.store.atomicWrite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

class RssStore(root: File) {
    @Serializable
    data class Records(val history: List<RssArticle> = emptyList(), val favorites: List<RssArticle> = emptyList())

    private val sourcesFile = File(root, "rss-sources.json")
    private val recordsFile = File(root, "rss-records.json")
    private val sources = MutableStateFlow(runCatching {
        BookJson.decodeFromString<List<RssSource>>(sourcesFile.readText())
    }.getOrDefault(emptyList()))
    private val records = MutableStateFlow(runCatching {
        BookJson.decodeFromString<Records>(recordsFile.readText())
    }.getOrDefault(Records()))
    val feeds = sources.asStateFlow()
    val reading = records.asStateFlow()

    private fun save(list: List<RssSource>) {
        atomicWrite(sourcesFile, BookJson.encodeToString(list))
        sources.value = list
    }

    @Synchronized fun importFeeds(list: List<RssSource>) {
        val all = sources.value.associateBy { it.sourceUrl }.toMutableMap()
        for (feed in list) {
            all[feed.sourceUrl] = feed.copy(enabled = all[feed.sourceUrl]?.enabled ?: feed.enabled)
        }
        save(all.values.toList())
    }

    @Synchronized fun edit(url: String, change: (RssSource) -> RssSource?) =
        save(sources.value.mapNotNull { if (it.sourceUrl == url) change(it) else it })

    @Synchronized fun record(article: RssArticle, toggleFavorite: Boolean = false) {
        val current = records.value
        val next = if (toggleFavorite) {
            val rest = current.favorites.filterNot { it.id == article.id }
            current.copy(favorites = if (rest.size == current.favorites.size) listOf(article) + rest else rest)
        } else {
            current.copy(history = (listOf(article) + current.history.filterNot { it.id == article.id }).take(100))
        }
        atomicWrite(recordsFile, BookJson.encodeToString(next))
        records.value = next
    }

    @Synchronized fun replaceAll(feeds: List<RssSource>, readingRecords: Records) {
        atomicWrite(sourcesFile, BookJson.encodeToString(feeds))
        sources.value = feeds
        atomicWrite(recordsFile, BookJson.encodeToString(readingRecords))
        records.value = readingRecords
    }
}
