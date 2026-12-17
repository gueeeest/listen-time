package io.github.marckuku.listentime.core.model

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

actual fun randomUuid(): String = NSUUID().UUIDString.lowercase()

@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
actual fun sha256Hex(text: String): String {
    val input = text.encodeToByteArray()
    val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
    digest.usePinned { digestPinned ->
        if (input.isEmpty()) {
            CC_SHA256(null, 0u, digestPinned.addressOf(0))
        } else {
            input.usePinned { inputPinned ->
                CC_SHA256(inputPinned.addressOf(0), input.size.convert(), digestPinned.addressOf(0))
            }
        }
    }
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
    private val delegate = NSRecursiveLock()
    override fun lock() = delegate.lock()
    override fun unlock() = delegate.unlock()
}
