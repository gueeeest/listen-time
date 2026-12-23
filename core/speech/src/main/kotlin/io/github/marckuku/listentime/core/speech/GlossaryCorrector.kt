package io.github.marckuku.listentime.core.speech

import com.github.promeg.pinyinhelper.Pinyin

/**
 * Corrects character names, cultivation arts, and place names in ASR transcripts using:
 * 1. Explicit wrong-word -> right-word alias mappings (longest match first).
 * 2. Pinyin homophone / near-homophone sliding-window matching for Chinese terms.
 *
 * Designed to run cheaply at display time as well as post-recognition, so editing an album's glossary updates
 * already-generated transcripts immediately without re-running speech recognition.
 */
object GlossaryCorrector {

    fun apply(text: String, entries: List<GlossaryEntry>): String {
        if (text.isEmpty() || entries.isEmpty()) return text
        var result = applyExplicitAliases(text, entries)
        result = applyPhoneticTerms(result, entries)
        result = PronounCorrector.apply(result, entries)
        return result
    }

    fun applyToCues(cues: List<TranscriptCue>, entries: List<GlossaryEntry>): List<TranscriptCue> {
        if (cues.isEmpty() || entries.isEmpty()) return cues
        val nicknameToCanonical = buildNicknameMap(entries)
        val nameCorrected = cues.map { cue ->
            var text = applyExplicitAliases(cue.text, entries)
            text = applyPhoneticTerms(text, entries)
            val resolvedSpeaker = cue.speaker?.let { nicknameToCanonical[it.trim()] ?: it }
            val resolvedSpeakers = if (cue.speakers.isEmpty()) {
                cue.speakers
            } else {
                cue.speakers.map { nicknameToCanonical[it.trim()] ?: it }.distinct()
            }
            if (text == cue.text && resolvedSpeaker == cue.speaker && resolvedSpeakers == cue.speakers) {
                cue
            } else {
                cue.copy(text = text, speaker = resolvedSpeaker, speakers = resolvedSpeakers)
            }
        }
        return PronounCorrector.applyToCues(nameCorrected, entries)
    }

    private fun buildNicknameMap(entries: List<GlossaryEntry>): Map<String, String> {
        val map = HashMap<String, String>()
        for (entry in entries) {
            val canonical = entry.term.trim()
            if (canonical.isEmpty()) continue
            for (nick in entry.nicknames) {
                val clean = nick.trim()
                if (clean.isNotEmpty() && clean != canonical && clean !in map) {
                    map[clean] = canonical
                }
            }
        }
        return map
    }

    private fun applyExplicitAliases(text: String, entries: List<GlossaryEntry>): String {
        val pairs = entries
            .flatMap { entry -> entry.aliases.map { alias -> alias to entry.term } }
            .filter { (alias, term) -> alias.isNotEmpty() && term.isNotEmpty() && alias != term }
            .sortedByDescending { it.first.length }
        if (pairs.isEmpty()) return text
        var out = text
        for ((alias, term) in pairs) {
            out = out.replace(alias, term, ignoreCase = alias.all { it.code < 128 })
        }
        return out
    }

    private data class CompiledTerm(
        val term: String,
        val strict: Boolean,
        val syllables: List<Set<String>>,
        val fuzzySyllables: List<Set<String>>,
    )

    private fun applyPhoneticTerms(text: String, entries: List<GlossaryEntry>): String {
        val expanded = buildList {
            for (entry in entries) {
                add(entry)
                for (nick in entry.nicknames) {
                    val clean = nick.trim()
                    if (clean.length >= 2 && clean != entry.term) {
                        add(GlossaryEntry(term = clean, strict = false, protagonist = entry.protagonist))
                    }
                }
            }
        }
        val compiled = expanded
            .filter { it.term.length >= 2 && it.term.all(::isHan) }
            .distinctBy { it.term }
            .sortedWith(compareByDescending<GlossaryEntry> { it.term.length }.thenByDescending { it.protagonist })
            .map { entry ->
                val syllables = entry.term.map(::pinyinOptions)
                CompiledTerm(
                    term = entry.term,
                    strict = entry.strict,
                    syllables = syllables,
                    fuzzySyllables = syllables.map { set -> set.map(::fuzzyNormalize).toSet() },
                )
            }
        if (compiled.isEmpty()) return text
        val protectedTerms = compiled.mapTo(HashSet()) { it.term }

        val chars = text.toCharArray()
        val n = chars.size
        val textPinyin = Array<Set<String>?>(n) { idx ->
            if (isHan(chars[idx])) pinyinOptions(chars[idx]) else null
        }
        val textFuzzy = Array<Set<String>?>(n) { idx ->
            textPinyin[idx]?.map(::fuzzyNormalize)?.toSet()
        }

        val out = StringBuilder(n)
        var i = 0
        while (i < n) {
            if (textPinyin[i] == null) {
                out.append(chars[i])
                i += 1
                continue
            }
            var matched: CompiledTerm? = null
            for (candidate in compiled) {
                val len = candidate.term.length
                if (i + len > n) continue
                // Every position in the window must be a Han character.
                var allHan = true
                for (k in 0 until len) {
                    if (textPinyin[i + k] == null) {
                        allHan = false
                        break
                    }
                }
                if (!allHan) continue
                val window = String(chars, i, len)
                if (window == candidate.term) {
                    matched = candidate
                    break
                }
                // Never clobber another configured term that already matches verbatim.
                if (window in protectedTerms) continue
                if (matchesPhonetic(candidate, window, textPinyin, textFuzzy, i)) {
                    matched = candidate
                    break
                }
            }
            if (matched != null) {
                out.append(matched.term)
                i += matched.term.length
            } else {
                out.append(chars[i])
                i += 1
            }
        }
        return out.toString()
    }

