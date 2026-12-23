package io.github.marckuku.listentime.core.book.narration

import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.book.store.atomicWrite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.math.abs

data class VoiceReconcileReport(
    val resetPoolSlots: Int = 0,
    val removedPoolVoices: Int = 0,
    val resetCharacters: Int = 0,
) {
    val anyAffected: Boolean get() = resetPoolSlots > 0 || removedPoolVoices > 0 || resetCharacters > 0
    val totalResetCount: Int get() = resetPoolSlots + resetCharacters
}

data class HttpSourceUsageCount(
    val poolSlots: Int,
    val lockedCharacters: Int,
    val autoCharacters: Int,
) {
    val totalCharacters: Int get() = lockedCharacters + autoCharacters
    val isUsed: Boolean get() = poolSlots > 0 || totalCharacters > 0
}

/**
 * Atomic disk store for the global [VoicePoolConfig], per-book [BookCast] rosters,
 * and cached [ChapterRoleScript] assignments.
 */
class MultiRoleStore(bookDir: File) {
    @Serializable
    private data class CastSnapshot(val casts: List<BookCast> = emptyList())

    private val poolFile = File(bookDir, "voice_pool.json")
    private val castsFile = File(bookDir, "casts.json")
    private val scriptsDir = File(bookDir, "role_scripts").apply { mkdirs() }
    private val lock = Any()

    private val _voicePool = MutableStateFlow(loadPool())
    val voicePool: StateFlow<VoicePoolConfig> = _voicePool.asStateFlow()

    private val _casts = MutableStateFlow(loadCasts())
    val casts: StateFlow<Map<String, BookCast>> = _casts.asStateFlow()

    init {
        healLegacyRc3ForcedFallbacks()
    }

    fun updateVoicePool(
        syncGenderHint: RoleGender? = null,
        transform: (VoicePoolConfig) -> VoicePoolConfig,
    ) {
        synchronized(lock) {
            val prev = _voicePool.value
            val next = transform(prev)
            val poolChanged = next != prev
            if (poolChanged) {
                _voicePool.value = next
                atomicWrite(poolFile, BookJson.encodeToString(next))
            }
            val syncMale = next.maleMainVoices.isNotEmpty() &&
                (next.maleMainVoices != prev.maleMainVoices || syncGenderHint == RoleGender.Male)
            val syncFemale = next.femaleMainVoices.isNotEmpty() &&
                (next.femaleMainVoices != prev.femaleMainVoices || syncGenderHint == RoleGender.Female)
            val poolListsChanged = next.maleMainVoices != prev.maleMainVoices ||
                next.femaleMainVoices != prev.femaleMainVoices
            if (syncMale || syncFemale || poolListsChanged) {
                syncCastsWithPoolLocked(
                    pool = next,
                    syncMale = syncMale,
                    syncFemale = syncFemale,
                    poolListsChanged = poolListsChanged,
                )
            }
        }
    }

    /** Clears a deletion-forced System Default narrator so it follows the newly selected single voice. */
    fun clearForcedNarratorFallback() {
        synchronized(lock) {
            val cur = _voicePool.value
            if (cur.narrator?.isForcedSystemDefault == true) {
                val next = cur.copy(narrator = null)
                _voicePool.value = next
                atomicWrite(poolFile, BookJson.encodeToString(next))
            }
        }
    }

