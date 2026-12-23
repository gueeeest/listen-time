package io.github.marckuku.listentime.core.book.narration

import io.github.marckuku.listentime.core.ai.JsonExtractors
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.ai.LlmMessage
import io.github.marckuku.listentime.core.book.engine.ReadAloudUtterance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class WindowRoleAssignment(
    val discoveredCharacters: List<BookCharacter>,
    val lineRoles: Map<Int, ScriptLineRole>,
)

/**
 * Assigns character speakers & emotions to quote-split dialogue utterances.
 * - [heuristicAssign] runs in <1 ms locally as a zero-stall fallback.
 * - [assignWindow] sends compact indexed slices to the LLM (never asking the LLM to rewrite chapter text).
 */
object MultiRoleAssigner {

    /** Short chapters finish in one shot; longer chapters start with a quick lead window then big whole-chapter chunks. */
    const val SingleShotMaxUtterances = 45
    const val FirstWindowSize = 25
    const val ChunkWindowSize = 220
    const val MaxCharsPerChunk = 10_000

    /**
     * Splits [startIdx..endIdx] into large coherent ranges capped by both [ChunkWindowSize] and [MaxCharsPerChunk].
     */
    fun buildLargeChunks(
        utterances: List<ReadAloudUtterance>,
        startIdx: Int,
        endIdx: Int,
    ): List<IntRange> {
        if (utterances.isEmpty() || startIdx > endIdx) return emptyList()
        val clampedStart = startIdx.coerceIn(0, utterances.lastIndex)
        val clampedEnd = endIdx.coerceIn(clampedStart, utterances.lastIndex)
        val ranges = ArrayList<IntRange>()
        var cursor = clampedStart
        while (cursor <= clampedEnd) {
            var end = cursor
            var chars = utterances[cursor].text.length
            while (end < clampedEnd && (end - cursor + 1) < ChunkWindowSize) {
                val nextLen = utterances[end + 1].text.length
                if (chars + nextLen > MaxCharsPerChunk) break
                end++
                chars += nextLen
            }
            ranges += cursor..end
            cursor = end + 1
        }
        return ranges
    }

    private val SpeechVerbSuffix = Regex("""([说道路问笑喝喊答喃低冷轻沉惊怒叹叫回哼骂斥劝催插接口道])""") // ui-text: data
    private val HtmlTagRegex = Regex("""<[^>]+>""")
    private val WhitespaceRegex = Regex("""\s+""")

    /**
     * Fast local rule fallback when the LLM has not returned yet or is offline.
     * Scans adjacent narration for known character names from [cast].
     */
    fun heuristicAssign(
        utterances: List<ReadAloudUtterance>,
        range: IntRange,
        cast: BookCast,
    ): Map<Int, ScriptLineRole> {
        if (utterances.isEmpty() || cast.characters.isEmpty()) return emptyMap()
        val names = cast.characters
            .flatMap { c -> (listOf(c.name) + c.aliases).map { it to c.name } }
            .filter { it.first.length >= 2 }
            .sortedByDescending { it.first.length }
        if (names.isEmpty()) return emptyMap()

        val out = LinkedHashMap<Int, ScriptLineRole>()
        var lastMatched: String? = null
        val start = range.first.coerceIn(0, utterances.lastIndex)
        val end = range.last.coerceIn(start, utterances.lastIndex)
        for (i in start..end) {
            val u = utterances[i]
            if (u.kind != SegmentKind.Dialogue) continue
            val prevText = utterances.getOrNull(i - 1)?.takeIf { it.kind == SegmentKind.Narration }?.text.orEmpty()
            val nextText = utterances.getOrNull(i + 1)?.takeIf { it.kind == SegmentKind.Narration }?.text.orEmpty()
            val matched = findSpeakerNearVerb(prevText, names)
                ?: findSpeakerNearVerb(nextText, names)
                ?: findAnyName(prevText, names)
                ?: lastMatched
            if (matched != null) {
                lastMatched = matched
                out[u.index] = ScriptLineRole(segmentIndex = u.index, speaker = matched)
            }
        }
        return out
    }

