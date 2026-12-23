package io.github.marckuku.listentime.core.book.narration

import io.github.marckuku.listentime.core.book.model.TtsEngineType
import kotlinx.serialization.Serializable

@Serializable
enum class SegmentKind { Narration, Dialogue }

@Serializable
enum class RoleGender { Male, Female, Unknown }

@Serializable
enum class RoleTier { Main, Extra }

@Serializable
enum class ExtraVoiceMode { SplitByGender, Unified }

/**
 * Unified reference to a selectable voice across single-speaker HTTP TTS sources,
 * multi-speaker HTTP TTS catalogs (`speakersJson`), and Android System TTS voices.
 */
@Serializable
data class VoiceRef(
    val engineType: TtsEngineType,
    val httpSourceId: Long? = null,
    val httpToneId: String? = null,
    val systemEnginePkg: String = "",
    val systemVoiceName: String = "",
    val label: String = "",
) {
    val storageKey: String
        get() = when (engineType) {
            TtsEngineType.Http -> "http:${httpSourceId ?: 0L}:${httpToneId.orEmpty()}"
            TtsEngineType.System -> "sys:$systemEnginePkg:$systemVoiceName"
        }

    val isSystemDefault: Boolean
        get() = engineType == TtsEngineType.System && systemEnginePkg.isBlank() && systemVoiceName.isBlank()

    /** True only for synthetic fallback references created when a source or voice was deleted (blank [label]). */
    val isForcedSystemDefault: Boolean
        get() = isSystemDefault && label.isBlank()

    companion object {
        const val SYSTEM_DEFAULT_KEY = "sys::"
        fun systemDefault(): VoiceRef = VoiceRef(engineType = TtsEngineType.System)
    }
}

/**
 * Global voice pool configured once and reused across every novel.
 */
@Serializable
data class VoicePoolConfig(
    val narrator: VoiceRef? = null,
    val maleMainVoices: List<VoiceRef> = emptyList(),
    val femaleMainVoices: List<VoiceRef> = emptyList(),
    val extraVoiceMode: ExtraVoiceMode = ExtraVoiceMode.SplitByGender,
    val maleExtraVoice: VoiceRef? = null,
    val femaleExtraVoice: VoiceRef? = null,
    val unifiedExtraVoice: VoiceRef? = null,
) {
    val configuredCount: Int
        get() = buildSet {
            narrator?.let { add(it.storageKey) }
            maleMainVoices.forEach { add(it.storageKey) }
            femaleMainVoices.forEach { add(it.storageKey) }
            if (extraVoiceMode == ExtraVoiceMode.Unified) {
                unifiedExtraVoice?.let { add(it.storageKey) }
            } else {
                maleExtraVoice?.let { add(it.storageKey) }
                femaleExtraVoice?.let { add(it.storageKey) }
            }
        }.size
}

/**
 * One character persisted in a book's cross-chapter roster.
 * Once [lockedByUser] is true, automatic LLM discovery never overwrites [tier] or [pinnedVoice].
 */
@Serializable
data class BookCharacter(
    val name: String,
    val aliases: List<String> = emptyList(),
    val gender: RoleGender = RoleGender.Unknown,
    val tier: RoleTier = RoleTier.Main,
    val pinnedVoice: VoiceRef? = null,
    val autoVoiceKey: String? = null,
    val lockedByUser: Boolean = false,
    val forcedSystemFallback: Boolean = false,
) {
    /** True when the character fell back to System Default due to a deleted source/voice and may auto-sync once pool voices return. */
    val isForcedSystemFallback: Boolean
        get() = forcedSystemFallback ||
            autoVoiceKey == VoiceRef.SYSTEM_DEFAULT_KEY ||
            pinnedVoice?.isForcedSystemDefault == true
}

@Serializable
data class BookCast(
    val bookKey: String,
    val bookName: String = "",
    val characters: List<BookCharacter> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun findByNameOrAlias(raw: String): BookCharacter? {
        val target = raw.trim()
        if (target.isEmpty()) return null
        return characters.firstOrNull { c ->
            c.name == target || c.aliases.any { it == target }
        }
    }
}

@Serializable
data class ScriptLineRole(
    val segmentIndex: Int,
    val speaker: String? = null,
    val emotion: String? = null,
    val manualOverride: Boolean = false,
)

@Serializable
data class ChapterRoleScript(
    val chapterHash: String,
    val assignments: Map<Int, ScriptLineRole> = emptyMap(),
    val complete: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class MultiRoleBackupData(
    val voicePool: VoicePoolConfig = VoicePoolConfig(),
    val casts: List<BookCast> = emptyList(),
)