    private fun healLegacyRc3ForcedFallbacks() {
        synchronized(lock) {
            val pool = _voicePool.value
            var changed = false
            val nextCasts = LinkedHashMap<String, BookCast>(_casts.value.size)
            for ((bookKey, cast) in _casts.value) {
                val used = HashMap<String, Int>()
                cast.characters.forEach { c ->
                    if (c.isForcedSystemFallback) return@forEach
                    val k = c.pinnedVoice?.storageKey ?: c.autoVoiceKey
                    if (k != null && k != VoiceRef.SYSTEM_DEFAULT_KEY) {
                        used[k] = (used[k] ?: 0) + 1
                    }
                }
                var bookChanged = false
                val nextChars = cast.characters.map { c ->
                    val isLegacyForced = !c.forcedSystemFallback &&
                        (c.pinnedVoice?.isForcedSystemDefault == true || c.autoVoiceKey == VoiceRef.SYSTEM_DEFAULT_KEY)
                    if (!isLegacyForced) return@map c
                    bookChanged = true
                    if (c.tier == RoleTier.Extra) {
                        c.copy(pinnedVoice = null, autoVoiceKey = null, forcedSystemFallback = false)
                    } else {
                        val strict = strictCandidatesFor(c.gender, pool)
                        if (strict.isNotEmpty()) {
                            val picked = pickFromCandidates(c.name, strict, pool, used)
                            used[picked] = (used[picked] ?: 0) + 1
                            c.copy(pinnedVoice = null, autoVoiceKey = picked, forcedSystemFallback = false)
                        } else {
                            c.copy(pinnedVoice = null, autoVoiceKey = VoiceRef.SYSTEM_DEFAULT_KEY, forcedSystemFallback = true)
                        }
                    }
                }
                if (bookChanged) {
                    changed = true
                    nextCasts[bookKey] = cast.copy(characters = nextChars, updatedAtMs = System.currentTimeMillis())
                } else {
                    nextCasts[bookKey] = cast
                }
            }
            if (changed) {
                _casts.value = nextCasts
                atomicWrite(castsFile, BookJson.encodeToString(CastSnapshot(nextCasts.values.toList())))
            }
        }
    }

    private fun syncCastsWithPoolLocked(
        pool: VoicePoolConfig,
        syncMale: Boolean,
        syncFemale: Boolean,
        poolListsChanged: Boolean,
    ) {
        var castsChanged = false
        val nextCasts = LinkedHashMap<String, BookCast>(_casts.value.size)
        for ((bookKey, cast) in _casts.value) {
            val used = HashMap<String, Int>()
            // Seed usage only from bindings that will survive intact after this sync.
            cast.characters.forEach { c ->
                if (c.tier != RoleTier.Main || c.isForcedSystemFallback) return@forEach
                val pinned = c.pinnedVoice
                if (pinned != null && !pinned.isForcedSystemDefault) {
                    used[pinned.storageKey] = (used[pinned.storageKey] ?: 0) + 1
                } else if (c.autoVoiceKey != null) {
                    val target = fallbackCandidatesFor(c.gender, pool)
                    if (target.any { it.storageKey == c.autoVoiceKey }) {
                        used[c.autoVoiceKey] = (used[c.autoVoiceKey] ?: 0) + 1
                    }
                }
            }

            var bookChanged = false
            val nextChars = cast.characters.map { c ->
                if (c.tier != RoleTier.Main) return@map c
                if (c.isForcedSystemFallback) {
                    val shouldSync = when (c.gender) {
                        RoleGender.Male -> syncMale
                        RoleGender.Female -> syncFemale
                        RoleGender.Unknown -> syncMale || syncFemale
                    }
                    if (!shouldSync) return@map c
                    val strict = strictCandidatesFor(c.gender, pool)
                    if (strict.isEmpty()) return@map c
                    val picked = pickFromCandidates(c.name, strict, pool, used)
                    used[picked] = (used[picked] ?: 0) + 1
                    bookChanged = true
                    c.copy(pinnedVoice = null, autoVoiceKey = picked, forcedSystemFallback = false)
                } else if (c.pinnedVoice == null) {
                    val target = fallbackCandidatesFor(c.gender, pool)
                    val genderUpgrade = (c.gender == RoleGender.Female &&
                        pool.femaleMainVoices.isNotEmpty() &&
                        pool.femaleMainVoices.none { it.storageKey == c.autoVoiceKey }) ||
                        (c.gender == RoleGender.Male &&
                            pool.maleMainVoices.isNotEmpty() &&
                            pool.maleMainVoices.none { it.storageKey == c.autoVoiceKey })
                    val missingOrInvalid = c.autoVoiceKey == null ||
                        (poolListsChanged && target.none { it.storageKey == c.autoVoiceKey })
                    if (!genderUpgrade && !missingOrInvalid) return@map c
                    val nextKey = if (target.isEmpty()) null else pickFromCandidates(c.name, target, pool, used)
                    if (nextKey != null) used[nextKey] = (used[nextKey] ?: 0) + 1
                    if (nextKey != c.autoVoiceKey) {
                        bookChanged = true
                        c.copy(autoVoiceKey = nextKey)
                    } else {
                        c
                    }
                } else {
                    c
                }
            }
            if (bookChanged) {
                castsChanged = true
                nextCasts[bookKey] = cast.copy(characters = nextChars, updatedAtMs = System.currentTimeMillis())
            } else {
                nextCasts[bookKey] = cast
            }
        }
        if (castsChanged) {
            _casts.value = nextCasts
            atomicWrite(castsFile, BookJson.encodeToString(CastSnapshot(nextCasts.values.toList())))
        }
    }

