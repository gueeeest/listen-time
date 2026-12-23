package io.github.marckuku.listentime.core.speech

/**
 * Conservative context-aware Chinese third-person pronoun corrector (他 / 她 / 它).
 *
 * Uses per-album glossary pronoun hints together with common Chinese gender/object nouns as competition guards.
 * Follows a strict "prefer skipping over misgendering" policy:
 * - Never touches non-pronoun compounds (其他, 他人, 他日, 吉他, ...).
 * - Isolates quoted dialogue from the surrounding narrator's speaker.
 * - Replaces pronouns only when the active sentence or recent narration window contains a single unambiguous pronoun
 *   anchored by at least one configured glossary character/entity.
 * - Leaves mixed-gender scenes untouched and keeps plural "他们" conservative (only rewrites plural to "它们" for It).
 */
internal object PronounCorrector {

    private data class EntityPattern(
        val text: String,
        val pronoun: GlossaryPronoun,
        val fromGlossary: Boolean,
    )

    private data class SentenceSummary(
        val pronouns: Set<GlossaryPronoun>,
        val hasGlossaryEntity: Boolean,
        val charCount: Int,
    )

    fun apply(text: String, entries: List<GlossaryEntry>): String {
        if (text.isEmpty()) return text
        val patterns = compilePatterns(entries) ?: return text
        val state = TrackerState()
        return processSegment(text, patterns, state)
    }

    fun applyToCues(cues: List<TranscriptCue>, entries: List<GlossaryEntry>): List<TranscriptCue> {
        if (cues.isEmpty()) return cues
        val patterns = compilePatterns(entries) ?: return cues
        val state = TrackerState()
        return cues.map { cue ->
            val updated = processSegment(cue.text, patterns, state)
            // Treat each VAD cue boundary as a sentence boundary if the cue did not already end with sentence punctuation.
            state.finishCueBoundary()
            if (updated == cue.text) cue else cue.copy(text = updated)
        }
    }

    private fun compilePatterns(entries: List<GlossaryEntry>): List<EntityPattern>? {
        val glossaryPatterns = buildList {
            val seen = HashSet<String>()
            for (entry in entries) {
                if (entry.pronoun == GlossaryPronoun.None) continue
                val term = entry.term.trim()
                if (term.isNotEmpty() && seen.add(term)) {
                    add(EntityPattern(term, entry.pronoun, fromGlossary = true))
                }
                for (nick in entry.nicknames) {
                    val clean = nick.trim()
                    if (clean.isNotEmpty() && seen.add(clean)) {
                        add(EntityPattern(clean, entry.pronoun, fromGlossary = true))
                    }
                }
            }
        }
        if (glossaryPatterns.isEmpty()) return null

        val glossaryTerms = glossaryPatterns.mapTo(HashSet()) { it.text }
        val genericPatterns = GenericEntityHints
            .filterNot { it.text in glossaryTerms }
        return (glossaryPatterns + genericPatterns).sortedByDescending { it.text.length }
    }

    private class TrackerState {
        val recentNarration = ArrayDeque<SentenceSummary>()
        val currentPronouns = mutableSetOf<GlossaryPronoun>()
        var currentHasGlossary = false
        var currentChars = 0

        var inQuote = false
        val quotePronouns = mutableSetOf<GlossaryPronoun>()
        var quoteHasGlossary = false

        fun recordEntity(pronoun: GlossaryPronoun, fromGlossary: Boolean) {
            if (inQuote) {
                quotePronouns += pronoun
                if (fromGlossary) quoteHasGlossary = true
            } else {
                currentPronouns += pronoun
                if (fromGlossary) currentHasGlossary = true
            }
        }

        fun enterQuote() {
            inQuote = true
            quotePronouns.clear()
            quoteHasGlossary = false
        }

        fun exitQuote() {
            inQuote = false
            quotePronouns.clear()
            quoteHasGlossary = false
        }

