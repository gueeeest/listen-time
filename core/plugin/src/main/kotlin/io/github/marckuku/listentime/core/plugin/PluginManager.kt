package io.github.marckuku.listentime.core.plugin

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/** Per-`platform` settings, kept across updates and dropped when the last plugin of that platform is removed. */
data class PluginMeta(
    val order: Int = 0,
    val disabled: Boolean = false,
    val variables: Map<String, String> = emptyMap(),
    /** The `platform` of the plugin asked for media sources instead of this one. */
    val alternative: String? = null,
)

/** On-demand toggles for each supported plugin ecosystem. All enabled by default for zero-friction import. */
data class ProtocolSettings(
    val musicFree: Boolean = true,
    val lx: Boolean = true,
    val ceru: Boolean = true,
) {
    fun isEnabled(protocol: PluginProtocol): Boolean = when (protocol) {
        PluginProtocol.MusicFree -> musicFree
        PluginProtocol.Lx -> lx
        PluginProtocol.Ceru -> ceru
    }

    fun withProtocol(protocol: PluginProtocol, enabled: Boolean): ProtocolSettings = when (protocol) {
        PluginProtocol.MusicFree -> copy(musicFree = enabled)
        PluginProtocol.Lx -> copy(lx = enabled)
        PluginProtocol.Ceru -> copy(ceru = enabled)
    }
}

/** Global playback resolver & cross-source fallback preferences. */
data class ResolverConfig(
    /** Automatically route playback to enabled resolver plugins matching the song's source key. */
    val autoResolve: Boolean = true,
    /** Global default resolver: [RouteAuto] (by plugin order), [RouteOwn] (original source only), or a resolver's `platform` ID. */
    val defaultResolver: String = RouteAuto,
    /** Fall back to backup resolvers and finally the song's own catalog plugin if resolution fails. */
    val fallbackOwn: Boolean = true,
    /** When same-source playback fails or returns only a VIP preview clip, search and play a matching track from other enabled sources. */
    val crossSourceFallback: Boolean = true,
    /** Reject short preview clips (<= 45s for >= 60s songs) and continue to the next candidate source. */
    val rejectPreviewClips: Boolean = true,
    /** Per-source key (`wy`, `tx`, `kg`, `bili`, or any custom provider ID) -> [RouteDefault], [RouteAuto], [RouteOwn], or a resolver's `platform` ID. */
    val platformRoutes: Map<String, String> = emptyMap(),
) {
    /** Effective global mode, honoring legacy `autoResolve = false` as [RouteOwn]. */
    val effectiveDefault: String get() = if (!autoResolve) RouteOwn else defaultResolver

    companion object {
        const val RouteDefault = "default"
        const val RouteAuto = "auto"
        const val RouteOwn = "own"
    }
}

/** An installed plugin as the 插件 page lists it. */
data class InstalledPlugin(
    val file: String,
    val info: PluginInfo,
    val meta: PluginMeta,
    val protocolEnabled: Boolean = true,
) {
    val platform: String get() = info.platform
    val displayName: String get() = info.name
    val protocol: PluginProtocol get() = info.protocol
    val role: PluginRole get() = info.role
    val isResolver: Boolean get() = info.role == PluginRole.Resolver || info.resolverSources.isNotEmpty()
    val isCatalog: Boolean get() = info.role == PluginRole.Catalog
    val enabled: Boolean get() = protocolEnabled && !meta.disabled && info.usable
}

data class PluginSubscription(val name: String, val url: String)

/** Exportable snapshot of installed music plugins, their script files, metadata, subscriptions, protocol toggles and resolver routing. */
data class PluginBackupExport(
    val indexJson: String,
    val files: List<Pair<String, File>>,
)

/** The outcome of installing one plugin file or link. */
sealed interface InstallResult {
    data class Installed(val platform: String, val version: String? = null, val displayName: String = platform) : InstallResult
    /** The same code is installed already; nothing changed. */
    data class AlreadyInstalled(val platform: String, val version: String? = null, val displayName: String = platform) : InstallResult
    data class Failed(val reason: InstallFailure, val source: String) : InstallResult
}