    fun castFor(bookKey: String): BookCast =
        _casts.value[bookKey] ?: BookCast(bookKey = bookKey)

    /**
     * Merges characters discovered by the LLM into [bookKey]'s persistent roster while strictly
     * preserving user-locked tier/voice overrides and assigning non-colliding main pool voices.
     */
    fun mergeDiscoveredCharacters(
        bookKey: String,
        bookName: String,
        discovered: List<BookCharacter>,
    ): BookCast {
        if (bookKey.isBlank() || discovered.isEmpty()) return castFor(bookKey)
        synchronized(lock) {
            val existing = _casts.value[bookKey] ?: BookCast(bookKey = bookKey, bookName = bookName)
            val list = existing.characters.toMutableList()
            val pool = _voicePool.value
            val usedCounts = HashMap<String, Int>()
            list.forEach { c ->
                val k = c.pinnedVoice?.storageKey ?: c.autoVoiceKey
                if (k != null) usedCounts[k] = (usedCounts[k] ?: 0) + 1
            }

            var changed = false
            for (inc in discovered) {
                val cleanName = inc.name.trim()
                if (cleanName.isEmpty() || cleanName == "旁白") continue // ui-text: data
                val existingIdx = list.indexOfFirst { c ->
                    c.name == cleanName ||
                        c.aliases.any { it == cleanName } ||
                        inc.aliases.any { a -> a == c.name || a in c.aliases }
                }
                if (existingIdx >= 0) {
                    val cur = list[existingIdx]
                    val mergedAliases = (cur.aliases + inc.aliases + listOfNotNull(cleanName.takeIf { it != cur.name }))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it != cur.name }
                        .distinct()
                    val nextGender = if (cur.gender == RoleGender.Unknown) inc.gender else cur.gender
                    val nextTier = if (cur.lockedByUser) cur.tier else cur.tier // keep stable tier across chapters
                    val strictPool = strictCandidatesFor(nextGender, pool)
                    val discoveredGender = cur.gender == RoleGender.Unknown && nextGender != RoleGender.Unknown
                    val canSyncForced = cur.isForcedSystemFallback && nextTier == RoleTier.Main &&
                        discoveredGender && strictPool.isNotEmpty()
                    val canUpgradeGender = !cur.isForcedSystemFallback && cur.pinnedVoice == null &&
                        nextTier == RoleTier.Main && discoveredGender && strictPool.isNotEmpty() &&
                        strictPool.none { it.storageKey == cur.autoVoiceKey }
                    val nextPinned = if (canSyncForced) null else cur.pinnedVoice
                    val nextForced = if (canSyncForced) false else cur.forcedSystemFallback
                    val nextAuto = when {
                        canSyncForced || canUpgradeGender -> pickFromCandidates(cleanName, strictPool, pool, usedCounts)
                        cur.autoVoiceKey != null -> cur.autoVoiceKey
                        cur.isForcedSystemFallback -> VoiceRef.SYSTEM_DEFAULT_KEY
                        else -> pickAutoVoiceKey(cleanName, nextGender, nextTier, pool, usedCounts)
                    }
                    if ((canSyncForced || canUpgradeGender) && nextAuto != null) {
                        usedCounts[nextAuto] = (usedCounts[nextAuto] ?: 0) + 1
                    }
                    val updated = cur.copy(
                        aliases = mergedAliases,
                        gender = nextGender,
                        tier = nextTier,
                        pinnedVoice = nextPinned,
                        autoVoiceKey = nextAuto,
                        forcedSystemFallback = nextForced,
                    )
                    if (updated != cur) {
                        list[existingIdx] = updated
                        changed = true
                    }
                } else {
                    val autoKey = pickAutoVoiceKey(cleanName, inc.gender, inc.tier, pool, usedCounts)
                    if (autoKey != null) usedCounts[autoKey] = (usedCounts[autoKey] ?: 0) + 1
                    list += BookCharacter(
                        name = cleanName,
                        aliases = inc.aliases.map { it.trim() }.filter { it.isNotEmpty() && it != cleanName }.distinct(),
                        gender = inc.gender,
                        tier = inc.tier,
                        autoVoiceKey = autoKey,
                        lockedByUser = false,
                    )
                    changed = true
                }
            }
            if (!changed && existing.bookName.isNotBlank()) return existing
            val nextCast = existing.copy(
                bookName = bookName.ifBlank { existing.bookName },
                characters = list,
                updatedAtMs = System.currentTimeMillis(),
            )
            commitCastLocked(nextCast)
            return nextCast
        }
    }

    /**
     * Ensures any speaker names emitted in `lines` that the LLM forgot to declare in `cast` are still registered
     * into the book's cast (inferring likely gender/tier from Chinese honorific cues) instead of falling back to
     * extra or narrator voice.
     */
    fun ensureSpeakersRegistered(
        bookKey: String,
        bookName: String,
        speakerNames: Collection<String>,
    ): BookCast {
        if (bookKey.isBlank() || speakerNames.isEmpty()) return castFor(bookKey)
        val existing = castFor(bookKey)
        val missing = speakerNames
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "旁白" && existing.findByNameOrAlias(it) == null } // ui-text: data
            .distinct()
        if (missing.isEmpty()) return existing
        val synthesized = missing.map { name ->
            BookCharacter(
                name = name,
                gender = inferGenderFromName(name),
                tier = inferTierFromName(name),
            )
        }
        return mergeDiscoveredCharacters(bookKey, bookName, synthesized)
    }

    private fun inferGenderFromName(name: String): RoleGender = when {
        FemaleCueRegex.containsMatchIn(name) -> RoleGender.Female
        MaleCueRegex.containsMatchIn(name) -> RoleGender.Male
        else -> RoleGender.Unknown
    }

    private fun inferTierFromName(name: String): RoleTier =
        if (ExtraRoleRegex.containsMatchIn(name)) RoleTier.Extra else RoleTier.Main

    fun setCharacterTier(bookKey: String, bookName: String, characterName: String, tier: RoleTier) {
        synchronized(lock) {
            val existing = _casts.value[bookKey] ?: BookCast(bookKey = bookKey, bookName = bookName)
            val pool = _voicePool.value
            val used = HashMap<String, Int>()
            existing.characters.forEach { c ->
                val k = c.pinnedVoice?.storageKey ?: c.autoVoiceKey
                if (k != null) used[k] = (used[k] ?: 0) + 1
            }
            val nextChars = existing.characters.map { c ->
                if (c.name == characterName) {
                    val nextAuto = if (tier == RoleTier.Main && c.pinnedVoice == null && c.autoVoiceKey == null) {
                        pickAutoVoiceKey(c.name, c.gender, RoleTier.Main, pool, used)
                    } else {
                        c.autoVoiceKey
                    }
                    c.copy(
                        tier = tier,
                        pinnedVoice = if (tier == RoleTier.Extra) null else c.pinnedVoice,
                        autoVoiceKey = nextAuto,
                        lockedByUser = true,
                    )
                } else {
                    c
                }
            }
            commitCastLocked(existing.copy(bookName = bookName.ifBlank { existing.bookName }, characters = nextChars, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun pinCharacterVoice(bookKey: String, bookName: String, characterName: String, voice: VoiceRef?) {
        synchronized(lock) {
            val existing = _casts.value[bookKey] ?: BookCast(bookKey = bookKey, bookName = bookName)
            val pool = _voicePool.value
            val used = HashMap<String, Int>()
            existing.characters.forEach { c ->
                if (c.name == characterName) return@forEach
                val k = c.pinnedVoice?.storageKey ?: c.autoVoiceKey
                if (k != null && k != VoiceRef.SYSTEM_DEFAULT_KEY) used[k] = (used[k] ?: 0) + 1
            }
            val nextChars = existing.characters.map { c ->
                if (c.name == characterName) {
                    val nextAuto = if (voice == null && c.isForcedSystemFallback) {
                        pickAutoVoiceKey(c.name, c.gender, c.tier, pool, used)
                    } else if (voice != null && c.isForcedSystemFallback) {
                        null
                    } else {
                        c.autoVoiceKey
                    }
                    c.copy(
                        tier = if (voice != null) RoleTier.Main else c.tier,
                        pinnedVoice = voice,
                        autoVoiceKey = nextAuto,
                        lockedByUser = true,
                        forcedSystemFallback = false,
                    )
                } else {
                    c
                }
            }
            commitCastLocked(existing.copy(bookName = bookName.ifBlank { existing.bookName }, characters = nextChars, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun upsertManualCharacter(
        bookKey: String,
        bookName: String,
        name: String,
        gender: RoleGender = RoleGender.Unknown,
        tier: RoleTier = RoleTier.Main,
    ): BookCharacter? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        synchronized(lock) {
            val existing = _casts.value[bookKey] ?: BookCast(bookKey = bookKey, bookName = bookName)
            val found = existing.findByNameOrAlias(clean)
            if (found != null) return found
            val pool = _voicePool.value
            val used = HashMap<String, Int>()
            existing.characters.forEach { c ->
                val k = c.pinnedVoice?.storageKey ?: c.autoVoiceKey
                if (k != null) used[k] = (used[k] ?: 0) + 1
            }
            val resolvedGender = if (gender == RoleGender.Unknown) inferGenderFromName(clean) else gender
            val created = BookCharacter(
                name = clean,
                gender = resolvedGender,
                tier = tier,
                autoVoiceKey = pickAutoVoiceKey(clean, resolvedGender, tier, pool, used),
                lockedByUser = true,
            )
            commitCastLocked(
                existing.copy(
                    bookName = bookName.ifBlank { existing.bookName },
                    characters = existing.characters + created,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
            return created
        }
    }

    fun removeCharacter(bookKey: String, characterName: String) {
        synchronized(lock) {
            val existing = _casts.value[bookKey] ?: return
            val remaining = existing.characters.filterNot { it.name == characterName }
            if (remaining.size == existing.characters.size) return
            commitCastLocked(existing.copy(characters = remaining, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun readScript(chapterHash: String): ChapterRoleScript? {
        val file = File(scriptsDir, "$chapterHash.json")
        if (!file.exists()) return null
        return runCatching { BookJson.decodeFromString<ChapterRoleScript>(file.readText()) }.getOrNull()
    }

    fun saveScript(script: ChapterRoleScript) {
        runCatching {
            scriptsDir.mkdirs()
            atomicWrite(File(scriptsDir, "${script.chapterHash}.json"), BookJson.encodeToString(script))
            trimScriptsIfNeeded()
        }
    }

    fun countHttpSourceUsage(sourceIds: Set<Long>): HttpSourceUsageCount {
        if (sourceIds.isEmpty()) return HttpSourceUsageCount(0, 0, 0)
        val pool = _voicePool.value
        var poolSlots = 0
        if (pool.narrator?.httpSourceId in sourceIds) poolSlots++
        if (pool.maleExtraVoice?.httpSourceId in sourceIds) poolSlots++
        if (pool.femaleExtraVoice?.httpSourceId in sourceIds) poolSlots++
        if (pool.unifiedExtraVoice?.httpSourceId in sourceIds) poolSlots++
        poolSlots += pool.maleMainVoices.count { it.httpSourceId in sourceIds }
        poolSlots += pool.femaleMainVoices.count { it.httpSourceId in sourceIds }

        val prefixes = sourceIds.map { "http:$it:" }
        var lockedChars = 0
        var autoChars = 0
        _casts.value.values.forEach { cast ->
            cast.characters.forEach { c ->
                val pinned = c.pinnedVoice
                if (pinned != null && pinned.engineType == TtsEngineType.Http && pinned.httpSourceId in sourceIds) {
                    lockedChars++
                } else if (pinned == null && c.autoVoiceKey != null && prefixes.any { c.autoVoiceKey.startsWith(it) }) {
                    autoChars++
                }
            }
        }
        return HttpSourceUsageCount(poolSlots = poolSlots, lockedCharacters = lockedChars, autoCharacters = autoChars)
    }

    /**
     * Reconciles all HTTP TTS references in [voicePool] and [casts] against [validSources].
     * Deleted sources or removed speaker `toneID`s switch affected single slots and character bindings
     * directly to System Default (`VoiceRef.systemDefault()` / `VoiceRef.SYSTEM_DEFAULT_KEY`),
     * remove dead entries from multi-select main voice pools, and sync renamed source/speaker labels.
     */
    fun reconcileHttpSources(validSources: List<HttpTtsSource>): VoiceReconcileReport {
        val byId = validSources.associateBy { it.id }

        fun validateOrRefresh(ref: VoiceRef): VoiceRef? {
            if (ref.engineType == TtsEngineType.System) return ref
            val src = ref.httpSourceId?.let { byId[it] } ?: return null
            val toneId = ref.httpToneId
            return if (!toneId.isNullOrBlank()) {
                val sp = src.speakers.firstOrNull { it.toneID == toneId } ?: return null
                val expectedLabel = "${src.name} · ${sp.speakerName}"
                if (ref.label == expectedLabel) ref else ref.copy(label = expectedLabel)
            } else {
                if (ref.label == src.name) ref else ref.copy(label = src.name)
            }
        }

        fun isAutoHttpKeyValid(key: String): Boolean {
            if (!key.startsWith("http:")) return true
            val parts = key.split(":", limit = 3)
            val srcId = parts.getOrNull(1)?.toLongOrNull() ?: return false
            val toneId = parts.getOrNull(2).orEmpty()
            val src = byId[srcId] ?: return false
            return toneId.isEmpty() || src.speakers.any { it.toneID == toneId }
        }

        var resetPoolSlots = 0
        var removedPoolVoices = 0
        var resetCharacters = 0

        synchronized(lock) {
            val curPool = _voicePool.value
            fun reconcileSingleSlot(slot: VoiceRef?): VoiceRef? {
                if (slot == null) return null
                val checked = validateOrRefresh(slot)
                if (checked == null) {
                    resetPoolSlots++
                    return VoiceRef.systemDefault()
                }
                return checked
            }

            fun reconcileListSlot(list: List<VoiceRef>): List<VoiceRef> {
                val out = LinkedHashMap<String, VoiceRef>()
                for (ref in list) {
                    val checked = validateOrRefresh(ref)
                    if (checked == null) {
                        removedPoolVoices++
                    } else {
                        out.putIfAbsent(checked.storageKey, checked)
                    }
                }
                return out.values.toList()
            }

            val nextPool = curPool.copy(
                narrator = reconcileSingleSlot(curPool.narrator),
                maleMainVoices = reconcileListSlot(curPool.maleMainVoices),
                femaleMainVoices = reconcileListSlot(curPool.femaleMainVoices),
                maleExtraVoice = reconcileSingleSlot(curPool.maleExtraVoice),
                femaleExtraVoice = reconcileSingleSlot(curPool.femaleExtraVoice),
                unifiedExtraVoice = reconcileSingleSlot(curPool.unifiedExtraVoice),
            )
            if (nextPool != curPool) {
                _voicePool.value = nextPool
                atomicWrite(poolFile, BookJson.encodeToString(nextPool))
            }

            var castsChanged = false
            val nextCasts = LinkedHashMap<String, BookCast>(_casts.value.size)
            for ((bookKey, cast) in _casts.value) {
                var bookChanged = false
                val nextChars = cast.characters.map { c ->
                    val pinned = c.pinnedVoice
                    when {
                        pinned != null -> {
                            val checked = validateOrRefresh(pinned)
                            when {
                                checked == null -> {
                                    resetCharacters++
                                    bookChanged = true
                                    c.copy(
                                        pinnedVoice = null,
                                        autoVoiceKey = VoiceRef.SYSTEM_DEFAULT_KEY,
                                        forcedSystemFallback = true,
                                    )
                                }
                                checked != pinned -> {
                                    bookChanged = true
                                    c.copy(pinnedVoice = checked)
                                }
                                else -> c
                            }
                        }
                        c.autoVoiceKey != null && !isAutoHttpKeyValid(c.autoVoiceKey) -> {
                            resetCharacters++
                            bookChanged = true
                            c.copy(autoVoiceKey = VoiceRef.SYSTEM_DEFAULT_KEY, forcedSystemFallback = true)
                        }
                        else -> c
                    }
                }
                if (bookChanged) {
                    castsChanged = true
                    nextCasts[bookKey] = cast.copy(characters = nextChars, updatedAtMs = System.currentTimeMillis())
                } else {
                    nextCasts[bookKey] = cast
                }
            }
            if (castsChanged) {
                _casts.value = nextCasts
                atomicWrite(castsFile, BookJson.encodeToString(CastSnapshot(nextCasts.values.toList())))
            }
        }

        return VoiceReconcileReport(
            resetPoolSlots = resetPoolSlots,
            removedPoolVoices = removedPoolVoices,
            resetCharacters = resetCharacters,
        )
    }

    /**
     * Deterministically resolves which [VoiceRef] should speak one segment, returning `null`
     * to indicate the active default TTS voice (narrator fallback).
     */
    fun resolveVoiceForSegment(
        kind: SegmentKind,
        speakerName: String?,
        bookKey: String,
        pool: VoicePoolConfig = _voicePool.value,
        avoidVoiceKeys: Set<String> = emptySet(),
    ): VoiceRef? {
        if (kind == SegmentKind.Narration || speakerName.isNullOrBlank()) {
            return pool.narrator
        }
        val cast = castFor(bookKey)
        val character = cast.findByNameOrAlias(speakerName)
        if (character == null || character.tier == RoleTier.Extra) {
            return resolveExtraVoice(character?.gender ?: RoleGender.Unknown, pool)
        }
        if (character.isForcedSystemFallback) {
            return VoiceRef.systemDefault()
        }
        character.pinnedVoice?.let { return it }

        val candidates = when (character.gender) {
            RoleGender.Female -> pool.femaleMainVoices.ifEmpty { pool.maleMainVoices }
            RoleGender.Male -> pool.maleMainVoices.ifEmpty { pool.femaleMainVoices }
            RoleGender.Unknown -> (pool.maleMainVoices + pool.femaleMainVoices)
        }
        if (candidates.isEmpty()) {
            return resolveExtraVoice(character.gender, pool)
        }
        val narratorKey = pool.narrator?.storageKey
        val distinctFromNarrator = if (narratorKey != null) {
            candidates.filterNot { it.storageKey == narratorKey }.ifEmpty { candidates }
        } else {
            candidates
        }
        character.autoVoiceKey?.let { key ->
            val preferred = distinctFromNarrator.firstOrNull { it.storageKey == key }
            if (preferred != null && preferred.storageKey !in avoidVoiceKeys) {
                return preferred
            }
        }
        val nonColliding = distinctFromNarrator.filterNot { it.storageKey in avoidVoiceKeys }
        val targetPool = nonColliding.ifEmpty { distinctFromNarrator }
        val idx = abs(character.name.hashCode()) % targetPool.size
        return targetPool[idx]
    }

    fun resolveExtraVoice(gender: RoleGender, pool: VoicePoolConfig = _voicePool.value): VoiceRef? {
        return if (pool.extraVoiceMode == ExtraVoiceMode.Unified) {
            pool.unifiedExtraVoice ?: pool.maleExtraVoice ?: pool.femaleExtraVoice ?: pool.narrator
        } else {
            when (gender) {
                RoleGender.Female -> pool.femaleExtraVoice ?: pool.unifiedExtraVoice ?: pool.maleExtraVoice ?: pool.narrator
                RoleGender.Male, RoleGender.Unknown -> pool.maleExtraVoice ?: pool.unifiedExtraVoice ?: pool.femaleExtraVoice ?: pool.narrator
            }
        }
    }

    fun exportBackup(): MultiRoleBackupData = MultiRoleBackupData(
        voicePool = _voicePool.value,
        casts = _casts.value.values.toList(),
    )

    fun restoreBackup(data: MultiRoleBackupData) {
        synchronized(lock) {
            _voicePool.value = data.voicePool
            atomicWrite(poolFile, BookJson.encodeToString(data.voicePool))
            val map = data.casts.filter { it.bookKey.isNotBlank() }.associateBy { it.bookKey }
            _casts.value = map
            atomicWrite(castsFile, BookJson.encodeToString(CastSnapshot(map.values.toList())))
        }
    }

    private fun strictCandidatesFor(gender: RoleGender, pool: VoicePoolConfig): List<VoiceRef> = when (gender) {
        RoleGender.Female -> pool.femaleMainVoices
        RoleGender.Male -> pool.maleMainVoices
        RoleGender.Unknown -> pool.maleMainVoices + pool.femaleMainVoices
    }

    private fun fallbackCandidatesFor(gender: RoleGender, pool: VoicePoolConfig): List<VoiceRef> = when (gender) {
        RoleGender.Female -> pool.femaleMainVoices.ifEmpty { pool.maleMainVoices }
        RoleGender.Male -> pool.maleMainVoices.ifEmpty { pool.femaleMainVoices }
        RoleGender.Unknown -> pool.maleMainVoices + pool.femaleMainVoices
    }

    private fun pickFromCandidates(
        name: String,
        candidates: List<VoiceRef>,
        pool: VoicePoolConfig,
        usedCounts: Map<String, Int>,
    ): String {
        val narratorKey = pool.narrator?.storageKey
        val preferred = if (narratorKey != null) {
            candidates.filterNot { it.storageKey == narratorKey }.ifEmpty { candidates }
        } else {
            candidates
        }
        // Pick the least-used voice from the candidate pool (avoiding narrator); break ties deterministically.
        val minCount = preferred.minOf { usedCounts[it.storageKey] ?: 0 }
        val leastUsed = preferred.filter { (usedCounts[it.storageKey] ?: 0) == minCount }
        return leastUsed[abs(name.hashCode()) % leastUsed.size].storageKey
    }

    private fun pickAutoVoiceKey(
        name: String,
        gender: RoleGender,
        tier: RoleTier,
        pool: VoicePoolConfig,
        usedCounts: Map<String, Int>,
    ): String? {
        if (tier == RoleTier.Extra) return null
        val candidates = fallbackCandidatesFor(gender, pool)
        if (candidates.isEmpty()) return null
        return pickFromCandidates(name, candidates, pool, usedCounts)
    }

    private fun commitCastLocked(cast: BookCast) {
        val next = _casts.value.toMutableMap()
        next[cast.bookKey] = cast
        _casts.value = next
        atomicWrite(castsFile, BookJson.encodeToString(CastSnapshot(next.values.toList())))
    }

    private fun loadPool(): VoicePoolConfig {
        if (!poolFile.exists()) return VoicePoolConfig()
        return runCatching { BookJson.decodeFromString<VoicePoolConfig>(poolFile.readText()) }.getOrDefault(VoicePoolConfig())
    }

    private fun loadCasts(): Map<String, BookCast> {
        if (!castsFile.exists()) return emptyMap()
        return runCatching {
            BookJson.decodeFromString<CastSnapshot>(castsFile.readText())
                .casts.filter { it.bookKey.isNotBlank() }
                .associateBy { it.bookKey }
        }.getOrDefault(emptyMap())
    }

    private fun trimScriptsIfNeeded() {
        val files = scriptsDir.listFiles() ?: return
        if (files.size <= MaxCachedScripts) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MaxCachedScripts)
            .forEach { it.delete() }
    }

    companion object {
        private const val MaxCachedScripts = 200
        private val FemaleCueRegex = Regex("""(?:姑娘|小姐|夫人|娘子|丫鬟|侍女|师姐|师妹|姐姐|妹妹|阿姨|姑姑|婆婆|奶奶|公主|王妃|皇后|太后|女修|少女|女子|妇人|老妪|仙子|圣女)""") // ui-text: data
        private val MaleCueRegex = Regex("""(?:公子|少爷|老爷|先生|师兄|师弟|大哥|二哥|哥哥|弟弟|大叔|叔叔|爷爷|老者|老头|大汉|男子|少年|青年|掌柜|小二|侍卫|护卫|将军|皇帝|王爷|陛下|长老|掌门|道长|和尚|大师)""") // ui-text: data
        private val ExtraRoleRegex = Regex("""^(?:店小二|小二|伙计|掌柜|路人|众人|群臣|侍卫|护卫|丫鬟|侍女|仆人|家丁|士兵|军士|百姓|村民|老者|大汉|少年|少女|男子|女子|声音|黑衣人|弟子|某人|群众|宾客)""") // ui-text: data
    }
}