        fun finishSentence() {
            if (inQuote) return
            if (currentChars > 0 || currentPronouns.isNotEmpty()) {
                recentNarration.addLast(
                    SentenceSummary(
                        pronouns = currentPronouns.toSet(),
                        hasGlossaryEntity = currentHasGlossary,
                        charCount = currentChars,
                    ),
                )
                while (recentNarration.size > MaxHistorySentences) {
                    recentNarration.removeFirst()
                }
            }
            currentPronouns.clear()
            currentHasGlossary = false
            currentChars = 0
        }

        fun finishCueBoundary() {
            if (!inQuote && (currentChars > 0 || currentPronouns.isNotEmpty())) {
                finishSentence()
            }
        }

        fun resolvePronoun(isPlural: Boolean): GlossaryPronoun? {
            val target = if (inQuote) {
                if (quotePronouns.size == 1 && quoteHasGlossary) quotePronouns.first() else null
            } else if (currentPronouns.isNotEmpty()) {
                if (currentPronouns.size == 1) {
                    val only = currentPronouns.first()
                    val anchored = currentHasGlossary || recentAnchoredFor(only)
                    if (anchored) only else null
                } else {
                    null
                }
            } else {
                resolveFromRecent()
            } ?: return null

            // Plural "他们" often refers to mixed groups or third parties; only rewrite plural when unambiguously It.
            if (isPlural && target != GlossaryPronoun.It) return null
            return target
        }

        private fun recentAnchoredFor(pronoun: GlossaryPronoun): Boolean {
            var chars = 0
            for (summary in recentNarration.asReversed()) {
                chars += summary.charCount
                if (chars > MaxHistoryChars) break
                if (summary.hasGlossaryEntity && summary.pronouns.size == 1 && pronoun in summary.pronouns) {
                    return true
                }
            }
            return false
        }

        private fun resolveFromRecent(): GlossaryPronoun? {
            val combined = mutableSetOf<GlossaryPronoun>()
            var hasGlossary = false
            var chars = 0
            for (summary in recentNarration.asReversed()) {
                if (chars > 0 && chars + summary.charCount > MaxHistoryChars) break
                chars += summary.charCount
                combined += summary.pronouns
                if (summary.hasGlossaryEntity) hasGlossary = true
                if (combined.size > 1) return null
            }
            return if (combined.size == 1 && hasGlossary) combined.first() else null
        }
    }

    private fun processSegment(
        text: String,
        patterns: List<EntityPattern>,
        state: TrackerState,
    ): String {
        val n = text.length
        val out = StringBuilder(n)
        var i = 0
        while (i < n) {
            val ch = text[i]

            // Quote boundary tracking keeps dialogue pronouns isolated from the narrator outside quotes.
            if (ch in OpeningQuotes) {
                state.enterQuote()
                out.append(ch)
                i += 1
                continue
            }
            if (ch in ClosingQuotes) {
                state.exitQuote()
                out.append(ch)
                i += 1
                continue
            }
            if (ch == '"') {
                if (state.inQuote) state.exitQuote() else state.enterQuote()
                out.append(ch)
                i += 1
                continue
            }

            // Try matching an entity (glossary term or generic gender/object cue), longest first.
            var matchedEntity: EntityPattern? = null
            for (pattern in patterns) {
                if (text.startsWith(pattern.text, startIndex = i)) {
                    matchedEntity = pattern
                    break
                }
            }
            if (matchedEntity != null) {
                state.recordEntity(matchedEntity.pronoun, matchedEntity.fromGlossary)
                out.append(matchedEntity.text)
                if (!state.inQuote) state.currentChars += matchedEntity.text.length
                i += matchedEntity.text.length
                continue
            }

            // Candidate third-person pronoun: 他 / 她 / 它.
            if (ch == CharHe || ch == CharShe || ch == CharIt) {
                val protected = isProtectedCompound(text, i)
                val isPlural = i + 1 < n && text[i + 1] == CharPlural
                val replacement = if (protected) null else state.resolvePronoun(isPlural)
                out.append(
                    when (replacement) {
                        GlossaryPronoun.He -> CharHe
                        GlossaryPronoun.She -> CharShe
                        GlossaryPronoun.It -> CharIt
                        else -> ch
                    },
                )
                if (!state.inQuote) state.currentChars += 1
                i += 1
                continue
            }

            out.append(ch)
            if (!state.inQuote) state.currentChars += 1
            if (ch in SentenceTerminators) {
                state.finishSentence()
            }
            i += 1
        }
        return out.toString()
    }

