package io.github.marckuku.listentime.backup

import io.github.marckuku.listentime.core.account.AccountSnapshot
import io.github.marckuku.listentime.core.account.AccountSnapshotCodec
import io.github.marckuku.listentime.core.ai.AiConfig
import io.github.marckuku.listentime.core.book.BookBackupData
import io.github.marckuku.listentime.core.book.ZIP_ASSET_BG_PREFIX
import io.github.marckuku.listentime.core.book.ZIP_ASSET_COVER_PREFIX
import io.github.marckuku.listentime.core.book.ZIP_ASSET_LOCAL_PREFIX
import io.github.marckuku.listentime.core.download.DownloadTask
import io.github.marckuku.listentime.core.media.AlbumAudio
import io.github.marckuku.listentime.core.media.BookmarkEntry
import io.github.marckuku.listentime.core.media.BookmarkSource
import io.github.marckuku.listentime.core.media.ListenRecord
import io.github.marckuku.listentime.core.media.MusicPlaySource
import io.github.marckuku.listentime.core.media.MusicQuality
import io.github.marckuku.listentime.core.model.AlbumSkip
import io.github.marckuku.listentime.core.model.ContentKind
import io.github.marckuku.listentime.core.speech.AlbumGlossary
import io.github.marckuku.listentime.music.AggregateSearchSource
import io.github.marckuku.listentime.settings.AppearanceState
import io.github.marckuku.listentime.settings.ContentModules
import io.github.marckuku.listentime.settings.ContentPreference
import io.github.marckuku.listentime.settings.MusicBrowsePrefsSnapshot
import io.github.marckuku.listentime.settings.ThemeMode
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class BackupError {
    TooLarge,
    InvalidArchive,
    UnsupportedVersion,
    ReadFailed,
    WriteFailed,
    RestoreFailed,
}

class BackupException(val error: BackupError, cause: Throwable? = null) : Exception(error.name, cause)

/** Safe metadata shown in the restore preview dialog; credentials are never exposed here. */
data class BackupPreview(
    val exportTime: String,
    val versionName: String,
    val hasSettings: Boolean,
    val glossaryCount: Int,
    val bookmarkCount: Int,
    val historyCount: Int,
    val likedSongCount: Int,
    val sheetCount: Int,
    val starredSheetCount: Int,
    val downloadCount: Int,
    val accountCount: Int,
    val includeLogins: Boolean,
    val downloadRoot: String?,
    val remapsDownloadFolder: Boolean,
    val hasPluginsSection: Boolean = false,
    val pluginCount: Int = 0,
    val pluginSubscriptionCount: Int = 0,
    val hasBooksSection: Boolean = false,
    val bookCount: Int = 0,
    val bookSourceCount: Int = 0,
    val bookRssCount: Int = 0,
    val bookReplaceRuleCount: Int = 0,
    val bookHttpTtsCount: Int = 0,
    val localBookCount: Int = 0,
)

/** Settings portion stored in `setting.json`. Never carries credentials or tokens. */
data class BackupSettingsPayload(
    val appearance: AppearanceState?,
    val contentPreference: ContentModules?,
    val autoCheckUpdates: Boolean?,
    val musicPlayQuality: MusicQuality?,
    val musicDownloadQuality: MusicQuality?,
    val episodeCacheLimit: Long?,
    val musicCacheLimit: Long?,
    val albumSkips: Map<String, AlbumSkip>?,
    val albumAudio: Map<String, AlbumAudio>?,
    val glossaries: List<AlbumGlossary>?,
    val autoTranscribe: Boolean? = null,
    val musicBrowsePrefs: MusicBrowsePrefsSnapshot? = null,
    val aiConfig: AiConfig? = null,
)

/** File streamed into a ZIP archive at [entryPath]. */
data class BackupStreamFile(
    val entryPath: String,
    val file: File,
)

