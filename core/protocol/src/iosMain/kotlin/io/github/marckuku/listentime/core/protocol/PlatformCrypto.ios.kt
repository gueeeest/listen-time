package io.github.marckuku.listentime.core.protocol

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_MD5_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA1
import platform.CoreCrypto.CC_SHA1_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCBlockSizeAES128
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.Security.SecKeyCreateEncryptedData
import platform.Security.SecKeyCreateWithData
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeRSA
import platform.Security.kSecKeyAlgorithmRSAEncryptionPKCS1
import platform.Security.kSecRandomDefault
import platform.posix.memcpy
import platform.posix.size_tVar

@OptIn(ExperimentalForeignApi::class)
internal actual fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray =
    aesEcbCrypt(kCCEncrypt, data, key)

@OptIn(ExperimentalForeignApi::class)
internal actual fun aesEcbDecrypt(data: ByteArray, key: ByteArray): ByteArray =
    aesEcbCrypt(kCCDecrypt, data, key)

@OptIn(ExperimentalForeignApi::class)
private fun aesEcbCrypt(operation: UInt, data: ByteArray, key: ByteArray): ByteArray = memScoped {
    val safeData = if (data.isEmpty()) ByteArray(1) else data
    val outCapacity = data.size + kCCBlockSizeAES128.toInt()
    val output = ByteArray(outCapacity)
    val moved = alloc<size_tVar>()
    val status = key.usePinned { keyPinned ->
        safeData.usePinned { dataPinned ->
            output.usePinned { outPinned ->
                CCCrypt(
                    op = operation,
                    alg = kCCAlgorithmAES,
                    options = kCCOptionECBMode or kCCOptionPKCS7Padding,
                    key = keyPinned.addressOf(0),
                    keyLength = key.size.convert(),
                    iv = null,
                    dataIn = dataPinned.addressOf(0),
                    dataInLength = data.size.convert(),
                    dataOut = outPinned.addressOf(0),
                    dataOutAvailable = outCapacity.convert(),
                    dataOutMoved = moved.ptr,
                )
            }
        }
    }
    check(status == kCCSuccess) { "CCCrypt failed with status $status" }
    output.copyOf(moved.value.toInt())
}

@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
internal actual fun md5Bytes(data: ByteArray): ByteArray {
    val digest = UByteArray(CC_MD5_DIGEST_LENGTH)
    digest.usePinned { outPinned ->
        if (data.isEmpty()) {
            CC_MD5(null, 0u, outPinned.addressOf(0))
        } else {
            data.usePinned { inPinned ->
                CC_MD5(inPinned.addressOf(0), data.size.convert(), outPinned.addressOf(0))
            }
        }
    }
    return digest.toByteArray()
}

@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
internal actual fun sha1Bytes(data: ByteArray): ByteArray {
    val digest = UByteArray(CC_SHA1_DIGEST_LENGTH)
    digest.usePinned { outPinned ->
        if (data.isEmpty()) {
            CC_SHA1(null, 0u, outPinned.addressOf(0))
        } else {
            data.usePinned { inPinned ->
                CC_SHA1(inPinned.addressOf(0), data.size.convert(), outPinned.addressOf(0))
            }
        }
    }
    return digest.toByteArray()
}