    suspend fun assignWindow(
        client: LlmClient,
        bookName: String,
        bookIntro: String? = null,
        utterances: List<ReadAloudUtterance>,
        range: IntRange,
        existingCast: BookCast,
        availableEmotions: List<String> = emptyList(),
        previousAssignments: Map<Int, ScriptLineRole> = emptyMap(),
    ): Result<WindowRoleAssignment> {
        if (utterances.isEmpty()) {
            return Result.success(WindowRoleAssignment(emptyList(), emptyMap()))
        }
        val start = range.first.coerceIn(0, utterances.lastIndex)
        val end = range.last.coerceIn(start, utterances.lastIndex)
        val window = utterances.subList(start, end + 1)
        val dialogueIndices = window.filter { it.kind == SegmentKind.Dialogue }.map { it.index }.toSet()
        if (dialogueIndices.isEmpty()) {
            return Result.success(WindowRoleAssignment(emptyList(), emptyMap()))
        }

        val contextStart = (start - 5).coerceAtLeast(0)
        val prefix = if (contextStart < start) utterances.subList(contextStart, start) else emptyList()

        // Place static per-book rules, title, and intro in the system message to maximize provider prompt caching
        // across windows and chapters of the same book.
        val hasEmotions = availableEmotions.isNotEmpty()
        val system = buildString {
            appendLine("你是中文有声小说多角色配音导演。输入是带编号的旁白与候选对白片段，请为每一条标记 [对白 编号] 的片段判断说话人，绝不重复输出正文。") // ui-text: data
            appendLine("规则：") // ui-text: data
            appendLine("1. 必须覆盖输入中全部 [对白 编号]，不可遗漏。若该片段实为旁白中的专有名词、书名、招牌、强调词或误切旁白（并非人物开口或内心独白），直接填 \"旁白\"；人物心理独白/暗道归属该人物本人。") // ui-text: data
            appendLine("2. 结合紧邻前后的说话动词、在场人物与称呼判断归属：连续多条无提示词的裸对白须按对话双方轮次交替推断（注意对方称呼如“师兄/姑娘/大人”是指听话人而非说话人）；跨段延续的长发言归属同一人；第一人称“我”优先归并到主角真名。") // ui-text: data
            appendLine("3. 优先复用「已知角色表」中的标准名（含括号内别名归并）。cast 仅输出本段新发现的角色，但凡在 lines 中出现且不在已知角色表里的新角色都必须在 cast 中声明。") // ui-text: data
            appendLine("4. 角色分两档：tier=\"main\"（有名有姓的重要/常驻角色），tier=\"extra\"（无名路人、泛称称呼如店小二/护卫/侍女/众人/一次性龙套）；请尽量根据称谓与“他/她”明确 gender 为 \"M\" 或 \"F\"，确实无法判断再填 \"U\"；无别名可省略 aliases。") // ui-text: data
            if (hasEmotions) {
                appendLine("5. 仅在情绪明显时附带情绪标签（可选：${availableEmotions.take(12).joinToString("、")}）：普通对白写 \"编号\":\"角色名\"，带情绪写 \"编号\":[\"角色名\",\"情绪\"]，非对白写 \"编号\":\"旁白\"。") // ui-text: data
                appendLine("6. 仅输出紧凑 JSON：{\"cast\":[{\"name\":\"新角色\",\"gender\":\"M\",\"tier\":\"main\"}],\"lines\":{\"12\":\"角色名\",\"15\":[\"角色名\",\"情绪\"],\"18\":\"旁白\"}}") // ui-text: data
            } else {
                appendLine("5. 仅输出紧凑 JSON：{\"cast\":[{\"name\":\"新角色\",\"gender\":\"M\",\"tier\":\"main\"}],\"lines\":{\"12\":\"角色名\",\"18\":\"旁白\"}}") // ui-text: data
            }
            if (bookName.isNotBlank()) appendLine("书名：$bookName") // ui-text: data
            val cleanIntro = bookIntro?.replace(HtmlTagRegex, " ")?.replace(WhitespaceRegex, " ")?.trim()?.take(600).orEmpty()
            if (cleanIntro.isNotEmpty()) appendLine("书籍简介：$cleanIntro") // ui-text: data
        }.trimEnd()

        val user = buildString {
            if (existingCast.characters.isNotEmpty()) {
                val roster = existingCast.characters.take(60).joinToString("、") { c -> // ui-text: data
                    val g = when (c.gender) {
                        RoleGender.Male -> "男" // ui-text: data
                        RoleGender.Female -> "女" // ui-text: data
                        RoleGender.Unknown -> "?"
                    }
                    val t = if (c.tier == RoleTier.Extra) "龙套" else "主要" // ui-text: data
                    val aliasPart = if (c.aliases.isNotEmpty()) "[${c.aliases.take(3).joinToString("/")}]" else ""
                    "${c.name}$aliasPart($g/$t)"
                }
                appendLine("已知角色表：$roster") // ui-text: data
            }
            if (prefix.isNotEmpty()) {
                appendLine("上文参考（勿分配）：") // ui-text: data
                prefix.forEach { prev ->
                    val prevSpeaker = previousAssignments[prev.index]?.speaker?.takeIf { it.isNotBlank() }
                    val tag = when {
                        prevSpeaker != null -> "[$prevSpeaker]"
                        prev.kind == SegmentKind.Dialogue -> "[对白]" // ui-text: data
                        else -> "[旁白]" // ui-text: data
                    }
                    appendLine("- $tag ${prev.text}")
                }
            }
            appendLine("待分配片段：") // ui-text: data
            window.forEach { u ->
                val tag = if (u.kind == SegmentKind.Dialogue) "[对白 ${u.index}]" else "[旁白]" // ui-text: data
                appendLine("$tag ${u.text}")
            }
        }

        val raw = client.chat(
            messages = listOf(LlmMessage("system", system), LlmMessage("user", user)),
            jsonMode = true,
            maxTokens = null,
            temperature = 0.1,
        ).getOrElse { return Result.failure(it) }

        val root = JsonExtractors.parseObject(raw)
            ?: return Result.failure(IllegalStateException("Invalid role assignment JSON"))
        val discovered = parseCharacters(root["cast"] as? JsonArray)
        val lineRoles = parseLineRoles(root["lines"] as? JsonObject, dialogueIndices)
        return Result.success(WindowRoleAssignment(discovered, lineRoles))
    }

