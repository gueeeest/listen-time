package io.github.marckuku.listentime.core.book.ai

import io.github.marckuku.listentime.core.ai.JsonExtractors
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.ai.LlmMessage
import io.github.marckuku.listentime.core.book.BookContentProcessor
import io.github.marckuku.listentime.core.book.ProcessedChapter
import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookChapter
import io.github.marckuku.listentime.core.book.store.Purification
import io.github.marckuku.listentime.core.book.store.ReplaceRule
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class CandidatePurifyRule(
    val rule: ReplaceRule,
    val hitCount: Int,
    val sampleMatch: String,
    val preview: ProcessedChapter,
)

/**
 * Generates and locally verifies Legado-compatible [ReplaceRule] regexes using an LLM so subsequent
 * chapters run purely locally with zero API usage.
 */
object SmartPurifyEngine {

    private const val MaxSelectionDeletedRatio = 0.45f
    private const val MaxScanDeletedRatio = 0.35f
    private const val MaxScanChapterChars = 4_800
    private val OverbroadPatterns = setOf(".*", ".+", "[\\s\\S]*", "[\\s\\S]+", "^.*$", "^.+$", "\\s*", "\\s+")

    suspend fun generalizeSelection(
        client: LlmClient,
        processor: BookContentProcessor,
        book: Book,
        chapter: BookChapter,
        content: ProcessedChapter,
        selectedText: String,
        baseConfig: Purification,
    ): Result<CandidatePurifyRule> {
        val sample = selectedText.trim()
        if (sample.isEmpty()) return Result.failure(IllegalArgumentException("Empty selection"))
        val contextExcerpt = buildContextExcerpt(content.original, sample)
        val system = listOf(
            "你是中文小说阅读器的文本净化正则专家。用户选中了一段广告、网站水印、防盗提示或排版杂项，希望泛化为一条安全、通用的 Kotlin/Java 正则替换规则，用于后续章节本地自动净化。", // ui-text: data
            "规则要求：", // ui-text: data
            "1. 必须精准匹配类似杂项，绝不能误删正常小说正文或人物对话。", // ui-text: data
            "2. 仅将易变部分（如网址域名、章节号、数字、随机干扰符号）泛化为保守的正则（使用非贪婪 .*? 或明确字符类，严禁单行 .* 吃掉整段正文）。", // ui-text: data
            "3. scopeType 取值：\"source\"（网站通用水印/防盗提示）、\"book\"（仅本书特定作者话/求票）、\"all\"（通用格式杂项）。", // ui-text: data
            "4. 仅输出 JSON 对象，不要解释：", // ui-text: data
            "{\"name\":\"简短中文规则名(<=16字)\",\"pattern\":\"正则表达式\",\"replacement\":\"\",\"isRegex\":true,\"scopeType\":\"source\"}", // ui-text: data
        ).joinToString("\n")
        val user = buildString {
            appendLine("书名：${book.name}") // ui-text: data
            if (book.originName.isNotBlank()) appendLine("来源：${book.originName}") // ui-text: data
            appendLine("选中文本：") // ui-text: data
            appendLine(sample)
            if (contextExcerpt.isNotBlank()) {
                appendLine("所在章节上下文片段：") // ui-text: data
                appendLine(contextExcerpt)
            }
        }
        val raw = client.chat(
            messages = listOf(LlmMessage("system", system), LlmMessage("user", user)),
            jsonMode = true,
            maxTokens = 400,
            temperature = 0.1,
        ).getOrElse { return Result.failure(it) }

        val obj = JsonExtractors.parseObject(raw)
            ?: return Result.failure(IllegalStateException("Invalid AI response"))
        val parsed = parseRuleObject(obj, book)
            ?: return Result.failure(IllegalStateException("Invalid generated rule"))

        val verified = verifyCandidate(parsed, processor, book, chapter, content, baseConfig, MaxSelectionDeletedRatio)
            ?: return Result.failure(IllegalStateException("Generated rule failed safety check or matched nothing"))
        return Result.success(verified)
    }