/** Error codes; the app turns them into text. */
enum class InstallFailure { CannotParse, LowerVersion, BadLink, Network, UnsupportedDesktop, ProtocolDisabled, Unknown }

/** How far a batch has got: [done] of [total] finished, [current] the file, link or plugin being installed. [total] is 0 while the links are still being read. */
fun interface InstallProgress {
    fun report(done: Int, total: Int, current: String?)

    companion object {
        val None = InstallProgress { _, _, _ -> }
    }
}

/** The file name at the end of a link, for showing which plugin a batch is at; other text is returned as it is. */
fun linkName(source: String): String {
    if ("://" !in source) return source
    return Uri.decode(source.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')).ifEmpty { source }
}

/** Longest plugin source accepted from a subscription link, so a wrong link cannot exhaust memory. */
private const val MaxSourceBytes = 8 * 1024 * 1024

/**
 * Installed plugins across MusicFree, LX Music, and CeruMusic v2/v3, their per-platform meta, protocol toggles,
 * resolver routing, and subscriptions. Plugin files live in `files/plugins`; what loading each one reported is kept
 * in the index, so the list shows without running any plugin, and a plugin runs only when it is first called.
 */
class PluginManager(context: Context, client: OkHttpClient) {
    private val runtime = PluginRuntime(context, client)
    private val download = client
    private val folder = File(context.applicationContext.filesDir, "plugins")
    private val index = AtomicFile(File(folder, "index.json"))
    private val lock = Mutex()
    private val writeLock = Mutex()
    private val hosts = mutableMapOf<String, PluginHost>()
    private var metas = mapOf<String, PluginMeta>()
    private var records = listOf<Pair<String, PluginInfo>>()
    private var protocols = ProtocolSettings()
    private var routing = ResolverConfig()
    private var savedRuntimeVersion = 0

    private val mutablePlugins = MutableStateFlow<List<InstalledPlugin>?>(null)
    /** Installed plugins in the user's order; null until the index is read. */
    val plugins: StateFlow<List<InstalledPlugin>?> = mutablePlugins.asStateFlow()

    private val mutableSubscriptions = MutableStateFlow<List<PluginSubscription>>(emptyList())
    val subscriptions: StateFlow<List<PluginSubscription>> = mutableSubscriptions.asStateFlow()

    private val mutableProtocols = MutableStateFlow(ProtocolSettings())
    val protocolSettings: StateFlow<ProtocolSettings> = mutableProtocols.asStateFlow()

    private val mutableResolverConfig = MutableStateFlow(ResolverConfig())
    val resolverConfig: StateFlow<ResolverConfig> = mutableResolverConfig.asStateFlow()

    suspend fun start() {
        val toHeal: List<Pair<String, PluginInfo>> = lock.withLock {
            if (mutablePlugins.value == null) withContext(Dispatchers.IO) { read() }
            publish()
            if (savedRuntimeVersion < CurrentRuntimeVersion) {
                // Re-probe Ceru & LX plugins after runtime upgrades so newly supported methods and provider names take effect immediately.
                records.filter { (_, info) -> info.protocol != PluginProtocol.MusicFree }
            } else emptyList()
        }
        if (toHeal.isEmpty()) {
            if (savedRuntimeVersion < CurrentRuntimeVersion) {
                lock.withLock {
                    savedRuntimeVersion = CurrentRuntimeVersion
                    if (index.baseFile.exists()) save()
                }
            }
            return
        }
        val healed = mutableMapOf<String, PluginInfo>()
        for ((file, oldInfo) in toHeal) {
            val code = withContext(Dispatchers.IO) { File(folder, file).takeIf { it.isFile }?.readText() } ?: continue
            val detected = runtime.detectProtocol(code)
            val probe = runtime.host(code, detected, oldInfo.platform) { emptyMap() }
            val fresh = try { probe.load() } finally { probe.close() }
            if (fresh.usable) {
                healed[file] = if (fresh.srcUrl.isNullOrBlank() && !oldInfo.srcUrl.isNullOrBlank()) {
                    fresh.copy(srcUrl = oldInfo.srcUrl)
                } else fresh
            }
        }
        lock.withLock {
            savedRuntimeVersion = CurrentRuntimeVersion
            if (healed.isNotEmpty()) {
                records = records.map { (file, info) -> file to (healed[file] ?: info) }
            }
            save()
        }
    }

    /** The running plugin for [platform], loaded on first use. Null when it is missing, broken or disabled. */
    suspend fun host(platform: String): PluginHost? = lock.withLock {
        val (file, info) = records.firstOrNull { it.second.platform == platform } ?: return null
        if (!info.usable || metas[platform]?.disabled == true || !protocols.isEnabled(info.protocol)) return null
        hosts.getOrPut(file) {
            val code = withContext(Dispatchers.IO) { File(folder, file).readText() }
            runtime.host(code, info.protocol, info.platform) { metas[platform]?.variables.orEmpty() }
        }
    }

    // Install

    suspend fun installFiles(files: List<Pair<String, String>>, progress: InstallProgress = InstallProgress.None): List<InstallResult> =
        batch(files, progress, { it.first }) { (name, code) -> install(code, name) }

    /** A `.json` link installs every plugin it lists, a `.js` link one plugin; other links are refused. */
    suspend fun installLink(url: String, progress: InstallProgress = InstallProgress.None): List<InstallResult> =
        installLinks(listOf(url), progress)

    /** Reads every link first so the batch knows its size, then installs what they list, in order. */
    private suspend fun installLinks(links: List<String>, progress: InstallProgress): List<InstallResult> {
        progress.report(0, 0, null)
        val failures = mutableListOf<InstallResult>()
        val candidates = links.flatMap { resolve(it.trim(), failures) }
        return batch(candidates, progress, { linkName(it.primary) }) { installCode(it) } + failures
    }

    private data class ResolvedUrl(val primary: String, val fallback: String? = null)

    private suspend fun resolve(link: String, failures: MutableList<InstallResult>): List<ResolvedUrl> {
        val path = link.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".json") -> {
                val text = fetch(link)
                if (text == null) {
                    failures += InstallResult.Failed(InstallFailure.Network, link)
                    return emptyList()
                }
                val baseDir = link.substringBefore('?').substringBefore('#').substringBeforeLast('/', "") + "/"
                try {
                    (Json.parseToJsonElement(text).jsonObject["plugins"] as? JsonArray).orEmpty().mapNotNull { element ->
                        val obj = element as? JsonObject ?: return@mapNotNull null
                        val direct = obj.text("url")?.takeIf { it.isNotBlank() }
                        if (direct != null) return@mapNotNull ResolvedUrl(direct)
                        // Ceru subscription manifests list relative "file" paths (e.g. "kuwo.ceru.js" or "v3/kuwo.ceru.js")
                        val relFile = obj.text("file")?.trimStart('/')?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        if ("://" in relFile) ResolvedUrl(relFile)
                        else ResolvedUrl(
                            primary = baseDir + relFile,
                            fallback = if ("ceru-plugins/" !in baseDir && !relFile.startsWith("ceru-plugins/")) {
                                baseDir + "ceru-plugins/" + relFile
                            } else null,
                        )
                    }
                } catch (_: Exception) {
                    failures += InstallResult.Failed(InstallFailure.CannotParse, link)
                    emptyList()
                }
            }
            path.endsWith(".js") -> listOf(ResolvedUrl(link))
            else -> {
                failures += InstallResult.Failed(InstallFailure.BadLink, link)
                emptyList()
            }
        }
    }

    private suspend fun <T> batch(
        items: List<T>,
        progress: InstallProgress,
        name: (T) -> String,
        install: suspend (T) -> InstallResult,
    ): List<InstallResult> {
        val results = items.mapIndexed { index, item ->
            progress.report(index, items.size, name(item))
            install(item)
        }
        progress.report(items.size, items.size, null)
        return results
    }

    private suspend fun installCode(target: ResolvedUrl): InstallResult {
        var usedUrl = target.primary
        var code = fetch(target.primary)
        if (code == null && target.fallback != null) {
            code = fetch(target.fallback)
            if (code != null) usedUrl = target.fallback
        }
        if (code == null) return InstallResult.Failed(InstallFailure.Network, target.primary)
        return install(code, usedUrl, originUrl = usedUrl)
    }

    private suspend fun install(code: String, source: String, originUrl: String? = null): InstallResult {
        val protocol = runtime.detectProtocol(code)
        val protocolAllowed = lock.withLock { protocols.isEnabled(protocol) }
        if (!protocolAllowed) return InstallResult.Failed(InstallFailure.ProtocolDisabled, source)

        val probe = runtime.host(code, protocol) { emptyMap() }
        val loadedInfo = try {
            probe.load()
        } finally {
            probe.close()
        }
        if (loadedInfo.error == PluginErrorReason.UnsupportedDesktop) {
            return InstallResult.Failed(InstallFailure.UnsupportedDesktop, source)
        }
        if (loadedInfo.error == PluginErrorReason.CannotParse || loadedInfo.platform.isEmpty()) {
            return InstallResult.Failed(InstallFailure.CannotParse, source)
        }
        // Keep the download link as srcUrl for LX / Ceru scripts that don't embed one, enabling one-tap updates.
        val info = if (loadedInfo.srcUrl.isNullOrBlank() && !originUrl.isNullOrBlank()) {
            loadedInfo.copy(srcUrl = originUrl)
        } else loadedInfo

        return lock.withLock {
            if (records.any { it.second.hash == info.hash }) {
                return@withLock InstallResult.AlreadyInstalled(info.platform, info.version, info.name)
            }
            val old = records.filter { it.second.platform == info.platform }
            if (old.any { compareVersions(it.second.version, info.version) > 0 }) {
                return@withLock InstallResult.Failed(InstallFailure.LowerVersion, source)
            }
            val file = UUID.randomUUID().toString() + ".js"
            try {
                withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    val target = File(folder, file)
                    val temp = File(folder, "$file.tmp")
                    temp.writeText(code)
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (_: IOException) {
                return@withLock InstallResult.Failed(InstallFailure.CannotParse, source)
            }
            old.forEach { (oldFile, _) -> drop(oldFile) }
            records = records.filterNot { it.second.platform == info.platform } + (file to info)
            if (info.platform !in metas) metas = metas + (info.platform to PluginMeta(order = nextOrder()))
            save()
            InstallResult.Installed(info.platform, info.version, info.name)
        }
    }

    // Update

    /** Reinstalls the plugin of [platform] from its `srcUrl` (or LX updateAlert `.js` link). */
    suspend fun update(platform: String): InstallResult {
        val src = lock.withLock {
            val info = records.firstOrNull { it.second.platform == platform }?.second
            info?.srcUrl ?: info?.updateAlert?.updateUrl?.takeIf {
                it.substringBefore('?').substringBefore('#').lowercase().endsWith(".js")
            }
        } ?: return InstallResult.Failed(InstallFailure.BadLink, platform)
        return installCode(ResolvedUrl(src))
    }

    /** Updates every plugin that has a `srcUrl`; one failure does not stop the others. */
    suspend fun updateAll(progress: InstallProgress = InstallProgress.None): List<InstallResult> {
        val platforms = lock.withLock { records.filter { it.second.srcUrl != null }.map { it.second.platform } }
        return batch(platforms, progress, { displayNameOf(it) }) { update(it) }
    }

    /** Updates those of [platforms] that have a `srcUrl`; one failure does not stop the others. */
    suspend fun update(platforms: Collection<String>, progress: InstallProgress = InstallProgress.None): List<InstallResult> {
        val names = platforms.toSet()
        val list = lock.withLock { records.filter { it.second.srcUrl != null && it.second.platform in names }.map { it.second.platform } }
        return batch(list, progress, { displayNameOf(it) }) { update(it) }
    }

    /** Installs from every subscription, in order. */
    suspend fun updateSubscriptions(progress: InstallProgress = InstallProgress.None): List<InstallResult> =
        installLinks(subscriptions.value.map { it.url }, progress)

    // Remove and settings

    suspend fun uninstall(platform: String) = lock.withLock {
        records.filter { it.second.platform == platform }.forEach { (file, _) -> drop(file) }
        records = records.filterNot { it.second.platform == platform }
        metas = metas - platform
        save()
    }

    suspend fun setEnabled(platform: String, enabled: Boolean) = editMeta(platform) { it.copy(disabled = !enabled) }

    /** Enables or disables [platforms] together, saved once. */
    suspend fun setEnabled(platforms: Collection<String>, enabled: Boolean) {
        val names = platforms.toSet()
        val staleHosts = mutableListOf<PluginHost>()
        val snapshot = lock.withLock {
            metas = metas.mapValues { (platform, meta) -> if (platform in names) meta.copy(disabled = !enabled) else meta }
            if (!enabled) {
                records.filter { it.second.platform in names }.forEach { (file, _) ->
                    hosts.remove(file)?.let(staleHosts::add)
                }
            }
            publish()
            encodeIndexSnapshot()
        }
        staleHosts.forEach { it.close() }
        writeSnapshot(snapshot)
    }

    /** Uninstalls [platforms] together, saved once. */
    suspend fun uninstall(platforms: Collection<String>) = lock.withLock {
        val names = platforms.toSet()
        records.filter { it.second.platform in names }.forEach { (file, _) -> drop(file) }
        records = records.filterNot { it.second.platform in names }
        metas = metas - names
        save()
    }

    suspend fun setVariables(platform: String, values: Map<String, String>) = editMeta(platform) { it.copy(variables = values) }

    suspend fun setAlternative(platform: String, alternative: String?) =
        editMeta(platform) { it.copy(alternative = alternative?.takeIf { name -> name != platform }) }

    /** Enables or disables an entire protocol ecosystem on demand. */
    suspend fun setProtocolEnabled(protocol: PluginProtocol, enabled: Boolean) {
        val staleHosts = mutableListOf<PluginHost>()
        val snapshot = lock.withLock {
            protocols = protocols.withProtocol(protocol, enabled)
            if (!enabled) {
                records.filter { it.second.protocol == protocol }.forEach { (file, _) ->
                    hosts.remove(file)?.let(staleHosts::add)
                }
            }
            publish()
            encodeIndexSnapshot()
        }
        staleHosts.forEach { it.close() }
        writeSnapshot(snapshot)
    }

    /** Updates global playback resolver routing configuration. */
    suspend fun setResolverConfig(change: (ResolverConfig) -> ResolverConfig) = lock.withLock {
        routing = change(routing)
        save()
    }

    /** Saves the order shown after the user drags plugins into place. */
    suspend fun reorder(platforms: List<String>) = lock.withLock {
        metas = metas.mapValues { (platform, meta) ->
            val at = platforms.indexOf(platform)
            if (at < 0) meta else meta.copy(order = at)
        }
        save()
    }

    suspend fun setSubscriptions(list: List<PluginSubscription>) = lock.withLock {
        mutableSubscriptions.value = list.distinctBy { it.url }
        save()
    }

    private fun displayNameOf(platform: String): String =
        mutablePlugins.value.orEmpty().firstOrNull { it.platform == platform }?.displayName ?: platform

    private suspend fun editMeta(platform: String, change: (PluginMeta) -> PluginMeta) {
        val staleHosts = mutableListOf<PluginHost>()
        val snapshot = lock.withLock {
            val meta = metas[platform] ?: return
            val updated = change(meta)
            metas = metas + (platform to updated)
            if (updated.variables != meta.variables || updated.disabled) {
                records.filter { it.second.platform == platform }.forEach { (file, _) ->
                    hosts.remove(file)?.let(staleHosts::add)
                }
            }
            publish()
            encodeIndexSnapshot()
        }
        staleHosts.forEach { it.close() }
        writeSnapshot(snapshot)
    }

    // Storage

    private suspend fun drop(file: String) {
        hosts.remove(file)?.close()
        withContext(Dispatchers.IO) { File(folder, file).delete() }
    }

    private fun nextOrder() = (metas.values.maxOfOrNull { it.order } ?: -1) + 1

    private fun publish() {
        mutableProtocols.value = protocols
        mutableResolverConfig.value = routing
        mutablePlugins.value = records
            .map { (file, info) ->
                InstalledPlugin(
                    file = file,
                    info = info,
                    meta = metas[info.platform] ?: PluginMeta(),
                    protocolEnabled = protocols.isEnabled(info.protocol),
                )
            }
            .sortedBy { it.meta.order }
    }

    private fun encodeIndexSnapshot(): String = buildJsonObject {
        put("version", 2)
        put("runtimeVersion", CurrentRuntimeVersion)
        put("plugins", buildJsonArray { records.forEach { (file, info) -> add(encode(file, info)) } })
        put("meta", JsonObject(metas.mapValues { (_, meta) -> encode(meta) }))
        put("subscriptions", buildJsonArray {
            mutableSubscriptions.value.forEach { add(buildJsonObject { put("name", it.name); put("url", it.url) }) }
        })
        put("protocols", buildJsonObject {
            put("musicFree", protocols.musicFree)
            put("lx", protocols.lx)
            put("ceru", protocols.ceru)
        })
        put("resolverConfig", buildJsonObject {
            put("autoResolve", routing.effectiveDefault != ResolverConfig.RouteOwn)
            put("defaultResolver", routing.defaultResolver)
            put("fallbackOwn", routing.fallbackOwn)
            put("crossSourceFallback", routing.crossSourceFallback)
            put("rejectPreviewClips", routing.rejectPreviewClips)
            put("platformRoutes", JsonObject(routing.platformRoutes.mapValues { JsonPrimitive(it.value) }))
        })
    }.toString()

    private suspend fun writeSnapshot(text: String) = writeLock.withLock {
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val stream = index.startWrite()
            try {
                stream.write(text.encodeToByteArray())
                index.finishWrite(stream)
            } catch (_: IOException) {
                index.failWrite(stream)
            }
        }
    }

    private suspend fun save() {
        publish()
        writeSnapshot(encodeIndexSnapshot())
    }

    /** Captures the plugin index (meta, subscriptions, protocols, resolver routing) and installed script files for backup. */
    suspend fun exportBackup(): PluginBackupExport {
        start()
        val (snapshot, fileNames) = lock.withLock {
            encodeIndexSnapshot() to records.map { it.first }
        }
        val files = withContext(Dispatchers.IO) {
            fileNames.distinct().mapNotNull { name ->
                if (!isSafePluginFileName(name)) return@mapNotNull null
                val target = File(folder, name)
                if (target.isFile) name to target else null
            }
        }
        return PluginBackupExport(snapshot, files)
    }

    /** Replaces installed plugins, scripts, subscriptions, protocol toggles and resolver routing from a validated backup. */
    suspend fun restoreBackup(
        indexJson: String,
        pluginScripts: Map<String, ByteArray>,
    ) {
        // Validate JSON syntax before touching live state.
        val parsed = Json.parseToJsonElement(indexJson) as? JsonObject
            ?: throw IllegalArgumentException("Invalid plugins index JSON")
        val referencedFiles = (parsed["plugins"] as? JsonArray).orEmpty().mapNotNull { element ->
            (element as? JsonObject)?.text("file")?.takeIf(::isSafePluginFileName)
        }.toSet()

        val staleHosts = mutableListOf<PluginHost>()
        lock.withLock {
            staleHosts.addAll(hosts.values)
            hosts.clear()
            withContext(Dispatchers.IO) {
                folder.mkdirs()
                // Remove old script files that are no longer part of the restored snapshot.
                folder.listFiles().orEmpty().forEach { existing ->
                    if (existing.isFile && existing.name != "index.json" && existing.name != "index.json.bak" && existing.name !in referencedFiles) {
                        existing.delete()
                    }
                }
                for ((name, bytes) in pluginScripts) {
                    if (!isSafePluginFileName(name) || name !in referencedFiles) continue
                    val target = File(folder, name)
                    val tmp = File(folder, "$name.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
            }
            writeSnapshot(indexJson)
            withContext(Dispatchers.IO) { read() }
            publish()
        }
        staleHosts.forEach { it.close() }
        if (savedRuntimeVersion < CurrentRuntimeVersion) {
            start()
        }
    }

    private fun isSafePluginFileName(name: String): Boolean =
        name.isNotBlank() &&
            name != "index.json" &&
            name != "index.json.bak" &&
            !name.startsWith(".") &&
            '/' !in name &&
            '\\' !in name &&
            ".." !in name

    private fun read() {
        val root = try {
            if (!index.baseFile.exists()) null else Json.parseToJsonElement(index.readFully().decodeToString()) as? JsonObject
        } catch (_: Exception) {
            null
        }
        records = (root?.get("plugins") as? JsonArray).orEmpty().mapNotNull { decodeRecord(it) }
            .filter { File(folder, it.first).isFile }
        metas = (root?.get("meta") as? JsonObject).orEmpty().mapValues { (_, value) -> decodeMeta(value) }
        mutableSubscriptions.value = (root?.get("subscriptions") as? JsonArray).orEmpty().mapNotNull {
            val row = it as? JsonObject ?: return@mapNotNull null
            PluginSubscription(row.text("name").orEmpty(), row.text("url") ?: return@mapNotNull null)
        }
        (root?.get("protocols") as? JsonObject)?.let { p ->
            protocols = ProtocolSettings(
                musicFree = (p["musicFree"] as? JsonPrimitive)?.booleanOrNull ?: true,
                lx = (p["lx"] as? JsonPrimitive)?.booleanOrNull ?: true,
                ceru = (p["ceru"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )
        }
        savedRuntimeVersion = (root?.get("runtimeVersion") as? JsonPrimitive)?.intOrNull ?: 0
        (root?.get("resolverConfig") as? JsonObject)?.let { r ->
            val auto = (r["autoResolve"] as? JsonPrimitive)?.booleanOrNull ?: true
            val def = r.text("defaultResolver") ?: if (auto) ResolverConfig.RouteAuto else ResolverConfig.RouteOwn
            routing = ResolverConfig(
                autoResolve = def != ResolverConfig.RouteOwn,
                defaultResolver = def,
                fallbackOwn = (r["fallbackOwn"] as? JsonPrimitive)?.booleanOrNull ?: true,
                crossSourceFallback = (r["crossSourceFallback"] as? JsonPrimitive)?.booleanOrNull ?: true,
                rejectPreviewClips = (r["rejectPreviewClips"] as? JsonPrimitive)?.booleanOrNull ?: true,
                platformRoutes = (r["platformRoutes"] as? JsonObject).orEmpty()
                    .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
                    .toMap(),
            )
        }
        // Smoothly migrate any legacy per-plugin `alternative` setting into unified `platformRoutes` when unset.
        if (metas.values.any { !it.alternative.isNullOrBlank() }) {
            val migrated = routing.platformRoutes.toMutableMap()
            records.forEach { (_, info) ->
                val alt = metas[info.platform]?.alternative?.takeIf { it.isNotBlank() } ?: return@forEach
                val key = normalizePlatformKey(info.platform) ?: normalizePlatformKey(info.displayName)
                if (key != null && key !in migrated) {
                    migrated[key] = alt
                }
            }
            if (migrated != routing.platformRoutes) {
                routing = routing.copy(platformRoutes = migrated)
            }
        }
    }

    private fun encode(file: String, info: PluginInfo) = buildJsonObject {
        put("file", file)
        put("platform", info.platform)
        put("displayName", info.displayName)
        put("protocol", info.protocol.code)
        put("role", info.role.code)
        put("version", info.version)
        put("appVersion", info.appVersion)
        put("author", info.author)
        put("description", info.description)
        put("srcUrl", info.srcUrl)
        put("methods", buildJsonArray { info.methods.forEach { add(JsonPrimitive(it)) } })
        put("variables", buildJsonArray {
            info.variables.forEach { v -> add(buildJsonObject { put("key", v.key); put("name", v.name); put("hint", v.hint) }) }
        })
        put("declared", info.declared)
        put("hash", info.hash)
        put("error", info.error?.code)
        if (info.resolverSources.isNotEmpty()) {
            put("resolverSources", JsonObject(info.resolverSources.mapValues { (_, qs) ->
                buildJsonArray { qs.forEach { add(JsonPrimitive(it)) } }
            }))
        }
        if (info.providerNames.isNotEmpty()) {
            put("providerNames", JsonObject(info.providerNames.mapValues { JsonPrimitive(it.value) }))
        }
        info.updateAlert?.let { alert ->
            put("updateAlert", buildJsonObject {
                put("log", alert.log)
                put("updateUrl", alert.updateUrl)
            })
        }
    }

    private fun decodeRecord(element: JsonElement): Pair<String, PluginInfo>? {
        val row = element as? JsonObject ?: return null
        val file = row.text("file") ?: return null
        val platform = row.text("platform") ?: return null
        val resolverSources = (row["resolverSources"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
            val list = (v as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (k.isNotBlank()) k to list else null
        }.toMap()
        val providerNames = (row["providerNames"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
            val label = (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (k.isNotBlank() && label != null) k to label else null
        }.toMap()
        val updateAlert = (row["updateAlert"] as? JsonObject)?.let { alert ->
            val log = alert.text("log").orEmpty()
            val url = alert.text("updateUrl")
            if (log.isNotBlank() || !url.isNullOrBlank()) PluginUpdateAlert(log, url) else null
        }
        return file to PluginInfo(
            platform = platform,
            version = row.text("version"),
            appVersion = row.text("appVersion"),
            author = row.text("author"),
            description = row.text("description"),
            srcUrl = row.text("srcUrl"),
            methods = (row["methods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
            variables = (row["variables"] as? JsonArray).orEmpty().mapNotNull {
                val v = it as? JsonObject ?: return@mapNotNull null
                PluginVariable(v.text("key") ?: return@mapNotNull null, v.text("name"), v.text("hint"))
            },
            declared = row["declared"] as? JsonObject ?: JsonObject(emptyMap()),
            hash = row.text("hash").orEmpty(),
            error = PluginErrorReason.fromCode(row.text("error")),
            message = null,
            protocol = PluginProtocol.fromCode(row.text("protocol")),
            role = PluginRole.fromCode(row.text("role")),
            displayName = row.text("displayName")?.takeIf { it.isNotBlank() } ?: platform,
            resolverSources = resolverSources,
            providerNames = providerNames,
            updateAlert = updateAlert,
        )
    }

    private fun encode(meta: PluginMeta) = buildJsonObject {
        put("order", meta.order)
        put("disabled", meta.disabled)
        put("variables", JsonObject(meta.variables.mapValues { JsonPrimitive(it.value) }))
        put("alternative", meta.alternative)
    }

    private fun decodeMeta(element: JsonElement): PluginMeta {
        val row = element as? JsonObject ?: return PluginMeta()
        return PluginMeta(
            order = (row["order"] as? JsonPrimitive)?.intOrNull ?: 0,
            disabled = (row["disabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            variables = (row["variables"] as? JsonObject).orEmpty()
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap(),
            alternative = row.text("alternative"),
        )
    }

    private suspend fun fetch(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
            download.newCall(request).execute().use { reply ->
                if (!reply.isSuccessful) null else reply.body.source().readCapped(MaxSourceBytes)?.decodeToString()
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val CurrentRuntimeVersion = 3
    }
}

/** Compares dotted versions part by part, numbers numerically; a missing version counts as the lowest. */
internal fun compareVersions(a: String?, b: String?): Int {
    if (a == b) return 0
    if (a.isNullOrBlank()) return -1
    if (b.isNullOrBlank()) return 1
    val left = a.trim().removePrefix("v").split('.', '-', '+')
    val right = b.trim().removePrefix("v").split('.', '-', '+')
    for (i in 0 until maxOf(left.size, right.size)) {
        val x = left.getOrNull(i) ?: "0"
        val y = right.getOrNull(i) ?: "0"
        val nx = x.toLongOrNull()
        val ny = y.toLongOrNull()
        val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
        if (c != 0) return c
    }
    return 0
}