@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
internal actual fun sha256Bytes(data: ByteArray): ByteArray {
    val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
    digest.usePinned { outPinned ->
        if (data.isEmpty()) {
            CC_SHA256(null, 0u, outPinned.addressOf(0))
        } else {
            data.usePinned { inPinned ->
                CC_SHA256(inPinned.addressOf(0), data.size.convert(), outPinned.addressOf(0))
            }
        }
    }
    return digest.toByteArray()
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun secureRandomBytes(size: Int): ByteArray {
    if (size == 0) return ByteArray(0)
    val bytes = ByteArray(size)
    val status = bytes.usePinned { pinned ->
        SecRandomCopyBytes(kSecRandomDefault, size.convert(), pinned.addressOf(0))
    }
    check(status == errSecSuccess) { "SecRandomCopyBytes failed with status $status" }
    return bytes
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun rsaPkcs1Encrypt(data: ByteArray, modulusHex: String, exponent: Long): ByteArray {
    val derKey = encodePkcs1RsaPublicKeyDer(hexToBytes(modulusHex), positiveLongToBigEndian(exponent))
    val attributes = CFDictionaryCreateMutable(null, 2, null, null)
        ?: error("Unable to allocate SecKey attributes dictionary")
    try {
        CFDictionarySetValue(attributes, kSecAttrKeyType, kSecAttrKeyTypeRSA)
        CFDictionarySetValue(attributes, kSecAttrKeyClass, kSecAttrKeyClassPublic)

        val keyDataRef: CFDataRef = checkNotNull(CFBridgingRetain(derKey.toNSData())).reinterpret()
        val secKey = try {
            memScoped {
                val errorRef = alloc<CFErrorRefVar>()
                val key = SecKeyCreateWithData(keyDataRef, attributes, errorRef.ptr)
                if (key == null) {
                    errorRef.value?.let { CFRelease(it) }
                    error("SecKeyCreateWithData failed")
                }
                key
            }
        } finally {
            CFRelease(keyDataRef)
        }

        try {
            val plainRef: CFDataRef = checkNotNull(CFBridgingRetain(data.toNSData())).reinterpret()
            try {
                memScoped {
                    val errorRef = alloc<CFErrorRefVar>()
                    val encryptedRef = SecKeyCreateEncryptedData(
                        secKey,
                        kSecKeyAlgorithmRSAEncryptionPKCS1,
                        plainRef,
                        errorRef.ptr,
                    )
                    if (encryptedRef == null) {
                        errorRef.value?.let { CFRelease(it) }
                        error("SecKeyCreateEncryptedData failed")
                    }
                    val encryptedData = CFBridgingRelease(encryptedRef) as NSData
                    return encryptedData.toByteArray()
                }
            } finally {
                CFRelease(plainRef)
            }
        } finally {
            CFRelease(secKey)
        }
    } finally {
        CFRelease(attributes)
    }
}

private fun hexToBytes(hex: String): ByteArray {
    val clean = if (hex.length % 2 == 1) "0$hex" else hex
    return ByteArray(clean.length / 2) { index ->
        clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

private fun positiveLongToBigEndian(value: Long): ByteArray {
    require(value > 0)
    val bytes = mutableListOf<Byte>()
    var remaining = value
    while (remaining > 0) {
        bytes.add((remaining and 0xFF).toByte())
        remaining = remaining ushr 8
    }
    return bytes.reversed().toByteArray()
}

private fun encodePkcs1RsaPublicKeyDer(modulus: ByteArray, exponent: ByteArray): ByteArray {
    val modulusDer = derInteger(modulus)
    val exponentDer = derInteger(exponent)
    val content = modulusDer + exponentDer
    return byteArrayOf(0x30) + derLength(content.size) + content
}

private fun derInteger(unsignedBigEndian: ByteArray): ByteArray {
    var start = 0
    while (start < unsignedBigEndian.size - 1 && unsignedBigEndian[start] == 0.toByte()) start++
    val stripped = unsignedBigEndian.copyOfRange(start, unsignedBigEndian.size)
    val payload = if ((stripped[0].toInt() and 0x80) != 0) byteArrayOf(0x00) + stripped else stripped
    return byteArrayOf(0x02) + derLength(payload.size) + payload
}

private fun derLength(length: Int): ByteArray = when {
    length < 0x80 -> byteArrayOf(length.toByte())
    length < 0x100 -> byteArrayOf(0x81.toByte(), length.toByte())
    else -> byteArrayOf(0x82.toByte(), (length ushr 8).toByte(), (length and 0xFF).toByte())
}

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.dataWithBytes(pinned.addressOf(0), size.convert())
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val count = length.toInt()
    if (count == 0) return ByteArray(0)
    val bytes = ByteArray(count)
    bytes.usePinned { pinned ->
        memcpy(pinned.addressOf(0), this.bytes, count.convert())
    }
    return bytes
}
