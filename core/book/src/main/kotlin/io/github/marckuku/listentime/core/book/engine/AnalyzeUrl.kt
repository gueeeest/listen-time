package io.github.marckuku.listentime.core.book.engine

import com.script.buildScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.github.marckuku.listentime.core.book.model.BaseBookSource
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.RuleDataInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.mozilla.javascript.Scriptable
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Compiles and caches each source's `jsLib` once per source key so Rhino scripts share helper functions.
 */
internal object SourceJsScopeCache {
    private val cache = ConcurrentHashMap<String, Pair<String, Scriptable>>()

    fun scopeFor(source: BaseBookSource?, coroutineContext: CoroutineContext): Scriptable? {
        val lib = source?.jsLib?.trim()
        if (lib.isNullOrBlank()) return null
        val key = source.getKey()
        val existing = cache[key]
        if (existing != null && existing.first == lib) return existing.second
        return runCatching {
            val bindings = buildScriptBindings { }
            val scope = RhinoScriptEngine.getRuntimeScope(bindings)
            RhinoScriptEngine.eval(lib, scope, coroutineContext)
            cache[key] = lib to scope
            scope
        }.getOrNull()
    }

    fun clear(sourceKey: String) {
        cache.remove(sourceKey)
    }
}

/**
 * Legado URL rule resolver & OkHttp executor.
 * Supports `<js>...</js>`, `@js:...`, `{{key}}`, `{{page}}`, `{{js}}`, `<p1,p2>`,
 * and `,{"method":"POST","body":...,"headers":...,"charset":...,"retry":...}`.
 *
 * Ported rule for rule from the reference implementation; see NOTICE.
 */
data class BinaryResponse(
    val url: String,
    val bytes: ByteArray,
    val code: Int,
    val contentType: String?,
)

