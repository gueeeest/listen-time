package io.github.marckuku.listentime.core.book.store

import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.BookSourceImportResult
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * Diff summary produced when importing or refreshing HTTP TTS sources from a remote URL.
 */
data class HttpTtsUrlRefreshResult(
    val addedSources: Int,
    val updatedSources: Int,
    val removedSources: Int,
    val addedVoices: Int,
    val removedVoices: Int,
    val removedSourceIds: Set<Long>,
    val updatedSourceIds: Set<Long>,
    val removedTonesBySource: Map<Long, Set<String>>,
) {
    val totalImported: Int get() = addedSources + updatedSources
}

/**
 * Local JSON store for Legado-compatible HTTP TTS engines (`books/http_tts.json`).
 */
class HttpTtsStore(dir: File) {
    private val file = File(dir, "http_tts.json")
    private val lock = Any()
    private val _sources = MutableStateFlow<List<HttpTtsSource>>(loadFromDisk())
    val sources: StateFlow<List<HttpTtsSource>> = _sources.asStateFlow()

    fun get(id: Long): HttpTtsSource? = _sources.value.firstOrNull { it.id == id }

    fun importJson(rawJson: String): BookSourceImportResult {
        val parsed = HttpTtsSource.parseList(rawJson)
        if (parsed.isEmpty()) return BookSourceImportResult(0, 0, 0)
        return upsertAll(parsed)
    }

    fun upsert(source: HttpTtsSource): HttpTtsSource {
        val normalized = source.copy(
            name = source.name.trim(),
            url = source.url.trim(),
            lastUpdateTime = System.currentTimeMillis(),
        )
        synchronized(lock) {
            val map = LinkedHashMap<Long, HttpTtsSource>()
            _sources.value.forEach { map[it.id] = it }
            map[normalized.id] = normalized
            val next = map.values.toList()
            _sources.value = next
            persist(next)
        }
        return normalized
    }

    fun upsertAll(incoming: List<HttpTtsSource>): BookSourceImportResult {
        var added = 0
        var updated = 0
        var skipped = 0
        synchronized(lock) {
            val list = _sources.value.toMutableList()
            val claimedIndices = HashSet<Int>()
            for (raw in incoming) {
                val name = raw.name.trim()
                val url = raw.url.trim()
                if (name.isEmpty() || url.isEmpty()) {
                    skipped++
                    continue
                }
                val item = raw.copy(name = name, url = url)
                val byId = if (item.id != 0L) {
                    list.indexOfFirst { it.id == item.id }.takeIf { it >= 0 && it !in claimedIndices } ?: -1
                } else {
                    -1
                }
                val existingIdx = if (byId >= 0) {
                    byId
                } else {
                    list.indexOfFirst { it.name == item.name && it.url == item.url }
                }
                if (existingIdx >= 0) {
                    val keepId = list[existingIdx].id
                    list[existingIdx] = item.copy(id = keepId)
                    claimedIndices.add(existingIdx)
                    updated++
                } else {
                    // Guard against duplicate or zero IDs inside community packs.
                    var uniqueId = if (item.id != 0L) item.id else System.currentTimeMillis()
                    while (uniqueId == 0L || list.any { it.id == uniqueId }) uniqueId++
                    list.add(item.copy(id = uniqueId))
                    claimedIndices.add(list.lastIndex)
                    added++
                }
            }
            _sources.value = list
            persist(list)
        }
        return BookSourceImportResult(added, updated, skipped)
    }

