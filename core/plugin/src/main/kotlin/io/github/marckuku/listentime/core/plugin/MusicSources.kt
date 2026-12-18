package io.github.marckuku.listentime.core.plugin

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.AtomicFile
import io.github.marckuku.listentime.core.model.MusicItem
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Universal, platform-agnostic song source resolver:
 * 1. Downloaded local file (plays offline without calling any plugin)
 * 2. Same-source external resolver chain (session override → per-source route → default resolver → backup resolvers)
 * 3. Song's own catalog plugin (primary for independent/self-hosted platforms; fallback when enabled)
 * 4. Cross-source smart match (when enabled, matches title + artist + duration across other enabled catalogs)
 *
 * URLs are only committed to persistent [MediaSourceCache] after playback actually succeeds ([confirmPlayback]),
 * preventing broken links or VIP trial clips from poisoning the cache.
 */
class MusicSources(
    context: Context,
    private val manager: PluginManager,
    private val catalog: MusicCatalog = MusicCatalog(manager),
    /** A finished download of the song, which plays without asking a plugin (MP-01). */
    private val localFile: (MusicItem) -> File? = { null },
) {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val cache = MediaSourceCache(File(context.applicationContext.filesDir, "music-media-cache.json"))
    /** Per-song session override set from the player ("own" or a resolver's `platform` ID). */
    private val sessionOverrides = ConcurrentHashMap<String, String>()

    fun setSongResolverOverride(songKey: String, resolverPlatform: String?) {
        if (resolverPlatform.isNullOrBlank()) sessionOverrides.remove(songKey)
        else sessionOverrides[songKey] = resolverPlatform
    }

    fun songResolverOverride(songKey: String): String? = sessionOverrides[songKey]

    /**
     * The primary resolver scope currently expected for [song] (`"own"` or an external resolver's `platform` ID).
     * Used by [MusicPlayback] so cached audio from a previous resolver is never replayed after switching resolvers.
     */
    fun expectedResolverScope(song: MusicItem): String {
        val installed = manager.plugins.value.orEmpty()
        val own = installed.firstOrNull { it.platform == song.platform }?.takeIf { it.enabled }
        val platformKey = inferMusicPlatformKey(song, own)
        val candidates = buildCandidates(song, own, installed, platformKey, manager.resolverConfig.value, sessionOverrides[song.key])
        val primary = candidates.firstOrNull() ?: return ResolverConfig.RouteOwn
        return if (primary.platform == song.platform) ResolverConfig.RouteOwn else primary.platform
    }

    /** Display name of an external resolver scope, or null for `"own"`. */
    fun resolverDisplayName(scope: String): String? {
        if (scope == ResolverConfig.RouteOwn) return null
        return manager.plugins.value.orEmpty().firstOrNull { it.platform == scope }?.displayName
    }

    /** Enabled resolver plugins that can resolve [song] (matched by open canonical source key). */
    fun availableResolversFor(song: MusicItem): List<InstalledPlugin> {
        val installed = manager.plugins.value.orEmpty()
        val own = installed.firstOrNull { it.platform == song.platform }
        val platformKey = inferMusicPlatformKey(song, own) ?: return emptyList()
        return installed.filter { plugin ->
            plugin.enabled &&
                plugin.platform != song.platform &&
                GetMediaSource in plugin.info.methods &&
                plugin.matchesPlatformKey(platformKey)
        }
    }

    /** Whether [actualDurationSec] should be rejected as a VIP preview clip according to user settings. */
    fun shouldRejectPreviewClip(song: MusicItem, actualDurationSec: Double): Boolean =
        manager.resolverConfig.value.rejectPreviewClips && isLikelyPreviewClip(song, actualDurationSec)

    /** Commits a verified playable link into the persistent URL cache (skipped for cross-source and `no-store` plugins). */
    suspend fun confirmPlayback(song: MusicItem, quality: String, source: MediaSource) {
        if (source.localFile != null || source.isCrossSource) return
        val own = manager.plugins.value.orEmpty().firstOrNull { it.platform == song.platform }
        val cacheControl = (own?.info?.declared?.get("cacheControl") as? JsonPrimitive)?.contentOrNull ?: NoCache
        if (cacheControl == NoStore) return
        val scopePlatform = source.resolverPlatform ?: song.platform
        cache.put("${song.key}::$scopePlatform", quality, source)
    }

    /** Removes a failed or preview-clip URL from the persistent URL cache so future attempts re-resolve cleanly. */
    suspend fun invalidateCachedUrl(song: MusicItem, quality: String, resolverPlatform: String?) {
        val scopePlatform = resolverPlatform ?: song.platform
        cache.remove("${song.key}::$scopePlatform", quality)
    }

    /**
     * Resolves one playable attempt for [song] across [qualities], skipping any URLs in [failedUrls] and any scopes
     * in [failedScopes]. Supports full stream-level failover and universal cross-source matching.
     */
    suspend fun resolveAttempt(
        song: MusicItem,
        qualities: List<String>,
        failedUrls: Set<String> = emptySet(),
        failedScopes: Set<String> = emptySet(),
        commitImmediately: Boolean = false,
    ): Pair<String, MediaSource>? {
        localFile(song)?.takeIf { withContext(Dispatchers.IO) { it.isFile } }?.let { file ->
            val fileUrl = Uri.fromFile(file).toString()
            if (fileUrl !in failedUrls) {
                val q = qualities.firstOrNull() ?: DefaultQuality
                return q to MediaSource(fileUrl, emptyMap(), q, file)
            }
        }
        val installed = manager.plugins.value.orEmpty()
        val own = installed.firstOrNull { it.platform == song.platform }?.takeIf { it.enabled }
        val platformKey = inferMusicPlatformKey(song, own)
        val config = manager.resolverConfig.value
        val override = sessionOverrides[song.key]
        val candidates = buildCandidates(song, own, installed, platformKey, config, override)

        val cacheControl = (own?.info?.declared?.get("cacheControl") as? JsonPrimitive)?.contentOrNull ?: NoCache
        for (candidate in candidates) {
            val isExternal = candidate.platform != song.platform
            val scopeKey = if (isExternal) candidate.platform else ResolverConfig.RouteOwn
            if (scopeKey in failedScopes || candidate.platform in failedScopes) continue
            for (quality in qualities) {
                val resolved = resolveCandidate(
                    candidate = candidate,
                    song = song,
                    quality = quality,
                    platformKey = platformKey,
                    isExternal = isExternal,
                    cacheControl = cacheControl,
                    failedUrls = failedUrls,
                    commitImmediately = commitImmediately,
                )
                if (resolved != null) return quality to resolved
            }
        }

        // Tier 3: Universal cross-source smart match across other enabled searchable catalogs.
        if (override == null && config.crossSourceFallback && !isPrivateOrDirectTrack(song) && song.title.isNotBlank()) {
            resolveCrossSource(
                original = song,
                qualities = qualities,
                installed = installed,
                config = config,
                failedUrls = failedUrls,
                failedScopes = failedScopes,
            )?.let { return it }
        }
        return null
    }

    /** Convenience entry for downloads & one-shot callers (commits URLs immediately). */
    suspend fun mediaSourceAcrossQualities(song: MusicItem, qualities: List<String>): Pair<String, MediaSource>? =
        resolveAttempt(song, qualities, commitImmediately = true)

    suspend fun mediaSource(song: MusicItem, quality: String = DefaultQuality): MediaSource? =
        resolveAttempt(song, listOf(quality), commitImmediately = true)?.second

    private suspend fun resolveCrossSource(
        original: MusicItem,
        qualities: List<String>,
        installed: List<InstalledPlugin>,
        config: ResolverConfig,
        failedUrls: Set<String>,
        failedScopes: Set<String>,
    ): Pair<String, MediaSource>? {
        val originalSourceKey = inferMusicPlatformKey(original, installed.firstOrNull { it.platform == original.platform })
        val searchableCatalogs = installed.filter { plugin ->
            plugin.enabled &&
                plugin.isCatalog &&
                plugin.platform != original.platform &&
                SearchMethod in plugin.info.methods &&
                plugin.platform !in failedScopes
        }.sortedBy { plugin ->
            // Prefer other platforms first when same platform already failed, while still allowing alternate-protocol catalogs of the same platform.
            if (inferPluginPlatformKey(plugin) == originalSourceKey) 1 else 0
        }.take(MaxCrossSourceCatalogs)
        if (searchableCatalogs.isEmpty()) return null

        val firstArtist = splitArtists(original.artist).firstOrNull().orEmpty()
        val query = listOf(original.title.trim(), firstArtist).filter { it.isNotEmpty() }.joinToString(" ")
        if (query.isBlank()) return null

        val rankedMatches = withTimeoutOrNull(CrossSourceSearchTimeoutMs) {
            coroutineScope {
                searchableCatalogs.map { plugin ->
                    async {
                        try {
                            val page = catalog.search(plugin.platform, query, 1, SearchType.Music)
                            page.items.filterIsInstance<MusicItem>()
                                .map { cand -> cand to scoreTrackMatch(original, cand) }
                                .filter { (_, score) -> score >= CrossSourceMatchThreshold }
                                .sortedByDescending { it.second }
                                .take(2)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten()
            }
        }.orEmpty().sortedByDescending { it.second }.take(MaxCrossSourceCandidates)

        for ((matchedSong, _) in rankedMatches) {
            val matchedOwn = installed.firstOrNull { it.platform == matchedSong.platform }?.takeIf { it.enabled } ?: continue
            val matchedKey = inferMusicPlatformKey(matchedSong, matchedOwn)
            val matchedCandidates = buildCandidates(
                song = matchedSong,
                own = matchedOwn,
                installed = installed,
                platformKey = matchedKey,
                config = config,
                override = null,
            )
            for (candidate in matchedCandidates) {
                val isExternal = candidate.platform != matchedSong.platform
                for (quality in qualities) {
                    val resolved = resolveWith(candidate, matchedSong, quality, matchedKey, isExternal) ?: continue
                    if (resolved.url in failedUrls) continue
                    val displayLabel = if (isExternal) {
                        "${matchedOwn.displayName} · ${candidate.displayName}"
                    } else {
                        matchedOwn.displayName
                    }
                    return quality to resolved.copy(
                        resolverPlatform = "cross:${matchedSong.platform}:${candidate.platform}",
                        resolverName = displayLabel,
                        isCrossSource = true,
                    )
                }
            }
        }
        return null
    }

    private suspend fun resolveCandidate(
        candidate: InstalledPlugin,
        song: MusicItem,
        quality: String,
        platformKey: String?,
        isExternal: Boolean,
        cacheControl: String,
        failedUrls: Set<String>,
        commitImmediately: Boolean,
    ): MediaSource? {
        val cacheKey = "${song.key}::${candidate.platform}"
        val cached = cache.get(cacheKey, quality)?.takeIf { it.url !in failedUrls }
        if (cached != null && (cacheControl == Cache || (cacheControl == NoCache && offline()))) {
            return cached.copy(
                resolverPlatform = if (isExternal) candidate.platform else null,
                resolverName = if (isExternal) candidate.displayName else null,
            )
        }
        val resolved = resolveWith(candidate, song, quality, platformKey, isExternal)
            ?.takeIf { it.url !in failedUrls }
            ?: return null
        if (commitImmediately && cacheControl != NoStore) cache.put(cacheKey, quality, resolved)
        return resolved
    }

    private fun buildCandidates(
        song: MusicItem,
        own: InstalledPlugin?,
        installed: List<InstalledPlugin>,
        platformKey: String?,
        config: ResolverConfig,
        override: String?,
    ): List<InstalledPlugin> {
        val list = mutableListOf<InstalledPlugin>()

        // 1. Explicit in-player per-song override wins (strictly single target; no silent hijack)
        if (override != null) {
            if (override == ResolverConfig.RouteOwn) {
                if (own != null) list += own
                return list
            }
            installed.firstOrNull { it.platform == override && it.enabled && GetMediaSource in it.info.methods }?.let {
                list += it
            }
            return list
        }

        // 2. Global default resolver & per-source route (supports ANY open sourceKey)
        if (platformKey != null && !isPrivateOrDirectTrack(song)) {
            val perPlatform = config.platformRoutes[platformKey]
            val route = when {
                perPlatform == null || perPlatform == ResolverConfig.RouteDefault -> config.effectiveDefault
                else -> perPlatform
            }
            val matchingResolvers = installed.filter { plugin ->
                plugin.enabled &&
                    plugin.platform != song.platform &&
                    plugin.role == PluginRole.Resolver &&
                    GetMediaSource in plugin.info.methods &&
                    plugin.matchesPlatformKey(platformKey)
            }
            when (route) {
                ResolverConfig.RouteOwn -> Unit // Skip external resolvers
                ResolverConfig.RouteAuto -> {
                    matchingResolvers.forEach { list += it }
                }
                else -> {
                    installed.firstOrNull {
                        it.platform == route &&
                            it.enabled &&
                            it.platform != song.platform &&
                            GetMediaSource in it.info.methods &&
                            (it.info.resolverSources.isEmpty() || it.matchesPlatformKey(platformKey))
                    }?.let { list += it }
                    if (config.fallbackOwn) {
                        matchingResolvers.filter { it.platform != route }.forEach { list += it }
                    }
                }
            }
        }

        // 3. Song's own catalog plugin (always primary when no resolver matched, or fallback when enabled)
        if (own != null && (list.isEmpty() || config.fallbackOwn) && list.none { it.platform == own.platform }) {
            list += own
        }
        return list
    }

    private suspend fun resolveWith(
        parser: InstalledPlugin,
        song: MusicItem,
        quality: String,
        platformKey: String?,
        isExternal: Boolean,
    ): MediaSource? {
        if (GetMediaSource !in parser.info.methods) {
            if (isExternal) return null
            return (song.qualityUrl(quality) ?: song.raw.string("url"))
                ?.takeIf { it.isNotEmpty() }
                ?.let { authorized(it, emptyMap(), quality, null, null) }
        }
        val args = buildList<JsonElement> {
            add(song.raw)
            add(JsonPrimitive(quality))
            if (parser.protocol == PluginProtocol.Lx && platformKey != null) {
                val exactKey = parser.info.resolverSources.keys.firstOrNull {
                    normalizePlatformKey(it) == platformKey || it.equals(platformKey, true)
                } ?: platformKey
                add(JsonPrimitive(exactKey))
            }
        }
        var attempts = if (isExternal) 1 else 2
        while (true) {
            try {
                val host = manager.host(parser.platform) ?: throw PluginCallException("unavailable")
                val root = host.call(GetMediaSource, args)?.takeUnless { it is JsonNull }
                val url = (if (root == null && !isExternal) song.qualityUrl(quality) else (root as? JsonObject)?.string("url"))
                    ?.takeIf { it.isNotEmpty() } ?: return null
                return authorized(
                    url = url,
                    headers = ((root as? JsonObject)?.get("headers") as? JsonObject).strings(),
                    quality = quality,
                    resolverPlatform = if (isExternal) parser.platform else null,
                    resolverName = if (isExternal) parser.displayName else null,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (--attempts == 0) return null
                delay(RetryDelayMs)
            }
        }
    }

    private fun InstalledPlugin.matchesPlatformKey(platformKey: String): Boolean =
        info.resolverSources.keys.any { key -> normalizePlatformKey(key) == platformKey || key.equals(platformKey, true) }

    /** MusicFree's `formatAuthUrl`: `user:pass@` in a link becomes a Basic `Authorization` header. */
    private fun authorized(
        url: String,
        headers: Map<String, String>,
        quality: String,
        resolverPlatform: String?,
        resolverName: String?,
    ): MediaSource {
        val parsed = url.toHttpUrlOrNull()
        if (parsed == null || parsed.username.isEmpty() || parsed.password.isEmpty()) {
            return MediaSource(url, headers, quality, null, resolverPlatform, resolverName)
        }
        val token = Base64.getEncoder().encodeToString("${parsed.username}:${parsed.password}".toByteArray())
        return MediaSource(
            parsed.newBuilder().username("").password("").build().toString(),
            headers + ("Authorization" to "Basic $token"),
            quality,
            null,
            resolverPlatform,
            resolverName,
        )
    }

    private fun offline(): Boolean {
        val manager = connectivity ?: return false
        return try {
            manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        const val DefaultQuality = "standard"
        const val GetMediaSource = "getMediaSource"
        const val SearchMethod = "search"
        const val Cache = "cache"
        const val NoCache = "no-cache"
        const val NoStore = "no-store"
        const val RetryDelayMs = 150L
        const val MaxCrossSourceCatalogs = 5
        const val MaxCrossSourceCandidates = 4
        const val CrossSourceSearchTimeoutMs = 6_000L
    }
}

/**
 * Media link cache: the links plugins gave, per song+resolver and quality, kept across launches.
 * When it holds 800 entries the oldest half is dropped.
 */
private class MediaSourceCache(file: File) {
    private val file = AtomicFile(file)
    private val lock = Mutex()
    private var songs: LinkedHashMap<String, JsonObject>? = null

    suspend fun get(key: String, quality: String): MediaSource? = lock.withLock {
        val entry = load()[key]?.get(quality) as? JsonObject ?: return@withLock null
        val url = entry.string("url")?.takeIf { it.isNotEmpty() } ?: return@withLock null
        val headers = (entry["headers"] as? JsonObject).strings()
        val agent = entry.string("userAgent")?.takeIf { agent -> agent.isNotEmpty() && headers.keys.none { it.equals(UserAgent, true) } }
        MediaSource(url, if (agent == null) headers else headers + (UserAgent to agent), quality)
    }

    suspend fun put(key: String, quality: String, source: MediaSource) = lock.withLock {
        val all = load()
        if (all.size >= MaxSongs) all.keys.take(MaxSongs / 2).forEach { all.remove(it) }
        val previous = all.remove(key) ?: JsonObject(emptyMap())
        all[key] = JsonObject(previous + (quality to buildJsonObject {
            put("url", source.url)
            put("headers", JsonObject(source.headers.mapValues { JsonPrimitive(it.value) }))
            source.headers[UserAgent]?.let { put("userAgent", it) }
        }))
        persistLocked(all)
    }

    suspend fun remove(key: String, quality: String) = lock.withLock {
        val all = load()
        val previous = all[key] ?: return@withLock
        if (quality !in previous) return@withLock
        val updated = JsonObject(previous - quality)
        if (updated.isEmpty()) all.remove(key) else all[key] = updated
        persistLocked(all)
    }

    private suspend fun persistLocked(all: LinkedHashMap<String, JsonObject>) {
        withContext(Dispatchers.IO) {
            val stream = try { file.startWrite() } catch (_: Exception) { return@withContext }
            try {
                stream.write(JsonObject(all).toString().encodeToByteArray())
                file.finishWrite(stream)
            } catch (_: Exception) {
                file.failWrite(stream)
            }
        }
    }

    private suspend fun load(): LinkedHashMap<String, JsonObject> = songs ?: withContext(Dispatchers.IO) {
        val read = LinkedHashMap<String, JsonObject>()
        try {
            if (file.baseFile.exists()) Json.parseToJsonElement(file.readFully().decodeToString()).jsonObject.forEach { (key, value) ->
                if (value is JsonObject) read[key] = value
            }
        } catch (_: Exception) {
            // A damaged cache only means the links are asked again.
        }
        read
    }.also { songs = it }

    private companion object {
        const val MaxSongs = 800
        const val UserAgent = "user-agent"
    }
}

private fun MusicItem.qualityUrl(quality: String): String? = ((raw["qualities"] as? JsonObject)?.get(quality) as? JsonObject)?.string("url")

private fun JsonObject?.strings(): Map<String, String> =
    this?.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.let { key to it } }?.toMap().orEmpty()

private fun JsonObject.string(name: String): String? {
    val value: JsonElement = this[name] ?: return null
    return (value as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
}
