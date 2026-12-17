package io.github.marckuku.listentime.core.protocol

import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.XmlyException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ProtocolPrimitivesTest {
    @Test
    fun aesEcbEncryptAndDecryptRoundTrip() {
        val payload = buildJsonObject {
            put("device", "android")
            put("trackId", "123456789")
            put("a1", "3600")
        }
        val encrypted = XmlyCrypto.encrypt(payload, XmlyCrypto.PlayKey)
        assertTrue(encrypted.endsWith("\n"))
        val decrypted = XmlyCrypto.decrypt(encrypted, XmlyCrypto.PlayKey)
        assertEquals(payload.toString(), decrypted)
    }

    @Test
    fun activitySignatureMatchesCanonicalSortedLowercaseMd5() {
        val sig1 = XmlyCrypto.activitySignature(mapOf("uid" to "1001", "deviceId" to "ABC", "timestamp" to "1700000000000"))
        val sig2 = XmlyCrypto.activitySignature(mapOf("timestamp" to "1700000000000", "uid" to "1001", "deviceId" to "abc"))
        assertEquals(32, sig1.length)
        assertEquals(sig1, sig2)
    }

    @Test
    fun freshTicketStartsWithTacPrefixAndIsDeterministicWithSeededRandom() {
        val credentials = Credentials("12345&token_abc", "dev-01")
        val fixed = ByteArray(16) { it.toByte() }
        val ticket1 = XmlyCrypto.freshTicket(credentials, nowMillis = 1_700_000_000_000L, randomBytes = { fixed })
        val ticket2 = XmlyCrypto.freshTicket(credentials, nowMillis = 1_700_000_000_000L, randomBytes = { fixed })
        assertTrue(ticket1.startsWith("TAC"))
        assertEquals(ticket1, ticket2)
    }

    @Test
    fun rsaMobileEncryptionProducesValidBase64Ciphertext() {
        val ciphertext = XmlyLogin.encryptMobile("13800138000")
        val raw = decodeBase64Dart(ciphertext)
        // 1024-bit RSA modulus -> 128-byte ciphertext block
        assertEquals(128, raw.size)
    }

    @Test
    fun loginSignatureIsStableSha1() {
        val sig = XmlyLogin.signature(mapOf("nonce" to "abc", "mobile" to "123"))
        assertEquals(40, sig.length)
        assertEquals(sig, XmlyLogin.signature(mapOf("mobile" to "123", "nonce" to "abc")))
    }

    @Test
    fun retryAfterParsesSecondsAndHttpDates() {
        val now = 1_700_000_000_000L
        assertEquals(15_000L, parseRetryAfter("15", now))
        assertEquals(0L, parseRetryAfter("0", now))
        assertEquals(MaxDartDate - now, parseRetryAfter("999999999999999999999", now))
        assertEquals(60_000L, parseRetryAfter("Tue, 14 Nov 2023 22:14:20 GMT", now))
        assertNull(parseRetryAfter("not-a-date", now))
    }

    @Test
    fun exactLongAndAbsDiffHandleBoundaries() {
        assertEquals(0L, parseExactLong("0"))
        assertEquals(255L, parseExactLong("0xff"))
        assertEquals(Long.MAX_VALUE, parseExactLong(Long.MAX_VALUE.toString()))
        assertEquals(Long.MIN_VALUE, parseExactLong(Long.MIN_VALUE.toString()))
        assertNull(parseExactLong("9223372036854775808"))
        assertTrue(absDiffLessThan(1_000_000L, 1_179_999L, 180_000L))
        assertFalse(absDiffLessThan(1_000_000L, 1_180_000L, 180_000L))
    }

    @Test
    fun playbackUrlValidationAcceptsCdnAndUpgradesRedirect() {
        val cdn = "https://audiopay.cos.xmcdn.com/download/1.0.0/track.m4a?uid=1"
        assertEquals(cdn, validatePlaybackUrlString(cdn))
        val redirect = "http://mobile.ximalaya.com/mobile/redirect/free/play/123456/0"
        assertEquals("https://mobile.ximalaya.com/mobile/redirect/free/play/123456/0", validatePlaybackUrlString(redirect))
        assertFailsWith<XmlyException> { validatePlaybackUrlString("https://evil.example.com/audio.mp3") }
        assertFailsWith<XmlyException> { validatePlaybackUrlString("https://a.xmcdn.com/foo_preview_1.m4a") }
    }
}
