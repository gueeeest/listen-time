package io.github.marckuku.listentime.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Defensive JSON extraction for LLM outputs: strips `<think>...</think>` reasoning blocks,
 * markdown code fences, and leading/trailing explanatory prose before parsing.
 */
object JsonExtractors {
    private val ThinkBlock = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val CodeFence = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseObject(raw: String): JsonObject? {
        val elem = parseElement(raw, expectArray = false)
        return elem as? JsonObject
    }

    fun parseArray(raw: String): JsonArray? {
        val elem = parseElement(raw, expectArray = true)
        return elem as? JsonArray
    }

    private fun parseElement(raw: String, expectArray: Boolean): JsonElement? {
        val cleaned = raw
            .replace(ThinkBlock, "")
            .trim()
            .removePrefix("\uFEFF")
        if (cleaned.isEmpty()) return null

        val fenced = CodeFence.find(cleaned)?.groupValues?.getOrNull(1)?.trim()
        val candidates = buildList {
            if (!fenced.isNullOrEmpty()) add(fenced)
            add(cleaned)
            val open = if (expectArray) '[' else '{'
            val close = if (expectArray) ']' else '}'
            val start = cleaned.indexOf(open)
            val end = cleaned.lastIndexOf(close)
            if (start >= 0 && end > start) {
                add(cleaned.substring(start, end + 1))
            }
        }
        for (candidate in candidates) {
            val parsed = runCatching { lenientJson.parseToJsonElement(candidate) }.getOrNull()
            if (parsed != null) {
                if (expectArray && parsed is JsonArray) return parsed
                if (!expectArray && parsed is JsonObject) return parsed
            }
        }
        return null
    }
}