@Suppress("unused", "MemberVisibilityCanBePrivate")
class AnalyzeUrl(
    private val mUrl: String,
    private val key: String? = null,
    private val page: Int? = null,
    private val speakText: String? = null,
    private val speakSpeed: Int? = null,
    private val currentToneID: String = "",
    private val currentSpeakerName: String = "",
    private val currentEmotionName: String = "",
    private val currentEmotionTag: String = "",
    private var baseUrl: String = "",
    private val source: BaseBookSource? = null,
    private val ruleData: RuleDataInterface? = null,
    private val chapter: BookChapter? = null,
    private val callTimeout: Long? = null,
    coroutineContext: CoroutineContext = EmptyCoroutineContext,
    headerMapF: Map<String, String>? = null,
    private val coverLookup: Boolean = false,
) : JsExtensions {

    private val scriptContext: CoroutineContext = coroutineContext.minusKey(ContinuationInterceptor)

    var ruleUrl: String = ""
        private set
    var url: String = ""
        private set
    var urlNoQuery: String = ""
        private set
    val headerMap = LinkedHashMap<String, String>()
    private var body: String? = null
    private var encodedForm: String? = null
    private var encodedQuery: String? = null
    private var charset: String? = null
    private var method: String = "GET"
    private var retry: Int = 0
    private val enabledCookieJar: Boolean = source?.enabledCookieJar != false

    init {
        val baseOptionMatch = paramPattern.find(baseUrl)
        if (baseOptionMatch != null) baseUrl = baseUrl.substring(0, baseOptionMatch.range.first)
        val initialHeaders = headerMapF ?: resolveSourceHeaders()
        headerMap.putAll(initialHeaders)
        headerMap.remove("proxy")
        initUrl()
    }

    private fun resolveSourceHeaders(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val raw = source?.header?.trim()
        if (!raw.isNullOrEmpty()) {
            val evaluated = if (raw.startsWith("@js:", true) || raw.startsWith("<js>", true)) {
                val js = if (raw.startsWith("@js:", true)) raw.substring(4)
                else raw.substringAfter("<js>").substringBeforeLast("</js>")
                evalJS(js)?.toString().orEmpty()
            } else {
                raw
            }
            out.putAll(parseHeaderJson(evaluated))
        }
        source?.getLoginHeaderMap()?.let { out.putAll(it) }
        return out
    }

    private fun initUrl() {
        ruleUrl = mUrl.trim()
        analyzeJs()
        replaceKeyPageJs()
        analyzeUrl()
    }

    private fun analyzeJs() {
        var start = 0
        var result = ruleUrl
        for (m in JS_PATTERN.findAll(ruleUrl)) {
            if (m.range.first > start) {
                val between = ruleUrl.substring(start, m.range.first).trim()
                if (between.isNotEmpty()) {
                    result = between.replace("@result", result)
                }
            }
            val script = m.groupValues[2].ifEmpty { m.groupValues[1] }
            result = evalJS(script, result)?.toString().orEmpty()
            start = m.range.last + 1
        }
        if (ruleUrl.length > start) {
            val tail = ruleUrl.substring(start).trim()
            if (tail.isNotEmpty()) {
                result = tail.replace("@result", result)
            }
        }
        ruleUrl = result
    }

    private fun replaceKeyPageJs() {
        if (ruleUrl.contains("{{") && ruleUrl.contains("}}")) {
            val analyzer = RuleAnalyzer(ruleUrl)
            val replaced = analyzer.innerRule("{{", "}}") { expr ->
                val trimmed = expr.trim()
                when (trimmed) {
                    "key" -> key.orEmpty()
                    "page" -> (page ?: 1).toString()
                    "speakText" -> speakText.orEmpty()
                    "speakSpeed" -> (speakSpeed ?: 10).toString()
                    "currentToneID" -> currentToneID
                    "currentSpeakerName" -> currentSpeakerName
                    "currentEmotionName" -> currentEmotionName
                    "currentEmotionTag" -> currentEmotionTag
                    else -> {
                        val jsEval = evalJS(expr)
                        formatJsScalar(jsEval)
                    }
                }
            }
            if (replaced.isNotEmpty()) ruleUrl = replaced
        }
        page?.let { currentPage ->
            for (m in pagePattern.findAll(ruleUrl)) {
                val pages = m.groupValues[1].split(",")
                val chosen = if (currentPage <= pages.size && currentPage >= 1) {
                    pages[currentPage - 1].trim()
                } else {
                    pages.last().trim()
                }
                ruleUrl = ruleUrl.replace(m.value, chosen)
            }
        }
    }

    private fun analyzeUrl() {
        val urlMatch = paramPattern.find(ruleUrl)
        val urlNoOption = if (urlMatch != null) ruleUrl.substring(0, urlMatch.range.first).trim() else ruleUrl
        url = BookNetworkUtils.getAbsoluteURL(baseUrl, urlNoOption)
        BookNetworkUtils.getBaseUrl(url)?.let { baseUrl = it }

        if (urlMatch != null) {
            val optionRaw = ruleUrl.substring(urlMatch.range.last + 1).trim()
            parseUrlOption(optionRaw)
        }

        urlNoQuery = url
        when (method) {
            "GET" -> {
                val qIdx = url.indexOf('?')
                if (qIdx != -1) {
                    analyzeQuery(url.substring(qIdx + 1))
                    urlNoQuery = url.substring(0, qIdx)
                }
            }
            "POST" -> {
                body?.let { b ->
                    val trimmed = b.trim()
                    val isJsonOrXml = (trimmed.startsWith("{") && trimmed.endsWith("}")) ||
                        (trimmed.startsWith("[") && trimmed.endsWith("]")) ||
                        (trimmed.startsWith("<") && trimmed.endsWith(">"))
                    val hasContentType = headerMap.keys.any { it.equals("Content-Type", true) }
                    if (!isJsonOrXml && !hasContentType) {
                        analyzeFormFields(b)
                    }
                }
            }
        }
    }

    private fun parseUrlOption(raw: String) {
        val obj = runCatching { BookJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return
        obj.stringValue("method")?.uppercase(Locale.ROOT)?.let {
            method = when (it) {
                "POST" -> "POST"
                "HEAD" -> "HEAD"
                else -> "GET"
            }
        }
        obj["headers"]?.let { headersElem ->
            when (headersElem) {
                is JsonObject -> headersElem.forEach { (k, v) ->
                    headerMap[k] = if (v is JsonPrimitive) v.content else v.toString()
                }
                is JsonPrimitive -> headerMap.putAll(parseHeaderJson(headersElem.content))
                else -> Unit
            }
        }
        obj["body"]?.let { bodyElem ->
            body = if (bodyElem is JsonPrimitive) bodyElem.content else bodyElem.toString()
        }
        obj.stringValue("charset")?.let { charset = it }
        (obj["retry"] as? JsonPrimitive)?.intOrNull?.let { retry = it.coerceIn(0, 3) }
        obj.stringValue("js")?.let { jsStr ->
            evalJS(jsStr, url)?.toString()?.takeIf { it.isNotBlank() }?.let { url = it }
        }
    }

    private fun analyzeQuery(query: String) {
        if (charset.isNullOrBlank()) {
            encodedQuery = query.split("&").joinToString("&") { pair ->
                val eq = pair.indexOf('=')
                if (eq < 0) encodeIfNeeded(pair, "UTF-8")
                else "${pair.substring(0, eq)}=${encodeIfNeeded(pair.substring(eq + 1), "UTF-8")}"
            }
            return
        }
        val enc = charset!!
        encodedQuery = query.split("&").joinToString("&") { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) encodeIfNeeded(pair, enc)
            else "${pair.substring(0, eq)}=${encodeIfNeeded(pair.substring(eq + 1), enc)}"
        }
    }

    private fun analyzeFormFields(rawBody: String) {
        val enc = charset ?: "UTF-8"
        encodedForm = rawBody.split("&").joinToString("&") { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) encodeIfNeeded(pair, enc)
            else "${pair.substring(0, eq)}=${encodeIfNeeded(pair.substring(eq + 1), enc)}"
        }
    }

    private fun encodeIfNeeded(value: String, enc: String): String {
        if (value.isEmpty()) return ""
        // Avoid double-encoding strings that already contain %XX sequences and only ASCII characters.
        if (value.all { it.code in 0x21..0x7E } && !value.contains(' ')) return value
        return runCatching { URLEncoder.encode(value, enc) }.getOrDefault(value)
    }

    fun getStrResponse(): StrResponse {
        val request = buildRequest()
        val client = BookHttpClient.clientFor(enabledCookieJar, callTimeout)
        var lastError: Exception? = null
        val attempts = retry + 1
        for (attempt in 0 until attempts) {
            scriptContext.ensureActive()
            try {
                BookRateLimiter.acquireBlocking(source)
                client.newCall(request).execute().use { resp ->
                    val text = BookNetworkUtils.decodeResponse(resp, charset)
                    val headers = resp.headers.toMultimap()
                    return StrResponse(
                        url = resp.request.url.toString(),
                        body = text,
                        code = resp.code,
                        headersMap = headers,
                        isRedirect = resp.priorResponse?.isRedirect == true,
                    )
                }
            } catch (e: Exception) {
                scriptContext.ensureActive()
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Request failed: $url")
    }

    suspend fun getStrResponseAwait(): StrResponse = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        val attempts = retry + 1
        val request = buildRequest()
        val baseClient = BookHttpClient.clientFor(enabledCookieJar, callTimeout)
        val client = if (coverLookup) baseClient.newBuilder()
            .callTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build() else baseClient
        for (attempt in 0 until attempts) {
            coroutineContext.ensureActive()
            try {
                BookRateLimiter.acquire(source)
                val call = client.newCall(request)
                return@withContext suspendCancellableCoroutine<StrResponse> { continuation ->
                    continuation.invokeOnCancellation { call.cancel() }
                    continuation.resumeWith(runCatching {
                        call.execute().use { resp ->
                            StrResponse(
                                url = resp.request.url.toString(),
                                body = BookNetworkUtils.decodeResponse(resp, charset),
                                code = resp.code,
                                headersMap = resp.headers.toMultimap(),
                                isRedirect = resp.priorResponse?.isRedirect == true,
                            )
                        }
                    })
                }
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                lastError = e
                if (attempt + 1 < attempts) delay(250L * (attempt + 1))
            }
        }
        throw lastError ?: IllegalStateException("Request failed: $url")
    }

    suspend fun getBinaryResponseAwait(): BinaryResponse = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        val attempts = retry + 1
        val request = buildRequest()
        val client = BookHttpClient.clientFor(enabledCookieJar, callTimeout)
        for (attempt in 0 until attempts) {
            coroutineContext.ensureActive()
            try {
                BookRateLimiter.acquire(source)
                client.newCall(request).execute().use { resp ->
                    val bytes = resp.body.bytes()
                    return@withContext BinaryResponse(
                        url = resp.request.url.toString(),
                        bytes = bytes,
                        code = resp.code,
                        contentType = resp.header("Content-Type"),
                    )
                }
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                lastError = e
                if (attempt + 1 < attempts) delay(250L * (attempt + 1))
            }
        }
        throw lastError ?: IllegalStateException("Request failed: $url")
    }

    private fun buildRequest(): Request {
        val finalUrl = if (method == "GET" && encodedQuery != null) {
            "$urlNoQuery?$encodedQuery"
        } else {
            url
        }
        val builder = Request.Builder().url(finalUrl)
        var hasUa = false
        for ((k, v) in headerMap) {
            if (k.equals("User-Agent", true)) hasUa = true
            if (k.isNotBlank()) builder.header(k, v)
        }
        if (!hasUa) builder.header("User-Agent", DEFAULT_BOOK_USER_AGENT)
        when (method) {
            "POST" -> {
                val form = encodedForm
                if (form != null) {
                    val mediaType = "application/x-www-form-urlencoded; charset=${charset ?: "UTF-8"}".toMediaType()
                    builder.post(form.toRequestBody(mediaType))
                } else {
                    val raw = body.orEmpty()
                    val contentType = headerMap.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                        ?: if (raw.trimStart().startsWith("{") || raw.trimStart().startsWith("[")) {
                            "application/json; charset=${charset ?: "UTF-8"}"
                        } else {
                            "text/plain; charset=${charset ?: "UTF-8"}"
                        }
                    val cs = runCatching { Charset.forName(charset ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
                    builder.post(raw.toByteArray(cs).toRequestBody(contentType.toMediaType()))
                }
            }
            "HEAD" -> builder.head()
            else -> builder.get()
        }
        return builder.build()
    }

    fun evalJS(jsStr: String, result: Any? = null): Any? {
        val bindings = buildScriptBindings { b ->
            b["java"] = this
            b["baseUrl"] = baseUrl
            b["cookie"] = BookCookieStore
            b["cache"] = BookMemoryCache
            b["page"] = page ?: 1
            b["key"] = key.orEmpty()
            b["speakText"] = speakText.orEmpty()
            b["speakSpeed"] = speakSpeed ?: 10
            b["currentToneID"] = currentToneID
            b["currentSpeakerName"] = currentSpeakerName
            b["currentEmotionName"] = currentEmotionName
            b["currentEmotionTag"] = currentEmotionTag
            b["source"] = source
            b["book"] = ruleData
            b["chapter"] = chapter
            b["result"] = result
        }
        val scope = if (speakText != null) {
            // Isolate JS scope per HTTP TTS request so concurrent multi-role prefetches never race on shared variables.
            RhinoScriptEngine.getRuntimeScope(bindings).also { isolated ->
                val lib = source?.jsLib?.trim()
                if (!lib.isNullOrBlank()) {
                    runCatching { RhinoScriptEngine.eval(lib, isolated, scriptContext) }
                }
            }
        } else {
            val sharedScope = SourceJsScopeCache.scopeFor(source, scriptContext)
            if (sharedScope != null) {
                bindings.apply { prototype = sharedScope }
            } else {
                RhinoScriptEngine.getRuntimeScope(bindings)
            }
        }
        return RhinoScriptEngine.eval(jsStr, scope, scriptContext)
    }

    fun put(key: String, value: String): String {
        chapter?.putVariable(key, value)
            ?: ruleData?.putVariable(key, value)
            ?: source?.put(key, value)
        return value
    }

    fun get(key: String): String {
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: source?.get(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    override fun getSource(): BaseBookSource? = source
    override fun getTag(): String? = source?.getTag()

    companion object {
        val paramPattern = Regex("\\s*,\\s*(?=\\{)")
        val pagePattern = Regex("<(.*?)>")
        val JS_PATTERN = Regex("<js>([\\w\\W]*?)</js>|@js:([\\w\\W]*)", RegexOption.IGNORE_CASE)

        internal fun formatJsScalar(value: Any?): String = when {
            value == null -> ""
            value is String -> value
            value is Double && value % 1.0 == 0.0 -> String.format(Locale.ROOT, "%.0f", value)
            else -> value.toString()
        }
    }
}

private fun JsonObject.stringValue(key: String): String? {
    val elem: JsonElement = this[key] ?: return null
    return if (elem is JsonPrimitive) elem.content else elem.toString()
}
