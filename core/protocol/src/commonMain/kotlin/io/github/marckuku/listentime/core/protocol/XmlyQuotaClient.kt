package io.github.marckuku.listentime.core.protocol

import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.Quota
import io.github.marckuku.listentime.core.model.XmlyException
import io.github.marckuku.listentime.core.model.currentTimeMillis
import kotlinx.serialization.json.*
import kotlin.time.Instant

/**
 * The authenticated config (read) and report (debit) calls of the reference client (`xmly_client.dart`). A candidate stays separate
 * until the read validates its credentials, so both take the credentials as an argument rather than owning an account.
 */
class XmlyQuotaClient(
    private val http: XmlyHttp,
    private val clock: () -> Long = ::currentTimeMillis,
) {
    suspend fun queryQuota(credentials: Credentials): Quota =
        decodeQuota(http.call(Endpoints.Config, credentials, body = signedBody(credentials, null)), clock)

    /**
     * Spends [seconds] of listening time. This is a write: it is sent once, and an unknown outcome is the caller's to
     * resolve by reading the balance. The reply does not say whether the device is new, so [newDevice] is the last
     * known value.
     */
    suspend fun debit(credentials: Credentials, seconds: Int, newDevice: Boolean): Quota {
        if (seconds < 1) throw XmlyException("invalid_duration", definitive = true)
        return decodeQuota(http.call(Endpoints.Report, credentials, body = signedBody(credentials, seconds)), clock, newDevice)
    }

    // Dart creates the signed body once; the transport repeats that same body on a retry.
    private fun signedBody(credentials: Credentials, duration: Int?): JsonObject {
        val timestamp = clock().toString()
        val params = linkedMapOf("deviceId" to credentials.deviceId, "timestamp" to timestamp, "uid" to credentials.uid)
        if (duration != null) params["duration"] = duration.toString()
        val signature = XmlyCrypto.activitySignature(params)
        return buildJsonObject {
            put("deviceId", credentials.deviceId)
            put("timestamp", timestamp)
            if (duration != null) put("duration", duration.toString())
            put("signature", signature)
        }
    }

    companion object {
        /** [knownNewDevice] is set for replies that omit the flag (report); config always carries it. */
        internal fun decodeQuota(payload: JsonObject, clock: () -> Long, knownNewDevice: Boolean? = null): Quota {
            val data = payload["data"] as? JsonObject ?: fail("invalid_quota")
            fun decode(name: String): String = try {
                val field = data[name] as? JsonPrimitive ?: fail("invalid_quota")
                if (!field.isString) fail("invalid_quota")
                val text = XmlyCrypto.decrypt(field.content, XmlyCrypto.DurationKey)
                val divider = text.lastIndexOf('|')
                require(divider >= 0)
                val timestamp = parseExactLong(text.substring(divider + 1)) ?: fail("invalid_quota")
                require(absDiffLessThan(clock(), timestamp, 180_000L))
                text.substring(0, divider)
            } catch (_: Exception) { fail("invalid_quota") }
            val newDevice = knownNewDevice ?: when (decode("newDevice")) {
                "true" -> true
                "false" -> false
                else -> fail("invalid_quota")
            }
            val remaining = if (newDevice && !data.containsKey("availableListenDuration")) 0L
                else parseExactLong(decode("availableListenDuration")) ?: fail("invalid_quota")
            if (remaining < 0) fail("invalid_quota")
            return Quota(remaining, newDevice, Instant.fromEpochMilliseconds(clock()))
        }

        private fun fail(code: String, definitive: Boolean = false): Nothing = throw XmlyException(code, definitive = definitive)
    }
}
