package io.github.marckuku.listentime.core.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class LoginRequest(val method: String, val path: String, val device: String, val values: Map<String, String>?)
internal class LoginResponse(val status: Int, val retryAfter: String?, val body: ByteArray)

internal fun interface LoginTransport {
    suspend fun exchange(request: LoginRequest, beforeAttempt: () -> Unit): LoginResponse
}

/** One bounded attempt. The login state machine alone decides whether replay is safe. */
internal class HttpLoginTransport(
    private val executor: HttpExecutor = createDefaultHttpExecutor(writeTimeoutSeconds = 10),
) : LoginTransport {
    override suspend fun exchange(request: LoginRequest, beforeAttempt: () -> Unit): LoginResponse {
        val headers = linkedMapOf(
            "User-Agent" to "ting_9.5.1(M2102J2SC,Android31)",
            "Accept" to "application/json, text/plain, */*",
            "Cookie2" to "\$version=1",
            "Content-Type" to "application/json",
            "Cookie" to ("1&_device=android&${request.device}&9.5.1;channel=and-d10;" +
                "impl=com.ximalaya.ting.android;qimei36=;osversion=31;device_model=M2102J2SC;" +
                "XIM=;net-mode=WIFI;manufacturer=Xiaomi;"),
        )
        val body = if (request.method == "POST") {
            JsonObject(requireNotNull(request.values).mapValues { JsonPrimitive(it.value) }).toString().encodeToByteArray()
        } else null
        val httpRequest = HttpRequest(
            method = request.method,
            url = "https://passport.ximalaya.com/" + request.path,
            headers = headers,
            contentType = if (body != null) "application/json" else null,
            body = body,
        )
        beforeAttempt()
        val reply = executor.execute(httpRequest, MaxBytes)
        return LoginResponse(reply.status, reply.retryAfter, reply.body ?: throw LoginFailure("response_too_large"))
    }

    private companion object { const val MaxBytes = 512 * 1024 }
}
