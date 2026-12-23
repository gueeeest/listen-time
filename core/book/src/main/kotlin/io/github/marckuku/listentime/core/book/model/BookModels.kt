package io.github.marckuku.listentime.core.book.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared JSON parser tuned for Legado v3 book sources: tolerates unknown fields, lenient quoting,
 * and null defaults so third-party sources from different Legado versions parse cleanly.
 */
val BookJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    encodeDefaults = true
}

/**
 * Legado exports sometimes store nested rule objects as escaped JSON strings rather than JSON objects.
 * This serializer transparently parses either representation.
 */
private open class FlexibleRuleSerializer<T : Any>(
    private val delegate: KSerializer<T>,
) : JsonTransformingSerializer<T>(delegate) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element is JsonPrimitive && element.isString) {
            val raw = element.content.trim()
            if (raw.startsWith("{") && raw.endsWith("}")) {
                return runCatching { BookJson.parseToJsonElement(raw) }.getOrElse { JsonObject(emptyMap()) }
            }
            return JsonObject(emptyMap())
        }
        return element
    }
}

private object SearchRuleSerializer : FlexibleRuleSerializer<SearchRule>(SearchRule.serializer())
private object BookInfoRuleSerializer : FlexibleRuleSerializer<BookInfoRule>(BookInfoRule.serializer())
private object TocRuleSerializer : FlexibleRuleSerializer<TocRule>(TocRule.serializer())
private object ContentRuleSerializer : FlexibleRuleSerializer<ContentRule>(ContentRule.serializer())
private object ExploreRuleSerializer : FlexibleRuleSerializer<ExploreRule>(ExploreRule.serializer())

/**
 * Variable storage contract shared by books, chapters and search items during rule & JS evaluation.
 * Ported rule for rule from the reference implementation; see NOTICE.
 */
interface RuleDataInterface {
    val variableMap: HashMap<String, String>
    fun putVariable(key: String, value: String?): Boolean {
        return when {
            value == null -> {
                variableMap.remove(key)
                true
            }
            else -> {
                variableMap[key] = value
                true
            }
        }
    }

    fun getVariable(key: String): String {
        return variableMap[key] ?: ""
    }
}

class RuleData : RuleDataInterface {
    override val variableMap: HashMap<String, String> = HashMap()
}

/**
 * Base source interface exposed to Rhino scripts as `source`.
 */
interface BaseBookSource {
    fun getTag(): String
    fun getKey(): String
    val header: String?
    val jsLib: String?
    val enabledCookieJar: Boolean?
    val concurrentRate: String?
    val loginUrl: String? get() = null
    val loginUi: String? get() = null

    fun getVariable(): String
    fun setVariable(variable: String?)
    fun put(key: String, value: String): String
    fun get(key: String): String

    fun getLoginJs(): String? {
        val raw = loginUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith("@js:", ignoreCase = true) -> raw.substring(4)
            raw.startsWith("<js>", ignoreCase = true) -> raw.substring(4, raw.lastIndexOf('<').coerceAtLeast(4))
            raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> null
            else -> raw
        }
    }

    fun getLoginInfo(): String? = io.github.marckuku.listentime.core.book.store.SourceStateStore.getLoginInfo(getKey())

    fun getLoginInfoMap(): MutableMap<String, String> {
        val raw = getLoginInfo() ?: return LinkedHashMap()
        return runCatching {
            val obj = BookJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                ?: return LinkedHashMap()
            val out = LinkedHashMap<String, String>()
            for ((k, v) in obj) {
                out[k] = if (v is kotlinx.serialization.json.JsonPrimitive) v.content else v.toString()
            }
            out
        }.getOrDefault(LinkedHashMap())
    }

    fun putLoginInfo(info: String): Boolean {
        io.github.marckuku.listentime.core.book.store.SourceStateStore.putLoginInfo(getKey(), info)
        return true
    }

    fun removeLoginInfo() {
        io.github.marckuku.listentime.core.book.store.SourceStateStore.putLoginInfo(getKey(), null)
    }

    fun getLoginHeader(): String? = io.github.marckuku.listentime.core.book.store.SourceStateStore.getLoginHeader(getKey())

    fun getLoginHeaderMap(): Map<String, String>? {
        val raw = getLoginHeader() ?: return null
        return runCatching {
            val obj = BookJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject ?: return null
            val out = LinkedHashMap<String, String>()
            for ((k, v) in obj) {
                out[k] = if (v is kotlinx.serialization.json.JsonPrimitive) v.content else v.toString()
            }
            out
        }.getOrNull()
    }

    fun putLoginHeader(header: String) {
        io.github.marckuku.listentime.core.book.store.SourceStateStore.putLoginHeader(getKey(), header)
    }

    fun removeLoginHeader() {
        io.github.marckuku.listentime.core.book.store.SourceStateStore.putLoginHeader(getKey(), null)
    }

    fun login() {
        io.github.marckuku.listentime.core.book.engine.HttpTtsLoginUiEngine.invokeLoginSync(this)
    }
}

