package io.github.marckuku.listentime.core.book.model

import io.github.marckuku.listentime.core.book.store.SourceStateStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
enum class TtsEngineType { System, Http }

/**
 * One selectable voice/speaker declared inside a Legado HTTP TTS source's `speakersJson` catalog.
 */
@Serializable
data class HttpTtsSpeaker(
    val speakerName: String,
    val toneID: String,
    val groupName: String? = null,
    val tags: List<String> = emptyList(),
)

/**
 * One selectable emotion declared inside a Legado HTTP TTS source's `emotionsJson` catalog.
 */
@Serializable
data class HttpTtsEmotion(
    val emotionName: String,
    val emotionTag: String,
)

/**
 * Legado-compatible HTTP TTS source definition (`httpTTS.json`).
 * Supports Legado URL rules with `{{speakText}}`, `{{speakSpeed}}`, `{{currentToneID}}`,
 * `{{currentSpeakerName}}`, `{{currentEmotionName}}`, `{{currentEmotionTag}}`,
 * `<js>...</js>`, `@js:...`, `speakersJson` / `emotionsJson` catalogs, `loginUi` / `loginUrl`
 * configuration, and `,{"method":"POST","body":...,"headers":...}`.
 */
@Serializable
data class HttpTtsSource(
    val id: Long = System.currentTimeMillis(),
    val name: String = "",
    val url: String = "",
    val contentType: String? = null,
    override val concurrentRate: String? = "0",
    override val loginUrl: String? = null,
    override val loginUi: String? = null,
    override val header: String? = null,
    override val jsLib: String? = null,
    override val enabledCookieJar: Boolean? = false,
    val loginCheckJs: String? = null,
    /** Optional Legado source-level speed override (0..80, 5 = 1.0x). */
    val speed: Int? = null,
    /** Optional raw `speakersJson` catalog preserved for export & re-parsing. */
    val speakersJson: String? = null,
    /** Optional raw `emotionsJson` catalog preserved for export & re-parsing. */
    val emotionsJson: String? = null,
    /** Parsed native speaker catalog (populated from `speakersJson` / `speakers` / `voices`). */
    val speakers: List<HttpTtsSpeaker> = emptyList(),
    /** Parsed native emotion catalog (populated from `emotionsJson` / `emotions`). */
    val emotions: List<HttpTtsEmotion> = emptyList(),
    /** Optional remote link this source was imported from, used for one-tap refresh & voice diffing. */
    val importUrl: String? = null,
    val lastUpdateTime: Long = System.currentTimeMillis(),
) : BaseBookSource {

    override fun getTag(): String = name
    override fun getKey(): String = "httpTts:$id"

    override fun getVariable(): String = SourceStateStore.getVariable(getKey())

    override fun setVariable(variable: String?) {
        SourceStateStore.setVariable(getKey(), variable)
    }

    override fun put(key: String, value: String): String {
        SourceStateStore.putKv(getKey(), key, value)
        return value
    }

    override fun get(key: String): String = SourceStateStore.getKv(getKey(), key)

    fun hasLoginConfig(): Boolean =
        (!loginUi.isNullOrBlank() && !loginUi.equals("null", ignoreCase = true)) || !getLoginJs().isNullOrBlank()

    fun hasSpeakers(): Boolean = speakers.isNotEmpty()

    fun hasImportUrl(): Boolean = !importUrl.isNullOrBlank()

    fun activeSpeaker(): HttpTtsSpeaker? {
        if (speakers.isEmpty()) return null
        val savedId = SourceStateStore.getSelectedToneId(getKey())
        return speakers.firstOrNull { it.toneID == savedId } ?: speakers.first()
    }

    fun activeEmotion(): HttpTtsEmotion? {
        if (emotions.isEmpty()) return null
        val savedTag = SourceStateStore.getSelectedEmotionTag(getKey()) ?: return null
        return emotions.firstOrNull { it.emotionTag == savedTag }
    }

    companion object {
        /** Parses either a single Legado HttpTTS JSON object or a JSON array. */
        fun parseList(rawJson: String): List<HttpTtsSource> {
            val trimmed = rawJson.trim().removePrefix("\uFEFF")
            if (trimmed.isEmpty()) return emptyList()
            val root = BookJson.parseToJsonElement(trimmed)
            val elements = when (root) {
                is JsonArray -> root.toList()
                is JsonObject -> listOf(root)
                else -> emptyList()
            }
            val now = System.currentTimeMillis()
            val result = ArrayList<HttpTtsSource>(elements.size)
            elements.forEachIndexed { idx, elem ->
                val obj = elem as? JsonObject ?: return@forEachIndexed
                val name = obj.optString("name")?.trim().orEmpty()
                val url = obj.optString("url")?.trim().orEmpty()
                if (name.isEmpty() || url.isEmpty()) return@forEachIndexed
                val id = (obj["id"] as? JsonPrimitive)?.longOrNull
                    ?: (obj["id"] as? JsonPrimitive)?.content?.toLongOrNull()
                    ?: (now + idx)
                val loginUiElem = obj["loginUi"]
                val loginUiStr = when (loginUiElem) {
                    null, is JsonNull -> null
                    is JsonPrimitive -> loginUiElem.content.takeIf { it.isNotBlank() && it != "null" }
                    else -> loginUiElem.toString().takeIf { it.isNotBlank() }
                }
                val rawSpeakersJson = obj.optCatalogRaw("speakersJson", "speakers", "voices")
                val rawEmotionsJson = obj.optCatalogRaw("emotionsJson", "emotions")
                val speakers = parseSpeakers(rawSpeakersJson)
                val emotions = parseEmotions(rawEmotionsJson)
                result.add(
                    HttpTtsSource(
                        id = id,
                        name = name,
                        url = url,
                        contentType = obj.optString("contentType")?.takeIf { it.isNotBlank() },
                        concurrentRate = obj.optString("concurrentRate") ?: "0",
                        loginUrl = obj.optString("loginUrl")?.takeIf { it.isNotBlank() },
                        loginUi = loginUiStr,
                        header = obj.optString("header"),
                        jsLib = obj.optString("jsLib"),
                        enabledCookieJar = (obj["enabledCookieJar"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        loginCheckJs = obj.optString("loginCheckJs"),
                        speed = (obj["speed"] as? JsonPrimitive)?.intOrNull,
                        speakersJson = rawSpeakersJson,
                        emotionsJson = rawEmotionsJson,
                        speakers = speakers,
                        emotions = emotions,
                        lastUpdateTime = (obj["lastUpdateTime"] as? JsonPrimitive)?.longOrNull ?: now,
                    ),
                )
            }
            return result
        }

        /**
         * Parses Legado-MD3 `speakersJson` supporting flat arrays, grouped `{groupName, items}` arrays,
         * and single speaker objects, with field aliases `speakerName`/`name` and `toneID`/`toneId`/`tone_id`.
         */
        fun parseSpeakers(json: String?): List<HttpTtsSpeaker> {
            val flat = ArrayList<HttpTtsSpeaker>()
            val grouped = ArrayList<HttpTtsSpeaker>()
            catalogElements(json).forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val items = obj["items"] as? JsonArray
                if (items != null) {
                    val grp = firstNonBlank(obj, "groupName", "group", "name")
                    items.forEach { item ->
                        (item as? JsonObject)?.let { speakerFrom(it, grp)?.let(grouped::add) }
                    }
                } else {
                    speakerFrom(obj, firstNonBlank(obj, "groupName", "group"))?.let(flat::add)
                }
            }
            return (flat + grouped).distinctBy { it.toneID }
        }

        /**
         * Parses Legado-MD3 `emotionsJson` supporting flat/grouped arrays and aliases
         * `emotionName`/`name` and `emotionTag`/`tag`/`value`.
         */
        fun parseEmotions(json: String?): List<HttpTtsEmotion> {
            val flat = ArrayList<HttpTtsEmotion>()
            val grouped = ArrayList<HttpTtsEmotion>()
            catalogElements(json).forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val items = obj["items"] as? JsonArray
                if (items != null) {
                    items.forEach { item ->
                        (item as? JsonObject)?.let { emotionFrom(it)?.let(grouped::add) }
                    }
                } else {
                    emotionFrom(obj)?.let(flat::add)
                }
            }
            return (flat + grouped).distinctBy { it.emotionTag }
        }

        private fun catalogElements(json: String?): List<JsonElement> {
            val raw = json?.trim().orEmpty()
            if (raw.isEmpty()) return emptyList()
            val root = runCatching { BookJson.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
            return when (root) {
                is JsonArray -> root.toList()
                is JsonObject -> listOf(root)
                else -> emptyList()
            }
        }

        private fun speakerFrom(obj: JsonObject, group: String?): HttpTtsSpeaker? {
            val name = firstNonBlank(obj, "speakerName", "name", "displayName") ?: return null
            val toneId = firstNonBlank(obj, "toneID", "toneId", "tone_id", "speakerId", "id", "value") ?: return null
            val tags = (obj["tags"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
            return HttpTtsSpeaker(
                speakerName = name,
                toneID = toneId,
                groupName = group?.takeIf { it.isNotBlank() },
                tags = tags,
            )
        }

        private fun emotionFrom(obj: JsonObject): HttpTtsEmotion? {
            val name = firstNonBlank(obj, "emotionName", "name") ?: return null
            val tag = firstNonBlank(obj, "emotionTag", "tag", "value") ?: return null
            return HttpTtsEmotion(emotionName = name, emotionTag = tag)
        }

        private fun firstNonBlank(obj: JsonObject, vararg keys: String): String? {
            for (k in keys) {
                val prim = obj[k] as? JsonPrimitive ?: continue
                if (prim is JsonNull) continue
                val value = prim.content.trim()
                if (value.isNotEmpty() && value != "null") return value
            }
            return null
        }
    }
}

private fun JsonObject.optString(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return if (prim.isString) prim.content else prim.content.takeIf { it != "null" }
}

private fun JsonObject.optCatalogRaw(vararg keys: String): String? {
    for (k in keys) {
        val elem = this[k] ?: continue
        when (elem) {
            is JsonNull -> continue
            is JsonPrimitive -> {
                val text = elem.content.trim()
                if (text.isNotEmpty() && text != "null") return text
            }
            is JsonArray -> if (elem.isNotEmpty()) return elem.toString()
            is JsonObject -> if (elem.isNotEmpty()) return elem.toString()
        }
    }
    return null
}