    private fun matchesPhonetic(
        candidate: CompiledTerm,
        window: String,
        textPinyin: Array<Set<String>?>,
        textFuzzy: Array<Set<String>?>,
        offset: Int,
    ): Boolean {
        val len = candidate.term.length
        var exactCount = 0
        var fuzzyCount = 0
        for (k in 0 until len) {
            val actualExact = textPinyin[offset + k] ?: return false
            val targetExact = candidate.syllables[k]
            if (actualExact.any { it in targetExact }) {
                exactCount += 1
                fuzzyCount += 1
            } else {
                val actualFuzzy = textFuzzy[offset + k] ?: return false
                val targetFuzzy = candidate.fuzzySyllables[k]
                if (actualFuzzy.any { it in targetFuzzy }) {
                    fuzzyCount += 1
                } else {
                    return false
                }
            }
        }
        if (fuzzyCount < len) return false

        return if (len >= 3) {
            // 3+ character proper nouns rarely collide with ordinary words; allow fuzzy match when at least one syllable is exact.
            exactCount >= 1 || candidate.strict
        } else {
            // 2-character names: protect common dictionary words unless strict mode is explicitly enabled.
            if (!candidate.strict && window in CommonTwoCharWords) return false
            if (candidate.strict) {
                exactCount >= 1
            } else {
                exactCount == 2
            }
        }
    }

    private fun isHan(c: Char): Boolean = Pinyin.isChinese(c)

    private fun pinyinOptions(c: Char): Set<String> {
        val base = Pinyin.toPinyin(c).lowercase()
        val extra = Polyphones[c]
        return if (extra == null) setOf(base) else extra + base
    }