@Serializable
data class SearchRule(
    val checkKeyWord: String? = null,
    val bookList: String? = null,
    val name: String? = null,
    val author: String? = null,
    val intro: String? = null,
    val kind: String? = null,
    val lastChapter: String? = null,
    val updateTime: String? = null,
    val bookUrl: String? = null,
    val coverUrl: String? = null,
    val wordCount: String? = null,
)

@Serializable
data class ExploreRule(
    val bookList: String? = null,
    val name: String? = null,
    val author: String? = null,
    val intro: String? = null,
    val kind: String? = null,
    val lastChapter: String? = null,
    val updateTime: String? = null,
    val bookUrl: String? = null,
    val coverUrl: String? = null,
    val wordCount: String? = null,
)

@Serializable
data class BookInfoRule(
    val init: String? = null,
    val name: String? = null,
    val author: String? = null,
    val intro: String? = null,
    val kind: String? = null,
    val lastChapter: String? = null,
    val updateTime: String? = null,
    val coverUrl: String? = null,
    val tocUrl: String? = null,
    val wordCount: String? = null,
    val canReName: String? = null,
)

@Serializable
data class TocRule(
    val preUpdateJs: String? = null,
    val chapterList: String? = null,
    val chapterName: String? = null,
    val chapterUrl: String? = null,
    val formatJs: String? = null,
    val isVolume: String? = null,
    val isVip: String? = null,
    val isPay: String? = null,
    val updateTime: String? = null,
    val nextTocUrl: String? = null,
)

@Serializable
data class ContentRule(
    val content: String? = null,
    val subContent: String? = null,
    val title: String? = null,
    val nextContentUrl: String? = null,
    val webJs: String? = null,
    val sourceRegex: String? = null,
    val replaceRegex: String? = null,
    val imageStyle: String? = null,
)

/**
 * Legado v3 compatible book source.
 * Ported rule for rule from the reference implementation; see NOTICE.
 */
