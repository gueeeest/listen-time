package io.github.marckuku.listentime.core.plugin

import io.github.marckuku.listentime.core.model.MusicItem
import java.text.Normalizer
import kotlin.math.abs
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Open, platform-agnostic source identity normalization.
 *
 * Known multi-name ecosystems fold to a canonical key (`wy`, `tx`, `kg`, `kw`, `mg`, `qs`, `bili`, `yt`, ...),
 * while ANY unknown, niche, or self-hosted plugin keeps its own cleaned slug instead of returning null — so
 * cross-plugin routing, capability bridging, and settings UI work universally across all platforms.
 */
fun normalizePlatformKey(raw: String?): String? {
    val s = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val clean = s.removePrefix("ceru.").removePrefix("lx:").trim()
    if (clean.isEmpty()) return null
    return when {
        clean == "wy" || "netease" in clean || "cloudmusic" in clean || "网易" in clean -> "wy" // ui-text: data
        clean == "tx" || clean == "qq" || "qq音乐" in clean || "qqmusic" in clean || "腾讯" in clean -> "tx" // ui-text: data
        clean == "kg" || "kugou" in clean || "酷狗" in clean -> "kg" // ui-text: data
        clean == "kw" || "kuwo" in clean || "酷我" in clean -> "kw" // ui-text: data
        clean == "mg" || "migu" in clean || "咪咕" in clean -> "mg" // ui-text: data
        clean == "qs" || "qishui" in clean || "soda" in clean || "汽水" in clean -> "qs" // ui-text: data
        clean == "bili" || "bilibili" in clean || "b站" in clean || "哔哩" in clean -> "bili" // ui-text: data
        clean == "yt" || "youtube" in clean || "ytmusic" in clean -> "yt"
        clean == "bd" || "baidu" in clean || "千千" in clean -> "bd" // ui-text: data
        clean == "xm" || "xiami" in clean || "虾米" in clean -> "xm" // ui-text: data
        "5sing" in clean -> "5sing"
        clean == "maoer" || "missevan" in clean || "猫耳" in clean -> "maoer" // ui-text: data
        "soundcloud" in clean -> "soundcloud"
        "spotify" in clean -> "spotify"
        "applemusic" in clean || "apple_music" in clean -> "apple"
        "joox" in clean -> "joox"
        else -> clean.replace(WhitespaceRegex, "_")
    }
}

/** Infers the canonical source key for a song across MusicFree, Ceru v2/v3, LX, and arbitrary custom plugins. */
fun inferMusicPlatformKey(song: MusicItem, plugin: InstalledPlugin? = null): String? {
    val ceruRefProvider = (song.raw["_ceruRef"] as? JsonObject)?.str("providerId")
    val explicit = song.raw.str("_lxSource")
        ?: song.raw.str("source")
        ?: song.raw.str("_ceruProviderId")
        ?: ceruRefProvider
    normalizePlatformKey(explicit)?.let { return it }
    plugin?.let(::inferPluginPlatformKey)?.let { return it }
    return normalizePlatformKey(song.platform)
}

/** Infers the primary canonical source key for a single-provider catalog plugin. */
fun inferPluginPlatformKey(plugin: InstalledPlugin): String? {
    if (plugin.info.providerNames.size == 1) {
        normalizePlatformKey(plugin.info.providerNames.keys.first())?.let { return it }
    }
    if (plugin.info.resolverSources.size == 1) {
        normalizePlatformKey(plugin.info.resolverSources.keys.first())?.let { return it }
    }
    return normalizePlatformKey(plugin.platform) ?: normalizePlatformKey(plugin.displayName)
}

/** All canonical source keys supported by a plugin (supports multi-provider Ceru and LX bundles). */
fun inferPluginPlatformKeys(plugin: InstalledPlugin): Set<String> {
    val keys = LinkedHashSet<String>()
    plugin.info.resolverSources.keys.mapNotNullTo(keys, ::normalizePlatformKey)
    plugin.info.providerNames.keys.mapNotNullTo(keys, ::normalizePlatformKey)
    if (keys.isEmpty()) {
        inferPluginPlatformKey(plugin)?.let(keys::add)
    }
    return keys
}

/** Returns whether a song is a private/account-bound or direct-file track that must not be cross-source matched. */
fun isPrivateOrDirectTrack(song: MusicItem): Boolean {
    val ref = song.raw["_ceruRef"] as? JsonObject
    if (ref != null && ref.str("connectionId") != null) return true
    if (ref != null && ref.str("scope") == "private") return true
    val source = song.raw.str("source")?.lowercase()
    if (source == "local" || source == "private") return true
    return false
}

