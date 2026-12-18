package io.github.marckuku.listentime.core.plugin

import android.content.Context
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient

/** The MusicFree version plugins are told they run on; their `appVersion` ranges are written against it. */
const val ReportedMusicFreeVersion = "0.6.2"

/** Supported music plugin ecosystems, auto-detected on install. */
enum class PluginProtocol(val code: String) {
    MusicFree("musicfree"),
    Lx("lx"),
    Ceru("ceru");

    companion object {
        fun fromCode(code: String?): PluginProtocol = entries.firstOrNull { it.code == code } ?: MusicFree
    }
}

/** Whether a plugin provides browse/search catalog features or focuses on playback URL resolution. */
enum class PluginRole(val code: String) {
    Catalog("catalog"),
    Resolver("resolver");

    companion object {
        fun fromCode(code: String?): PluginRole = entries.firstOrNull { it.code == code } ?: Catalog
    }
}

/** Update notice emitted by an LX custom source script via `EVENT_NAMES.updateAlert`. */
data class PluginUpdateAlert(val log: String, val updateUrl: String?)

/** Why a plugin cannot be used. Shown to the user as text by the app. */
enum class PluginErrorReason(val code: String) {
    CannotParse("cannot_parse"),
    VersionNotMatch("version_not_match"),
    UnsupportedDesktop("unsupported_desktop");

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code }
    }
}

/** A user variable a plugin asks for, as MusicFree's `userVariables` entries or Ceru config fields. */
data class PluginVariable(val key: String, val name: String?, val hint: String?)

/** What loading a plugin's code found out about it. */
data class PluginInfo(
    /** Unique stable identifier (MusicFree `platform`, Ceru `manifest.id`, or `lx:<name>`). Empty when unusable. */
    val platform: String,
    val version: String?,
    val appVersion: String?,
    val author: String?,
    val description: String?,
    val srcUrl: String?,
    val methods: Set<String>,
    val variables: List<PluginVariable>,
    /** The plugin's other declared fields (primaryKey, cacheControl, hints, search types), as given. */
    val declared: JsonObject,
    /** SHA-256 of the code, as MusicFree computes it. */
    val hash: String,
    val error: PluginErrorReason?,
    /** The exception message when the code failed to run; for diagnostics only. */
    val message: String?,
    val protocol: PluginProtocol = PluginProtocol.MusicFree,
    val role: PluginRole = PluginRole.Catalog,
    /** Human-friendly label shown in UI; defaults to [platform] for MusicFree plugins. */
    val displayName: String = platform,
    /** Platform keys (`wy`, `tx`, `kg`, `kw`, `mg`, `qs`, or any custom provider ID) mapped to declared qualities. */
    val resolverSources: Map<String, List<String>> = emptyMap(),
    /** Human-readable provider names declared by multi-provider Ceru / LX plugins (`providerId -> name`). */
    val providerNames: Map<String, String> = emptyMap(),
    val updateAlert: PluginUpdateAlert? = null,
) {
    val usable: Boolean get() = error == null && platform.isNotEmpty()
    val name: String get() = displayName.ifBlank { platform }
}

/** Loads the JS packages once and makes one [PluginHost] per plugin, picking the right runtime by protocol. */
class PluginRuntime(context: Context, client: OkHttpClient) {
    private val appContext = context.applicationContext
    private val assets = appContext.assets
    private val http = PluginHttp(client)
    private val storageFolder = File(appContext.filesDir, "plugin-storage")

    private val packagesJs by lazy { assets.open("musicfree/packages.js").use { it.readBytes().decodeToString() } }
    private val musicFreeHostJs by lazy { assets.open("musicfree/host.js").use { it.readBytes().decodeToString() } }
    private val lxHostJs by lazy { assets.open("lx/host.js").use { it.readBytes().decodeToString() } }
    private val ceruHostJs by lazy { assets.open("ceru/host.js").use { it.readBytes().decodeToString() } }

    fun detectProtocol(code: String): PluginProtocol {
        val head = code.take(16_384)
        // Ceru v2/v3 single-file container exports `exports.manifest` with `manifestVersion: 2 | 3`
        val hasCeruManifest = CeruManifestRegex.containsMatchIn(head) && CeruVersionRegex.containsMatchIn(head)
        if (hasCeruManifest) return PluginProtocol.Ceru

        // LX custom source (plain or obfuscated): declares globalThis.lx / lx[...] and/or @name JSDoc without MusicFree exports
        val hasMusicFreeExport = MusicFreePlatformRegex.containsMatchIn(head) || ModuleExportsRegex.containsMatchIn(code)
        val hasLxSignature = LxGlobalRegex.containsMatchIn(code) ||
            (LxHeaderRegex.containsMatchIn(head) && (!hasMusicFreeExport || LxEventRegex.containsMatchIn(code) || LxAccessRegex.containsMatchIn(code)))
        if (hasLxSignature) return PluginProtocol.Lx

        return PluginProtocol.MusicFree
    }