@Serializable
data class BookSource(
    val bookSourceUrl: String = "",
    val bookSourceName: String = "",
    val bookSourceGroup: String? = null,
    /** 0 = text (supported), 1 = audio, 2 = image/manga, 3 = file, 4 = video. */
    val bookSourceType: Int = 0,
    val bookUrlPattern: String? = null,
    val customOrder: Int = 0,
    val enabled: Boolean = true,
    val enabledExplore: Boolean = true,
    override val jsLib: String? = null,
    override val enabledCookieJar: Boolean? = true,
    override val concurrentRate: String? = null,
    override val header: String? = null,
    override val loginUrl: String? = null,
    val loginCheckJs: String? = null,
    val bookSourceComment: String? = null,
    val variableComment: String? = null,
    val lastUpdateTime: Long = 0L,
    val respondTime: Long = 180000L,
    val weight: Int = 0,
    val exploreUrl: String? = null,
    @Serializable(with = ExploreRuleSerializer::class)
    val ruleExplore: ExploreRule? = null,
    val searchUrl: String? = null,
    @Serializable(with = SearchRuleSerializer::class)
    val ruleSearch: SearchRule? = null,
    @Serializable(with = BookInfoRuleSerializer::class)
    val ruleBookInfo: BookInfoRule? = null,
    @Serializable(with = TocRuleSerializer::class)
    val ruleToc: TocRule? = null,
    @Serializable(with = ContentRuleSerializer::class)
    val ruleContent: ContentRule? = null,
    @SerialName("variable")
    val savedVariable: String? = null,
) : BaseBookSource {

    @Transient
    private var runtimeVariable: String? = null

    @Transient
    private val runtimeKv = ConcurrentHashMap<String, String>()

    override fun getTag(): String = bookSourceName
    override fun getKey(): String = bookSourceUrl

    override fun getVariable(): String = runtimeVariable ?: savedVariable.orEmpty()

    override fun setVariable(variable: String?) {
        runtimeVariable = variable
    }

    override fun put(key: String, value: String): String {
        runtimeKv[key] = value
        return value
    }

    override fun get(key: String): String = runtimeKv[key] ?: ""

    fun isTextSource(): Boolean = bookSourceType == 0

    fun groups(): List<String> = bookSourceGroup
        .orEmpty()
        .split(',', '，', ';', '；')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    companion object {
        /** Parses either a single Legado JSON object or a JSON array of book sources. */
        fun parseList(rawJson: String): List<BookSource> {
            val trimmed = rawJson.trim().removePrefix("\uFEFF")
            if (trimmed.isEmpty()) return emptyList()
            val root = BookJson.parseToJsonElement(trimmed)
            val elements = when (root) {
                is JsonArray -> root
                is JsonObject -> listOf(root)
                else -> emptyList()
            }
            return elements.mapNotNull { elem ->
                if (elem !is JsonObject) return@mapNotNull null
                runCatching { BookJson.decodeFromJsonElement(serializer(), elem) }
                    .getOrNull()
                    ?.takeIf { it.bookSourceUrl.isNotBlank() && it.bookSourceName.isNotBlank() }
            }
        }
    }
}

/**
 * A single search match returned by one [BookSource].
 */
@Serializable
data class SearchBook(
    val bookUrl: String,
    val origin: String,
    val originName: String,
    val name: String,
    val author: String = "",
    val kind: String? = null,
    val coverUrl: String? = null,
    val intro: String? = null,
    val wordCount: String? = null,
    val latestChapterTitle: String? = null,
    val tocUrl: String = "",
    val variable: String? = null,
) : RuleDataInterface {
    @Transient
    override val variableMap: HashMap<String, String> = parseVariableJson(variable)

    fun toBook(): Book = Book(
        bookUrl = bookUrl,
        origin = origin,
        originName = originName,
        name = name,
        author = author,
        kind = kind,
        coverUrl = coverUrl,
        intro = intro,
        wordCount = wordCount,
        latestChapterTitle = latestChapterTitle,
        tocUrl = tocUrl,
        variableJson = encodeVariableMap(variableMap),
    )
}

/**
 * Aggregated search result merging identical `(name, author)` matches across multiple book sources.
 */
data class AggregatedSearchBook(
    val primary: SearchBook,
    val origins: List<SearchBook>,
) {
    val name: String get() = primary.name
    val author: String get() = primary.author
    val coverUrl: String? get() = origins.firstNotNullOfOrNull { it.coverUrl?.takeIf(String::isNotBlank) }
    val intro: String? get() = origins.firstNotNullOfOrNull { it.intro?.takeIf(String::isNotBlank) }
    val latestChapterTitle: String? get() = origins.firstNotNullOfOrNull { it.latestChapterTitle?.takeIf(String::isNotBlank) }
    val kind: String? get() = origins.firstNotNullOfOrNull { it.kind?.takeIf(String::isNotBlank) }
    val wordCount: String? get() = origins.firstNotNullOfOrNull { it.wordCount?.takeIf(String::isNotBlank) }
}

/**
 * Book on the user's shelf or currently being viewed/read.
 */