/** Validated, immutable backup payload ready to be applied after the user confirms the preview. */
class BackupDraft internal constructor(
    val preview: BackupPreview,
    internal val settings: BackupSettingsPayload?,
    internal val listens: List<ListenRecord>?,
    internal val bookmarks: List<BookmarkEntry>?,
    internal val musicLibrary: JsonObject?,
    internal val downloads: List<DownloadTask>?,
    internal val accounts: AccountSnapshot?,
    internal val pluginsIndexJson: String?,
    internal val pluginScripts: Map<String, ByteArray>,
    internal val books: BookBackupData?,
    internal val archiveFile: File?,
) {
    fun cleanup() {
        archiveFile?.let { runCatching { it.delete() } }
    }
}

/**
 * Streaming ZIP archive codec for Listen Time backups (`formatVersion = 2`, backward-compatible with `formatVersion = 1`).
 *
 * Members:
 * - `meta.json`, `setting.json`, `library.json`, `plugins.json`, `books.json`, optional `account.json`
 * - `plugins/<safe-name>` (installed music plugin scripts)
 * - `assets/backgrounds/<safe-name>`, `assets/covers/<safe-name>`, optional `assets/local/<safe-name>`
 *
 * Security guarantees:
 * - Strictly allow-lists fixed member names and flat prefixed paths (blocks Zip Slip and unexpected files).
 * - Bounds JSON + plugin scripts to [MaxJsonBytes] (64 MiB) and total compressed/inflated bytes to [MaxArchiveBytes] (512 MiB).
 * - Omits `account.json` completely unless logins are explicitly requested by the user.
 * - Validates `account.json` via [AccountSnapshotCodec] during preview so corrupt files never touch live state.
 */
