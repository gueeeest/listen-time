package io.github.marckuku.listentime.core.plugin

import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Native crypto and zlib bridge for LX Music (`globalThis.lx.utils`) and Ceru (`@ceru/crypto`, `@ceru/compression`)
 * scripts inside QuickJS, keeping binary operations fast and free of heavy JS polyfills.
 */
internal object PluginCrypto {
    private val random = SecureRandom()

    fun execute(requestJson: String): String {
        val req = try {
            Json.parseToJsonElement(requestJson).jsonObject
        } catch (_: Exception) {
            return err("bad_request")
        }
        return try {
            when (req.text("op")) {
                "md5" -> ok(md5Hex(req.bytes("dataBase64", "text")))
                "sha256" -> ok(hashHex("SHA-256", req.bytes("dataBase64", "text")))
                "sha1" -> ok(hashHex("SHA-1", req.bytes("dataBase64", "text")))
                "randomBytes" -> {
                    val size = (req["size"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, 65_536) ?: 0
                    val bytes = ByteArray(size).also(random::nextBytes)
                    okBase64(bytes)
                }
                "aesEncrypt" -> {
                    val data = req.bytes("dataBase64", "text")
                    val key = req.bytes("keyBase64", "key")
                    val iv = req.bytes("ivBase64", "iv")
                    val mode = req.text("mode").orEmpty().lowercase()
                    okBase64(aes(Cipher.ENCRYPT_MODE, data, mode, key, iv))
                }
                "aesDecrypt" -> {
                    val data = req.bytes("dataBase64", "text")
                    val key = req.bytes("keyBase64", "key")
                    val iv = req.bytes("ivBase64", "iv")
                    val mode = req.text("mode").orEmpty().lowercase()
                    okBase64(aes(Cipher.DECRYPT_MODE, data, mode, key, iv))
                }
                "rsaEncrypt" -> {
                    val data = req.bytes("dataBase64", "text")
                    val keyPem = req.text("key").orEmpty()
                    okBase64(rsaEncrypt(data, keyPem))
                }
                "inflate" -> okBase64(inflate(req.bytes("dataBase64", "text")))
                "deflate" -> okBase64(deflate(req.bytes("dataBase64", "text")))
                else -> err("unsupported_op")
            }
        } catch (failure: Exception) {
            err(failure.message ?: "crypto_error")
        }
    }

    private fun md5Hex(data: ByteArray): String = hashHex("MD5", data)

    private fun hashHex(algorithm: String, data: ByteArray): String =
        MessageDigest.getInstance(algorithm).digest(data).joinToString("") { "%02x".format(it) }

    private fun aes(opMode: Int, data: ByteArray, mode: String, key: ByteArray, iv: ByteArray): ByteArray {
        val normalized = when {
            "ecb" in mode -> "AES/ECB/PKCS5Padding"
            "ctr" in mode -> "AES/CTR/NoPadding"
            else -> "AES/CBC/PKCS5Padding"
        }
        val cipher = Cipher.getInstance(normalized)
        val keySpec = SecretKeySpec(key, "AES")
        if ("ecb" in mode) {
            cipher.init(opMode, keySpec)
        } else {
            val ivBytes = if (iv.size == 16) iv else iv.copyOf(16)
            cipher.init(opMode, keySpec, IvParameterSpec(ivBytes))
        }
        return cipher.doFinal(data)
    }

    /** LX's `rsaEncrypt`: RSA/ECB/NoPadding with input left-padded with zero bytes to the modulus size. */
    private fun rsaEncrypt(data: ByteArray, keyPem: String): ByteArray {
        val cleaned = keyPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("-----BEGIN RSA PUBLIC KEY-----", "")
            .replace("-----END RSA PUBLIC KEY-----", "")
            .replace(Regex("\\s+"), "")
        val encoded = Base64.getDecoder().decode(cleaned)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded))
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val blockSize = (publicKey.encoded.size).let {
            (publicKey as? java.security.interfaces.RSAPublicKey)?.modulus?.bitLength()?.plus(7)?.div(8) ?: 128
        }
        val padded = if (data.size < blockSize) ByteArray(blockSize - data.size) + data else data
        return cipher.doFinal(padded)
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, count)
                    if (out.size() > MaxInflatedBytes) throw IllegalStateException("inflated data too large")
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count == 0) break
                out.write(buf, 0, count)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bytes(base64Key: String, textKey: String): ByteArray {
        text(base64Key)?.let { return Base64.getDecoder().decode(it) }
        return text(textKey)?.encodeToByteArray() ?: ByteArray(0)
    }

    private fun ok(value: String) = buildJsonObject { put("value", value) }.toString()
    private fun okBase64(bytes: ByteArray) = buildJsonObject { put("base64", Base64.getEncoder().encodeToString(bytes)) }.toString()
    private fun err(message: String) = buildJsonObject { put("error", message) }.toString()

    private const val MaxInflatedBytes = 16 * 1024 * 1024
}
