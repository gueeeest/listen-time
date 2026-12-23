package io.github.marckuku.listentime.core.speech

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Per-album glossary of character names, techniques and places, persisted atomically on device.
 *
 * Only albums with at least one entry are kept in the map, so the settings screen can list every modified album
 * directly from [glossaries].
 */
class AlbumGlossaryStore(private val file: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "speech/glossaries.json"))

    @Serializable
    private data class Snapshot(val albums: List<AlbumGlossary> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val mutable = MutableStateFlow(load())

    val glossaries: StateFlow<Map<String, AlbumGlossary>> = mutable.asStateFlow()

    fun forAlbum(albumId: String): AlbumGlossary? = mutable.value[albumId]

    fun entriesFor(albumId: String): List<GlossaryEntry> = mutable.value[albumId]?.entries.orEmpty()

    /** Every album with custom terms, most recently edited first. */
    fun allModified(): List<AlbumGlossary> =
        mutable.value.values.filter { it.entries.isNotEmpty() }.sortedByDescending { it.updatedAtMs }

    /**
     * Parses free-form user input into one or more terms and adds them to [albumId].
     *
     * Supports multiple items separated by commas, Chinese commas/ideographic commas, semicolons, spaces or newlines.
     * Also accepts explicit mappings like `wrong=right` or `wrong->right`.
     * Returns the number of newly added or updated terms.
     */
    fun addTerms(albumId: String, albumTitle: String, rawInput: String): Int {
        val parsed = parseGlossaryInput(rawInput)
        if (parsed.isEmpty()) return 0
        var changed = 0
        updateAlbum(albumId, albumTitle) { existing ->
            val byTerm = existing.associateBy { it.term }.toMutableMap()
            for (item in parsed) {
                val previous = byTerm[item.term]
                if (previous == null) {
                    byTerm[item.term] = item
                    changed += 1
                } else {
                    val mergedAliases = (previous.aliases + item.aliases).distinct().filter { it != item.term }
                    if (mergedAliases != previous.aliases || (item.strict && !previous.strict)) {
                        byTerm[item.term] = previous.copy(
                            aliases = mergedAliases,
                            strict = previous.strict || item.strict,
                        )
                        changed += 1
                    }
                }
            }
            byTerm.values.toList()
        }
        return changed
    }

    /** Records an explicit misrecognition -> proper noun mapping for [albumId]. */
    fun addAlias(albumId: String, albumTitle: String, wrongWord: String, correctTerm: String): Boolean {
        val wrong = wrongWord.trim()
        val right = correctTerm.trim()
        if (right.isEmpty()) return false
        val aliases = if (wrong.isNotEmpty() && wrong != right) listOf(wrong) else emptyList()
        var changed = false
        updateAlbum(albumId, albumTitle) { existing ->
            val byTerm = existing.associateBy { it.term }.toMutableMap()
            val previous = byTerm[right]
            if (previous == null) {
                byTerm[right] = GlossaryEntry(term = right, aliases = aliases)
                changed = true
            } else {
                val merged = (previous.aliases + aliases).distinct().filter { it != right }
                if (merged != previous.aliases) {
                    byTerm[right] = previous.copy(aliases = merged)
                    changed = true
                }
            }
            byTerm.values.toList()
        }
        return changed
    }

    /** Merges AI-extracted glossary entries (names, aliases, nicknames, pronouns) without overwriting user-picked pronouns. */
    fun mergeExtractedEntries(albumId: String, albumTitle: String, incoming: List<GlossaryEntry>): Int {
        if (incoming.isEmpty()) return 0
        var changed = 0
        updateAlbum(albumId, albumTitle) { existing ->
            val byTerm = existing.associateBy { it.term }.toMutableMap()
            for (item in incoming) {
                val term = item.term.trim()
                if (term.isEmpty()) continue
                val cleanAliases = item.aliases.map { it.trim() }.filter { it.isNotEmpty() && it != term }.distinct()
                val cleanNicknames = item.nicknames.map { it.trim() }.filter { it.isNotEmpty() && it != term }.distinct()
                val previous = byTerm[term]
                if (previous == null) {
                    byTerm[term] = GlossaryEntry(
                        term = term,
                        aliases = cleanAliases,
                        nicknames = cleanNicknames,
                        pronoun = item.pronoun,
                        protagonist = item.protagonist,
                    )
                    changed += 1
                } else {
                    val mergedAliases = (previous.aliases + cleanAliases).distinct()
                    val mergedNicknames = (previous.nicknames + cleanNicknames).distinct()
                    val nextPronoun = if (previous.pronoun != GlossaryPronoun.None) previous.pronoun else item.pronoun
                    val nextProtagonist = previous.protagonist || item.protagonist
                    if (mergedAliases != previous.aliases || mergedNicknames != previous.nicknames ||
                        nextPronoun != previous.pronoun || nextProtagonist != previous.protagonist
                    ) {
                        byTerm[term] = previous.copy(
                            aliases = mergedAliases,
                            nicknames = mergedNicknames,
                            pronoun = nextPronoun,
                            protagonist = nextProtagonist,
                        )
                        changed += 1
                    }
                }
            }
            byTerm.values.toList()
        }
        return changed
    }

    fun setStrict(albumId: String, albumTitle: String, term: String, strict: Boolean) {
        updateAlbum(albumId, albumTitle) { existing ->
            existing.map { if (it.term == term) it.copy(strict = strict) else it }
        }
    }

    fun setPronoun(albumId: String, albumTitle: String, term: String, pronoun: GlossaryPronoun) {
        updateAlbum(albumId, albumTitle) { existing ->
            existing.map { if (it.term == term) it.copy(pronoun = pronoun) else it }
        }
    }

    fun updateEntry(
        albumId: String,
        albumTitle: String,
        term: String,
        strict: Boolean,
        pronoun: GlossaryPronoun,
        protagonist: Boolean = false,
        nicknames: List<String>? = null,
    ) {
        updateAlbum(albumId, albumTitle) { existing ->
            existing.map {
                if (it.term == term) {
                    val nextNicknames = nicknames
                        ?.map { n -> n.trim() }
                        ?.filter { n -> n.length in 1..20 && n != term }
                        ?.distinct()
                        ?: it.nicknames
                    it.copy(
                        strict = strict,
                        pronoun = pronoun,
                        protagonist = protagonist,
                        nicknames = nextNicknames,
                    )
                } else {
                    it
                }
            }
        }
    }

    fun removeTerm(albumId: String, term: String) {
        synchronized(lock) {
            val current = mutable.value[albumId] ?: return
            val remaining = current.entries.filterNot { it.term == term }
            val next = mutable.value.toMutableMap()
            if (remaining.isEmpty()) {
                next.remove(albumId)
            } else {
                next[albumId] = current.copy(entries = remaining, updatedAtMs = System.currentTimeMillis())
            }
            commitLocked(next)
        }
    }

    fun clearAlbum(albumId: String) {
        synchronized(lock) {
            if (!mutable.value.containsKey(albumId)) return
            val next = mutable.value.toMutableMap()
            next.remove(albumId)
            commitLocked(next)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            if (mutable.value.isEmpty()) return
            commitLocked(emptyMap())
        }
    }

    /** Replaces every album glossary atomically from a backup archive. */
    fun replaceAll(albums: List<AlbumGlossary>) {
        synchronized(lock) {
            val next = albums
                .filter { it.albumId.isNotBlank() && it.entries.isNotEmpty() }
                .associateBy { it.albumId }
            commitLocked(next)
        }
    }

    private fun updateAlbum(albumId: String, albumTitle: String, transform: (List<GlossaryEntry>) -> List<GlossaryEntry>) {
        if (albumId.isBlank()) return
        synchronized(lock) {
            val existing = mutable.value[albumId]
            val updatedEntries = transform(existing?.entries.orEmpty())
            val next = mutable.value.toMutableMap()
            if (updatedEntries.isEmpty()) {
                next.remove(albumId)
            } else {
                val title = albumTitle.trim().ifBlank { existing?.albumTitle.orEmpty() }
                next[albumId] = AlbumGlossary(
                    albumId = albumId,
                    albumTitle = title,
                    entries = updatedEntries,
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            commitLocked(next)
        }
    }

    private fun commitLocked(next: Map<String, AlbumGlossary>) {
        mutable.value = next
        saveLocked(next)
    }

    private fun load(): Map<String, AlbumGlossary> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val snapshot = json.decodeFromString<Snapshot>(file.readText())
            snapshot.albums
                .filter { it.albumId.isNotBlank() && it.entries.isNotEmpty() }
                .associateBy { it.albumId }
        }.getOrElse { emptyMap() }
    }

    private fun saveLocked(map: Map<String, AlbumGlossary>) {
        runCatching {
            file.parentFile?.mkdirs()
            val payload = json.encodeToString(Snapshot.serializer(), Snapshot(map.values.toList()))
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(payload)
            if (!temp.renameTo(file)) {
                file.writeText(payload)
                temp.delete()
            }
        }
    }

    companion object {
        private val SplitRegex = Regex("""[\r\n,;\t\s\u3001\uFF0C\uFF1B]+""")
        private val MappingRegex = Regex("""^(.+?)(?:->|=>|=|\uFF1D)(.+)$""")

        fun parseNicknameInput(raw: String, excludeTerm: String = ""): List<String> =
            raw.split(SplitRegex)
                .map { it.trim() }
                .filter { it.length in 1..20 && it != excludeTerm }
                .distinct()

        internal fun parseGlossaryInput(raw: String): List<GlossaryEntry> {
            val byTerm = LinkedHashMap<String, MutableList<String>>()
            raw.split(SplitRegex).forEach { token ->
                val cleaned = token.trim()
                if (cleaned.isEmpty()) return@forEach
                val match = MappingRegex.matchEntire(cleaned)
                if (match != null) {
                    val alias = match.groupValues[1].trim()
                    val term = match.groupValues[2].trim()
                    if (term.length in 1..24) {
                        val list = byTerm.getOrPut(term) { mutableListOf() }
                        if (alias.isNotEmpty() && alias != term && alias !in list) list += alias
                    }
                } else if (cleaned.length in 2..24) {
                    byTerm.getOrPut(cleaned) { mutableListOf() }
                }
            }
            return byTerm.entries.map { (term, aliases) -> GlossaryEntry(term = term, aliases = aliases) }
        }
    }
}