    fun host(
        code: String,
        protocol: PluginProtocol = detectProtocol(code),
        storageKey: String? = null,
        variables: () -> Map<String, String>,
    ): PluginHost {
        val hostScript = when (protocol) {
            PluginProtocol.MusicFree -> musicFreeHostJs
            PluginProtocol.Lx -> lxHostJs
            PluginProtocol.Ceru -> ceruHostJs
        }
        val storageFile = storageKey?.takeIf { it.isNotBlank() }?.let { key ->
            val safe = key.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            File(storageFolder, "$safe.json")
        }
        return PluginHost(code, protocol, "$packagesJs\n;\n$hostScript", http, storageFile, variables)
    }

    private companion object {
        val CeruManifestRegex = Regex("""\b(?:module\.)?exports\.manifest\s*=""")
        val CeruVersionRegex = Regex("""["']?manifestVersion["']?\s*:\s*[23]\b""")
        val MusicFreePlatformRegex = Regex("""\bplatform\s*:\s*["'][^"']+["']""")
        val ModuleExportsRegex = Regex("""\bmodule\.exports\b""")
        val LxGlobalRegex = Regex("""\b(?:globalThis|window|global)\.lx\b|\blx\.EVENT_NAMES\b|\blx\.on\s*\(|\blx\.send\s*\(""")
        val LxAccessRegex = Regex("""\blx\s*[\[.]""")
        val LxHeaderRegex = Regex("""^\s*/\*\*[\s\S]*?@name\s+\S+""", RegexOption.MULTILINE)
        val LxEventRegex = Regex("""\bEVENT_NAMES\b|\binited\b""")
    }
}

/**
 * One plugin in its own QuickJS context, created on first use. Calls run off the main thread; a call that throws
 * fails alone and the context stays usable.
 */