    private fun fuzzyNormalize(syllable: String): String {
        var s = syllable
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

    /** Common polyphones in Chinese surnames, character names, and xianxia/wuxia terms. */
    private val Polyphones: Map<Char, Set<String>> = mapOf(
        '\u5355' to setOf("dan", "shan", "chan"),
        '\u89E3' to setOf("jie", "xie"),
        '\u4EC7' to setOf("chou", "qiu"),
        '\u91CD' to setOf("zhong", "chong"),
        '\u957F' to setOf("chang", "zhang"),
        '\u4E50' to setOf("le", "yue"),
        '\u671D' to setOf("chao", "zhao"),
        '\u67E5' to setOf("cha", "zha"),
        '\u533A' to setOf("qu", "ou"),
        '\u66FE' to setOf("ceng", "zeng"),
        '\u76D6' to setOf("gai", "ge"),
        '\u5C09' to setOf("wei", "yu"),
        '\u7F2A' to setOf("miao", "mou"),
        '\u67CF' to setOf("bai", "bo"),
        '\u85CF' to setOf("cang", "zang"),
        '\u66F2' to setOf("qu"),
        '\u6BB7' to setOf("yin", "yan"),
        '\u4EFB' to setOf("ren"),
        '\u71D5' to setOf("yan"),
        '\u5B81' to setOf("ning"),
        '\u5947' to setOf("qi", "ji"),
        '\u9646' to setOf("lu", "liu"),
        '\u6734' to setOf("pu", "piao"),
        '\u90FD' to setOf("du", "dou"),
        '\u963F' to setOf("a", "e"),
        '\u5239' to setOf("cha", "sha"),
        '\u884C' to setOf("xing", "hang"),
        '\u4F20' to setOf("chuan", "zhuan"),
        '\u8840' to setOf("xue", "xie"),
        '\u9732' to setOf("lu", "lou"),
        '\u5BBF' to setOf("su", "xiu"),
        '\u534E' to setOf("hua"),
        '\u5C39' to setOf("yin"),
        '\u90B9' to setOf("zou"),
        '\u859B' to setOf("xue"),
        '\u8427' to setOf("xiao"),
        '\u8096' to setOf("xiao"),
        '\u6C88' to setOf("shen"),
        '\u8D3E' to setOf("jia"),
        '\u7740' to setOf("zhe", "zhao", "zhuo"),
        '\u831C' to setOf("qian", "xi"),
        '\u665F' to setOf("sheng", "cheng"),
        '\u7B60' to setOf("yun", "jun"),
        '\u6F84' to setOf("cheng", "deng"),
        '\u79E6' to setOf("qin"),
        '\u53F6' to setOf("ye"),
        '\u5415' to setOf("lv", "lu"),
        '\u66F9' to setOf("cao"),
        '\u9B4F' to setOf("wei"),
        '\u97E9' to setOf("han"),
        '\u6797' to setOf("lin"),
        '\u79E4' to setOf("cheng"),
        '\u79D8' to setOf("mi", "bi"),
        '\u95F4' to setOf("jian"),
        '\u5904' to setOf("chu"),
        '\u5F3A' to setOf("qiang", "jiang"),
    )

    /** High-frequency 2-character Chinese words protected against accidental non-strict 2-char name replacement. */
    private val CommonTwoCharWords: Set<String> = setOf(
        "一个", "这个", "那个", "什么", "怎么", "没有", "可以", "但是", "因为", "所以", // ui-text: data
        "如果", "虽然", "不过", "还是", "或者", "就是", "不是", "他们", "我们", "你们", // ui-text: data
        "自己", "时候", "世界", "现在", "开始", "已经", "今天", "明天", "昨天", "地方", // ui-text: data
        "东西", "问题", "意思", "关系", "情况", "结果", "原因", "时间", "空间", "力量", // ui-text: data
        "身体", "心里", "眼前", "面前", "身后", "旁边", "里面", "外面", "上面", "下面", // ui-text: data
        "大家", "有人", "没人", "人们", "一样", "一直", "一定", "一般", "一切", "突然", // ui-text: data
        "竟然", "居然", "当然", "自然", "其实", "确实", "实在", "终于", "刚才", "马上", // ui-text: data
        "立刻", "以后", "以前", "之后", "之前", "于是", "然后", "接着", "最后", "首先", // ui-text: data
        "另外", "而且", "并且", "甚至", "反而", "只是", "只要", "只有", "无论", "不管", // ui-text: data
        "尽管", "哪怕", "即使", "否则", "不然", "原来", "本来", "根本", "完全", "几乎", // ui-text: data
        "大概", "也许", "可能", "应该", "必须", "需要", "希望", "觉得", "认为", "以为", // ui-text: data
        "发现", "看到", "听到", "想到", "做到", "得到", "受到", "成为", "变成", "出现", // ui-text: data
        "发生", "存在", "离开", "回来", "进入", "出来", "过去", "过来", "下去", "上去", // ui-text: data
        "起来", "下来", "继续", "停止", "准备", "决定", "选择", "相信", "明白", "理解", // ui-text: data
        "记得", "忘记", "喜欢", "讨厌", "害怕", "担心", "着急", "高兴", "开心", "难过", // ui-text: data
        "生气", "惊讶", "奇怪", "厉害", "强大", "可怕", "危险", "安全", "重要", "简单", // ui-text: data
        "容易", "困难", "麻烦", "清楚", "认真", "仔细", "小心", "注意", "保护", "帮助", // ui-text: data
        "照顾", "支持", "反对", "同意", "拒绝", "答应", "解释", "回答", "告诉", "介绍", // ui-text: data
        "证明", "说明", "表示", "表现", "显示", "代表", "影响", "改变", "提高", "增加", // ui-text: data
        "减少", "失去", "放弃", "坚持", "努力", "成功", "失败", "胜利", "战斗", "攻击", // ui-text: data
        "防御", "躲避", "逃跑", "追赶", "寻找", "调查", "研究", "学习", "修炼", "突破", // ui-text: data
        "提升", "恢复", "治疗", "控制", "掌握", "使用", "运用", "利用", "发挥", "释放", // ui-text: data
        "爆发", "毁灭", "破坏", "创造", "建立", "成立", "发展", "声音", "道理", "知道", // ui-text: data
        "寒冷", "灵动", "消炎", "消烟", "校园", "效验", "药房", "衰老", "养老", // ui-text: data
        "森林", "河流", "山脉", "天空", "大地", "海水", "火焰", "雷电", "光芒", "黑暗", // ui-text: data
        "光明", "死亡", "生命", "灵魂", "精神", "意识", "气息", "威压", "境界", "实力", // ui-text: data
    )
}