    private fun isProtectedCompound(text: String, index: Int): Boolean {
        if (index > 0) {
            val prevPair = text.substring(index - 1, index + 1)
            if (prevPair in ProtectedCompounds) return true
        }
        if (index + 1 < text.length) {
            val nextPair = text.substring(index, index + 2)
            if (nextPair in ProtectedCompounds) return true
        }
        return false
    }

    private const val CharHe = '\u4ED6'
    private const val CharShe = '\u5979'
    private const val CharIt = '\u5B83'
    private const val CharPlural = '\u4EEC'
    private const val MaxHistorySentences = 2
    private const val MaxHistoryChars = 110

    private val OpeningQuotes = setOf('\u201C', '\u300C', '\u300E')
    private val ClosingQuotes = setOf('\u201D', '\u300D', '\u300F')
    private val SentenceTerminators = setOf('\u3002', '\uFF01', '\uFF1F', '!', '?', '\n')

    /** Fixed words containing 他/它 that are never third-person pronouns. */
    private val ProtectedCompounds: Set<String> = setOf(
        "其他", "其它", "他人", "他日", "他乡", "他年", "他处", "他方", "他国", "他家", // ui-text: data
        "利他", "无他", "排他", "吉他", "他山", "他杀", "他用", "维他", "自他", "他律", // ui-text: data
        "他者", "他妈", "他娘", // ui-text: data
    )

    /** Generic Chinese gender and object/creature nouns used both as hints and as mixed-gender conflict guards. */
    private val GenericEntityHints: List<EntityPattern> = buildList {
        val female = listOf(
            "姑娘", "少女", "小姐", "师姐", "师妹", "女王", "夫人", "母亲", "妈妈", "姐姐", // ui-text: data
            "妹妹", "阿姨", "婆婆", "公主", "仙子", "女子", "女人", "女孩", "妻子", "娘亲", // ui-text: data
            "丫头", "圣女", "宗主夫人", "美妇", "玉手", "美眸", "俏脸", "娇躯", "倩影", // ui-text: data
        )
        val male = listOf(
            "少年", "老者", "青年", "师兄", "师弟", "父亲", "爸爸", "哥哥", "大哥", "大叔", // ui-text: data
            "老爷", "公子", "男子", "男人", "男孩", "丈夫", "老头", "汉子", "大汉", "少爷", // ui-text: data
            "皇子", "老祖", "壮汉", "中年人", "黑袍人", // ui-text: data
        )
        val nonHuman = listOf(
            "妖兽", "魔兽", "灵兽", "凶兽", "神兽", "巨蛇", "巨蟒", "巨龙", "小兽", "异火", // ui-text: data
            "火焰", "长剑", "宝剑", "丹药", "丹炉", "石碑", "阵法", "令牌", "玉简", "卷轴", // ui-text: data
            "古树", "小猫", "小狗", "兵器", "法宝", "灵宝", // ui-text: data
        )
        female.forEach { add(EntityPattern(it, GlossaryPronoun.She, fromGlossary = false)) }
        male.forEach { add(EntityPattern(it, GlossaryPronoun.He, fromGlossary = false)) }
        nonHuman.forEach { add(EntityPattern(it, GlossaryPronoun.It, fromGlossary = false)) }
    }
}
