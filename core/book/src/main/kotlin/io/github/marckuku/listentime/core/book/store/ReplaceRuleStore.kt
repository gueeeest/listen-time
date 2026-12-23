package io.github.marckuku.listentime.core.book.store

import io.github.marckuku.listentime.core.book.model.Book
import io.github.marckuku.listentime.core.book.model.BookJson
import io.github.marckuku.listentime.core.book.model.normalizeBookKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private val nextId = AtomicLong(System.currentTimeMillis())

@Serializable
data class ReplaceRule(
    val id: Long = nextId.incrementAndGet(),
    val name: String = "",
    val group: String? = null,
    val pattern: String = "",
    val replacement: String = "",
    val scope: String? = null,
    val excludeScope: String? = null,
    val scopeTitle: Boolean = false,
    val scopeContent: Boolean = true,
    val isEnabled: Boolean = true,
    val isRegex: Boolean = true,
    val timeoutMillisecond: Long = 3000L,
    val order: Int = Int.MIN_VALUE,
) {
    fun applies(book: Book): Boolean {
        val originHost = runCatching { java.net.URI(book.origin).host }.getOrNull().orEmpty()
        // Legado's DAO tests whether the scope string contains the book name OR origin; also accept source name/host.
        fun String.matchesBook(): Boolean {
            if ((book.name.isNotEmpty() && contains(book.name, true)) ||
                (book.origin.isNotEmpty() && contains(book.origin, true)) ||
                (book.originName.isNotEmpty() && contains(book.originName, true))
            ) {
                return true
            }
            if (originHost.isEmpty()) return false
            return split(',', '，', ';', '；').any { it.trim().equals(originHost, ignoreCase = true) }
        }
        return isEnabled && (scope.isNullOrBlank() || scope.matchesBook()) &&
            (excludeScope.isNullOrBlank() || !excludeScope.matchesBook())
    }

    fun valid(): Boolean = pattern.isNotEmpty() && (!isRegex ||
        ((!pattern.endsWith('|') || pattern.endsWith("\\|")) && runCatching { Regex(pattern) }.isSuccess))

    val groups get() = group.orEmpty().split(',', '，', ';', '；').map { it.trim() }.filter { it.isNotBlank() }
}

@Serializable
data class Purification(
    val enabled: Boolean = true,
    val removeDuplicateTitle: Boolean = true,
    val overrides: Map<String, Boolean> = emptyMap(),
    val rules: List<ReplaceRule> = emptyList(),
) {
    fun overrideFor(book: Book) = overrides[normalizeBookKey(book.name, book.author)]
    fun active(book: Book) = overrideFor(book) ?: enabled
    fun forBook(book: Book, value: Boolean?): Purification {
        val key = normalizeBookKey(book.name, book.author)
        return copy(overrides = if (value == null) overrides - key else overrides + (key to value))
    }

    fun ordered(items: List<ReplaceRule>) = copy(rules = items.mapIndexed { i, r -> r.copy(order = i + 1) })

    fun merge(items: List<ReplaceRule>): Purification {
        val merged = rules.associateByTo(linkedMapOf()) { it.id }
        items.sortedBy { it.order }.forEach { merged[it.id] = it }
        return ordered(merged.values.toList())
    }
}

data class RuleImport(val items: List<ReplaceRule>, val invalid: Int, val repeated: Int)

class ReplaceRuleStore(root: File) {
    private val file = File(root, "replace_rules.json")
    private val mutable = MutableStateFlow(runCatching {
        BookJson.decodeFromString<Purification>(file.readText())
    }.getOrDefault(Purification()))
    val state = mutable.asStateFlow()

    @Synchronized
    fun update(change: (Purification) -> Purification) {
        val next = change(mutable.value)
        if (next == mutable.value) return
        atomicWrite(file, BookJson.encodeToString(next))
        mutable.value = next
    }

    @Synchronized
    fun replace(next: Purification) {
        atomicWrite(file, BookJson.encodeToString(next))
        mutable.value = next
    }

    companion object {
        fun export(rules: List<ReplaceRule>) = BookJson.encodeToString(rules)

        fun parse(text: String): RuleImport {
            val root = BookJson.parseToJsonElement(text.trim().removePrefix("\uFEFF"))
            val elements = if (root is JsonArray) root else listOf(root)
            val rules = linkedMapOf<Long, ReplaceRule>()
            var invalid = 0
            var repeated = 0
            for (element in elements) {
                val rule = runCatching {
                    val obj = element.jsonObject
                    fun field(name: String) = (obj[name] as? JsonPrimitive)?.contentOrNull
                    fun boolField(name: String, default: Boolean): Boolean {
                        val raw = field(name)?.trim()?.lowercase() ?: return default
                        return when (raw) {
                            "true", "1" -> true
                            "false", "0" -> false
                            else -> default
                        }
                    }
                    if (!field("pattern").isNullOrEmpty()) BookJson.decodeFromJsonElement<ReplaceRule>(obj)
                    else ReplaceRule(
                        id = field("id")?.toLongOrNull() ?: nextId.incrementAndGet(),
                        name = field("replaceSummary").orEmpty(),
                        pattern = field("regex").orEmpty(),
                        replacement = field("replacement").orEmpty(),
                        scope = field("useTo"),
                        isRegex = boolField("isRegex", default = true),
                        isEnabled = boolField("enable", default = true),
                        order = field("serialNumber")?.toIntOrNull() ?: 0,
                    )
                }.getOrNull()
                if (rule == null || !rule.valid()) invalid++
                else if (rules.put(rule.id, rule) != null) repeated++
            }
            return RuleImport(rules.values.sortedBy { it.order }, invalid, repeated)
        }
    }
}
