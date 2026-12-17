package io.github.marckuku.listentime.core.model

import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun randomUuid(): String = UUID.randomUUID().toString()

actual fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
    val hex = CharArray(digest.size * 2)
    val digits = "0123456789abcdef"
    for (i in digest.indices) {
        val value = digest[i].toInt() and 0xFF
        hex[i * 2] = digits[value ushr 4]
        hex[i * 2 + 1] = digits[value and 0x0F]
    }
    return hex.concatToString()
}

internal actual fun createPlatformLock(): PlatformLock = object : PlatformLock {
    private val delegate = ReentrantLock()
    override fun lock() = delegate.lock()
    override fun unlock() = delegate.unlock()
}