    internal fun parseCharacters(arr: JsonArray?): List<BookCharacter> {
        if (arr == null || arr.isEmpty()) return emptyList()
        val out = ArrayList<BookCharacter>(arr.size)
        for (elem in arr) {
            val obj = elem as? JsonObject ?: continue
            val name = ((obj["name"] ?: obj["n"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty() || name == "旁白" || name.length > 18) continue // ui-text: data
            val aliases = ((obj["aliases"] ?: obj["a"]) as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() && s != name } }
                .orEmpty()
            val genderStr = ((obj["gender"] ?: obj["g"]) as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
            val gender = when (genderStr) {
                "m", "male", "男" -> RoleGender.Male // ui-text: data
                "f", "female", "女" -> RoleGender.Female // ui-text: data
                else -> RoleGender.Unknown
            }
            val tierStr = ((obj["tier"] ?: obj["t"]) as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
            val tier = when (tierStr) {
                "e", "extra", "minor", "龙套", "路人" -> RoleTier.Extra // ui-text: data
                else -> RoleTier.Main
            }
            out += BookCharacter(name = name, aliases = aliases, gender = gender, tier = tier)
        }
        return out
    }

    internal fun parseLineRoles(obj: JsonObject?, allowedIndices: Set<Int>): Map<Int, ScriptLineRole> {
        if (obj == null || obj.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Int, ScriptLineRole>()
        for ((key, value) in obj.entries) {
            val idx = key.trim().toIntOrNull() ?: continue
            if (idx !in allowedIndices) continue
            when (value) {
                is JsonPrimitive -> {
                    if (value is JsonNull || isExplicitNarration(value.contentOrNull)) {
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = null, emotion = null)
                    } else {
                        val speaker = sanitizeRoleSpeaker(value.contentOrNull) ?: continue
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = speaker, emotion = null)
                    }
                }
                is JsonArray -> {
                    val rawSp = (value.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                    if (isExplicitNarration(rawSp)) {
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = null, emotion = null)
                    } else {
                        val speaker = sanitizeRoleSpeaker(rawSp) ?: continue
                        val emotion = sanitizeEmotion(value.getOrNull(1) as? JsonPrimitive)
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = speaker, emotion = emotion)
                    }
                }
                is JsonObject -> {
                    val spElem = (value["speaker"] ?: value["s"]) as? JsonPrimitive
                    if (spElem == null || spElem is JsonNull || isExplicitNarration(spElem.contentOrNull)) {
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = null, emotion = null)
                    } else {
                        val speaker = sanitizeRoleSpeaker(spElem.contentOrNull) ?: continue
                        val emotion = sanitizeEmotion((value["emotion"] ?: value["e"]) as? JsonPrimitive)
                        out[idx] = ScriptLineRole(segmentIndex = idx, speaker = speaker, emotion = emotion)
                    }
                }
                else -> Unit
            }
        }
        return out
    }

    private fun isExplicitNarration(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty()
        return clean.isEmpty() ||
            clean.equals("null", ignoreCase = true) ||
            clean == "旁白" || // ui-text: data
            clean == "叙述" || // ui-text: data
            clean == "无" // ui-text: data
    }

    private fun sanitizeRoleSpeaker(raw: String?): String? =
        raw?.trim()
            ?.takeIf { !isExplicitNarration(it) }
            ?.take(18)

    private fun sanitizeEmotion(prim: JsonPrimitive?): String? {
        if (prim == null || prim is JsonNull) return null
        return prim.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?.take(16)
    }

    private fun findSpeakerNearVerb(text: String, names: List<Pair<String, String>>): String? {
        if (text.isEmpty() || !SpeechVerbSuffix.containsMatchIn(text)) return null
        return findAnyName(text, names)
    }

    private fun findAnyName(text: String, names: List<Pair<String, String>>): String? {
        if (text.isEmpty()) return null
        var bestPos = -1
        var bestCanonical: String? = null
        for ((token, canonical) in names) {
            val pos = text.lastIndexOf(token)
            if (pos > bestPos) {
                bestPos = pos
                bestCanonical = canonical
            }
        }
        return bestCanonical
    }
}