class PluginHost internal constructor(
    private val code: String,
    val protocol: PluginProtocol,
    private val prelude: String,
    private val http: PluginHttp,
    private val storageFile: File?,
    private val variables: () -> Map<String, String>,
) {
    private val lock = Mutex()
    private var engine: QuickJs? = null
    private var loaded: PluginInfo? = null
    /** Active in-flight JS evaluations; native QuickJs must not be closed until this drops to 0. */
    private var activeCalls = 0
    private var closed = false

    val hash: String = sha256(code)

    /** Runs the plugin's code once and reports what it declared. Later calls return the same result. */
    suspend fun load(): PluginInfo = lock.withLock {
        if (closed) return@withLock failed("closed")
        loaded ?: mount().also { loaded = it }
    }

    /**
     * Calls [method] with [args] passed as JSON. Null when the plugin has no such method, as MusicFree treats a
     * missing method as an empty result. Throws [PluginCallException] when the plugin throws.
     */
    suspend fun call(method: String, args: List<JsonElement>): JsonElement? {
        val info = load()
        if (!info.usable || method !in info.methods) return null
        val js = lock.withLock {
            if (closed) return null
            val instance = engine ?: return null
            activeCalls++
            instance
        }
        val reply = try {
            // A plugin that never answers must not hold the caller forever; the timeout interrupts the evaluation.
            withTimeoutOrNull(CallTimeoutMs) {
                js.evaluate<String>("await __mfCall(${quote(method)}, ${quote(JsonArray(args).toString())})")
            } ?: throw PluginCallException("timeout")
        } catch (failure: QuickJsException) {
            throw PluginCallException(failure.message, failure)
        } finally {
            val dispose = lock.withLock {
                activeCalls--
                if (closed && activeCalls == 0) {
                    val stale = engine
                    engine = null
                    loaded = null
                    stale
                } else null
            }
            dispose?.close()
        }
        val root = Json.parseToJsonElement(reply).jsonObject
        if (root.containsKey("missing")) return null
        return root["value"] ?: JsonNull
    }

    /** Marks the host closed and destroys native QuickJs only once no in-flight JS evaluation is active. */
    suspend fun close() {
        val dispose = lock.withLock {
            closed = true
            if (activeCalls == 0) {
                val stale = engine
                engine = null
                loaded = null
                stale
            } else null
        }
        dispose?.close()
    }

    private suspend fun mount(): PluginInfo {
        val js = QuickJs.create(Dispatchers.Default)
        engine = js
        js.function("__mfLog") { args -> log(args.getOrNull(0) as? String, args.getOrNull(1) as? String) }
        js.function("__mfUserVariables") { _ -> JsonObject(variables().mapValues { JsonPrimitive(it.value) }).toString() }
        js.function("__mfSource") { _ -> code }
        js.function("__lxCrypto") { args -> PluginCrypto.execute(args.getOrNull(0) as? String ?: "{}") }
        js.function("__ceruStorageGet") { _ -> readStorage() }
        js.function("__ceruStorageSet") { args -> writeStorage(args.getOrNull(0) as? String ?: "{}") }
        js.asyncFunction("__mfHttp") { args -> http.execute(args[0] as String) }
        js.asyncFunction("__mfDelay") { args -> delay((args.getOrNull(0) as? Number)?.toLong() ?: 0L) }
        val reply = try {
            withTimeoutOrNull(LoadTimeoutMs) {
                js.evaluate<Any?>("globalThis.__mfAppVersion = ${quote(ReportedMusicFreeVersion)};")
                js.evaluate<Any?>(prelude)
                js.evaluate<String>("await __mfLoad()")
            }
        } catch (failure: QuickJsException) {
            unmount(js)
            return failed(failure.message)
        } ?: run {
            unmount(js)
            return failed("timeout")
        }
        val root = Json.parseToJsonElement(reply).jsonObject
        fun text(name: String) = (root[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val platform = text("platform").orEmpty()
        val displayName = text("displayName")?.takeIf { it.isNotBlank() } ?: platform
        val resolvedProtocol = PluginProtocol.fromCode(text("protocol") ?: protocol.code)
        val role = PluginRole.fromCode(text("role"))
        val resolverSources = (root["resolverSources"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            val list = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (key.isNotBlank()) key to list else null
        }.toMap()
        val providerNames = (root["providerNames"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            val label = (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (key.isNotBlank() && label != null) key to label else null
        }.toMap()
        val updateAlert = (root["updateAlert"] as? JsonObject)?.let { obj ->
            val logText = (obj["log"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = (obj["updateUrl"] as? JsonPrimitive)?.contentOrNull
            if (logText.isNotBlank() || !url.isNullOrBlank()) PluginUpdateAlert(logText, url) else null
        }
        val error = PluginErrorReason.fromCode(text("error")) ?: if (platform.isEmpty()) PluginErrorReason.CannotParse else null
        if (error != null) unmount(js)
        return PluginInfo(
            platform = platform,
            version = text("version"),
            appVersion = text("appVersion"),
            author = text("author"),
            description = text("description"),
            srcUrl = text("srcUrl"),
            methods = (root["methods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
            variables = (root["userVariables"] as? JsonArray).orEmpty().mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                fun field(name: String) = (row[name] as? JsonPrimitive)?.contentOrNull
                PluginVariable(field("key") ?: return@mapNotNull null, field("name"), field("hint"))
            },
            declared = JsonObject(root.filterKeys { it in DeclaredFields }),
            hash = if (platform.isEmpty()) "" else hash,
            error = error,
            message = text("message"),
            protocol = resolvedProtocol,
            role = role,
            displayName = displayName,
            resolverSources = resolverSources,
            providerNames = providerNames,
            updateAlert = updateAlert,
        )
    }

    private fun readStorage(): String {
        val file = storageFile ?: return "{}"
        return try {
            if (file.isFile) file.readText() else "{}"
        } catch (_: Exception) {
            "{}"
        }
    }

    private fun writeStorage(content: String) {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            file.writeText(content)
        } catch (_: Exception) {
            // Storage failure should not crash plugin execution.
        }
    }

    private fun failed(message: String?) = PluginInfo(
        platform = "", version = null, appVersion = null, author = null, description = null, srcUrl = null,
        methods = emptySet(), variables = emptyList(), declared = JsonObject(emptyMap()), hash = "",
        error = PluginErrorReason.CannotParse, message = message, protocol = protocol,
    )

    /** Frees the context of a plugin that could not be loaded, so a broken plugin holds no native memory. */
    private fun unmount(js: QuickJs) {
        if (engine === js) engine = null
        js.close()
    }

    private fun log(level: String?, text: String?) {
        val message = text.orEmpty()
        when (level) {
            "error" -> Log.e(LogTag, message)
            "warn" -> Log.w(LogTag, message)
            "info" -> Log.i(LogTag, message)
            else -> Log.d(LogTag, message)
        }
    }

    private companion object {
        const val LogTag = "MusicPlugin"
        /** How long one call and one load may take, counting time the plugin waits on the network. */
        const val CallTimeoutMs = 30_000L
        const val LoadTimeoutMs = 30_000L
        val DeclaredFields = setOf("primaryKey", "cacheControl", "defaultSearchType", "supportedSearchType", "hints")

        fun quote(text: String) = JsonPrimitive(text).toString()

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** The plugin threw, or its result could not be read. */
class PluginCallException(message: String?, cause: Throwable? = null) : Exception(message, cause)
