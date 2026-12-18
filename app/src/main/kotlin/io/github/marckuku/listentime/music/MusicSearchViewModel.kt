package io.github.marckuku.listentime.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.marckuku.listentime.XmApplication
import io.github.marckuku.listentime.browse.SearchHistoryStore
import io.github.marckuku.listentime.core.model.MusicItem
import io.github.marckuku.listentime.core.model.PluginMedia
import io.github.marckuku.listentime.core.model.SearchHistory
import io.github.marckuku.listentime.core.plugin.InstalledPlugin
import io.github.marckuku.listentime.core.plugin.MusicCatalog
import io.github.marckuku.listentime.core.plugin.SearchType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Results are kept per plugin (or [AggregateSearchSource]) and type, so switching back shows them at once. */
data class MusicSearchState(
    val keyword: String? = null,
    val history: List<String> = emptyList(),
    val results: Map<Pair<String, SearchType>, Paged<PluginMedia>> = emptyMap(),
    /** True while an aggregate search is still waiting on remaining sources. */
    val aggregateActive: Set<SearchType> = emptySet(),
    /** Signature of the platforms used for each cached aggregate tab, so scope edits refresh cleanly. */
    val aggregateScopes: Map<SearchType, List<String>> = emptyMap(),
    /** A search opened for one plugin and type, as when a song's artist or album was not found: shown first. */
    val pinned: Pair<String, SearchType>? = null,
)

/**
 * The types a plugin searches, as it declares them; all of them when it does not say. Its `defaultSearchType` comes
 * first, so it is the one opened.
 */
fun InstalledPlugin.searchTypes(): List<SearchType> {
    val declared = (info.declared["supportedSearchType"] as? JsonArray)
        ?.mapNotNull { SearchType.fromKey((it as? JsonPrimitive)?.contentOrNull) }?.distinct()
        ?.takeIf { it.isNotEmpty() } ?: SearchType.entries
    val first = SearchType.fromKey((info.declared["defaultSearchType"] as? JsonPrimitive)?.contentOrNull)
    return if (first != null && first in declared) listOf(first) + (declared - first) else declared
}

/** Resolves the active aggregate platforms: user's saved selection if set, otherwise the first 5 enabled sources. */
fun resolveAggregatePlatforms(sources: List<InstalledPlugin>, savedScope: Set<String>?): List<InstalledPlugin> {
    if (savedScope != null) return sources.filter { it.platform in savedScope }
    return sources.take(DefaultAggregateLimit)
}

private const val DefaultAggregateLimit = 5
private const val AggregateConcurrency = 4

/** 音乐's search: one keyword across single or aggregated enabled plugins, cached per (source, type). */
class MusicSearchViewModel(private val catalog: MusicCatalog, private val historyStore: SearchHistoryStore) : ViewModel() {
    private val mutable = MutableStateFlow(MusicSearchState())
    val state: StateFlow<MusicSearchState> = mutable.asStateFlow()
    private val jobs = HashMap<Pair<String, SearchType>, Job>()

    init {
        viewModelScope.launch {
            val history = withContext(Dispatchers.IO) { historyStore.read() }
            mutable.update { it.copy(history = history) }
        }
    }

    /** Starts a new search for [raw]; false when it is not a keyword, so nothing changes. */
    fun submit(raw: String): Boolean {
        val keyword = SearchHistory.keyword(raw) ?: return false
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        mutable.update {
            it.copy(
                keyword = keyword,
                results = emptyMap(),
                aggregateActive = emptySet(),
                aggregateScopes = emptyMap(),
                history = SearchHistory.record(it.history, keyword),
            )
        }
        saveHistory()
        return true
    }

