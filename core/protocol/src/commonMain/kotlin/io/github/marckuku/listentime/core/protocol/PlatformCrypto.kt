package io.github.marckuku.listentime.core.protocol

internal expect fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray

internal expect fun aesEcbDecrypt(data: ByteArray, key: ByteArray): ByteArray

internal expect fun md5Bytes(data: ByteArray): ByteArray

internal expect fun sha1Bytes(data: ByteArray): ByteArray

internal expect fun sha256Bytes(data: ByteArray): ByteArray

internal expect fun rsaPkcs1Encrypt(data: ByteArray, modulusHex: String, exponent: Long): ByteArray

internal expect fun secureRandomBytes(size: Int): ByteArray

private const val LowerHexDigits = "0123456789abcdef"

internal fun lowerHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
        val value = bytes[i].toInt() and 0xFF
        chars[i * 2] = LowerHexDigits[value ushr 4]
        chars[i * 2 + 1] = LowerHexDigits[value and 0x0F]
    }
    return chars.concatToString()
}

internal fun md5Hex(value: String): String = lowerHex(md5Bytes(value.encodeToByteArray()))

internal fun sha1Hex(value: String): String = lowerHex(sha1Bytes(value.encodeToByteArray()))

internal fun sha256HexBytes(value: String): String = lowerHex(sha256Bytes(value.encodeToByteArray()))
