package io.github.marckuku.listentime.core.speech

import com.github.promeg.pinyinhelper.Pinyin
import io.github.marckuku.listentime.core.ai.JsonExtractors
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.ai.LlmMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

data class WindowRefineResult(
    val cues: List<TranscriptCue>,
    val coveredRange: TimeRange,
    val changedCount: Int = 0,
)

/**
 * Proofreads an on-device ASR transcript using an LLM in full-segment context:
 * - Preserves strict 1-to-1 segment alignment, word order, and content fidelity without deleting, merging,
 *   splitting, or shifting text across timestamp boundaries (enforced by both prompt and Pinyin-LCS output guard).
 * - Uses album title, episode title, album intro, and album character/term glossary to fix homophones, proper nouns,
 *   pronouns, punctuation, standard Chinese cross-paragraph quotes, and single/multi-speaker tags.
 */
object TranscriptRefiner {
    const val MaxCuesPerRequest = 180
    const val MaxCharsPerRequest = 8_000
    const val ContextOverlap = 5
    private const val ContiguousGapSplitMs = 45_000L
    private const val MinPhoneticLcsRatio = 0.68
    private const val MinShortCuePhoneticLcsRatio = 0.50
    private val SpeakerSplitRegex = Regex("""[、/,，]+""")

    /**
     * Groups sorted unrefined cues into contiguous batches, splitting whenever:
     * - an already-refined cue sits between two unrefined cues (never span across a refined island),
     * - there is a large undecoded time gap (`> 45s`) between consecutive cues, or
     * - [MaxCuesPerRequest] / [MaxCharsPerRequest] is reached.
     */
    fun splitBatches(
        cues: List<TranscriptCue>,
        refinedCues: List<TranscriptCue> = emptyList(),
    ): List<List<TranscriptCue>> {
        if (cues.isEmpty()) return emptyList()
        val sorted = cues.sortedBy { it.startMs }
        val sortedRefined = refinedCues.sortedBy { it.startMs }
        val batches = ArrayList<List<TranscriptCue>>()
        var current = ArrayList<TranscriptCue>()
        var currentChars = 0
        var prevCue: TranscriptCue? = null
        var refinedCursor = 0
        for (cue in sorted) {
            val prev = prevCue
            var hasGapBreak = false
            if (prev != null) {
                if (cue.startMs - prev.endMs > ContiguousGapSplitMs) {
                    hasGapBreak = true
                } else if (sortedRefined.isNotEmpty()) {
                    while (refinedCursor < sortedRefined.size && sortedRefined[refinedCursor].endMs <= prev.endMs) {
                        refinedCursor++
                    }
                    if (refinedCursor < sortedRefined.size) {
                        val ref = sortedRefined[refinedCursor]
                        val refMid = (ref.startMs + ref.endMs) / 2L
                        if (refMid > prev.endMs && refMid < cue.startMs) {
                            hasGapBreak = true
                        }
                    }
                }
            }
            val len = cue.text.length
            if (current.isNotEmpty() && (hasGapBreak || current.size >= MaxCuesPerRequest || currentChars + len > MaxCharsPerRequest)) {
                batches += current
                current = ArrayList()
                currentChars = 0
            }
            current += cue
            currentChars += len
            prevCue = cue
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    suspend fun refineBatch(
        client: LlmClient,
        albumTitle: String,
        episodeTitle: String,
        albumIntro: String?,
        glossary: List<GlossaryEntry>,
        contextPrefix: List<TranscriptCue>,
        batchCues: List<TranscriptCue>,
    ): Result<WindowRefineResult> {
        if (batchCues.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty transcript batch"))
        }
        val range = TimeRange(
            startMs = batchCues.first().startMs,
            endMs = batchCues.maxOf { it.endMs }.coerceAtLeast(batchCues.first().startMs + 1L),
        )
        // Place stable per-album instructions, intro, and glossary in the system prefix so repeated requests
        // across segments and episodes hit the provider's prompt cache.
        val system = buildString {
            appendLine("你是中文有声书文稿逐字校对员。输入是按音频时间戳切分好的带编号语音识别文本，请结合专辑简介与词表逐段校对：") // ui-text: data
            appendLine("1. 严格逐字保真与对齐（0..N-1 一一对应）：严禁删减任何实质词句、严禁凭空增字、严禁调换语序、严禁合并/拆分或把本段末尾的字挪到下一段（也不得把下一段开头的字拉回本段），保证每段与音频时间轴严格同步。") // ui-text: data
            appendLine("2. 只允许做：修正同音错字与词表人名地名、修正“他/她/它”、补全书面标点与对话引号；若词表角色带有其他称呼/别名，正文中保持原称呼不变（仅修正其同音错字），但标注说话人标签时一律统一归并到该角色的标准主名。") // ui-text: data
            appendLine("3. 对话引号与说话人规则（务必补全，切勿漏加）：") // ui-text: data
            appendLine("   - 原始语音识别不含引号。凡人物开口说出的直接引语（无论前面有无“说道/问道/笑道/喊道/嘟囔/接话”等引导词，或是无引导词的直接问答、打招呼、自言自语、同段内“旁白+对白”“对白+旁白+对白”混排），都必须准确补齐中文双引号“……”（引导词后按中文习惯补冒号或逗号），不得遗漏任何一处对白引号；纯旁白与间接转述不加对话引号。") // ui-text: data
            appendLine("   - 只要本段包含人物直接引语，一律同步标出本段所有说话人（引号与说话人保持一致）：单人用 [\"角色名\",\"文本\"]，同段多位角色开口按顺序用 [[\"角色1\",\"角色2\"],\"文本\"]；纯旁白不标说话人，直接输出文本字符串。") // ui-text: data
            appendLine("   - 同一角色的长对白跨多个连续编号时，每段都标该角色，并严格采用中文标准跨段引号：起段与中间续段每段段首加左引号“且段尾不加右引号”，仅在整段对白结束的最后一段段尾补全右引号”；若上文衔接参考末段以左引号开启且未闭合，本批起始续话须接续补齐左引号“并在对白结束处闭合”。") // ui-text: data
            appendLine("4. 仅输出紧凑合法 JSON 对象，以段号字符串为键。") // ui-text: data
            appendLine("示例：{\"0\":\"门轻轻推开。\",\"1\":[\"陈着\",\"陈着主动自我介绍：“我叫陈着，\"],\"2\":[\"陈着\",\"“宋时薇的高中同学。”\"],\"3\":[[\"陈着\",\"丛妮\"],\"“你好。”陈着笑道。丛妮回道：“我叫丛妮。”\"]}") // ui-text: data
            if (albumTitle.isNotBlank()) appendLine("专辑：$albumTitle") // ui-text: data
            val intro = AlbumGlossaryExtractor.stripHtml(albumIntro).take(600)
            if (intro.isNotEmpty()) appendLine("专辑简介：$intro") // ui-text: data
            if (glossary.isNotEmpty()) {
                fun formatGlossaryEntry(entry: GlossaryEntry): String {
                    val base = when (entry.pronoun) {
                        GlossaryPronoun.He -> "${entry.term}(他)" // ui-text: data
                        GlossaryPronoun.She -> "${entry.term}(她)" // ui-text: data
                        GlossaryPronoun.It -> "${entry.term}(它)" // ui-text: data
                        GlossaryPronoun.None -> entry.term
                    }
                    val meta = buildList {
                        if (entry.nicknames.isNotEmpty()) {
                            add("别名:${entry.nicknames.take(5).joinToString("/")}") // ui-text: data
                        }
                        if (entry.aliases.isNotEmpty()) {
                            add("常见误识别:${entry.aliases.take(3).joinToString("/")}") // ui-text: data
                        }
                    }
                    return if (meta.isNotEmpty()) "$base[${meta.joinToString(";")}]" else base
                }
                val protagonists = glossary.filter { it.protagonist }
                val others = glossary.filterNot { it.protagonist }.take((80 - protagonists.size).coerceAtLeast(0))
                if (protagonists.isNotEmpty()) {
                    val proText = protagonists.joinToString("、", transform = ::formatGlossaryEntry) // ui-text: data
                    appendLine("核心主角（高频出现，请重点核对同音错字）：$proText") // ui-text: data
                }
                if (others.isNotEmpty()) {
                    val terms = others.joinToString("、", transform = ::formatGlossaryEntry) // ui-text: data
                    appendLine("专辑角色与词表：$terms") // ui-text: data
                }
            }
        }.trimEnd()

        val user = buildString {
            if (episodeTitle.isNotBlank()) appendLine("本集：$episodeTitle") // ui-text: data
            if (contextPrefix.isNotEmpty()) {
                appendLine("上文衔接参考（勿重复输出）：") // ui-text: data
                contextPrefix.takeLast(ContextOverlap).forEach { prev ->
                    val sp = prev.allSpeakers
                    val prefix = if (sp.isNotEmpty()) "[${sp.joinToString("/")}] " else ""
                    appendLine("- $prefix${prev.text}")
                }
            }
            appendLine("待校对文稿（共 ${batchCues.size} 段，编号 0..${batchCues.lastIndex}，请逐段一一对应输出，严禁删字改序或跨段搬移，人物对白务必补齐双引号与说话人）：") // ui-text: data
            batchCues.forEachIndexed { idx, cue ->
                appendLine("[$idx] ${cue.text}")
            }
        }

        val raw = client.chat(
            messages = listOf(LlmMessage("system", system), LlmMessage("user", user)),
            jsonMode = true,
            maxTokens = null,
            temperature = 0.1,
        ).getOrElse { return Result.failure(it) }

        val root = JsonExtractors.parseObject(raw)
        val (cues, changedCount) = when {
            root != null -> parseAlignedCuesFromObject(root, batchCues)
            else -> JsonExtractors.parseArray(raw)?.let { parseAlignedCues(it, batchCues) }
        } ?: return Result.failure(IllegalStateException("Empty refined items"))
        return Result.success(
            WindowRefineResult(
                cues = cues,
                coveredRange = range,
                changedCount = changedCount,
            ),
        )
    }

    private fun parseAlignedCuesFromObject(
        root: JsonObject,
        batchCues: List<TranscriptCue>,
    ): Pair<List<TranscriptCue>, Int>? {
        val preferredKeys = listOf("items", "segments", "lines", "cues", "data", "result", "transcript")
        for (key in preferredKeys) {
            val elem = root[key] ?: continue
            when (elem) {
                is JsonArray -> parseAlignedCues(elem, batchCues)?.let { return it }
                is JsonObject -> parseAlignedCuesFromMap(elem, batchCues)?.let { return it }
                else -> Unit
            }
        }
        // Check direct indexed map (`{"0":"...", "1":["角色","..."]}`) BEFORE scanning nested containers,
        // so tuple arrays under numeric keys are never mistaken for a top-level cue list.
        parseAlignedCuesFromMap(root, batchCues)?.let { return it }
        // Fallback: first non-numeric, non-glossary array or map inside the JSON object.
        for ((key, value) in root) {
            if (key.equals("glossary", ignoreCase = true) || parseIndexToken(key) != null) continue
            when (value) {
                is JsonArray -> parseAlignedCues(value, batchCues)?.let { return it }
                is JsonObject -> parseAlignedCuesFromMap(value, batchCues)?.let { return it }
                else -> Unit
            }
        }
        return null
    }

    private fun parseAlignedCuesFromMap(
        map: JsonObject,
        batchCues: List<TranscriptCue>,
    ): Pair<List<TranscriptCue>, Int>? {
        val byIndex = HashMap<Int, Pair<String, List<String>>>()
        for ((rawKey, value) in map) {
            val idx = parseIndexToken(rawKey) ?: continue
            if (idx !in batchCues.indices) continue
            when (value) {
                is JsonPrimitive -> {
                    val text = value.contentOrNull?.trim().orEmpty()
                    if (text.isNotEmpty()) byIndex[idx] = text to emptyList()
                }
                is JsonArray -> parseTupleEntry(value)?.let { (text, speakers) ->
                    byIndex[idx] = text to speakers
                }
                is JsonObject -> {
                    val text = extractItemText(value)
                    if (text.isNotEmpty()) byIndex[idx] = text to extractItemSpeakers(value)
                }
            }
        }
        if (byIndex.isEmpty()) return null
        return materializeAligned(byIndex, batchCues)
    }

    internal fun parseAlignedCues(
        items: JsonArray?,
        batchCues: List<TranscriptCue>,
    ): Pair<List<TranscriptCue>, Int>? {
        if (items == null || items.isEmpty()) return null
        val byIndex = HashMap<Int, Pair<String, List<String>>>(items.size)
        var positional = 0
        for (elem in items) {
            when (elem) {
                is JsonPrimitive -> {
                    val text = elem.contentOrNull?.trim().orEmpty()
                    if (text.isNotEmpty() && positional in batchCues.indices) {
                        byIndex[positional] = text to emptyList()
                    }
                    positional++
                }
                is JsonArray -> {
                    val tuple = parseTupleEntry(elem)
                    if (tuple != null && positional in batchCues.indices) {
                        byIndex[positional] = tuple
                    }
                    positional++
                }
                is JsonObject -> {
                    val text = extractItemText(elem)
                    if (text.isEmpty()) {
                        positional++
                        continue
                    }
                    val idx = extractItemIndex(elem) ?: positional
                    positional = idx + 1
                    if (idx !in batchCues.indices) continue
                    byIndex[idx] = text to extractItemSpeakers(elem)
                }
            }
        }
        if (byIndex.isEmpty()) return null
        return materializeAligned(byIndex, batchCues)
    }

    private fun parseTupleEntry(arr: JsonArray): Pair<String, List<String>>? {
        if (arr.isEmpty()) return null
        if (arr.size == 1) {
            val text = (arr[0] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            return if (text.isNotEmpty()) text to emptyList() else null
        }
        // Supported compact tuple forms:
        // - ["角色", "文本"]
        // - [["角色1", "角色2"], "文本"]
        // - [index, "角色"/["角色1","角色2"], "文本"]
        val (speakerElem, rawText) = if (arr.size >= 3 && (arr[0] as? JsonPrimitive)?.intOrNull != null) {
            arr[1] to (arr[2] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        } else {
            arr[0] to (arr[1] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        }
        if (rawText.isEmpty()) return null
        val speakers = parseSpeakersElement(speakerElem)
        return rawText to speakers
    }

    private fun parseSpeakersElement(elem: JsonElement?): List<String> = when (elem) {
        null, is JsonNull -> emptyList()
        is JsonPrimitive -> {
            if (elem.intOrNull != null) {
                emptyList()
            } else {
                parseSpeakerTokens(elem.contentOrNull)
            }
        }
        is JsonArray -> elem.flatMap { part ->
            parseSpeakerTokens((part as? JsonPrimitive)?.contentOrNull)
        }.distinct().take(6)
        else -> emptyList()
    }

    private fun parseSpeakerTokens(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(SpeakerSplitRegex)
            .mapNotNull(::sanitizeSpeaker)
            .distinct()
            .take(6)
    }

    private fun sanitizeSpeaker(raw: String?): String? =
        raw?.trim()
            ?.takeIf {
                it.isNotEmpty() &&
                    !it.equals("null", ignoreCase = true) &&
                    it != "旁白" && // ui-text: data
                    it != "叙述" && // ui-text: data
                    it != "无" // ui-text: data
            }
            ?.take(16)

    private fun extractItemText(obj: JsonObject): String =
        (obj["text"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: (obj["t"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: (obj["content"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: (obj["refined"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: (obj["sentence"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: ""

    private fun extractItemIndex(obj: JsonObject): Int? {
        for (key in listOf("index", "i", "id", "from", "idx")) {
            val prim = obj[key] as? JsonPrimitive ?: continue
            prim.intOrNull?.let { return it }
            parseIndexToken(prim.contentOrNull)?.let { return it }
        }
        return null
    }

    private fun parseIndexToken(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val clean = raw.trim().removePrefix("[").removeSuffix("]").trim()
        return clean.toIntOrNull()
    }

    private fun extractItemSpeakers(obj: JsonObject): List<String> {
        val multi = parseSpeakersElement(obj["speakers"])
        if (multi.isNotEmpty()) return multi
        return parseSpeakersElement(obj["speaker"] ?: obj["s"] ?: obj["role"])
    }

    private fun materializeAligned(
        byIndex: Map<Int, Pair<String, List<String>>>,
        batchCues: List<TranscriptCue>,
    ): Pair<List<TranscriptCue>, Int> {
        var changed = 0
        val out = batchCues.mapIndexed { idx, original ->
            val refined = byIndex[idx]
            if (refined == null) {
                original
            } else {
                val (newText, newSpeakers) = refined
                if (!passesFidelityGuard(original.text, newText)) {
                    // Reject deletions, word-order shuffles, or cross-segment shifts; preserve raw ASR text safely.
                    original
                } else {
                    val primarySpeaker = newSpeakers.firstOrNull()
                    if (newText != original.text || primarySpeaker != original.speaker || newSpeakers != original.speakers) {
                        changed++
                    }
                    original.copy(
                        text = newText,
                        speaker = primarySpeaker,
                        speakers = newSpeakers,
                    )
                }
            }
        }
        return out to changed
    }

    /**
     * Guards against LLM hallucinations that delete phrases, reorder clauses, or shift text across cues:
     * legitimate homophone fixes and punctuation/quote insertions preserve both core length and ordered fuzzy-pinyin LCS.
     */
    internal fun passesFidelityGuard(originalText: String, refinedText: String): Boolean {
        val origTokens = extractPhoneticTokens(originalText)
        val newTokens = extractPhoneticTokens(refinedText)
        if (origTokens.isEmpty()) return refinedText.isNotBlank()
        if (newTokens.isEmpty()) return false

        val oLen = origTokens.size
        val nLen = newTokens.size
        if (oLen >= 6) {
            val minAllowed = (oLen * 0.75).toInt()
            val maxAllowed = (oLen * 1.32).toInt() + 1
            if (nLen < minAllowed || nLen > maxAllowed) return false
        } else if (oLen >= 2) {
            if (nLen < (oLen - 1).coerceAtLeast(1) || nLen > oLen + 2) return false
        }

        if (oLen < 4) return true
        val lcs = orderedLcsLength(origTokens, newTokens)
        val ratio = lcs.toDouble() / maxOf(oLen, nLen).toDouble()
        val threshold = if (oLen <= 6) MinShortCuePhoneticLcsRatio else MinPhoneticLcsRatio
        return ratio >= threshold
    }

    private fun extractPhoneticTokens(text: String): List<String> {
        val out = ArrayList<String>(text.length)
        for (ch in text) {
            when {
                Pinyin.isChinese(ch) -> {
                    val raw = Pinyin.toPinyin(ch).lowercase()
                    out += fuzzyNormalizePinyin(raw)
                }
                ch.isLetterOrDigit() -> out += ch.lowercaseChar().toString()
            }
        }
        return out
    }

    private fun fuzzyNormalizePinyin(py: String): String {
        var s = py
        when {
            s.startsWith("zh") -> s = "z" + s.substring(2)
            s.startsWith("ch") -> s = "c" + s.substring(2)
            s.startsWith("sh") -> s = "s" + s.substring(2)
            s.startsWith("l") -> s = "n" + s.substring(1)
            s.startsWith("f") -> s = "h" + s.substring(1)
        }
        when {
            s.endsWith("ing") -> s = s.dropLast(1)
            s.endsWith("eng") -> s = s.dropLast(1)
            s.endsWith("ang") -> s = s.dropLast(1)
        }
        return s
    }

    private fun orderedLcsLength(a: List<String>, b: List<String>): Int {
        val n = a.size
        val m = b.size
        var prev = IntArray(m + 1)
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            val ai = a[i - 1]
            for (j in 1..m) {
                curr[j] = if (ai == b[j - 1]) {
                    prev[j - 1] + 1
                } else {
                    maxOf(prev[j], curr[j - 1])
                }
            }
            val tmp = prev
            prev = curr
            curr = tmp
            curr.fill(0)
        }
        return prev[m]
    }
}