/**
 * Checks whether an actually decoded audio duration looks like a VIP preview clip or spoken prompt
 * (e.g. <= 45s audio for a >= 60s track), mirroring CeruMusic's `verifyTrackDuration`.
 */
fun isLikelyPreviewClip(song: MusicItem, actualDurationSec: Double): Boolean {
    if (!actualDurationSec.isFinite() || actualDurationSec <= 0.0) return false
    if ((song.raw["isPreview"] as? JsonPrimitive)?.booleanOrNull == true) return false
    val ceruPreview = ((song.raw["_ceruRef"] as? JsonObject)?.get("data") as? JsonObject)
        ?.get("isPreview")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true
    if (ceruPreview) return false
    val expected = song.durationSeconds
    if (!expected.isFinite() || expected < 60.0) return false
    return actualDurationSec <= 45.0 && actualDurationSec < expected * 0.45
}

/**
 * Scores how closely [candidate] matches [target] by normalized title, artists, and duration.
 * Used for universal cross-source playback fallback and cross-source lyric enrichment across arbitrary platforms.
 */
fun scoreTrackMatch(target: MusicItem, candidate: MusicItem): Double {
    val targetTitle = cleanMatchTitle(target.title, target.artist)
    val candTitle = cleanMatchTitle(candidate.title, candidate.artist)
    if (targetTitle.isEmpty() || candTitle.isEmpty()) return 0.0
    val titleSim = diceSimilarity(targetTitle, candTitle)
    if (titleSim < 0.45) return 0.0

    val targetArtists = splitArtists(target.artist).map(::normalizeText).filter { it.isNotEmpty() }
    val candArtists = splitArtists(candidate.artist).map(::normalizeText).filter { it.isNotEmpty() }
    val artistSim = when {
        targetArtists.isEmpty() -> 0.7
        candArtists.isEmpty() -> 0.0
        else -> {
            val pairMax = targetArtists.maxOf { ta ->
                candArtists.maxOf { ca ->
                    when {
                        ta == ca -> 1.0
                        ta in ca || ca in ta -> 0.85
                        else -> diceSimilarity(ta, ca)
                    }
                }
            }
            val joinedSim = diceSimilarity(targetArtists.joinToString(""), candArtists.joinToString(""))
            maxOf(pairMax, joinedSim)
        }
    }

    var score = if (targetArtists.isEmpty()) titleSim * 0.85 else titleSim * 0.6 + artistSim * 0.4
    val a = target.durationSeconds
    val b = candidate.durationSeconds
    if (a > 0.0 && b > 0.0) {
        val delta = abs(a - b)
        score += when {
            delta <= 5.0 -> 0.2
            delta <= 12.0 -> 0.08
            delta > 40.0 -> -0.35
            else -> 0.0
        }
    }
    return score
}

internal const val CrossSourceMatchThreshold = 0.62

private fun cleanMatchTitle(rawTitle: String, rawArtist: String): String {
    var title = rawTitle.trim()
    val tail = TrailingBracketRegex.find(title)
    if (tail != null) {
        val inside = tail.groupValues[1].trim().lowercase()
        val artistLower = rawArtist.lowercase()
        if (inside.length > 1 && inside in artistLower) {
            title = title.removeRange(tail.range).trim()
        }
    }
    return normalizeText(title)
}

private fun normalizeText(raw: String): String =
    Normalizer.normalize(raw, Normalizer.Form.NFKC)
        .lowercase()
        .replace(PunctuationRegex, "")
        .trim()

private fun diceSimilarity(a: String, b: String): Double {
    if (a == b) return 1.0
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a.length == 1 || b.length == 1) return if (a in b || b in a) 0.7 else 0.0
    val bigramsA = HashMap<String, Int>()
    for (i in 0 until a.length - 1) {
        val bg = a.substring(i, i + 2)
        bigramsA[bg] = (bigramsA[bg] ?: 0) + 1
    }
    var overlap = 0
    for (i in 0 until b.length - 1) {
        val bg = b.substring(i, i + 2)
        val count = bigramsA[bg] ?: 0
        if (count > 0) {
            bigramsA[bg] = count - 1
            overlap++
        }
    }
    return (2.0 * overlap) / ((a.length - 1) + (b.length - 1))
}

private fun JsonObject.str(name: String): String? {
    val value = this[name] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    return value.contentOrNull?.takeIf { it.isNotBlank() }
}

private val WhitespaceRegex = Regex("""\s+""")
private val TrailingBracketRegex = Regex("""[（(]([^()（）]+)[）)]$""")
private val PunctuationRegex = Regex("""[\s\-_·•.,!?;:'"()（）\[\]【】《》<>~`@#$%^&*+=/\\|]""")
