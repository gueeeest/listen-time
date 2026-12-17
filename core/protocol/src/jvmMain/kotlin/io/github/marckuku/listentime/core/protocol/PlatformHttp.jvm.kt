package io.github.marckuku.listentime.core.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal actual fun createDefaultHttpExecutor(writeTimeoutSeconds: Long): HttpExecutor =
    OkHttpExecutor(newHttpClient(writeTimeoutSeconds))

internal class OkHttpExecutor(private val http: OkHttpClient = newHttpClient()) : HttpExecutor {
    override suspend fun execute(request: HttpRequest, maxBytes: Int): HttpReply = suspendCancellableCoroutine { continuation ->
        val builder = Request.Builder().url(request.url)
        for ((name, value) in request.headers) {
            builder.header(name, value)
        }
        val body = request.body?.toRequestBody(request.contentType?.toMediaType())
        builder.method(request.method, body)
        val call = http.newCall(builder.build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(HttpTransportException(null, null, e, isTlsError = e is SSLException))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use { read(it, maxBytes) } }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

    private fun read(response: Response, maxBytes: Int): HttpReply {
        val retryAfter = response.header("Retry-After")
        val body = response.body
        if (body.contentLength() > maxBytes) return HttpReply(response.code, retryAfter, null)
        try {
            val source = body.source()
            if (source.request(maxBytes + 1L)) return HttpReply(response.code, retryAfter, null)
            return HttpReply(response.code, retryAfter, source.readByteArray())
        } catch (error: IOException) {
            throw HttpTransportException(response.code, retryAfter, error, isTlsError = error is SSLException)
        }
    }
}

/** No redirects, no cookie jar and no silent connection retry: every attempt is visible to the caller. */
internal fun newHttpClient(writeTimeoutSeconds: Long = 25): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES)
    .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
    .callTimeout(25, TimeUnit.SECONDS).build()
