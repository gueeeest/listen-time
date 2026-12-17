package io.github.marckuku.listentime.core.protocol

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

private val SharedRandom = SecureRandom()

internal actual fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray =
    Cipher.getInstance("AES/ECB/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        doFinal(data)
    }

internal actual fun aesEcbDecrypt(data: ByteArray, key: ByteArray): ByteArray =
    Cipher.getInstance("AES/ECB/PKCS5Padding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        doFinal(data)
    }

internal actual fun md5Bytes(data: ByteArray): ByteArray =
    MessageDigest.getInstance("MD5").digest(data)

internal actual fun sha1Bytes(data: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-1").digest(data)

internal actual fun sha256Bytes(data: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(data)

internal actual fun rsaPkcs1Encrypt(data: ByteArray, modulusHex: String, exponent: Long): ByteArray {
    val publicKey = KeyFactory.getInstance("RSA").generatePublic(
        RSAPublicKeySpec(BigInteger(modulusHex, 16), BigInteger.valueOf(exponent)),
    )
    return Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, publicKey, SharedRandom)
        doFinal(data)
    }
}

internal actual fun secureRandomBytes(size: Int): ByteArray =
    ByteArray(size).also { SharedRandom.nextBytes(it) }
