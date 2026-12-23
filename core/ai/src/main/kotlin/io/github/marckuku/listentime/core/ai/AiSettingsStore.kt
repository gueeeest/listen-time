package io.github.marckuku.listentime.core.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Atomic local JSON store for [AiConfig] (`ai/config.json`).
 */
class AiSettingsStore(rootDir: File) {
    private val file = File(File(rootDir, "ai"), "config.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val mutable = MutableStateFlow(load())
    val config: StateFlow<AiConfig> = mutable.asStateFlow()

    fun update(transform: (AiConfig) -> AiConfig) {
        synchronized(lock) {
            val next = transform(mutable.value)
            if (next == mutable.value) return
            mutable.value = next
            saveLocked(next)
        }
    }

    /** Exports [AiConfig] for backup archives; strips [AiConfig.apiKey] unless [includeApiKey] is true. */
    fun exportForBackup(includeApiKey: Boolean = false): AiConfig {
        val current = mutable.value
        return if (includeApiKey) current.copy(cachedModels = emptyList(), lastTestLatencyMs = null)
        else current.copy(apiKey = "", cachedModels = emptyList(), lastTestLatencyMs = null)
    }

    /** Restores [AiConfig] from backup; preserves the local API key and cached models when the endpoint matches. */
    fun restoreFromBackup(incoming: AiConfig) {
        synchronized(lock) {
            val current = mutable.value
            val sameEndpoint = incoming.provider == current.provider && incoming.effectiveBaseUrl == current.effectiveBaseUrl
            val restored = incoming.copy(
                apiKey = if (incoming.apiKey.isBlank() && sameEndpoint) current.apiKey else incoming.apiKey,
                cachedModels = if (incoming.cachedModels.isEmpty() && sameEndpoint) current.cachedModels else incoming.cachedModels,
                lastTestLatencyMs = null,
            )
            mutable.value = restored
            saveLocked(restored)
        }
    }

    private fun load(): AiConfig {
        if (!file.exists()) return AiConfig()
        val loaded = runCatching { json.decodeFromString<AiConfig>(file.readText()) }.getOrDefault(AiConfig())
        // Clean unconfigured legacy RC1 preset defaults so they never show up as pre-filled values.
        if (loaded.apiKey.isBlank()) {
            val cleanedUrl = if (loaded.effectiveBaseUrl in LegacyPresetUrls) "" else loaded.baseUrl
            val cleanedModel = if (loaded.effectiveModel in LegacyPresetModels) "" else loaded.model
            if (cleanedUrl != loaded.baseUrl || cleanedModel != loaded.model) {
                val migrated = loaded.copy(baseUrl = cleanedUrl, model = cleanedModel, cachedModels = emptyList(), lastTestLatencyMs = null)
                saveLocked(migrated)
                return migrated
            }
        }
        return loaded
    }

    private fun saveLocked(cfg: AiConfig) {
        runCatching {
            file.parentFile?.mkdirs()
            val payload = json.encodeToString(AiConfig.serializer(), cfg)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
        }
    }

    private companion object {
        val LegacyPresetUrls = setOf(
            "https://api.deepseek.com/v1",
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
            "https://api.siliconflow.cn/v1",
            "http://127.0.0.1:11434/v1",
        )
        val LegacyPresetModels = setOf(
            "deepseek-chat",
            "qwen-plus",
            "Qwen/Qwen2.5-14B-Instruct",
            "qwen2.5:7b",
        )
    }
}
