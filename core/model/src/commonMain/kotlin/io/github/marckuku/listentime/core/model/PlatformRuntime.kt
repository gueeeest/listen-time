package io.github.marckuku.listentime.core.model

import kotlin.time.TimeSource

private val MonotonicOrigin = TimeSource.Monotonic.markNow()

/** Wall-clock time in epoch milliseconds. */
expect fun currentTimeMillis(): Long

/** Monotonic elapsed time in nanoseconds for duration and cooldown measurement. */
fun monotonicTimeNanos(): Long = MonotonicOrigin.elapsedNow().inWholeNanoseconds

/** Generates a random RFC 4122 version-4 UUID string in lowercase. */
expect fun randomUuid(): String

/** Lowercase hex-encoded SHA-256 digest of [text] encoded as UTF-8. */
expect fun sha256Hex(text: String): String

/** Re-entrant mutual-exclusion lock usable from common Kotlin code. */
interface PlatformLock {
    fun lock()
    fun unlock()
}

internal expect fun createPlatformLock(): PlatformLock

fun PlatformLock(): PlatformLock = createPlatformLock()

inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}

/** Thread-safe map backed by a lock or platform concurrent map. */
class PlatformConcurrentMap<K, V> {
    private val lock = PlatformLock()
    private val backing = HashMap<K, V>()

    operator fun get(key: K): V? = lock.withLock { backing[key] }

    operator fun set(key: K, value: V) {
        lock.withLock { backing[key] = value }
    }

    fun remove(key: K): V? = lock.withLock { backing.remove(key) }

    fun containsKey(key: K): Boolean = lock.withLock { backing.containsKey(key) }

    fun getOrPut(key: K, defaultValue: () -> V): V = lock.withLock {
        backing.getOrPut(key, defaultValue)
    }
}

/** Thread-safe set backed by [PlatformLock]. */
class PlatformConcurrentSet<T> {
    private val lock = PlatformLock()
    private val backing = HashSet<T>()

    fun add(element: T): Boolean = lock.withLock { backing.add(element) }

    operator fun contains(element: T): Boolean = lock.withLock { backing.contains(element) }

    fun removeAll(elements: Collection<T>): Boolean = lock.withLock { backing.removeAll(elements.toSet()) }

    fun clear() {
        lock.withLock { backing.clear() }
    }
}