object BackupArchive {
    const val MaxJsonBytes = 64L * 1024L * 1024L
    const val MaxArchiveBytes = 512L * 1024L * 1024L
    private const val ArchiveType = "listen_time_backup"
    private const val FormatVersion = 2
    private const val MetaFile = "meta.json"
    private const val SettingFile = "setting.json"
    private const val LibraryFile = "library.json"
    private const val PluginsFile = "plugins.json"
    private const val BooksFile = "books.json"
    private const val AccountFile = "account.json"
    private const val PluginsPrefix = "plugins/"
    private val AllowedJsonMembers = setOf(MetaFile, SettingFile, LibraryFile, PluginsFile, BooksFile, AccountFile)
    private val AllowedAssetPrefixes = listOf(ZIP_ASSET_BG_PREFIX, ZIP_ASSET_COVER_PREFIX, ZIP_ASSET_LOCAL_PREFIX)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encodeToStream(
        output: OutputStream,
        versionName: String,
        exportTimeIso: String,
        downloadRoot: String,
        settings: BackupSettingsPayload,
        listens: List<ListenRecord>,
        bookmarks: List<BookmarkEntry>,
        musicLibrary: JsonObject,
        downloads: JsonArray,
        accounts: AccountSnapshot?,
        pluginsIndexJson: String? = null,
        pluginFiles: List<BackupStreamFile> = emptyList(),
        booksJson: String? = null,
        bookAssets: List<BackupStreamFile> = emptyList(),
    ) {
        val memoryEntries = LinkedHashMap<String, ByteArray>()
        memoryEntries[SettingFile] = encodeSettings(settings).toString().toByteArray(Charsets.UTF_8)
        memoryEntries[LibraryFile] = encodeLibrary(listens, bookmarks, musicLibrary, downloads).toString().toByteArray(Charsets.UTF_8)
        if (pluginsIndexJson != null) {
            memoryEntries[PluginsFile] = pluginsIndexJson.toByteArray(Charsets.UTF_8)
        }
        if (booksJson != null) {
            memoryEntries[BooksFile] = booksJson.toByteArray(Charsets.UTF_8)
        }
        if (accounts != null) {
            memoryEntries[AccountFile] = AccountSnapshotCodec.encode(accounts)
        }

        val streamEntries = LinkedHashMap<String, File>()
        for (entry in pluginFiles + bookAssets) {
            if (!isAllowedEntryName(entry.entryPath) || entry.entryPath in memoryEntries) {
                throw BackupException(BackupError.WriteFailed)
            }
            if (entry.file.isFile) {
                streamEntries[entry.entryPath] = entry.file
            }
        }

        val meta = buildJsonObject {
            put("type", ArchiveType)
            put("formatVersion", FormatVersion)
            put("appName", "Listen Time")
            put("versionName", versionName)
            put("exportTime", exportTimeIso)
            put("downloadRoot", downloadRoot)
            putJsonArray("files") {
                memoryEntries.keys.forEach { add(JsonPrimitive(it)) }
                streamEntries.keys.forEach { add(JsonPrimitive(it)) }
            }
        }
        val metaBytes = meta.toString().toByteArray(Charsets.UTF_8)

        var jsonTotal = metaBytes.size.toLong() + memoryEntries.values.sumOf { it.size.toLong() }
        var totalRaw = jsonTotal
        for ((entryPath, file) in streamEntries) {
            val len = file.length()
            if (entryPath.startsWith(PluginsPrefix)) jsonTotal += len
            totalRaw += len
            if (jsonTotal > MaxJsonBytes || totalRaw > MaxArchiveBytes) {
                throw BackupException(BackupError.TooLarge)
            }
        }

        val buffer = ByteArray(64 * 1024)
        ZipOutputStream(BufferedOutputStream(output, 64 * 1024)).use { zip ->
            zip.putNextEntry(ZipEntry(MetaFile))
            zip.write(metaBytes)
            zip.closeEntry()

            for ((name, bytes) in memoryEntries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }

            for ((name, file) in streamEntries) {
                zip.putNextEntry(ZipEntry(name))
                BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zip.write(buffer, 0, read)
                    }
                }
                zip.closeEntry()
            }
        }
    }

    /** Copies an archive stream to [target] on disk while enforcing [MaxArchiveBytes]. */
    fun copyBoundedToFile(input: InputStream, target: File) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        try {
            BufferedOutputStream(FileOutputStream(target), 64 * 1024).use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MaxArchiveBytes) throw BackupException(BackupError.TooLarge)
                    out.write(buffer, 0, read)
                }
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    fun inspectFile(
        archiveFile: File,
        currentDownloadRoot: String,
        decodeDownloads: (JsonArray) -> List<DownloadTask>,
    ): BackupDraft {
        if (!archiveFile.isFile || archiveFile.length() <= 0L) throw BackupException(BackupError.InvalidArchive)
        if (archiveFile.length() > MaxArchiveBytes) throw BackupException(BackupError.TooLarge)

        val jsonMembers = LinkedHashMap<String, ByteArray>()
        val pluginScripts = LinkedHashMap<String, ByteArray>()
        val seenEntries = HashSet<String>()
        var jsonInflated = 0L
        var totalInflated = 0L
        val buffer = ByteArray(64 * 1024)

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(archiveFile), 64 * 1024)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory || !isAllowedEntryName(name) || !seenEntries.add(name)) {
                        throw BackupException(BackupError.InvalidArchive)
                    }
                    when {
                        name in AllowedJsonMembers -> {
                            val out = ByteArrayOutputStream()
                            while (true) {
                                val read = zip.read(buffer)
                                if (read <= 0) break
                                jsonInflated += read
                                totalInflated += read
                                if (jsonInflated > MaxJsonBytes || totalInflated > MaxArchiveBytes) {
                                    throw BackupException(BackupError.TooLarge)
                                }
                                out.write(buffer, 0, read)
                            }
                            jsonMembers[name] = out.toByteArray()
                        }
                        name.startsWith(PluginsPrefix) -> {
                            val scriptName = name.removePrefix(PluginsPrefix)
                            val out = ByteArrayOutputStream()
                            while (true) {
                                val read = zip.read(buffer)
                                if (read <= 0) break
                                jsonInflated += read
                                totalInflated += read
                                if (jsonInflated > MaxJsonBytes || totalInflated > MaxArchiveBytes) {
                                    throw BackupException(BackupError.TooLarge)
                                }
                                out.write(buffer, 0, read)
                            }
                            pluginScripts[scriptName] = out.toByteArray()
                        }
                        else -> {
                            // Stream binary assets (local books, covers, backgrounds) through size validation without buffering in RAM.
                            while (true) {
                                val read = zip.read(buffer)
                                if (read <= 0) break
                                totalInflated += read
                                if (totalInflated > MaxArchiveBytes) throw BackupException(BackupError.TooLarge)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (known: BackupException) {
            throw known
        } catch (error: Exception) {
            throw BackupException(BackupError.InvalidArchive, error)
        }

        if (seenEntries.isEmpty()) throw BackupException(BackupError.InvalidArchive)

        val metaBytes = jsonMembers[MetaFile] ?: throw BackupException(BackupError.InvalidArchive)
        val meta = parseObject(metaBytes)
        if (meta.str("type") != ArchiveType) throw BackupException(BackupError.InvalidArchive)
        val version = meta.int("formatVersion") ?: throw BackupException(BackupError.InvalidArchive)
        if (version !in 1..FormatVersion) throw BackupException(BackupError.UnsupportedVersion)

        val exportTime = meta.str("exportTime").orEmpty()
        val versionName = meta.str("versionName").orEmpty()
        val downloadRoot = meta.str("downloadRoot")?.takeIf { it.isNotBlank() }

        val settings = jsonMembers[SettingFile]?.let { decodeSettings(parseObject(it)) }
        val libraryRoot = jsonMembers[LibraryFile]?.let(::parseObject)
        val listens = libraryRoot?.get("listens")?.let { decodeListens(it as? JsonArray ?: throw BackupException(BackupError.InvalidArchive)) }
        val bookmarks = libraryRoot?.get("bookmarks")?.let { decodeBookmarks(it as? JsonArray ?: throw BackupException(BackupError.InvalidArchive)) }
        val musicLibrary = libraryRoot?.get("music")?.let { it as? JsonObject ?: throw BackupException(BackupError.InvalidArchive) }
        val downloads = libraryRoot?.get("downloads")?.let { decodeDownloads(it as? JsonArray ?: throw BackupException(BackupError.InvalidArchive)) }

        val pluginsIndexJson = jsonMembers[PluginsFile]?.let { bytes ->
            try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (error: Exception) {
                throw BackupException(BackupError.InvalidArchive, error)
            }
        }
        val pluginsRoot = pluginsIndexJson?.let { raw ->
            try {
                Json.parseToJsonElement(raw).jsonObject
            } catch (error: Exception) {
                throw BackupException(BackupError.InvalidArchive, error)
            }
        }
        val pluginCount = (pluginsRoot?.get("plugins") as? JsonArray)?.size ?: 0
        val pluginSubCount = (pluginsRoot?.get("subscriptions") as? JsonArray)?.size ?: 0

        val booksData = jsonMembers[BooksFile]?.let { bytes ->
            try {
                BookBackupData.decode(bytes.decodeToString(throwOnInvalidSequence = true))
            } catch (error: Exception) {
                throw BackupException(BackupError.InvalidArchive, error)
            }
        }

        val accounts = jsonMembers[AccountFile]?.let { bytes ->
            try {
                AccountSnapshotCodec.decode(bytes)
            } catch (error: Exception) {
                throw BackupException(BackupError.InvalidArchive, error)
            }
        }

        val likedCount = (musicLibrary?.get("liked") as? JsonArray)?.size ?: 0
        val sheetCount = (musicLibrary?.get("sheets") as? JsonArray)?.size ?: 0
        val starredCount = (musicLibrary?.get("starred") as? JsonArray)?.size ?: 0
        val remaps = downloadRoot != null &&
            !downloads.isNullOrEmpty() &&
            downloadRoot.replace('\\', '/').trimEnd('/') != currentDownloadRoot.replace('\\', '/').trimEnd('/')

        val preview = BackupPreview(
            exportTime = exportTime,
            versionName = versionName,
            hasSettings = settings != null,
            glossaryCount = settings?.glossaries?.size ?: 0,
            bookmarkCount = bookmarks?.size ?: 0,
            historyCount = listens?.size ?: 0,
            likedSongCount = likedCount,
            sheetCount = sheetCount,
            starredSheetCount = starredCount,
            downloadCount = downloads?.size ?: 0,
            accountCount = accounts?.records?.count { it.credentials != null } ?: 0,
            includeLogins = accounts != null,
            downloadRoot = downloadRoot,
            remapsDownloadFolder = remaps,
            hasPluginsSection = pluginsRoot != null,
            pluginCount = pluginCount,
            pluginSubscriptionCount = pluginSubCount,
            hasBooksSection = booksData != null,
            bookCount = booksData?.shelf?.size ?: 0,
            bookSourceCount = booksData?.sources?.size ?: 0,
            bookRssCount = booksData?.rssFeeds?.size ?: 0,
            bookReplaceRuleCount = booksData?.purification?.rules?.size ?: 0,
            bookHttpTtsCount = booksData?.httpTts?.size ?: 0,
            localBookCount = booksData?.localBookCount ?: 0,
        )
        return BackupDraft(
            preview = preview,
            settings = settings,
            listens = listens,
            bookmarks = bookmarks,
            musicLibrary = musicLibrary,
            downloads = downloads,
            accounts = accounts,
            pluginsIndexJson = pluginsIndexJson,
            pluginScripts = pluginScripts,
            books = booksData,
            archiveFile = archiveFile,
        )
    }

    private fun isAllowedEntryName(name: String): Boolean {
        if (name in AllowedJsonMembers) return true
        if (name.startsWith(PluginsPrefix)) {
            return isSafeFlatFileName(name.removePrefix(PluginsPrefix))
        }
        for (prefix in AllowedAssetPrefixes) {
            if (name.startsWith(prefix)) {
                return isSafeFlatFileName(name.removePrefix(prefix))
            }
        }
        return false
    }

    private fun isSafeFlatFileName(name: String): Boolean =
        name.isNotBlank() &&
            !name.startsWith(".") &&
            '/' !in name &&
            '\\' !in name &&
            ".." !in name

    private fun parseObject(bytes: ByteArray): JsonObject = try {
        Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    } catch (error: Exception) {
        throw BackupException(BackupError.InvalidArchive, error)
    }

    private fun encodeSettings(s: BackupSettingsPayload): JsonObject = buildJsonObject {
        s.appearance?.let { appearance ->
            putJsonObject("appearance") {
                put("themeMode", appearance.themeMode.name)
                if (appearance.seedColor != null) put("seedColor", appearance.seedColor) else put("seedColor", JsonNull)
                put("oledBlack", appearance.oledBlack)
                put("textScale", appearance.textScale)
                put("dynamicColor", appearance.dynamicColor)
            }
        }
        s.contentPreference?.let { modules ->
            put("contentPreference", modules.first.name)
            putJsonArray("enabledContent") { modules.enabled.forEach { add(JsonPrimitive(it.name)) } }
        }
        s.autoCheckUpdates?.let { put("autoCheckUpdates", it) }
        if (s.musicPlayQuality != null || s.musicDownloadQuality != null) {
            putJsonObject("musicQuality") {
                s.musicPlayQuality?.let { put("play", it.key) }
                s.musicDownloadQuality?.let { put("download", it.key) }
            }
        }
        s.musicBrowsePrefs?.let { prefs ->
            putJsonObject("musicBrowsePrefs") {
                if (prefs.source != null) put("source", prefs.source) else put("source", JsonNull)
                put("searchSource", prefs.searchSource)
                if (prefs.aggregateScope != null) {
                    putJsonArray("aggregateScope") {
                        prefs.aggregateScope.forEach { add(JsonPrimitive(it)) }
                    }
                } else {
                    put("aggregateScope", JsonNull)
                }
            }
        }
        s.episodeCacheLimit?.let { put("episodeCacheLimit", it) }
        s.musicCacheLimit?.let { put("musicCacheLimit", it) }
        s.albumSkips?.let { skips ->
            putJsonObject("albumSkips") {
                skips.forEach { (id, skip) ->
                    putJsonObject(id) {
                        put("intro", skip.introSeconds)
                        put("outro", skip.outroSeconds)
                    }
                }
            }
        }
        s.albumAudio?.let { audio ->
            putJsonObject("albumAudio") {
                audio.forEach { (id, item) ->
                    putJsonObject(id) {
                        put("speed", item.speed)
                        put("volume", item.volume)
                    }
                }
            }
        }
        s.glossaries?.let { list ->
            put("glossaries", json.encodeToJsonElement(ListSerializer(AlbumGlossary.serializer()), list))
        }
        s.autoTranscribe?.let { put("autoTranscribe", it) }
        s.aiConfig?.let { put("aiConfig", json.encodeToJsonElement(AiConfig.serializer(), it)) }
    }

    private fun decodeSettings(root: JsonObject): BackupSettingsPayload {
        val appearance = (root["appearance"] as? JsonObject)?.let { obj ->
            val mode = obj.str("themeMode")?.let { n -> ThemeMode.entries.firstOrNull { it.name == n } } ?: ThemeMode.System
            val seed = obj.long("seedColor")?.takeIf { it in 0L..0xFFFFFFFFL }
            AppearanceState(
                themeMode = mode,
                seedColor = seed,
                oledBlack = obj.bool("oledBlack") ?: false,
                textScale = obj.float("textScale") ?: 1f,
                dynamicColor = obj.bool("dynamicColor") ?: false,
            )
        }
        val preference = root.str("contentPreference")?.let { n -> ContentPreference.entries.firstOrNull { it.name == n } }
        val autoCheck = root.bool("autoCheckUpdates")
        val mq = root["musicQuality"] as? JsonObject
        val playQ = mq?.str("play")?.let(MusicQuality::fromKey)
        val dlQ = mq?.str("download")?.let(MusicQuality::fromKey)
        val musicBrowsePrefs = (root["musicBrowsePrefs"] as? JsonObject)?.let { obj ->
            val scopeEl = obj["aggregateScope"]
            val scope = if (scopeEl is JsonArray) {
                scopeEl.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
            } else {
                null
            }
            MusicBrowsePrefsSnapshot(
                source = obj.str("source"),
                searchSource = obj.str("searchSource") ?: AggregateSearchSource,
                aggregateScope = scope,
            )
        }
        val epLimit = root.long("episodeCacheLimit")?.takeIf { it >= 0L }
        val musicLimit = root.long("musicCacheLimit")?.takeIf { it >= 0L }
        val skips = (root["albumSkips"] as? JsonObject)?.entries?.mapNotNull { (id, el) ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val intro = obj.int("intro") ?: 0
            val outro = obj.int("outro") ?: 0
            id to AlbumSkip(intro, outro).coerced()
        }?.toMap()
        val audio = (root["albumAudio"] as? JsonObject)?.entries?.mapNotNull { (id, el) ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val speed = obj.float("speed") ?: 1f
            val volume = obj.float("volume") ?: 1f
            id to AlbumAudio(speed, volume)
        }?.toMap()
        val glossaries = (root["glossaries"] as? JsonArray)?.let { arr ->
            runCatching { json.decodeFromJsonElement(ListSerializer(AlbumGlossary.serializer()), arr) }.getOrNull()
        }
        return BackupSettingsPayload(
            appearance = appearance,
            contentPreference = preference?.let {
                ContentModules.restore(it, (root["enabledContent"] as? JsonArray)?.mapNotNull { value ->
                    (value as? JsonPrimitive)?.contentOrNull
                })
            },
            autoCheckUpdates = autoCheck,
            musicPlayQuality = playQ,
            musicDownloadQuality = dlQ,
            episodeCacheLimit = epLimit,
            musicCacheLimit = musicLimit,
            albumSkips = skips,
            albumAudio = audio,
            glossaries = glossaries,
            autoTranscribe = root.bool("autoTranscribe"),
            musicBrowsePrefs = musicBrowsePrefs,
            aiConfig = (root["aiConfig"] as? JsonObject)?.let { obj ->
                runCatching { json.decodeFromJsonElement(AiConfig.serializer(), obj) }.getOrNull()
            },
        )
    }

    private fun encodeLibrary(
        listens: List<ListenRecord>,
        bookmarks: List<BookmarkEntry>,
        musicLibrary: JsonObject,
        downloads: JsonArray,
    ): JsonObject = buildJsonObject {
        putJsonArray("listens") {
            listens.forEach { rec ->
                add(buildJsonObject {
                    put("albumId", rec.albumId)
                    put("albumTitle", rec.albumTitle)
                    put("anchor", rec.anchor)
                    put("coverUrl", rec.coverUrl?.let(::JsonPrimitive) ?: JsonNull)
                    put("trackId", rec.trackId)
                    put("trackTitle", rec.trackTitle)
                    put("durationMs", rec.durationMs)
                    put("positionMs", rec.positionMs)
                    put("playedAtMs", rec.playedAtMs)
                    put("kind", rec.kind.key)
                    put("item", rec.item?.let(::JsonPrimitive) ?: JsonNull)
                    put("source", rec.source?.toJson()?.let(::JsonPrimitive) ?: JsonNull)
                })
            }
        }
        putJsonArray("bookmarks") {
            bookmarks.forEach { bm ->
                add(buildJsonObject {
                    put("albumId", bm.albumId)
                    put("trackId", bm.trackId)
                    put("positionMs", bm.positionMs)
                    put("createdAtMs", bm.createdAtMs)
                    put("note", bm.note)
                    put("albumTitle", bm.source.albumTitle)
                    put("trackTitle", bm.source.trackTitle)
                    put("anchor", bm.source.anchor)
                    put("coverUrl", bm.source.coverUrl?.let(::JsonPrimitive) ?: JsonNull)
                    put("named", bm.named)
                })
            }
        }
        put("music", musicLibrary)
        put("downloads", downloads)
    }

    private fun decodeListens(array: JsonArray): List<ListenRecord> = array.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val albumId = obj.str("albumId") ?: return@mapNotNull null
        val trackId = obj.str("trackId") ?: return@mapNotNull null
        ListenRecord(
            albumId = albumId,
            albumTitle = obj.str("albumTitle").orEmpty(),
            anchor = obj.str("anchor").orEmpty(),
            coverUrl = obj.str("coverUrl"),
            trackId = trackId,
            trackTitle = obj.str("trackTitle").orEmpty(),
            durationMs = obj.long("durationMs") ?: 0L,
            positionMs = obj.long("positionMs") ?: 0L,
            playedAtMs = obj.long("playedAtMs") ?: 0L,
            kind = ContentKind.fromKey(obj.str("kind")),
            item = obj.str("item"),
            source = MusicPlaySource.fromJson(obj.str("source")),
            queue = null,
        )
    }

    private fun decodeBookmarks(array: JsonArray): List<BookmarkEntry> = array.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val albumId = obj.str("albumId") ?: return@mapNotNull null
        val trackId = obj.str("trackId") ?: return@mapNotNull null
        BookmarkEntry(
            albumId = albumId,
            trackId = trackId,
            positionMs = obj.long("positionMs") ?: 0L,
            createdAtMs = obj.long("createdAtMs") ?: 0L,
            note = obj.str("note").orEmpty(),
            source = BookmarkSource(
                albumTitle = obj.str("albumTitle").orEmpty(),
                trackTitle = obj.str("trackTitle").orEmpty(),
                anchor = obj.str("anchor").orEmpty(),
                coverUrl = obj.str("coverUrl"),
            ),
            named = obj.bool("named") ?: true,
        )
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull
}