@Serializable
data class Book(
    var bookUrl: String,
    var origin: String,
    var originName: String,
    var name: String,
    var author: String = "",
    var kind: String? = null,
    var coverUrl: String? = null,
    var intro: String? = null,
    var wordCount: String? = null,
    var latestChapterTitle: String? = null,
    var tocUrl: String = "",
    var totalChapterNum: Int = 0,
    var durChapterIndex: Int = 0,
    var durChapterPos: Int = 0,
    var durChapterTitle: String? = null,
    var durChapterTime: Long = 0L,
    var addedAt: Long = System.currentTimeMillis(),
    var lastOpenedAt: Long = 0L,
    val customCoverUrl: String? = null,
    @SerialName("variable")
    var variableJson: String? = null,
) : RuleDataInterface {
    @Transient
    override val variableMap: HashMap<String, String> = parseVariableJson(variableJson)

    override fun putVariable(key: String, value: String?): Boolean {
        val changed = super.putVariable(key, value)
        variableJson = encodeVariableMap(variableMap)
        return changed
    }

    /** Exposed to Rhino scripts as `book.getVariable("custom")` or `book.getVariable()`. */
    fun getVariable(): String = variableJson.orEmpty()

    fun setVariable(v: String?) {
        variableJson = v
        variableMap.clear()
        variableMap.putAll(parseVariableJson(v))
    }

    val displayCoverUrl: String? get() = when (customCoverUrl) {
        DEFAULT_COVER -> null
        null -> coverUrl
        else -> customCoverUrl
    }

    val isLocal: Boolean get() = origin == LOCAL_ORIGIN

    val localFormat: String?
        get() {
            if (!isLocal) return null
            val stored = getVariable(VAR_LOCAL_FORMAT).uppercase()
            if (stored == LOCAL_FORMAT_TXT || stored == LOCAL_FORMAT_EPUB) return stored
            return when {
                bookUrl.endsWith(".epub", ignoreCase = true) -> LOCAL_FORMAT_EPUB
                bookUrl.endsWith(".txt", ignoreCase = true) -> LOCAL_FORMAT_TXT
                else -> null
            }
        }

    val localCharset: String? get() = getVariable(VAR_LOCAL_CHARSET).takeIf { it.isNotBlank() }

    val localTocRuleId: String get() = getVariable(VAR_LOCAL_TOC_RULE).ifBlank { LOCAL_TOC_RULE_AUTO }

    val localCustomTocRegex: String get() = getVariable(VAR_LOCAL_TOC_CUSTOM)

    companion object {
        const val DEFAULT_COVER = "use_default_cover"
        const val LOCAL_ORIGIN = "loc_book"
        const val LOCAL_FORMAT_TXT = "TXT"
        const val LOCAL_FORMAT_EPUB = "EPUB"
        const val LOCAL_TOC_RULE_AUTO = "auto"
        const val VAR_LOCAL_FORMAT = "localFormat"
        const val VAR_LOCAL_CHARSET = "localCharset"
        const val VAR_LOCAL_TOC_RULE = "localTocRuleId"
        const val VAR_LOCAL_TOC_CUSTOM = "localTocCustom"
        const val VAR_LOCAL_FILE = "localFile"
    }

    fun snapshot(): Book = copy(variableJson = encodeVariableMap(variableMap))
}

@Serializable
data class BookChapter(
    val url: String,
    val title: String,
    val index: Int,
    val bookUrl: String,
    val baseUrl: String = "",
    val isVolume: Boolean = false,
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    var variable: String? = null,
) : RuleDataInterface {
    @Transient
    override val variableMap: HashMap<String, String> = parseVariableJson(variable)

    override fun putVariable(key: String, value: String?): Boolean {
        val changed = super.putVariable(key, value)
        variable = encodeVariableMap(variableMap)
        return changed
    }
}

@Serializable
enum class ReadMode { Paged, Scroll }

@Serializable
enum class PageAnimMode { Cover, Slide, Fade, Scroll, None }

@Serializable
enum class ReaderFontWeight { Light, Normal, Medium, Bold }

@Serializable
enum class ReaderTheme { System, Paper, Warm, Cream, Green, Mist, Dark, Amoled }

@Serializable
data class ReaderThemePreset(
    val id: String,
    val name: String,
    val textColor: Long,
    val bgColor: Long,
    val bgImagePath: String? = null,
    val bgDimAlpha: Float = 0.12f,
    val isDark: Boolean = false,
    val builtIn: Boolean = false,
)

object DefaultReaderPresets {
    const val SYSTEM_ID = "system"

