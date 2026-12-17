package io.github.marckuku.listentime.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.time.Instant

class CredentialsTest {
    @Test
    fun parsesCookieAndBuildsStableIdentity() {
        val cookie = "1&_token=123456&abcdef_123456; 1&_device=android&dev-9999&3.4.10"
        val parsed = Credentials.parse(cookie)
        assertEquals("123456", parsed.uid)
        assertEquals("123456&abcdef_123456", parsed.token)
        assertEquals("dev-9999", parsed.deviceId)
        assertEquals(64, parsed.identity.length)
        assertEquals(64, parsed.cacheIdentity.length)
        assertEquals(parsed, Credentials("123456&abcdef_123456", "dev-9999"))
        assertEquals("Credentials(redacted)", parsed.toString())
    }

    @Test
    fun parsesNestedJsonCredentials() {
        val json = """{"xmly":{"token":"98765&tok_value","deviceId":"ios-device-01"}}"""
        val parsed = Credentials.parse(json)
        assertEquals("98765", parsed.uid)
        assertEquals("ios-device-01", parsed.deviceId)
    }

    @Test
    fun rejectsMalformedCredentials() {
        assertFailsWith<XmlyException> { Credentials("0&bad", "dev-1") }
        assertFailsWith<XmlyException> { Credentials("123&valid", "bad device id with spaces") }
        assertFailsWith<XmlyException> { Credentials.parse("not-a-cookie") }
    }

    @Test
    fun normalizesIdentifiers() {
        assertEquals("42", xmlyIdentifier("42"))
        assertEquals("42", xmlyIdentifier("xmly:42"))
        assertFailsWith<XmlyException> { xmlyIdentifier("0") }
        assertFailsWith<XmlyException> { xmlyIdentifier("abc") }
    }

    @Test
    fun quotaValueEqualityAndValidation() {
        val t = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        assertEquals(Quota(3600, false, t), Quota(3600, false, t))
        assertNotEquals(Quota(3600, false, t), Quota(3601, false, t))
        assertFailsWith<XmlyException> { Quota(-1, false, t) }
    }
}