    /**
     * Merges a freshly fetched list of [HttpTtsSource]s from [importUrl] against local state,
     * preserving existing source IDs where matched, diffing speaker catalogs (`toneID`s), and
     * removing sources that disappeared from [importUrl] when [isInitialImport] is false.
     */
    fun refreshFromUrl(
        importUrl: String,
        incomingRaw: List<HttpTtsSource>,
        isInitialImport: Boolean = false,
    ): HttpTtsUrlRefreshResult {
        val trimmedUrl = importUrl.trim()
        val validIncoming = incomingRaw.mapNotNull { raw ->
            val name = raw.name.trim()
            val url = raw.url.trim()
            if (name.isEmpty() || url.isEmpty()) null
            else raw.copy(name = name, url = url, importUrl = trimmedUrl)
        }
        var addedSources = 0
        var updatedSources = 0
        var removedSources = 0
        var addedVoices = 0
        var removedVoices = 0
        val removedSourceIds = LinkedHashSet<Long>()
        val updatedSourceIds = LinkedHashSet<Long>()
        val removedTonesBySource = LinkedHashMap<Long, Set<String>>()

        synchronized(lock) {
            val current = _sources.value.toMutableList()
            val existingFromUrlIndices = current.indices.filter { current[it].importUrl == trimmedUrl }
            val claimedIndices = HashSet<Int>()

            for (item in validIncoming) {
                val byId = if (item.id != 0L) {
                    current.indexOfFirst { it.id == item.id }.takeIf { it >= 0 && it !in claimedIndices } ?: -1
                } else {
                    -1
                }
                val byUrlAndName = if (byId < 0) {
                    existingFromUrlIndices.firstOrNull { idx -> idx !in claimedIndices && current[idx].name == item.name } ?: -1
                } else {
                    -1
                }
                val byUrlAndRule = if (byId < 0 && byUrlAndName < 0) {
                    existingFromUrlIndices.firstOrNull { idx -> idx !in claimedIndices && current[idx].url == item.url } ?: -1
                } else {
                    -1
                }
                val bySingleSub = if (byId < 0 && byUrlAndName < 0 && byUrlAndRule < 0 &&
                    existingFromUrlIndices.size == 1 && validIncoming.size == 1
                ) {
                    existingFromUrlIndices.single().takeIf { it !in claimedIndices } ?: -1
                } else {
                    -1
                }
                val byLegacy = if (byId < 0 && byUrlAndName < 0 && byUrlAndRule < 0 && bySingleSub < 0) {
                    current.indexOfFirst { it.name == item.name && it.url == item.url }
                        .takeIf { it >= 0 && it !in claimedIndices } ?: -1
                } else {
                    -1
                }
                val existingIdx = sequenceOf(byId, byUrlAndName, byUrlAndRule, bySingleSub, byLegacy)
                    .firstOrNull { it >= 0 } ?: -1

                if (existingIdx >= 0) {
                    val prev = current[existingIdx]
                    val keepId = prev.id
                    val oldTones = prev.speakers.mapTo(LinkedHashSet()) { it.toneID }
                    val newTones = item.speakers.mapTo(LinkedHashSet()) { it.toneID }
                    val addedForSrc = (newTones - oldTones).size
                    val removedForSrc = oldTones - newTones
                    if (!isInitialImport) {
                        addedVoices += addedForSrc
                        removedVoices += removedForSrc.size
                    }
                    if (removedForSrc.isNotEmpty()) {
                        removedTonesBySource[keepId] = removedForSrc
                    }
                    val replacement = item.copy(id = keepId, importUrl = trimmedUrl)
                    val changed = prev.copy(lastUpdateTime = 0L) != replacement.copy(lastUpdateTime = 0L)
                    current[existingIdx] = replacement
                    claimedIndices.add(existingIdx)
                    if (changed || isInitialImport) {
                        updatedSources++
                        updatedSourceIds.add(keepId)
                    }
                } else {
                    var uniqueId = if (item.id != 0L) item.id else System.currentTimeMillis()
                    while (uniqueId == 0L || current.any { it.id == uniqueId }) uniqueId++
                    current.add(item.copy(id = uniqueId, importUrl = trimmedUrl))
                    claimedIndices.add(current.lastIndex)
                    addedSources++
                    if (!isInitialImport) {
                        addedVoices += item.speakers.size
                    }
                }
            }

            if (!isInitialImport) {
                val droppedIndices = existingFromUrlIndices.filter { it !in claimedIndices }.sortedDescending()
                for (dropIdx in droppedIndices) {
                    val dropped = current.removeAt(dropIdx)
                    removedSourceIds.add(dropped.id)
                    removedSources++
                    removedVoices += dropped.speakers.size
                }
            }

            _sources.value = current
            persist(current)
        }

        return HttpTtsUrlRefreshResult(
            addedSources = addedSources,
            updatedSources = updatedSources,
            removedSources = removedSources,
            addedVoices = addedVoices,
            removedVoices = removedVoices,
            removedSourceIds = removedSourceIds,
            updatedSourceIds = updatedSourceIds,
            removedTonesBySource = removedTonesBySource,
        )
    }

    fun remove(id: Long) = removeAll(setOf(id))

    fun removeAll(ids: Set<Long>) {
        synchronized(lock) {
            val next = _sources.value.filterNot { it.id in ids }
            _sources.value = next
            persist(next)
        }
    }

    fun clear() {
        synchronized(lock) {
            _sources.value = emptyList()
            persist(emptyList())
        }
    }

    fun replaceAll(list: List<HttpTtsSource>) {
        synchronized(lock) {
            _sources.value = list
            persist(list)
        }
    }

    fun exportJson(items: List<HttpTtsSource> = _sources.value): String {
        val elem = BookJson.encodeToJsonElement(ListSerializer(HttpTtsSource.serializer()), items)
        val cleaned = if (elem is JsonArray) {
            JsonArray(
                elem.map { item ->
                    if (item is JsonObject && "importUrl" in item) {
                        JsonObject(item.filterKeys { it != "importUrl" })
                    } else {
                        item
                    }
                },
            )
        } else {
            elem
        }
        return BookJson.encodeToString(JsonArray.serializer(), cleaned as JsonArray)
    }

    private fun loadFromDisk(): List<HttpTtsSource> {
        if (!file.exists()) return emptyList()
        return runCatching {
            BookJson.decodeFromString(ListSerializer(HttpTtsSource.serializer()), file.readText())
        }.getOrDefault(emptyList())
    }

    private fun persist(list: List<HttpTtsSource>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(BookJson.encodeToString(ListSerializer(HttpTtsSource.serializer()), list))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