    fun builtIn(): List<ReaderThemePreset> = listOf(
        ReaderThemePreset("paper", "", textColor = 0xFF2B2620, bgColor = 0xFFF8F4EC, isDark = false, builtIn = true),
        ReaderThemePreset("warm", "", textColor = 0xFF3A2E1E, bgColor = 0xFFEEE2CA, isDark = false, builtIn = true),
        ReaderThemePreset("cream", "", textColor = 0xFF352F21, bgColor = 0xFFF6F1D8, isDark = false, builtIn = true),
        ReaderThemePreset("green", "", textColor = 0xFF203324, bgColor = 0xFFE1EFE3, isDark = false, builtIn = true),
        ReaderThemePreset("mist", "", textColor = 0xFF242B30, bgColor = 0xFFECEFF1, isDark = false, builtIn = true),
        ReaderThemePreset("dark", "", textColor = 0xFFC9CDD3, bgColor = 0xFF1C1D20, isDark = true, builtIn = true),
        ReaderThemePreset("amoled", "", textColor = 0xFFA8AEB8, bgColor = 0xFF000000, isDark = true, builtIn = true),
    )
}

@Serializable
enum class ReaderTwoPageMode {
    Auto,
    Single,
    Always,
}

@Serializable
data class ReaderSettings(
    val fontSizeSp: Float = 19f,
    val titleSizeOffsetSp: Float = 4f,
    val fontWeight: ReaderFontWeight = ReaderFontWeight.Normal,
    val letterSpacingEm: Float = 0.02f,
    val lineHeightMultiplier: Float = 1.65f,
    val paragraphSpacingDp: Float = 12f,
    val paragraphIndent: Int = 2,
    val justifyText: Boolean = true,
    val titleCenter: Boolean = false,
    val horizontalPaddingDp: Float = 20f,
    val topPaddingDp: Float = 16f,
    val bottomPaddingDp: Float = 12f,
    val readMode: ReadMode = ReadMode.Paged,
    val pageAnim: PageAnimMode = PageAnimMode.Cover,
    val theme: ReaderTheme = ReaderTheme.System,
    val activePresetId: String = DefaultReaderPresets.SYSTEM_ID,
    val themePresets: List<ReaderThemePreset> = DefaultReaderPresets.builtIn(),
    val followSystemBrightness: Boolean = true,
    val brightness: Float = 0.5f,
    val volumeKeyTurnPage: Boolean = true,
    val keepScreenOn: Boolean = false,
    val immersiveStatusBar: Boolean = false,
    val showHeaderInfo: Boolean = true,
    val showFooterInfo: Boolean = true,
    val prefetchChapterCount: Int = 3,
    val cacheConcurrency: Int = 6,
    val ttsEngineType: TtsEngineType = TtsEngineType.System,
    val ttsSystemEnginePkg: String = "",
    val ttsSystemVoiceName: String = "",
    val ttsHttpSourceId: Long? = null,
    val ttsHighlightColor: Long? = null,
    val ttsSpeechRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsAutoNextChapter: Boolean = true,
    val ttsFollowPage: Boolean = true,
    val twoPageMode: ReaderTwoPageMode = ReaderTwoPageMode.Auto,
) {
    fun resolvedPresets(): List<ReaderThemePreset> =
        themePresets.ifEmpty { DefaultReaderPresets.builtIn() }

    fun activePreset(): ReaderThemePreset? =
        if (activePresetId == DefaultReaderPresets.SYSTEM_ID) null
        else resolvedPresets().firstOrNull { it.id == activePresetId }
}

data class BookSourceImportResult(
    val added: Int,
    val updated: Int,
    val skipped: Int,
) {
    val totalImported: Int get() = added + updated
}

internal fun normalizeBookKey(name: String, author: String): String {
    val cleanName = name.trim().lowercase().replace(Regex("[\\s\\p{Punct}《》【】()（）]"), "")
    val cleanAuthor = author.trim().lowercase().replace(Regex("^(作者[:：]?|著[:：]?)"), "").replace(Regex("\\s+"), "") // ui-text: data
    return "$cleanName|$cleanAuthor"
}

private fun parseVariableJson(raw: String?): HashMap<String, String> {
    val map = HashMap<String, String>()
    if (raw.isNullOrBlank()) return map
    runCatching {
        val obj = BookJson.parseToJsonElement(raw) as? JsonObject ?: return map
        for ((k, v) in obj) {
            if (v !is JsonNull) {
                map[k] = if (v is JsonPrimitive) v.content else v.toString()
            }
        }
    }
    return map
}

private fun encodeVariableMap(map: Map<String, String>): String? {
    if (map.isEmpty()) return null
    return JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()
}
