package io.github.marckuku.listentime.core.protocol

/** Platform-neutral HTTP request passed to [HttpExecutor]. */
internal class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val contentType: String? = null,
    val body: ByteArray? = null,
) {
    fun withHeader(name: String, value: String): HttpRequest =
        HttpRequest(method, url, headers + (name to value), contentType, body)
}

/** [body] is null when the response exceeded the byte limit; the status and headers are still valid. */
internal class HttpReply(val status: Int, val retryAfter: String?, val body: ByteArray?)

/** Platform-neutral I/O error thrown by transport implementations. */
internal open class HttpIoException(
    message: String? = null,
    cause: Throwable? = null,
    val isTlsError: Boolean = false,
) : Exception(message, cause)

/** A failed exchange. [status] is set when the response head arrived before the body broke off. */
internal class HttpTransportException(
    val status: Int?,
    val retryAfter: String?,
    cause: Throwable? = null,
    isTlsError: Boolean = false,
) : HttpIoException(cause?.message, cause, isTlsError)

/** One bounded HTTP exchange, with no retry policy. Both the API client and the login client sit on it. */
internal fun interface HttpExecutor {
    suspend fun execute(request: HttpRequest, maxBytes: Int): HttpReply
}

/** Platform default transport: OkHttp on JVM/Android, NSURLSession on iOS. */
internal expect fun createDefaultHttpExecutor(writeTimeoutSeconds: Long = 25): HttpExecutor