    suspend fun scanChapter(
        client: LlmClient,
        processor: BookContentProcessor,
        book: Book,
        chapter: BookChapter,
        content: ProcessedChapter,
        baseConfig: Purification,
    ): Result<List<CandidatePurifyRule>> {
        val original = content.original.trim()
        if (original.isEmpty()) return Result.success(emptyList())
        val excerpt = buildChapterScanExcerpt(original)
        val system = listOf(
            "你是中文小说阅读器的文本净化正则专家。请检查下面这一章小说原文，只找出明显的非正文杂项（如网站域名水印、防盗提示、求月票推荐票、本章未完点击下一页、乱码插入等），生成 0 到 5 条安全的 Kotlin/Java 正则规则。", // ui-text: data
            "规则要求：", // ui-text: data
            "1. 如果本章很干净，返回 {\"rules\":[]}。", // ui-text: data
            "2. 严禁匹配任何正常剧情、章节标题或人物对白。", // ui-text: data
            "3. 正则必须保守安全，不可使用无界通配符。", // ui-text: data
            "4. 仅输出 JSON 对象：", // ui-text: data
            "{\"rules\":[{\"name\":\"简短中文规则名\",\"pattern\":\"正则表达式\",\"replacement\":\"\",\"isRegex\":true,\"scopeType\":\"source\"}]}", // ui-text: data
        ).joinToString("\n")
        val user = buildString {
            appendLine("书名：${book.name}") // ui-text: data
            appendLine("章节：${chapter.title}") // ui-text: data
            appendLine("原文：") // ui-text: data
            appendLine(excerpt)
        }
        val raw = client.chat(
            messages = listOf(LlmMessage("system", system), LlmMessage("user", user)),
            jsonMode = true,
            maxTokens = 900,
            temperature = 0.1,
        ).getOrElse { return Result.failure(it) }

        val root = JsonExtractors.parseObject(raw)
            ?: return Result.failure(IllegalStateException("Invalid AI response"))
        val arr = root["rules"] as? JsonArray ?: return Result.success(emptyList())
        val verified = ArrayList<CandidatePurifyRule>()
        val seenPatterns = HashSet<String>()
        for (elem in arr) {
            val obj = elem as? JsonObject ?: continue
            val candidate = parseRuleObject(obj, book) ?: continue
            if (!seenPatterns.add(candidate.pattern)) continue
            val checked = verifyCandidate(candidate, processor, book, chapter, content, baseConfig, MaxScanDeletedRatio)
            if (checked != null) verified += checked
        }
        return Result.success(verified)
    }

    internal suspend fun verifyCandidate(
        rule: ReplaceRule,
        processor: BookContentProcessor,
        book: Book,
        chapter: BookChapter,
        content: ProcessedChapter,
        baseConfig: Purification,
        maxDeletedRatio: Float,
    ): CandidatePurifyRule? {
        val pat = rule.pattern.trim()
        if (pat.length < 3 || pat in OverbroadPatterns) return null
        if (!rule.valid()) return null
        if (rule.isRegex) {
            val compiled = runCatching { Regex(pat) }.getOrNull() ?: return null
            // Reject regexes that match empty strings everywhere.
            if (compiled.containsMatchIn("")) return null
        }

        val testConfig = baseConfig.forBook(book, true).merge(listOf(rule.copy(isEnabled = true)))
        val preview = processor.process(book, chapter, content.original, testConfig, preview = true)
        if (rule.id in preview.failed) return null
        val hits = preview.hits[rule.id] ?: 0
        if (hits <= 0) return null

        val originalLen = content.original.length.coerceAtLeast(1)
        val delta = (originalLen - preview.text.length).coerceAtLeast(0)
        if (delta.toFloat() / originalLen.toFloat() > maxDeletedRatio) return null

        val sampleMatch = if (rule.isRegex) {
            runCatching { Regex(pat).find(content.original)?.value?.trim()?.take(60) }.getOrNull().orEmpty()
        } else {
            pat.take(60)
        }
        return CandidatePurifyRule(
            rule = rule,
            hitCount = hits,
            sampleMatch = sampleMatch,
            preview = preview,
        )
    }

    private fun parseRuleObject(obj: JsonObject, book: Book): ReplaceRule? {
        val pattern = (obj["pattern"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (pattern.isEmpty()) return null
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            .ifBlank { pattern.take(24) }
        val replacement = (obj["replacement"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val isRegex = (obj["isRegex"] as? JsonPrimitive)?.booleanOrNull ?: true
        val scopeType = (obj["scopeType"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
        val scope = when (scopeType) {
            "source" -> book.origin.takeIf { it.isNotBlank() && !it.startsWith("local://") } ?: book.name
            "all" -> ""
            else -> book.name
        }
        return ReplaceRule(
            name = name,
            pattern = pattern,
            replacement = replacement,
            scope = scope,
            scopeTitle = false,
            scopeContent = true,
            isEnabled = true,
            isRegex = isRegex,
        )
    }

    private fun buildContextExcerpt(original: String, sample: String): String {
        val idx = original.indexOf(sample)
        if (idx < 0) return original.take(1_200)
        val start = (idx - 350).coerceAtLeast(0)
        val end = (idx + sample.length + 350).coerceAtMost(original.length)
        return original.substring(start, end)
    }

    private fun buildChapterScanExcerpt(original: String): String {
        if (original.length <= MaxScanChapterChars) return original
        val head = original.take(2_100)
        val midStart = (original.length / 2 - 400).coerceAtLeast(2_100)
        val mid = original.substring(midStart, (midStart + 800).coerceAtMost(original.length))
        val tail = original.takeLast(1_800)
        return "$head\n...\n$mid\n...\n$tail"
    }
}