    /** Back to the history, as when the field is cleared. */
    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        mutable.update {
            it.copy(keyword = null, results = emptyMap(), aggregateActive = emptySet(), aggregateScopes = emptyMap(), pinned = null)
        }
    }

    /** Searches [raw] on [platform] and opens it on [type]; the user's chosen source stays as it was. */
    fun searchFor(raw: String, platform: String, type: SearchType) {
        if (submit(raw)) mutable.update { it.copy(pinned = platform to type) }
    }

    /** The user picked a source, so a pinned plugin no longer applies. */
    fun unpin() = mutable.update { it.copy(pinned = null) }

    fun removeHistory(keyword: String) {
        mutable.update { it.copy(history = it.history - keyword) }
        saveHistory()
    }

    fun clearHistory() {
        mutable.update { it.copy(history = emptyList()) }
        saveHistory()
    }

    /** Searches single [platform] for [type] if it has not been yet. */
    fun open(platform: String, type: SearchType) {
        val key = platform to type
        val current = mutable.value.results[key]
        if (mutable.value.keyword == null || (current != null && (current.page > 0 || current.loading))) return
        load(key)
    }

    /** Runs concurrent aggregate search across [platforms] for [type], streaming and interleaving results by rank. */
    fun openAggregate(platforms: List<String>, type: SearchType, force: Boolean = false) {
        val keyword = mutable.value.keyword ?: return
        val key = AggregateSearchSource to type
        val sameScope = mutable.value.aggregateScopes[type] == platforms
        val existing = mutable.value.results[key]
        if (!force && sameScope && existing != null && (existing.page > 0 || existing.loading)) return

        jobs.remove(key)?.cancel()
        if (platforms.isEmpty()) {
            mutable.update {
                it.copy(
                    results = it.results + (key to Paged(items = emptyList(), page = 1, loading = false, isEnd = true)),
                    aggregateActive = it.aggregateActive - type,
                    aggregateScopes = it.aggregateScopes + (type to emptyList()),
                )
            }
            return
        }

        mutable.update {
            it.copy(
                results = it.results + (key to Paged(loading = true, isEnd = true)),
                aggregateActive = it.aggregateActive + type,
                aggregateScopes = it.aggregateScopes + (type to platforms),
            )
        }

        jobs[key] = viewModelScope.launch {
            val semaphore = Semaphore(AggregateConcurrency)
            val buckets = LinkedHashMap<String, List<PluginMedia>>()
            platforms.forEach { buckets[it] = emptyList() }
            var anySucceeded = false
            val bucketLock = Any()

            try {
                coroutineScope {
                    platforms.map { platform ->
                        async {
                            val pageResult = semaphore.withPermit {
                                try {
                                    catalog.search(platform, keyword, 1, type)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            if (mutable.value.keyword != keyword) return@async
                            if (pageResult != null) {
                                val merged = synchronized(bucketLock) {
                                    anySucceeded = true
                                    buckets[platform] = pageResult.items
                                    interleave(platforms, buckets)
                                }
                                edit(key) {
                                    it.copy(items = merged, page = 1, loading = false, failed = false, isEnd = true)
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (mutable.value.keyword != keyword) return@launch
                edit(key) { current ->
                    current.copy(
                        page = if (anySucceeded) 1 else 0,
                        loading = false,
                        failed = !anySucceeded,
                        isEnd = true,
                    )
                }
            } finally {
                if (mutable.value.keyword == keyword) {
                    mutable.update { it.copy(aggregateActive = it.aggregateActive - type) }
                }
            }
        }
    }

    fun loadMore(platform: String, type: SearchType) {
        if (platform == AggregateSearchSource) return
        val current = mutable.value.results[platform to type] ?: return
        if (current.page > 0 && !current.loading && !current.failed && !current.isEnd) load(platform to type)
    }

    fun retry(platform: String, type: SearchType, aggregatePlatforms: List<String> = emptyList()) {
        if (platform == AggregateSearchSource) {
            openAggregate(aggregatePlatforms, type, force = true)
            return
        }
        if (mutable.value.results[platform to type]?.loading != true) load(platform to type)
    }

    /** Round-robin interleave so each source's top exact match appears near the top of the screen. */
    private fun interleave(order: List<String>, buckets: Map<String, List<PluginMedia>>): List<PluginMedia> {
        val maxLen = order.maxOfOrNull { buckets[it]?.size ?: 0 } ?: 0
        val out = ArrayList<PluginMedia>()
        val seen = HashSet<String>()
        for (rank in 0 until maxLen) {
            for (platform in order) {
                val item = buckets[platform]?.getOrNull(rank) ?: continue
                val dedupeKey = if (item is MusicItem) "${item.platform}:${item.id}" else "${item.platform}:${item.id}"
                if (seen.add(dedupeKey)) out += item
            }
        }
        return out
    }

    private fun load(key: Pair<String, SearchType>) {
        val keyword = mutable.value.keyword ?: return
        val page = (mutable.value.results[key]?.page ?: 0) + 1
        edit(key) { it.copy(loading = true, failed = false) }
        jobs[key] = viewModelScope.launch {
            try {
                val result = catalog.search(key.first, keyword, page, key.second)
                if (mutable.value.keyword != keyword) return@launch
                edit(key) {
                    val items = (it.items + result.items).distinctBy { item -> item.id }
                    val added = items.size > it.items.size
                    it.copy(items = items, page = page, loading = false, isEnd = result.isEnd || !added)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (mutable.value.keyword == keyword) edit(key) { it.copy(loading = false, failed = true) }
            }
        }
    }

    private fun edit(key: Pair<String, SearchType>, change: (Paged<PluginMedia>) -> Paged<PluginMedia>) =
        mutable.update { it.copy(results = it.results + (key to change(it.results[key] ?: Paged()))) }

    private fun saveHistory() {
        val history = mutable.value.history
        viewModelScope.launch(Dispatchers.IO) { historyStore.write(history) }
    }

    companion object {
        fun factory(app: XmApplication) = viewModelFactory {
            initializer { MusicSearchViewModel(app.musicCatalog, app.musicSearchHistory) }
        }
    }
}
