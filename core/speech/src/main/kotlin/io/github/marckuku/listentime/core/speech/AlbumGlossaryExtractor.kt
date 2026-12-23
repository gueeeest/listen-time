package io.github.marckuku.listentime.core.speech

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import io.github.marckuku.listentime.core.ai.JsonExtractors
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.ai.LlmMessage
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Extracts character names (with third-person pronoun 他/她/它), aliases, and key proper nouns
 * from an audiobook album's title, plain intro, and rich HTML introduction (optionally compressing
 * up to 3 poster images locally into bounded base64 data URLs to prevent remote fetch timeouts and token spikes).
 */
object AlbumGlossaryExtractor {
    private val ImgAttrRegex = Regex(
        """<img\b[^>]*?\b(?:data-src|src)\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val ScriptStyleRegex = Regex("""<(script|style)[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val BreakTagRegex = Regex("""</?(?:p|div|br|li|h\d|tr)[^>]*>""", RegexOption.IGNORE_CASE)
    private val AnyTagRegex = Regex("""<[^>]+>""")
    private val MultiSpaceRegex = Regex("""[ \t]+""")
    private val MultiNewlineRegex = Regex("""\n{3,}""")

    const val MaxImages = 3
    private const val MaxCandidateUrls = 10
    private const val MaxImageWidth = 800
    private const val MaxImagePixels = 1_000_000
    private const val MinImageWidth = 180
    private const val MinImageHeight = 120
    private const val MaxDownloadBytes = 10 * 1024 * 1024
    private const val TargetCompressedBytes = 320 * 1024

    private val imageHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun stripHtml(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(ScriptStyleRegex, " ")
            .replace(BreakTagRegex, "\n")
            .replace(AnyTagRegex, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(MultiSpaceRegex, " ")
            .replace(MultiNewlineRegex, "\n\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun extractImageUrls(html: String?, limit: Int = MaxCandidateUrls): List<String> {
        if (html.isNullOrBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in ImgAttrRegex.findAll(html)) {
            val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (raw.isEmpty() || raw.startsWith("data:", ignoreCase = true)) continue
            val lower = raw.lowercase()
            if (lower.substringBefore('?').endsWith(".gif")) continue
            val normalized = when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
                else -> continue
            }
            seen += normalized
            if (seen.size >= limit) break
        }
        return seen.toList()
    }

    suspend fun extractFromAlbum(
        client: LlmClient,
        albumTitle: String,
        albumIntro: String?,
        richIntroHtml: String?,
        existing: List<GlossaryEntry> = emptyList(),
        includeImages: Boolean = false,
    ): Result<List<GlossaryEntry>> {
        val plainRich = stripHtml(richIntroHtml)
        val plainIntro = stripHtml(albumIntro)
        val candidateUrls = if (includeImages) extractImageUrls(richIntroHtml) else emptyList()
        val compressedImages = if (candidateUrls.isNotEmpty()) fetchAndCompressImages(candidateUrls) else emptyList()

        if (albumTitle.isBlank() && plainRich.isEmpty() && plainIntro.isEmpty() && compressedImages.isEmpty()) {
            return Result.failure(IllegalArgumentException("No album introduction available"))
        }

        val system = listOf( // ui-text: data
            "你是中文有声书角色与专有名词整理助手。请根据专辑标题、文字简介以及附带海报图（如有），提取可用于语音识别纠错的角色名和核心专有名词（宗门、功法、地名、法宝等）。", // ui-text: data
            "规则：", // ui-text: data
            "1. 重点提取出场人物姓名（配音表/角色介绍图里的人物名优先），判断性别并标注 pronoun：男性填 \"He\"、女性填 \"She\"、非人/器物填 \"It\"、地名/宗门/未知填 \"None\"；若为最核心的男女主角（最多 1～3 位），标注 \"protagonist\":true，其余为 false。", // ui-text: data
            "2. 不要提取配音演员（CV/演播）名字、主播名字、平台宣传词、普通日常词汇。", // ui-text: data
            "3. 若简介中提到角色的别名、绰号、尊称或其他称呼，填入 nicknames 数组（正文中保留原称呼，没有则 []）；仅有明确同音误读字时才填入 aliases 数组。", // ui-text: data
            "4. 仅输出合法 JSON 对象，格式严格如下：", // ui-text: data
            "{\"entries\":[{\"term\":\"林动\",\"pronoun\":\"He\",\"protagonist\":true,\"nicknames\":[\"武祖\",\"林家少年\"],\"aliases\":[]}]}", // ui-text: data
        ).joinToString("\n")

        val userText = buildString {
            if (albumTitle.isNotBlank()) appendLine("专辑标题：$albumTitle") // ui-text: data
            if (plainIntro.isNotEmpty() && plainIntro != plainRich) {
                appendLine("专辑简介：${plainIntro.take(1_200)}") // ui-text: data
            }
            if (plainRich.isNotEmpty()) {
                appendLine("专辑详情正文：${plainRich.take(2_500)}") // ui-text: data
            }
            if (compressedImages.isNotEmpty()) {
                appendLine("附带 ${compressedImages.size} 张专辑简介海报图，请一并读取图中的角色表与专有名词。") // ui-text: data
            }
            if (existing.isNotEmpty()) {
                val existingText = existing.take(60).joinToString("、") { it.term } // ui-text: data
                appendLine("已有词条（如有缺失人称或新词条请补充）：$existingText") // ui-text: data
            }
        }

        val raw = client.chat(
            messages = listOf(
                LlmMessage("system", system),
                LlmMessage("user", userText, imageUrls = compressedImages),
            ),
            jsonMode = true,
            maxTokens = null,
            temperature = 0.1,
        ).getOrElse { return Result.failure(it) }

        val parsed = parseEntries(raw)
        return Result.success(parsed)
    }

    private suspend fun fetchAndCompressImages(urls: List<String>): List<String> = withContext(Dispatchers.IO) {
        val result = ArrayList<String>(MaxImages)
        for (url in urls) {
            if (result.size >= MaxImages) break
            val encoded = runCatching { downloadAndCompressImage(url) }.getOrNull()
            if (encoded != null) {
                result += encoded
            }
        }
        result
    }

    private fun downloadAndCompressImage(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .get()
            .build()
        val bytes = imageHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body
            val contentLength = body.contentLength()
            if (contentLength > MaxDownloadBytes) return null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            body.byteStream().use { input ->
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MaxDownloadBytes) return null
                    out.write(buf, 0, read)
                }
            }
            out.toByteArray()
        }
        if (bytes.isEmpty()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW < MinImageWidth || rawH < MinImageHeight) return null

        // Scale to satisfy both max width and total pixel budget so tall cast posters stay legible without token spikes.
        val widthScale = if (rawW > MaxImageWidth) MaxImageWidth.toDouble() / rawW else 1.0
        val pixelScale = if (rawW.toLong() * rawH.toLong() > MaxImagePixels) {
            sqrt(MaxImagePixels.toDouble() / (rawW.toDouble() * rawH.toDouble()))
        } else {
            1.0
        }
        val scale = min(widthScale, pixelScale).coerceIn(0.05, 1.0)
        val targetW = (rawW * scale).toInt().coerceAtLeast(1)
        val targetH = (rawH * scale).toInt().coerceAtLeast(1)

        var sampleSize = 1
        while ((rawW / (sampleSize * 2)) >= targetW && (rawH / (sampleSize * 2)) >= targetH) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        var scaled: Bitmap? = null
        return try {
            val bitmap = if (decoded.width > targetW || decoded.height > targetH) {
                val finalW = ceil(decoded.width * min(targetW.toDouble() / decoded.width, targetH.toDouble() / decoded.height))
                    .toInt().coerceAtLeast(1)
                val finalH = ceil(decoded.height * min(targetW.toDouble() / decoded.width, targetH.toDouble() / decoded.height))
                    .toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, finalW, finalH, true).also { scaled = it }
            } else {
                decoded
            }
            val jpegOut = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 75, jpegOut)
            var jpegBytes = jpegOut.toByteArray()
            if (jpegBytes.size > TargetCompressedBytes) {
                jpegOut.reset()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 58, jpegOut)
                jpegBytes = jpegOut.toByteArray()
            }
            if (jpegBytes.isEmpty()) null else "data:image/jpeg;base64,${Base64.encodeToString(jpegBytes, Base64.NO_WRAP)}"
        } finally {
            if (scaled != null && scaled !== decoded) scaled?.recycle()
            decoded.recycle()
        }
    }

    internal fun parseEntries(raw: String): List<GlossaryEntry> {
        val obj = JsonExtractors.parseObject(raw)
        val arr = when {
            obj != null -> (obj["entries"] as? JsonArray)
                ?: (obj["glossary"] as? JsonArray)
                ?: (obj["characters"] as? JsonArray)
                ?: (obj["terms"] as? JsonArray)
                ?: (obj["items"] as? JsonArray)
                ?: obj.values.firstOrNull { it is JsonArray } as? JsonArray
            else -> JsonExtractors.parseArray(raw)
        } ?: return emptyList()

        val seen = LinkedHashMap<String, GlossaryEntry>()
        var autoProtagonistCount = 0
        for (elem in arr) {
            when (elem) {
                is JsonPrimitive -> {
                    val term = elem.contentOrNull?.trim().orEmpty()
                    if (term.length in 2..16 && term !in seen) {
                        seen[term] = GlossaryEntry(term = term)
                    }
                }
                is JsonObject -> {
                    val term = (elem["term"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: (elem["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: (elem["right"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: ""
                    if (term.length !in 2..16) continue
                    val pronounRaw = (elem["pronoun"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
                        ?: (elem["gender"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
                    val pronoun = when (pronounRaw) {
                        "he", "他", "male", "m", "男" -> GlossaryPronoun.He // ui-text: data
                        "she", "她", "female", "f", "女" -> GlossaryPronoun.She // ui-text: data
                        "it", "它" -> GlossaryPronoun.It // ui-text: data
                        else -> GlossaryPronoun.None
                    }
                    val rawProtagonist = (elem["protagonist"] as? JsonPrimitive)?.booleanOrNull
                        ?: (elem["main"] as? JsonPrimitive)?.booleanOrNull
                        ?: false
                    val isProtagonist = rawProtagonist && autoProtagonistCount < 3
                    if (isProtagonist) autoProtagonistCount += 1
                    val aliases = (elem["aliases"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                        ?.filter { it.length in 1..16 && it != term }
                        ?.distinct()
                        .orEmpty()
                    val nicknames = (
                        (elem["nicknames"] as? JsonArray)
                            ?: (elem["otherNames"] as? JsonArray)
                            ?: (elem["titles"] as? JsonArray)
                        )
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                        ?.filter { it.length in 1..20 && it != term }
                        ?.distinct()
                        .orEmpty()
                    val prev = seen[term]
                    seen[term] = if (prev == null) {
                        GlossaryEntry(
                            term = term,
                            aliases = aliases,
                            nicknames = nicknames,
                            pronoun = pronoun,
                            protagonist = isProtagonist,
                        )
                    } else {
                        prev.copy(
                            aliases = (prev.aliases + aliases).distinct(),
                            nicknames = (prev.nicknames + nicknames).distinct(),
                            pronoun = if (prev.pronoun != GlossaryPronoun.None) prev.pronoun else pronoun,
                            protagonist = prev.protagonist || isProtagonist,
                        )
                    }
                    if (seen.size >= 60) break
                }
                else -> Unit
            }
        }
        return seen.values.toList()
    }
}
